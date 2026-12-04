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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * Sends push messages through the FCM HTTP v1 API with a service account (R10, docs/PUSH.md): an OAuth access token
 * from a self-signed JWT (RS256, scope {@code firebase.messaging}), cached until shortly before it expires. No Google
 * library is needed.
 */
public class FcmSender implements WebPush.Transport {

    private static final Logger logger = LogManager.getLogger(FcmSender.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    private static final String DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final String projectId;
    private final String clientEmail;
    private final PrivateKey privateKey;
    private final String tokenUri;
    private final HttpClient http;
    private String accessToken;
    private long accessTokenExpires;

    FcmSender(String projectId, String clientEmail, PrivateKey privateKey, String tokenUri, HttpClient http) {
        this.projectId = projectId;
        this.clientEmail = clientEmail;
        this.privateKey = privateKey;
        this.tokenUri = tokenUri != null && !tokenUri.isEmpty() ? tokenUri : DEFAULT_TOKEN_URI;
        this.http = http;
    }

    /**
     * @param credentials the service account JSON file
     * @throws IOException if it cannot be read or is not a service account key
     */
    public static FcmSender fromFile(Path credentials) throws IOException {
        JsonNode json = MAPPER.readTree(Files.readAllBytes(credentials));
        String projectId = json.path("project_id").asText("");
        String clientEmail = json.path("client_email").asText("");
        String key = json.path("private_key").asText("");
        if (projectId.isEmpty() || clientEmail.isEmpty() || key.isEmpty()) {
            throw new IOException("Not a service account key (project_id, client_email, private_key)");
        }
        return new FcmSender(projectId, clientEmail, privateKey(key), json.path("token_uri").asText(null),
                HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
    }

    static PrivateKey privateKey(String pem) throws IOException {
        try {
            String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        } catch (Exception e) {
            throw new IOException("Invalid private key of the service account", e);
        }
    }

    @Override
    public WebPush.Outcome send(String token, String title, String body, Map<String, String> data) {
        try {
            String access = accessToken();
            ObjectNode message = MAPPER.createObjectNode();
            ObjectNode inner = message.putObject("message");
            /* the app registers a Firebase Installation ID (firebase-messaging 25.1+); older apps an FCM token */
            inner.put(isInstallationId(token) ? "fid" : "token", token);
            ObjectNode notification = inner.putObject("notification");
            notification.put("title", title);
            notification.put("body", body);
            ObjectNode payload = inner.putObject("data");
            data.forEach(payload::put);
            ObjectNode android = inner.putObject("android");
            android.put("priority", "high");
            android.putObject("notification").put("channel_id", data.getOrDefault("channel", "readings"));
            inner.putObject("apns").putObject("payload").putObject("aps").put("sound", "default");

            HttpRequest request = HttpRequest.newBuilder(URI.create("https://fcm.googleapis.com/v1/projects/"
                            + URLEncoder.encode(projectId, StandardCharsets.UTF_8) + "/messages:send"))
                    .timeout(TIMEOUT)
                    .header("Authorization", "Bearer " + access)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(message), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 401) {
                synchronized (this) {
                    accessToken = null;
                }
            }
            return outcome(response.statusCode(), response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return WebPush.Outcome.FAILED;
        } catch (Exception e) {
            logger.warn("Push message could not be sent: {}", e.getMessage());
            return WebPush.Outcome.FAILED;
        }
    }

    private static final java.util.regex.Pattern FID = java.util.regex.Pattern.compile("[cdef][A-Za-z0-9_-]{21}");

    /**
     * @return true for a Firebase Installation ID (22 characters base64url, first character c-f), sent as
     * {@code message.fid}; FCM registration tokens are much longer and contain a colon
     */
    static boolean isInstallationId(String id) {
        return id != null && FID.matcher(id).matches();
    }

    /**
     * @return the result of an FCM answer: invalid token for {@code 404 UNREGISTERED} and for {@code 400} naming the
     * token, else failed
     */
    static WebPush.Outcome outcome(int status, String body) {
        if (status == 200) return WebPush.Outcome.SENT;
        String text = body != null ? body : "";
        if (status == 404 || text.contains("UNREGISTERED")) return WebPush.Outcome.INVALID_TOKEN;
        if (status == 400 && (text.contains("registration token") || text.contains("'message.fid'"))) {
            return WebPush.Outcome.INVALID_TOKEN;
        }
        logger.warn("FCM answered HTTP {}: {}", status, text.length() > 300 ? text.substring(0, 300) : text);
        return WebPush.Outcome.FAILED;
    }

    private synchronized String accessToken() throws Exception {
        long now = System.currentTimeMillis();
        if (accessToken != null && now < accessTokenExpires - 60_000) return accessToken;
        long iat = now / 1000;
        String header = base64Url("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        ObjectNode claims = MAPPER.createObjectNode();
        claims.put("iss", clientEmail);
        claims.put("scope", SCOPE);
        claims.put("aud", tokenUri);
        claims.put("iat", iat);
        claims.put("exp", iat + 3600);
        String unsigned = header + "." + base64Url(MAPPER.writeValueAsBytes(claims));
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(privateKey);
        signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
        String jwt = unsigned + "." + base64Url(signature.sign());

        String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                + "&assertion=" + URLEncoder.encode(jwt, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(tokenUri)).timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("OAuth token request answered HTTP " + response.statusCode());
        }
        JsonNode answer = MAPPER.readTree(response.body());
        String token = answer.path("access_token").asText("");
        if (token.isEmpty()) throw new IOException("OAuth answer without access_token");
        accessToken = token;
        accessTokenExpires = now + answer.path("expires_in").asLong(3600) * 1000;
        return accessToken;
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
