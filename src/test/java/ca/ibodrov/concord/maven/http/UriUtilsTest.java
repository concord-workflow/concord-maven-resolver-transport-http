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

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class UriUtilsTest {

    @Test
    public void testResolve() {
        assertEquals(
                URI.create("http://example.org/repo/dir/file.txt"),
                UriUtils.resolve(URI.create("http://example.org/repo"), URI.create("dir/file.txt")));
        assertEquals(
                URI.create("http://example.org/repo/dir/file.txt"),
                UriUtils.resolve(URI.create("http://example.org/repo/"), URI.create("dir/file.txt")));
        assertEquals(
                URI.create("http://example.org/repo"),
                UriUtils.resolve(URI.create("http://example.org/repo"), URI.create("")));
    }

    @Test
    public void testGetDirectories() {
        List<URI> dirs = UriUtils.getDirectories(
                URI.create("http://example.org/repo/"), URI.create("http://example.org/repo/a/b/file.txt"));
        assertEquals(
                Arrays.asList(URI.create("http://example.org/repo/a/b/"), URI.create("http://example.org/repo/a/")),
                dirs);

        assertEquals(
                Collections.emptyList(),
                UriUtils.getDirectories(
                        URI.create("http://example.org/repo/"), URI.create("http://example.org/repo/file.txt")));
    }
}
