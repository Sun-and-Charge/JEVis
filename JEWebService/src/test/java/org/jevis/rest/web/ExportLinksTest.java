/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import jakarta.ws.rs.core.Response;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

/**
 * Signed download links of export ZIPs (tender point 16): validity, expiry, binding to job and user, Range header.
 */
public class ExportLinksTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    private static final long NOW = 1_800_000_000L;

    private final ExportLinks links = new ExportLinks(KEY);

    @Test
    public void validTokenNamesTheUser() {
        String token = links.token("job-1", 42, NOW + ExportLinks.VALID_SECONDS);
        assertEquals(Long.valueOf(42), links.verify("job-1", token, NOW));
        assertEquals(Long.valueOf(42), links.verify("job-1", token, NOW + ExportLinks.VALID_SECONDS));
        assertTrue("URL safe", token.matches("[0-9]+\\.[0-9]+\\.[A-Za-z0-9_-]+"));
    }

    @Test
    public void expiredTokenIsRefused() {
        String token = links.token("job-1", 42, NOW + ExportLinks.VALID_SECONDS);
        assertNull(links.verify("job-1", token, NOW + ExportLinks.VALID_SECONDS + 1));
    }

    @Test
    public void expiryTooFarAheadIsRefused() {
        String token = links.token("job-1", 42, NOW + ExportLinks.VALID_SECONDS + 60);
        assertNull(links.verify("job-1", token, NOW));
    }

    @Test
    public void tokenIsBoundToTheJob() {
        String token = links.token("job-1", 42, NOW + 60);
        assertNull(links.verify("job-2", token, NOW));
    }

    @Test
    public void changedUserOrExpiryIsRefused() {
        String token = links.token("job-1", 42, NOW + 60);
        String[] parts = token.split("\\.");
        assertNull(links.verify("job-1", "43." + parts[1] + "." + parts[2], NOW));
        assertNull(links.verify("job-1", parts[0] + "." + (NOW + 120) + "." + parts[2], NOW));
    }

    @Test
    public void otherKeyOrGarbageIsRefused() {
        String token = new ExportLinks("another key of thirty-two bytes!".getBytes(StandardCharsets.US_ASCII)).token("job-1", 42, NOW + 60);
        assertNull(links.verify("job-1", token, NOW));
        assertNull(links.verify("job-1", null, NOW));
        assertNull(links.verify("job-1", "", NOW));
        assertNull(links.verify("job-1", "42.x.y", NOW));
        assertNull(links.verify("job-1", "42." + (NOW + 60), NOW));
        assertNull(links.verify(null, links.token("job-1", 42, NOW + 60), NOW));
    }

    @Test
    public void rangeHeader() {
        assertNull(ResourceWebExports.range(null, 100));
        assertNull(ResourceWebExports.range("bytes=0-1,5-6", 100));
        assertNull(ResourceWebExports.range("items=0-1", 100));
        assertArrayEquals(new long[]{10, 19}, ResourceWebExports.range("bytes=10-19", 100));
        assertArrayEquals(new long[]{10, 99}, ResourceWebExports.range("bytes=10-", 100));
        assertArrayEquals(new long[]{90, 99}, ResourceWebExports.range("bytes=-10", 100));
        assertArrayEquals(new long[]{50, 99}, ResourceWebExports.range("bytes=50-500", 100));
        assertEquals(0, ResourceWebExports.range("bytes=100-", 100).length);
        assertEquals(0, ResourceWebExports.range("bytes=20-10", 100).length);
    }

    /** the ZIP is sent as it is: Jersey must not gzip it, Content-Length is the file size */
    @Test
    public void zipIsNotCompressedAgain() {
        Response r = ResourceWebExports.zipHeaders(Response.ok("x", "application/zip").header("Content-Length", 1),
                "Übergabe.zip", "abc").build();
        assertEquals("identity", r.getHeaderString("Content-Encoding"));
        assertEquals("abc", r.getHeaderString("X-Checksum-SHA256"));
        assertEquals("bytes", r.getHeaderString("Accept-Ranges"));
        assertTrue(r.getHeaderString("Content-Disposition").contains("filename*=UTF-8''%C3%9Cbergabe.zip"));
    }
}
