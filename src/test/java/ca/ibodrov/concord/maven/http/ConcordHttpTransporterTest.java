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

import java.io.File;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLException;

import org.apache.http.HttpResponse;
import org.apache.http.client.HttpResponseException;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.conn.HttpClientConnectionManager;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.apache.http.pool.ConnPoolControl;
import org.apache.http.pool.PoolStats;
import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.DefaultRepositoryCache;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.internal.test.util.TestFileUtils;
import org.eclipse.aether.internal.test.util.TestUtils;
import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.Proxy;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.connector.transport.GetTask;
import org.eclipse.aether.spi.connector.transport.PeekTask;
import org.eclipse.aether.spi.connector.transport.PutTask;
import org.eclipse.aether.spi.connector.transport.Transporter;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ConcordHttpTransporterTest {

    static {
        System.setProperty(
                "javax.net.ssl.trustStore", new File("src/test/resources/ssl/server-store").getAbsolutePath());
        System.setProperty("javax.net.ssl.trustStorePassword", "server-pwd");
        System.setProperty("javax.net.ssl.keyStore", new File("src/test/resources/ssl/client-store").getAbsolutePath());
        System.setProperty("javax.net.ssl.keyStorePassword", "client-pwd");
    }

    private DefaultRepositorySystemSession session;

    private ConcordHttpTransporterFactory factory;

    private Transporter transporter;

    private File repoDir;

    private HttpServer httpServer;

    private Authentication auth;

    private Proxy proxy;

    private RemoteRepository newRepo(String url) {
        return new RemoteRepository.Builder("test", "default", url)
                .setAuthentication(auth)
                .setProxy(proxy)
                .build();
    }

    private void newTransporter(String url) throws Exception {
        if (transporter != null) {
            transporter.close();
            transporter = null;
        }
        transporter = factory.newInstance(session, newRepo(url));
    }

    @Before
    public void setUp() throws Exception {
        session = TestUtils.newSession();
        factory = new ConcordHttpTransporterFactory();
        repoDir = TestFileUtils.createTempDir();
        TestFileUtils.writeString(new File(repoDir, "file.txt"), "test");
        TestFileUtils.writeString(new File(repoDir, "dir/file.txt"), "test");
        File resumable = new File(repoDir, "resume.txt");
        TestFileUtils.writeString(resumable, "resumable");
        resumable.setLastModified(System.currentTimeMillis() - 90 * 1000L);
        httpServer = new HttpServer().setRepoDir(repoDir).start();
    }

    @After
    public void tearDown() throws Exception {
        if (transporter != null) {
            transporter.close();
            transporter = null;
        }
        if (httpServer != null) {
            httpServer.stop();
            httpServer = null;
        }
        factory = null;
        session = null;
        auth = null;
        proxy = null;
    }

    // ---- Preemptive authentication (Concord AuthenticationContext + Resolver session config) ----

    @Test
    public void testPreemptiveAuthFromAuthContextCustomHttpPort() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .addString("preemptiveAuth", "true")
                .build();
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, httpServer.getLogEntries().size());
        assertNotNull(httpServer.getLogEntries().get(0).headers.get("Authorization"));
        assertTrue(httpServer.getLogEntries().get(0).headers.get("Authorization").startsWith("Basic "));
    }

    @Test
    public void testPreemptiveAuthFromAuthContextCustomHttpsPort() throws Exception {
        httpServer.addSslConnector().setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .addString("preemptiveAuth", "true")
                .build();
        newTransporter(httpServer.getHttpsUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, httpServer.getLogEntries().size());
        assertNotNull(httpServer.getLogEntries().get(0).headers.get("Authorization"));
    }

    @Test
    public void testPreemptiveAuthFromAuthContextDefaultPortViaProxy() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .addString("preemptiveAuth", "true")
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort());
        newTransporter("http://bad.localhost/");

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, httpServer.getLogEntries().size());
        assertNotNull(httpServer.getLogEntries().get(0).headers.get("Authorization"));
    }

    @Test
    public void testNoPreemptiveAuthByDefault() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(2, httpServer.getLogEntries().size());
        assertNull(httpServer.getLogEntries().get(0).headers.get("Authorization"));
        assertNotNull(httpServer.getLogEntries().get(1).headers.get("Authorization"));
    }

    @Test
    public void testPreemptiveAuthSessionConfigPerRepositoryKey() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH + ".test", Boolean.TRUE);
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, httpServer.getLogEntries().size());
        assertNotNull(httpServer.getLogEntries().get(0).headers.get("Authorization"));
    }

    @Test
    public void testPreemptiveAuthIsOrOfSessionAndAuthContext() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, Boolean.FALSE);
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .addString("preemptiveAuth", "TRUE")
                .build();
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, httpServer.getLogEntries().size());
        assertNotNull(httpServer.getLogEntries().get(0).headers.get("Authorization"));
    }

    @Test
    public void testPreemptiveAuthWithoutUsernameDoesNotFail() throws Exception {
        auth = new AuthenticationBuilder().addString("preemptiveAuth", "true").build();
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, httpServer.getLogEntries().size());
        assertNull(httpServer.getLogEntries().get(0).headers.get("Authorization"));
    }

    @Test
    public void testPreemptiveAuthWithoutUsernameFailsCleanlyOnChallenge() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder().addString("preemptiveAuth", "true").build();
        newTransporter(httpServer.getHttpUrl());

        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Expected HttpResponseException 401");
        } catch (HttpResponseException e) {
            assertEquals(401, e.getStatusCode());
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
        assertEquals(1, httpServer.getLogEntries().size());
    }

    @Test
    public void testPreemptiveAuthConcurrentRequests() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        session.setCache(new DefaultRepositoryCache());
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .addString("preemptiveAuth", "true")
                .build();
        newTransporter(httpServer.getHttpUrl());

        int requests = 16;
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> callables = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                callables.add(() -> {
                    GetTask task = new GetTask(URI.create("repo/file.txt"));
                    transporter.get(task);
                    return task.getDataString();
                });
            }
            List<Future<String>> futures = executor.invokeAll(callables);
            for (Future<String> future : futures) {
                assertEquals("test", future.get());
            }
        } finally {
            executor.shutdownNow();
        }

        // Every request must authenticate preemptively with zero 401 challenge roundtrips.
        assertEquals(requests, httpServer.getLogEntries().size());
        for (HttpServer.LogEntry entry : httpServer.getLogEntries()) {
            assertNotNull("Expected Authorization header on every request", entry.headers.get("Authorization"));
        }
    }

    @Test
    public void testPreemptiveAuthWithProxyCredentialIsolation() throws Exception {
        httpServer.setAuthentication("repoUser", "repoPass");
        httpServer.setProxyAuthentication("proxyUser", "proxyPass");
        auth = new AuthenticationBuilder()
                .addUsername("repoUser")
                .addPassword("repoPass")
                .addString("preemptiveAuth", "true")
                .build();
        Authentication proxyAuth = new AuthenticationBuilder()
                .addUsername("proxyUser")
                .addPassword("proxyPass")
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), proxyAuth);
        newTransporter("http://bad.localhost/");

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());

        // First request hits proxy challenge (407), second succeeds with separate proxy + server Basic headers.
        assertEquals(2, httpServer.getLogEntries().size());
        HttpServer.LogEntry finalReq = httpServer.getLogEntries().get(1);
        assertTrue(HttpServer.checkBasicAuth(finalReq.headers.get("Authorization"), "repoUser", "repoPass"));
        assertTrue(HttpServer.checkBasicAuth(finalReq.headers.get("Proxy-Authorization"), "proxyUser", "proxyPass"));
    }

    // ---- Connection TTL, silent black-hole avoidance, and pool configuration ----

    @Test(timeout = 20000)
    public void testStaleConnectionReusedWithoutTtl() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL, 0);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 0);
        session.setConfigProperty(ConfigurationProperties.REQUEST_TIMEOUT, 1000);

        try (TcpRelay relay = new TcpRelay(httpServer.getHost(), httpServer.getHttpPort())) {
            newTransporter(relay.getHttpUrl());

            GetTask first = new GetTask(URI.create("repo/file.txt"));
            transporter.get(first);
            assertEquals("test", first.getDataString());
            assertEquals(1, relay.acceptedConnections());

            assertEquals(1, relay.blackHoleExistingConnections());
            // Sleep past validateAfterInactivity (2000 ms) to verify stale-check alone does not detect silent drops.
            Thread.sleep(2500L);

            try {
                transporter.get(new GetTask(URI.create("repo/file.txt")));
                fail("Expected SocketTimeoutException when reusing black-holed connection without TTL");
            } catch (SocketTimeoutException expected) {
                // expected
            }
            assertEquals(1, relay.acceptedConnections());
        }
    }

    @Test(timeout = 20000)
    public void testConnectionMaxTtlReplacesIdleConnection() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL, 1);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 0);
        session.setConfigProperty(ConfigurationProperties.REQUEST_TIMEOUT, 1500);

        try (TcpRelay relay = new TcpRelay(httpServer.getHost(), httpServer.getHttpPort())) {
            newTransporter(relay.getHttpUrl());

            GetTask first = new GetTask(URI.create("repo/file.txt"));
            transporter.get(first);
            assertEquals("test", first.getDataString());
            assertEquals(1, relay.acceptedConnections());

            assertEquals(1, relay.blackHoleExistingConnections());
            Thread.sleep(1500L);

            GetTask second = new GetTask(URI.create("repo/file.txt"));
            transporter.get(second);
            assertEquals("test", second.getDataString());
            assertEquals(2, relay.acceptedConnections());
        }
    }

    @Test(timeout = 25000)
    public void testConnectionMaxTtlSharedGlobalState() throws Exception {
        // With TTL=1 in shared RepositoryCache, transporter B opens a new connection after TTL expires.
        session.setCache(new DefaultRepositoryCache());
        session.setConfigProperty(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL, 1);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 0);
        session.setConfigProperty(ConfigurationProperties.REQUEST_TIMEOUT, 1500);

        try (TcpRelay relay = new TcpRelay(httpServer.getHost(), httpServer.getHttpPort())) {
            try (Transporter a = factory.newInstance(session, newRepo(relay.getHttpUrl()))) {
                GetTask t1 = new GetTask(URI.create("repo/file.txt"));
                a.get(t1);
                assertEquals("test", t1.getDataString());
            }
            assertEquals(1, relay.acceptedConnections());
            assertEquals(1, relay.blackHoleExistingConnections());
            Thread.sleep(1500L);

            try (Transporter b = factory.newInstance(session, newRepo(relay.getHttpUrl()))) {
                GetTask t2 = new GetTask(URI.create("repo/file.txt"));
                b.get(t2);
                assertEquals("test", t2.getDataString());
            }
            assertEquals(2, relay.acceptedConnections());
        } finally {
            GlobalState globalState = GlobalState.get(session);
            if (globalState != null) {
                globalState.close();
            }
        }

        // Control: with TTL=0 in shared RepositoryCache, transporter B reuses the black-holed connection and times out.
        DefaultRepositorySystemSession noTtlSession = TestUtils.newSession();
        noTtlSession.setCache(new DefaultRepositoryCache());
        noTtlSession.setConfigProperty(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL, 0);
        noTtlSession.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 0);
        noTtlSession.setConfigProperty(ConfigurationProperties.REQUEST_TIMEOUT, 1000);

        try (TcpRelay relay = new TcpRelay(httpServer.getHost(), httpServer.getHttpPort())) {
            try (Transporter a = factory.newInstance(noTtlSession, newRepo(relay.getHttpUrl()))) {
                GetTask t1 = new GetTask(URI.create("repo/file.txt"));
                a.get(t1);
                assertEquals("test", t1.getDataString());
            }
            assertEquals(1, relay.acceptedConnections());
            assertEquals(1, relay.blackHoleExistingConnections());
            Thread.sleep(1500L);

            try (Transporter b = factory.newInstance(noTtlSession, newRepo(relay.getHttpUrl()))) {
                b.get(new GetTask(URI.create("repo/file.txt")));
                fail("Expected SocketTimeoutException on shared pool without TTL");
            } catch (SocketTimeoutException expected) {
                // expected
            }
            assertEquals(1, relay.acceptedConnections());
        } finally {
            GlobalState globalState = GlobalState.get(noTtlSession);
            if (globalState != null) {
                globalState.close();
            }
        }
    }

    @Test
    public void testSharedCacheSeparatesPoolsByTtlAndSecurityMode() throws Exception {
        session.setCache(new DefaultRepositoryCache());
        session.setConfigProperty(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL + ".repoA", 60);
        session.setConfigProperty(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL + ".repoB", 120);
        session.setConfigProperty(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL + ".repoC", 60);
        session.setConfigProperty(
                ConfigurationProperties.HTTPS_SECURITY_MODE + ".repoD",
                ConfigurationProperties.HTTPS_SECURITY_MODE_INSECURE);
        session.setConfigProperty(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL + ".repoD", 60);

        RemoteRepository repoA = new RemoteRepository.Builder("repoA", "default", httpServer.getHttpUrl()).build();
        RemoteRepository repoB = new RemoteRepository.Builder("repoB", "default", httpServer.getHttpUrl()).build();
        RemoteRepository repoC = new RemoteRepository.Builder("repoC", "default", httpServer.getHttpUrl()).build();
        RemoteRepository repoD = new RemoteRepository.Builder("repoD", "default", httpServer.getHttpUrl()).build();

        try (HttpTransporter tA = (HttpTransporter) factory.newInstance(session, repoA);
                HttpTransporter tB = (HttpTransporter) factory.newInstance(session, repoB);
                HttpTransporter tC = (HttpTransporter) factory.newInstance(session, repoC);
                HttpTransporter tD = (HttpTransporter) factory.newInstance(session, repoD)) {
            HttpClientConnectionManager cmA = tA.getState().getConnectionManager();
            HttpClientConnectionManager cmB = tB.getState().getConnectionManager();
            HttpClientConnectionManager cmC = tC.getState().getConnectionManager();
            HttpClientConnectionManager cmD = tD.getState().getConnectionManager();

            assertSame("Matching ConnMgrConfig should share pool", cmA, cmC);
            assertNotSame("Different TTL should use separate pool", cmA, cmB);
            assertNotSame("Different HTTPS securityMode should use separate pool", cmA, cmD);
        } finally {
            GlobalState globalState = GlobalState.get(session);
            if (globalState != null) {
                globalState.close();
            }
        }
    }

    @Test(timeout = 20000)
    public void testConnectionReusedWithinDefaultTtl() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 0);

        try (TcpRelay relay = new TcpRelay(httpServer.getHost(), httpServer.getHttpPort())) {
            newTransporter(relay.getHttpUrl());

            GetTask first = new GetTask(URI.create("repo/file.txt"));
            transporter.get(first);
            assertEquals("test", first.getDataString());
            assertEquals(1, relay.acceptedConnections());

            Thread.sleep(2500L);

            GetTask second = new GetTask(URI.create("repo/file.txt"));
            transporter.get(second);
            assertEquals("test", second.getDataString());
            assertEquals(1, relay.acceptedConnections());
        }
    }

    @Test(timeout = 20000)
    public void testReuseConnectionsFalseOpensConnectionPerRequest() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_REUSE_CONNECTIONS, Boolean.FALSE);

        try (TcpRelay relay = new TcpRelay(httpServer.getHost(), httpServer.getHttpPort())) {
            newTransporter(relay.getHttpUrl());

            for (int i = 0; i < 3; i++) {
                GetTask task = new GetTask(URI.create("repo/file.txt"));
                transporter.get(task);
                assertEquals("test", task.getDataString());
            }

            assertEquals(3, relay.acceptedConnections());
            PoolStats stats = ((ConnPoolControl<?>) ((HttpTransporter) transporter).getState().getConnectionManager())
                    .getTotalStats();
            assertEquals(stats.toString(), 0, stats.getAvailable());
        }
    }

    @Test
    public void testMaxConnectionsPerRoute() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_MAX_CONNECTIONS_PER_ROUTE, 7);
        newTransporter(httpServer.getHttpUrl());

        PoolingHttpClientConnectionManager connMgr =
                (PoolingHttpClientConnectionManager) ((HttpTransporter) transporter).getState().getConnectionManager();
        assertEquals(7, connMgr.getDefaultMaxPerRoute());
        assertEquals(14, connMgr.getMaxTotal());
    }

    // ---- WebDAV opt-in, 410 GONE, and raw application/problem+json error preservation ----

    @Test
    public void testPutWithoutWebDavSupportSkipsOptionsAndMkcol() throws Exception {
        httpServer.setWebDav(true);
        newTransporter(httpServer.getHttpUrl());

        PutTask task = new PutTask(URI.create("repo/dir/file.txt")).setDataString("upload");
        transporter.put(task);

        assertEquals(1, httpServer.getLogEntries().size());
        assertEquals("PUT", httpServer.getLogEntries().get(0).method);
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "dir/file.txt")));
    }

    @Test
    public void testGetAndPeekGoneClassifiedAsNotFound() throws Exception {
        newTransporter(httpServer.getHttpUrl());

        try {
            transporter.get(new GetTask(URI.create("repo/gone/file.txt")));
            fail("Expected HttpResponseException 410");
        } catch (HttpResponseException e) {
            assertEquals(410, e.getStatusCode());
            assertEquals(Transporter.ERROR_NOT_FOUND, transporter.classify(e));
        }

        try {
            transporter.peek(new PeekTask(URI.create("repo/gone/file.txt")));
            fail("Expected HttpResponseException 410");
        } catch (HttpResponseException e) {
            assertEquals(410, e.getStatusCode());
            assertEquals(Transporter.ERROR_NOT_FOUND, transporter.classify(e));
        }
    }

    @Test
    public void testProblemJsonNotFoundAndGoneRetainClassification() throws Exception {
        httpServer.setProblemJsonOnErrors(true);
        newTransporter(httpServer.getHttpUrl());

        try {
            transporter.get(new GetTask(URI.create("repo/missing.txt")));
            fail("Expected HttpResponseException 404");
        } catch (HttpResponseException e) {
            assertEquals(404, e.getStatusCode());
            assertEquals(Transporter.ERROR_NOT_FOUND, transporter.classify(e));
        }

        try {
            transporter.get(new GetTask(URI.create("repo/gone/artifact.jar")));
            fail("Expected HttpResponseException 410");
        } catch (HttpResponseException e) {
            assertEquals(410, e.getStatusCode());
            assertEquals(Transporter.ERROR_NOT_FOUND, transporter.classify(e));
        }
    }

    @Test
    public void testProblemJsonPreconditionFailedRetainsResumeFallback() throws Exception {
        httpServer.setProblemJsonOnErrors(true);
        newTransporter(httpServer.getHttpUrl());

        File file = TestFileUtils.createTempFile("res");
        file.setLastModified(System.currentTimeMillis() - 120 * 1000L);
        GetTask task = new GetTask(URI.create("repo/resume.txt")).setDataFile(file, true);
        transporter.get(task);

        assertEquals("resumable", TestFileUtils.readString(file));
        assertEquals(2, httpServer.getLogEntries().size());
        assertNotNull(httpServer.getLogEntries().get(0).headers.get("Range"));
        assertNull(httpServer.getLogEntries().get(1).headers.get("Range"));
    }

    @Test
    public void testProblemJsonChecksumExtractorRetryReceivesHttpResponseException() throws Exception {
        httpServer.setProblemJsonOnErrors(true);
        httpServer.setRejectHeader("X-Test-Checksum-Probe", 400);

        AtomicInteger retryCalls = new AtomicInteger(0);
        ChecksumExtractor probeExtractor = new ChecksumExtractor() {
            @Override
            public void prepareRequest(HttpUriRequest request) {
                request.setHeader("X-Test-Checksum-Probe", "1");
            }

            @Override
            public boolean retryWithoutExtractor(HttpResponseException exception) {
                if (exception.getStatusCode() == 400) {
                    retryCalls.incrementAndGet();
                    return true;
                }
                return false;
            }

            @Override
            public Map<String, String> extractChecksums(HttpResponse response) {
                return null;
            }
        };

        factory = new ConcordHttpTransporterFactory(Collections.singletonMap("probe", probeExtractor));
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, retryCalls.get());
        assertEquals(2, httpServer.getLogEntries().size());
        assertNotNull(httpServer.getLogEntries().get(0).headers.get("X-Test-Checksum-Probe"));
        assertNull(httpServer.getLogEntries().get(1).headers.get("X-Test-Checksum-Probe"));
    }

    // ---- ServiceUnavailable retries, retry handler config, custom extractors, HTTPS, redirects, bind address ----

    @Test
    public void testServiceUnavailableRetriedThenSucceeds() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, 10L);
        httpServer.setServiceUnavailable(3, 503, null);
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(4, httpServer.getLogEntries().size());
    }

    @Test
    public void testTooManyRequestsRetried() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, 10L);
        httpServer.setServiceUnavailable(1, 429, null);
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(2, httpServer.getLogEntries().size());
    }

    @Test
    public void testServiceUnavailableRetriesExhausted() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 3);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, 10L);
        httpServer.setServiceUnavailable(4, 503, null);
        newTransporter(httpServer.getHttpUrl());

        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Expected HttpResponseException 503");
        } catch (HttpResponseException e) {
            assertEquals(503, e.getStatusCode());
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
        assertEquals(4, httpServer.getLogEntries().size());
    }

    @Test
    public void testRetryAfterAboveIntervalMaxIsNotRetried() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, 10L);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL_MAX, 5000L);
        httpServer.setServiceUnavailable(2, 503, "600");
        newTransporter(httpServer.getHttpUrl());

        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Expected HttpResponseException 503");
        } catch (HttpResponseException e) {
            assertEquals(503, e.getStatusCode());
        }
        assertEquals(1, httpServer.getLogEntries().size());
    }

    @Test
    public void testUnknownRetryHandlerNameRejected() throws Exception {
        session.setConfigProperty(HttpTransporter.HTTP_RETRY_HANDLER_NAME, "unsupported");
        try {
            newTransporter(httpServer.getHttpUrl());
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("unsupported"));
        }
    }

    @Test
    public void testCustomChecksumExtractorViaFactoryConstructor() throws Exception {
        ChecksumExtractor custom = new ChecksumExtractor() {
            @Override
            public Map<String, String> extractChecksums(HttpResponse response) {
                return Collections.singletonMap("SHA-256", "deadbeef");
            }
        };
        factory = new ConcordHttpTransporterFactory(Collections.singletonMap("custom", custom));
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals("deadbeef", task.getChecksums().get("SHA-256"));
    }

    @Test
    public void testDefaultSecurityModeRejectsSelfSignedServer() throws Exception {
        httpServer.addSelfSignedSslConnector();
        newTransporter(httpServer.getHttpsUrl());

        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Expected SSLException");
        } catch (SSLException expected) {
            // expected
        }
    }

    @Test
    public void testFollowRedirectsFalseThrowsRedirectStatus() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_FOLLOW_REDIRECTS, Boolean.FALSE);
        newTransporter(httpServer.getHttpUrl());

        try {
            transporter.get(new GetTask(URI.create("redirect/file.txt")));
            fail("Expected HttpResponseException 301");
        } catch (HttpResponseException e) {
            assertEquals(301, e.getStatusCode());
        }
    }

    @Test
    public void testUnresolvableBindAddressRejected() throws Exception {
        session.setConfigProperty(HttpTransporter.BIND_ADDRESS, "nonexistent.invalid.host.example");
        try {
            newTransporter(httpServer.getHttpUrl());
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("nonexistent.invalid.host.example"));
        }
    }
}
