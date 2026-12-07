/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package ca.ibodrov.concord.maven.http;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Loopback TCP relay for deterministic connection-reuse and silent-blackhole tests.
 * <p>
 * Calling {@link #blackHoleExistingConnections()} switches all currently established relay pipes into a silent drop
 * mode (reading and discarding client bytes without forwarding or sending FIN/RST), while newly accepted connections
 * continue forwarding normally.
 */
final class TcpRelay implements Closeable {

    private static final long JOIN_TIMEOUT_MS = 2000L;

    private final String targetHost;

    private final int targetPort;

    private final ServerSocket serverSocket;

    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final AtomicInteger acceptedConnections = new AtomicInteger(0);

    private final List<RelayConnection> connections = new CopyOnWriteArrayList<>();

    private final List<Thread> threads = new CopyOnWriteArrayList<>();

    private final Thread acceptThread;

    TcpRelay(String targetHost, int targetPort) throws IOException {
        this.targetHost = targetHost;
        this.targetPort = targetPort;
        this.serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.acceptThread = new Thread(this::acceptLoop, "tcp-relay-accept-" + serverSocket.getLocalPort());
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
    }

    int getPort() {
        return serverSocket.getLocalPort();
    }

    String getHttpUrl() {
        return "http://127.0.0.1:" + getPort();
    }

    int acceptedConnections() {
        return acceptedConnections.get();
    }

    int blackHoleExistingConnections() {
        int count = 0;
        for (RelayConnection conn : connections) {
            if (conn.blackHole()) {
                count++;
            }
        }
        return count;
    }

    private void acceptLoop() {
        while (!closed.get()) {
            Socket clientSocket;
            try {
                clientSocket = serverSocket.accept();
            } catch (IOException e) {
                break;
            }
            if (closed.get()) {
                closeQuietly(clientSocket);
                break;
            }
            Socket upstreamSocket;
            try {
                upstreamSocket = new Socket(targetHost, targetPort);
            } catch (IOException e) {
                closeQuietly(clientSocket);
                continue;
            }
            int id = acceptedConnections.incrementAndGet();
            RelayConnection conn = new RelayConnection(id, clientSocket, upstreamSocket);
            connections.add(conn);
            conn.start(threads);
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        closeQuietly(serverSocket);
        for (RelayConnection conn : connections) {
            conn.close();
        }
        acceptThread.interrupt();
        for (Thread t : threads) {
            t.interrupt();
        }
        joinQuietly(acceptThread);
        for (Thread t : threads) {
            joinQuietly(t);
        }
        connections.clear();
        threads.clear();
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
                // best effort
            }
        }
    }

    private static void joinQuietly(Thread thread) {
        try {
            thread.join(JOIN_TIMEOUT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class RelayConnection {

        private final int id;

        private final Socket clientSocket;

        private final Socket upstreamSocket;

        private final AtomicBoolean blackHoled = new AtomicBoolean(false);

        private final AtomicBoolean closed = new AtomicBoolean(false);

        RelayConnection(int id, Socket clientSocket, Socket upstreamSocket) {
            this.id = id;
            this.clientSocket = clientSocket;
            this.upstreamSocket = upstreamSocket;
        }

        boolean blackHole() {
            if (closed.get()) {
                return false;
            }
            blackHoled.set(true);
            closeQuietly(upstreamSocket);
            return true;
        }

        void start(List<Thread> threads) {
            Thread c2u = new Thread(this::pumpClientToUpstream, "tcp-relay-c2u-" + id);
            c2u.setDaemon(true);
            Thread u2c = new Thread(this::pumpUpstreamToClient, "tcp-relay-u2c-" + id);
            u2c.setDaemon(true);
            threads.add(c2u);
            threads.add(u2c);
            c2u.start();
            u2c.start();
        }

        private void pumpClientToUpstream() {
            byte[] buf = new byte[4096];
            try {
                InputStream in = clientSocket.getInputStream();
                OutputStream out = upstreamSocket.getOutputStream();
                int read;
                while ((read = in.read(buf)) != -1) {
                    if (blackHoled.get()) {
                        // Silently drop bytes without sending FIN/RST to client.
                        continue;
                    }
                    out.write(buf, 0, read);
                    out.flush();
                }
            } catch (IOException ignored) {
                // Socket closed or reset
            } finally {
                if (!blackHoled.get()) {
                    close();
                }
            }
        }

        private void pumpUpstreamToClient() {
            byte[] buf = new byte[4096];
            try {
                InputStream in = upstreamSocket.getInputStream();
                OutputStream out = clientSocket.getOutputStream();
                int read;
                while ((read = in.read(buf)) != -1) {
                    if (blackHoled.get()) {
                        break;
                    }
                    out.write(buf, 0, read);
                    out.flush();
                }
            } catch (IOException ignored) {
                // Socket closed or reset
            } finally {
                if (!blackHoled.get()) {
                    close();
                }
            }
        }

        void close() {
            if (closed.compareAndSet(false, true)) {
                closeQuietly(clientSocket);
                closeQuietly(upstreamSocket);
            }
        }
    }
}
