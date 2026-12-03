/**
 * Copyright (C) JEVis contributors
 * <p>
 * This file is part of EC-Predictor-Driver.
 * <p>
 * EC-Predictor-Driver is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * EC-Predictor-Driver is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * EC-Predictor-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * EC-Predictor-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.ecp;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Request bodies for the JDK HTTP client: a URL-encoded form and a multipart form with one file.
 */
final class HttpForms {

    private HttpForms() {
    }

    /**
     * @return the body "a=1&amp;b=2" for the content type application/x-www-form-urlencoded
     */
    static String urlEncoded(Map<String, String> fields) {
        return fields.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    static String newBoundary() {
        return "jevis-" + UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * @return a multipart/form-data body with one file part; send it with the content type
     * "multipart/form-data; boundary=" + boundary
     */
    static byte[] multipartFile(String boundary, String field, String fileName, String contentType, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(content.length + 256);
        String head = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + quote(field) + "\"; filename=\"" + quote(fileName) + "\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n";
        out.writeBytes(head.getBytes(StandardCharsets.UTF_8));
        out.writeBytes(content);
        out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    static HttpRequest.BodyPublisher bytes(byte[] body) {
        return HttpRequest.BodyPublishers.ofByteArray(body);
    }

    private static String quote(String s) {
        return s.replace("\\", "\\\\").replace("\"", "%22").replace("\r", "").replace("\n", "");
    }
}
