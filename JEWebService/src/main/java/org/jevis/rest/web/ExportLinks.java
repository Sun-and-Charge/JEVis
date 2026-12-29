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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Short-lived signed download links of export ZIPs (tender point 16, docs/EXPORT-HANDOVER.md section 4): the browser
 * downloads the file itself instead of the web app holding it in memory. A token is
 * {@code <user id>.<expiry epoch seconds>.<HMAC-SHA256("export-file:" job id ":" user id ":" expiry)>}; it is bound
 * to one job and one user and grants nothing else. The key is random per server start (a restart only invalidates
 * links that live at most {@link #VALID_SECONDS}), separate from the key of the scheduled exports.
 */
final class ExportLinks {

    static final long VALID_SECONDS = 5 * 60;

    private final byte[] key;

    ExportLinks(byte[] key) {
        this.key = key.clone();
    }

    private static final class Holder {
        static final ExportLinks INSTANCE;

        static {
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            INSTANCE = new ExportLinks(key);
        }
    }

    static ExportLinks get() {
        return Holder.INSTANCE;
    }

    /** @return a token for the job and user, valid until {@code expiresEpochSeconds} */
    String token(String jobId, long userId, long expiresEpochSeconds) {
        return userId + "." + expiresEpochSeconds + "." + mac(jobId, userId, expiresEpochSeconds);
    }

    /** @return the user id of a valid, unexpired token for this job, null otherwise */
    Long verify(String jobId, String token, long nowEpochSeconds) {
        if (jobId == null || token == null || token.length() > 200) return null;
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) return null;
        try {
            long userId = Long.parseLong(parts[0]);
            long expires = Long.parseLong(parts[1]);
            if (expires < nowEpochSeconds || expires > nowEpochSeconds + VALID_SECONDS) return null;
            byte[] expected = mac(jobId, userId, expires).getBytes(StandardCharsets.US_ASCII);
            return MessageDigest.isEqual(expected, parts[2].getBytes(StandardCharsets.US_ASCII)) ? userId : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String mac(String jobId, long userId, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] h = mac.doFinal(("export-file:" + jobId + ":" + userId + ":" + expires).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(h);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
