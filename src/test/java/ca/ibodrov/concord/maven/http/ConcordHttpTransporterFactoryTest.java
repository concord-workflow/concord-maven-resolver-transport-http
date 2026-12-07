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

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.inject.Named;

import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.impl.DefaultServiceLocator;
import org.eclipse.aether.internal.test.util.TestUtils;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.connector.transport.Transporter;
import org.eclipse.aether.spi.connector.transport.TransporterFactory;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ConcordHttpTransporterFactoryTest {

    @Test
    @SuppressWarnings("deprecation")
    public void testDefaultServiceLocatorRegistration() {
        DefaultServiceLocator locator = new DefaultServiceLocator();
        locator.addService(TransporterFactory.class, ConcordHttpTransporterFactory.class);
        locator.setErrorHandler(new DefaultServiceLocator.ErrorHandler() {
            @Override
            public void serviceCreationFailed(Class<?> type, Class<?> impl, Throwable exception) {
                throw new AssertionError("Service creation failed for " + type + " -> " + impl, exception);
            }
        });

        List<TransporterFactory> factories = locator.getServices(TransporterFactory.class);
        assertEquals(1, factories.size());
        assertTrue(factories.get(0) instanceof ConcordHttpTransporterFactory);
    }

    @Test
    public void testNonFinalExtensibilityAndPublicApi() throws Exception {
        assertTrue(Modifier.isPublic(ConcordHttpTransporterFactory.class.getModifiers()));
        assertFalse(Modifier.isFinal(ConcordHttpTransporterFactory.class.getModifiers()));
        assertTrue(Modifier.isPublic(HttpTransporter.class.getModifiers()));
        assertFalse(Modifier.isFinal(HttpTransporter.class.getModifiers()));

        Named named = ConcordHttpTransporterFactory.class.getAnnotation(Named.class);
        assertNotNull(named);
        assertEquals("http", named.value());
        assertEquals("http", ConcordHttpTransporterFactory.NAME);

        Constructor<ConcordHttpTransporterFactory> noArgFactory = ConcordHttpTransporterFactory.class.getConstructor();
        assertTrue(Modifier.isPublic(noArgFactory.getModifiers()));

        Constructor<ConcordHttpTransporterFactory> mapFactory =
                ConcordHttpTransporterFactory.class.getConstructor(Map.class);
        assertTrue(Modifier.isPublic(mapFactory.getModifiers()));

        Constructor<HttpTransporter> twoArgTransporter =
                HttpTransporter.class.getConstructor(RemoteRepository.class, org.eclipse.aether.RepositorySystemSession.class);
        assertTrue(Modifier.isPublic(twoArgTransporter.getModifiers()));

        Constructor<HttpTransporter> threeArgTransporter = HttpTransporter.class.getConstructor(
                Map.class, RemoteRepository.class, org.eclipse.aether.RepositorySystemSession.class);
        assertTrue(Modifier.isPublic(threeArgTransporter.getModifiers()));
    }

    @Test
    public void testNullChecks() throws Exception {
        ConcordHttpTransporterFactory factory = new ConcordHttpTransporterFactory();
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repo = new RemoteRepository.Builder("test", "default", "http://localhost").build();

        try {
            factory.newInstance(null, repo);
            fail("Expected NullPointerException");
        } catch (NullPointerException e) {
            assertEquals("session cannot be null", e.getMessage());
        }

        try {
            factory.newInstance(session, null);
            fail("Expected NullPointerException");
        } catch (NullPointerException e) {
            assertEquals("repository cannot be null", e.getMessage());
        }
    }

    @Test
    public void testPriorityAndChaining() {
        ConcordHttpTransporterFactory factory = new ConcordHttpTransporterFactory();
        assertEquals(5.0f, factory.getPriority(), 0.0f);
        assertSame(factory, factory.setPriority(10.0f));
        assertEquals(10.0f, factory.getPriority(), 0.0f);
    }

    @Test
    public void testDirectTwoArgHttpTransporterConstructor() throws Exception {
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repo = new RemoteRepository.Builder("test", "default", "http://localhost").build();
        try (Transporter transporter = new HttpTransporter(repo, session)) {
            assertNotNull(transporter);
        }
        try (Transporter transporter = new HttpTransporter(Collections.emptyMap(), repo, session)) {
            assertNotNull(transporter);
        }
    }

    @Test
    public void testUpstreamTransportGsonAndCommonsLoggingNotOnClasspath() throws Exception {
        assertClassAbsent("org.eclipse.aether.transport.http.HttpTransporterFactory");
        assertClassAbsent("com.google.gson.Gson");
        assertClassAbsent("org.apache.commons.logging.impl.LogFactoryImpl");

        // Apache HttpClient relies on JCL bridged via jcl-over-slf4j
        Class<?> logFactory = Class.forName("org.apache.commons.logging.LogFactory");
        assertNotNull(logFactory);
        assertNotNull(Class.forName("org.apache.commons.logging.impl.SLF4JLogFactory"));
    }

    private static void assertClassAbsent(String className) {
        try {
            Class.forName(className);
            fail("Expected class to be absent from classpath: " + className);
        } catch (ClassNotFoundException expected) {
            // expected
        }
    }
}
