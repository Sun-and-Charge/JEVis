/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEAPI-WS.
 * <p>
 * JEAPI-WS is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEAPI-WS is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEAPI-WS. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEAPI-WS is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeapi.ws;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;

/**
 * Reason and source of a correction (R11, docs/CORRECTIONS.md) for the REST v1 sample writes and deletes.
 * <p>
 * The server records an overwrite or delete of an existing raw value in {@code sample_history}; the optional query
 * parameters {@code reason=…} and {@code source=…} of {@code POST/DELETE /objects/{id}/attributes/{att}/samples}
 * say why and from where. Existing callers stay unchanged: the reason travels with the current thread
 * ({@link #call(String, String, Callable)} / {@link #run(String, String, Action)}), and a client can set a default
 * source for all its writes ({@link #setDefaultSource(String)}, the Control Center uses {@link #SOURCE_CC}).
 */
public final class CorrectionContext {

    public static final String PARAM_REASON = "reason";
    public static final String PARAM_SOURCE = "source";
    /** source of the Control Center */
    public static final String SOURCE_CC = "cc";
    /** the server keeps at most this many characters */
    public static final int MAX_REASON_LENGTH = 1000;

    private static final ThreadLocal<String[]> CURRENT = new ThreadLocal<>();
    private static volatile String defaultSource = null;

    private CorrectionContext() {
    }

    /** an action that may throw, run with a reason */
    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }

    /**
     * Runs the action with the given reason and source for all sample writes and deletes of this thread; the
     * previous context is restored afterwards (nesting is allowed). A blank reason sends no reason.
     */
    public static <T> T call(String reason, String source, Callable<T> action) throws Exception {
        String[] previous = CURRENT.get();
        CURRENT.set(new String[]{reason, source});
        try {
            return action.call();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /** like {@link #call(String, String, Callable)} without a result */
    public static void run(String reason, String source, Action action) throws Exception {
        call(reason, source, () -> {
            action.run();
            return null;
        });
    }

    /** the source sent when the thread has none, e.g. {@link #SOURCE_CC}; null sends none (server default "api") */
    public static void setDefaultSource(String source) {
        defaultSource = source;
    }

    public static String getDefaultSource() {
        return defaultSource;
    }

    /** the reason of the current thread, or null */
    public static String currentReason() {
        String[] current = CURRENT.get();
        return current == null ? null : current[0];
    }

    /** the source of the current thread, else the default source, or null */
    public static String currentSource() {
        String[] current = CURRENT.get();
        if (current != null && current[1] != null && !current[1].trim().isEmpty()) return current[1];
        return defaultSource;
    }

    /** appends reason and source of the current thread to the resource path */
    public static String appendTo(String resource) {
        return appendTo(resource, currentReason(), currentSource());
    }

    /**
     * Appends {@code reason} and {@code source} as URL-encoded query parameters ({@code ?} or {@code &} as needed);
     * blank values are left out, the reason is trimmed and cut to {@link #MAX_REASON_LENGTH} characters.
     */
    public static String appendTo(String resource, String reason, String source) {
        StringBuilder sb = new StringBuilder(resource);
        String cleanReason = normalizeReason(reason);
        if (cleanReason != null) {
            sb.append(resource.contains("?") ? '&' : '?').append(PARAM_REASON).append('=').append(encode(cleanReason));
        }
        if (source != null && !source.trim().isEmpty()) {
            sb.append(sb.indexOf("?") >= 0 ? '&' : '?').append(PARAM_SOURCE).append('=').append(encode(source.trim()));
        }
        return sb.toString();
    }

    /** trimmed reason cut to {@link #MAX_REASON_LENGTH}, or null when blank */
    public static String normalizeReason(String reason) {
        if (reason == null) return null;
        String trimmed = reason.trim();
        if (trimmed.isEmpty()) return null;
        return trimmed.length() > MAX_REASON_LENGTH ? trimmed.substring(0, MAX_REASON_LENGTH) : trimmed;
    }

    /** URL encoding for a query value; spaces as %20 (the connection replaces raw whitespace anyway) */
    static String encode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
