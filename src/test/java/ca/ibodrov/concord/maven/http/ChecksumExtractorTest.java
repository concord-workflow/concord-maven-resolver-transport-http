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

import java.util.Map;

import org.apache.http.HttpHeaders;
import org.apache.http.HttpResponse;
import org.apache.http.HttpVersion;
import org.apache.http.message.BasicHttpResponse;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class ChecksumExtractorTest {

    @Test
    public void testNexus2ExtractorValidEtag() {
        HttpResponse response = new BasicHttpResponse(HttpVersion.HTTP_1_1, 200, "OK");
        response.setHeader(HttpHeaders.ETAG, "{SHA1{d40d68ba1f88d8e9b0040f175a6ff41928abd5e7}}");

        Map<String, String> checksums = new Nexus2ChecksumExtractor().extractChecksums(response);
        assertNotNull(checksums);
        assertEquals(1, checksums.size());
        assertEquals("d40d68ba1f88d8e9b0040f175a6ff41928abd5e7", checksums.get("SHA-1"));
    }

    @Test
    public void testNexus2ExtractorMalformedAndPlainEtag() {
        Nexus2ChecksumExtractor extractor = new Nexus2ChecksumExtractor();

        HttpResponse plain = new BasicHttpResponse(HttpVersion.HTTP_1_1, 200, "OK");
        plain.setHeader(HttpHeaders.ETAG, "\"65f1a2b3-400\"");
        assertNull(extractor.extractChecksums(plain));

        HttpResponse malformed = new BasicHttpResponse(HttpVersion.HTTP_1_1, 200, "OK");
        malformed.setHeader(HttpHeaders.ETAG, "{SHA1{unclosed");
        assertNull(extractor.extractChecksums(malformed));

        HttpResponse missing = new BasicHttpResponse(HttpVersion.HTTP_1_1, 200, "OK");
        assertNull(extractor.extractChecksums(missing));
    }

    @Test
    public void testXChecksumExtractorStandardHeaders() {
        HttpResponse response = new BasicHttpResponse(HttpVersion.HTTP_1_1, 200, "OK");
        response.setHeader("x-checksum-sha1", "c74edb60ca2a0b57ef88d9a7da28f591e3d4ce7b");
        response.setHeader("x-checksum-md5", "9ad0d8e3482767c122e85f83567b8ce6");
        response.setHeader("x-goog-meta-checksum-sha1", "ignored-when-standard-present");

        Map<String, String> checksums = new XChecksumChecksumExtractor().extractChecksums(response);
        assertNotNull(checksums);
        assertEquals(2, checksums.size());
        assertEquals("c74edb60ca2a0b57ef88d9a7da28f591e3d4ce7b", checksums.get("SHA-1"));
        assertEquals("9ad0d8e3482767c122e85f83567b8ce6", checksums.get("MD5"));
    }

    @Test
    public void testXChecksumExtractorGoogleFallbackAndEmpty() {
        XChecksumChecksumExtractor extractor = new XChecksumChecksumExtractor();

        HttpResponse gcs = new BasicHttpResponse(HttpVersion.HTTP_1_1, 200, "OK");
        gcs.setHeader("x-goog-meta-checksum-sha1", "c74edb60ca2a0b57ef88d9a7da28f591e3d4ce7b");
        gcs.setHeader("x-goog-meta-checksum-md5", "9ad0d8e3482767c122e85f83567b8ce6");

        Map<String, String> checksums = extractor.extractChecksums(gcs);
        assertNotNull(checksums);
        assertEquals(2, checksums.size());
        assertEquals("c74edb60ca2a0b57ef88d9a7da28f591e3d4ce7b", checksums.get("SHA-1"));
        assertEquals("9ad0d8e3482767c122e85f83567b8ce6", checksums.get("MD5"));

        HttpResponse empty = new BasicHttpResponse(HttpVersion.HTTP_1_1, 200, "OK");
        assertNull(extractor.extractChecksums(empty));
    }
}
