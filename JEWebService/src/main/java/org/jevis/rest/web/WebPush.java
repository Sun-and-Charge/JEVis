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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Push messages to the Sun and Charge app (R10, docs/PUSH.md): device tokens, texts per kind and language, sending
 * to users and groups and the daily reading summary. The database and FCM are behind {@link Tokens} and
 * {@link Transport}.
 */
public class WebPush {

    private static final Logger logger = LogManager.getLogger(WebPush.class);
    static final int MAX_TOKEN_LENGTH = 512;
    static final int MAX_TOKENS_PER_USER = 20;
    static final List<String> PLATFORMS = Collections.unmodifiableList(Arrays.asList("ANDROID", "IOS"));
    static final String CHANNEL_READINGS = "readings";
    static final String CHANNEL_ALARMS = "alarms";

    public enum Outcome {SENT, INVALID_TOKEN, FAILED}

    /**
     * The kinds of messages with their channel on the device.
     */
    public enum Kind {
        READING_ORDER(CHANNEL_READINGS), READING_REMINDER(CHANNEL_READINGS), READING_ESCALATION(CHANNEL_READINGS),
        READING_SUMMARY(CHANNEL_READINGS), ALARM(CHANNEL_ALARMS), OUTAGE(CHANNEL_ALARMS), ALARM_SUMMARY(CHANNEL_ALARMS);

        final String channel;

        Kind(String channel) {
            this.channel = channel;
        }
    }

    /**
     * Sends one message to one device.
     */
    public interface Transport {
        Outcome send(String token, String title, String body, Map<String, String> data);
    }

    /**
     * A registered device.
     */
    public static class Device {
        final String token;
        final long userId;
        final String locale;

        public Device(String token, long userId, String locale) {
            this.token = token;
            this.userId = userId;
            this.locale = locale;
        }
    }

    /**
     * The device tokens and the group members (production: table {@code push_token} and the relationships).
     */
    public interface Tokens {
        /**
         * @return false if the table is missing (migration V17 not applied)
         */
        boolean available();

        /**
         * Stores the token for the user (moving it from another user) and keeps at most {@code maxPerUser} tokens of
         * the user, dropping the least recently seen.
         */
        void register(long userId, String token, String platform, String locale, String appVersion, int maxPerUser) throws Exception;

        void unregister(long userId, String token) throws Exception;

        void delete(String token) throws Exception;

        int count(long userId) throws Exception;

        List<Device> devices(Collection<Long> userIds) throws Exception;

        /**
         * @return the users with at least one device
         */
        Set<Long> usersWithDevices() throws Exception;

        /**
         * @return the users among the ids (users as they are, groups as their members); unknown ids are left out
         */
        Set<Long> users(Collection<Long> usersOrGroups) throws Exception;

        /**
         * @return the users whose devices got the daily summary of the day
         */
        Set<Long> summarySent(LocalDate day) throws Exception;

        void markSummary(long userId, LocalDate day) throws Exception;
    }

    /**
     * The result of a send.
     */
    public static class Result {
        boolean configured;
        int users;
        int devices;
        int sent;
        int failed;
        int skipped;

        Map<String, Object> toJson(boolean withSkipped) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("configured", configured);
            json.put("users", users);
            json.put("devices", devices);
            json.put("sent", sent);
            json.put("failed", failed);
            if (withSkipped) json.put("skipped", skipped);
            return json;
        }
    }

    private final Tokens tokens;
    private final Transport transport;

    /**
     * @param transport null if push is not configured
     */
    public WebPush(Tokens tokens, Transport transport) {
        this.tokens = tokens;
        this.transport = transport;
    }

    boolean configured() {
        return transport != null;
    }

    // ---------------------------------------------------------------- tokens

    /**
     * @return an error text for invalid input, else null
     */
    static String validate(String token, String platform) {
        if (token == null || token.trim().isEmpty()) return "Missing token";
        if (token.length() > MAX_TOKEN_LENGTH) return "Token too long";
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c < 0x21 || c > 0x7e) return "Invalid token";
        }
        if (platform == null || !PLATFORMS.contains(platform)) return "Invalid platform";
        return null;
    }

    static String locale(String locale) {
        if (locale == null) return "en";
        String lower = locale.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("de") ? "de" : "en";
    }

    void register(long userId, String token, String platform, String locale, String appVersion) throws Exception {
        String version = appVersion != null && appVersion.length() > 64 ? appVersion.substring(0, 64) : appVersion;
        tokens.register(userId, token.trim(), platform, locale(locale), version, MAX_TOKENS_PER_USER);
    }

    // ---------------------------------------------------------------- sending

    /**
     * Sends the message to the devices of the users and of the members of the groups.
     */
    Result send(Collection<Long> usersOrGroups, Kind kind, Long id, Map<String, String> params) throws Exception {
        Result result = new Result();
        result.configured = configured();
        if (!configured() || usersOrGroups.isEmpty()) return result;
        Set<Long> users = tokens.users(usersOrGroups);
        deliver(tokens.devices(users), kind, id, params, result);
        return result;
    }

    private void deliver(List<Device> devices, Kind kind, Long id, Map<String, String> params, Result result) throws Exception {
        Set<Long> users = new HashSet<>();
        for (Device device : devices) {
            users.add(device.userId);
            result.devices++;
            String[] text = text(kind, device.locale, params);
            Map<String, String> data = new LinkedHashMap<>();
            data.put("type", kind.name());
            if (id != null) data.put("id", Long.toString(id));
            data.put("channel", kind.channel);
            Outcome outcome;
            try {
                outcome = transport.send(device.token, text[0], text[1], data);
            } catch (Exception e) {
                logger.warn("Push to a device of user {} failed", device.userId, e);
                outcome = Outcome.FAILED;
            }
            switch (outcome) {
                case SENT:
                    result.sent++;
                    break;
                case INVALID_TOKEN:
                    result.failed++;
                    tokens.delete(device.token);
                    logger.info("Removed an invalid push token of user {}", device.userId);
                    break;
                default:
                    result.failed++;
            }
        }
        result.users = users.size();
    }

    /**
     * The daily summary for readers: open meters of the enabled rounds they read (directly or by a group), at most
     * once per user and day.
     *
     * @param rounds the rounds as {@code GET /web/reading-rounds} lists them (all rounds for a Sys Admin)
     */
    Result readingSummary(List<Map<String, Object>> rounds, LocalDate today) throws Exception {
        Result result = new Result();
        result.configured = configured();
        if (!configured()) return result;
        Set<Long> withDevices = tokens.usersWithDevices();
        if (withDevices.isEmpty()) return result;
        Set<Long> done = tokens.summarySent(today);

        Map<Long, int[]> counts = new LinkedHashMap<>();
        for (Map<String, Object> round : rounds) {
            if (!Boolean.TRUE.equals(round.get("enabled"))) continue;
            String state = String.valueOf(round.get("state"));
            boolean late = "LATE".equals(state) || "ESCALATED".equals(state);
            if (!late && !"OPEN".equals(state)) continue;
            int open = number(round.get("total")) - number(round.get("done"));
            if (open <= 0) continue;
            List<Long> readers = new ArrayList<>();
            Object list = round.get("readers");
            if (list instanceof Collection) {
                for (Object person : (Collection<?>) list) {
                    if (person instanceof Map && ((Map<?, ?>) person).get("id") instanceof Number) {
                        readers.add(((Number) ((Map<?, ?>) person).get("id")).longValue());
                    }
                }
            }
            for (Long user : tokens.users(readers)) {
                if (!withDevices.contains(user)) continue;
                int[] count = counts.computeIfAbsent(user, k -> new int[2]);
                count[late ? 1 : 0] += open;
            }
        }

        for (Map.Entry<Long, int[]> entry : counts.entrySet()) {
            if (done.contains(entry.getKey())) {
                result.skipped++;
                continue;
            }
            Map<String, String> params = new HashMap<>();
            params.put("due", Integer.toString(entry.getValue()[0]));
            params.put("late", Integer.toString(entry.getValue()[1]));
            Result one = new Result();
            deliver(tokens.devices(Collections.singleton(entry.getKey())), Kind.READING_SUMMARY, null, params, one);
            result.users += one.users;
            result.devices += one.devices;
            result.sent += one.sent;
            result.failed += one.failed;
            if (one.sent > 0) tokens.markSummary(entry.getKey(), today);
        }
        return result;
    }

    private static int number(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    // ---------------------------------------------------------------- texts

    private static final DateTimeFormatter DE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /**
     * @return title and text of the message in the language ({@code de}, else English)
     */
    static String[] text(Kind kind, String locale, Map<String, String> params) {
        boolean de = "de".equals(locale);
        String name = param(params, "name", de ? "Ohne Namen" : "Unnamed");
        String count = param(params, "count", "0");
        String due = date(params != null ? params.get("due") : null, de);
        switch (kind) {
            case READING_ORDER:
                return de ? new String[]{"Ablesung fällig", name + ": " + count + " Zähler bis " + due}
                        : new String[]{"Reading due", name + ": " + count + " meters by " + due};
            case READING_REMINDER:
                return de ? new String[]{"Erinnerung: Ablesung offen", name + ": " + count + " Zähler seit " + due + " offen"}
                        : new String[]{"Reminder: reading open", name + ": " + count + " meters open since " + due};
            case READING_ESCALATION:
                return de ? new String[]{"Ablesung überfällig", name + ": " + count + " Zähler seit " + due + " nicht abgelesen"}
                        : new String[]{"Reading overdue", name + ": " + count + " meters not read since " + due};
            case READING_SUMMARY: {
                String open = param(params, "due", "0");
                String late = param(params, "late", "0");
                return de ? new String[]{"Ablesungen", open + " fällig, " + late + " überfällig"}
                        : new String[]{"Readings", open + " due, " + late + " overdue"};
            }
            case ALARM:
                return de ? new String[]{"Alarm: " + name, count + " neue Alarme"}
                        : new String[]{"Alarm: " + name, count + " new alarms"};
            case OUTAGE:
                return de ? new String[]{"Datenausfall: " + name, param(params, "subject", "")}
                        : new String[]{"Data outage: " + name, param(params, "subject", "")};
            case ALARM_SUMMARY:
            default:
                return de ? new String[]{"Tageszusammenfassung Alarme", name}
                        : new String[]{"Daily alarm summary", name};
        }
    }

    private static String param(Map<String, String> params, String key, String fallback) {
        String value = params != null ? params.get(key) : null;
        if (value == null || value.trim().isEmpty()) return fallback;
        String trimmed = value.trim();
        return trimmed.length() > 120 ? trimmed.substring(0, 120) : trimmed;
    }

    private static String date(String iso, boolean de) {
        if (iso == null) return "";
        try {
            LocalDate date = LocalDate.parse(iso.trim());
            return de ? date.format(DE) : date.toString();
        } catch (Exception e) {
            return iso;
        }
    }
}
