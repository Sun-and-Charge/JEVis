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

import org.junit.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.LocalDate;
import java.util.*;

import static org.junit.Assert.*;

/** Push messages R10 with fake tokens and transport; neutral test data. */
public class WebPushTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);

    static final class FakeTokens implements WebPush.Tokens {
        final Map<String, WebPush.Device> devices = new LinkedHashMap<>();
        final Map<Long, List<Long>> groups = new HashMap<>();
        final Map<Long, LocalDate> summary = new HashMap<>();

        void add(String token, long user, String locale) {
            devices.put(token, new WebPush.Device(token, user, locale));
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public void register(long userId, String token, String platform, String locale, String appVersion, int maxPerUser) {
            devices.put(token, new WebPush.Device(token, userId, locale));
            List<String> own = new ArrayList<>();
            for (WebPush.Device d : devices.values()) if (d.userId == userId) own.add(d.token);
            while (own.size() > maxPerUser) devices.remove(own.remove(0));
        }

        @Override
        public void unregister(long userId, String token) {
            WebPush.Device d = devices.get(token);
            if (d != null && d.userId == userId) devices.remove(token);
        }

        @Override
        public void delete(String token) {
            devices.remove(token);
        }

        @Override
        public int count(long userId) {
            int n = 0;
            for (WebPush.Device d : devices.values()) if (d.userId == userId) n++;
            return n;
        }

        @Override
        public List<WebPush.Device> devices(Collection<Long> userIds) {
            List<WebPush.Device> list = new ArrayList<>();
            for (WebPush.Device d : devices.values()) if (userIds.contains(d.userId)) list.add(d);
            return list;
        }

        @Override
        public Set<Long> usersWithDevices() {
            Set<Long> users = new HashSet<>();
            for (WebPush.Device d : devices.values()) users.add(d.userId);
            return users;
        }

        @Override
        public Set<Long> users(Collection<Long> usersOrGroups) {
            Set<Long> users = new LinkedHashSet<>();
            for (Long id : usersOrGroups) {
                if (groups.containsKey(id)) users.addAll(groups.get(id));
                else users.add(id);
            }
            return users;
        }

        @Override
        public Set<Long> summarySent(LocalDate day) {
            Set<Long> users = new HashSet<>();
            summary.forEach((user, d) -> {
                if (d.equals(day)) users.add(user);
            });
            return users;
        }

        @Override
        public void markSummary(long userId, LocalDate day) {
            summary.put(userId, day);
        }
    }

    static final class FakeTransport implements WebPush.Transport {
        final List<String[]> sent = new ArrayList<>();
        final List<Map<String, String>> data = new ArrayList<>();
        final Set<String> invalid = new HashSet<>();
        final Set<String> failing = new HashSet<>();

        @Override
        public WebPush.Outcome send(String token, String title, String body, Map<String, String> payload) {
            if (invalid.contains(token)) return WebPush.Outcome.INVALID_TOKEN;
            if (failing.contains(token)) return WebPush.Outcome.FAILED;
            sent.add(new String[]{token, title, body});
            data.add(payload);
            return WebPush.Outcome.SENT;
        }
    }

    private static Map<String, String> params(String... kv) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) map.put(kv[i], kv[i + 1]);
        return map;
    }

    private static Map<String, Object> round(long id, String state, boolean enabled, int done, int total, long... readers) {
        Map<String, Object> round = new LinkedHashMap<>();
        round.put("id", id);
        round.put("state", state);
        round.put("enabled", enabled);
        round.put("done", done);
        round.put("total", total);
        List<Map<String, Object>> people = new ArrayList<>();
        for (long reader : readers) people.add(Collections.singletonMap("id", reader));
        round.put("readers", people);
        return round;
    }

    @Test
    public void validatesTokenAndPlatform() {
        assertNull(WebPush.validate("abc:DEF-123_x", "ANDROID"));
        assertNull(WebPush.validate("abc", "IOS"));
        assertEquals("Missing token", WebPush.validate(" ", "ANDROID"));
        assertEquals("Invalid token", WebPush.validate("ab cd", "ANDROID"));
        assertEquals("Invalid token", WebPush.validate("äbc", "ANDROID"));
        assertEquals("Token too long", WebPush.validate(String.join("", Collections.nCopies(513, "a")), "ANDROID"));
        assertEquals("Invalid platform", WebPush.validate("abc", "WEB"));
        assertEquals("Invalid platform", WebPush.validate("abc", null));
    }

    @Test
    public void localeIsGermanOrEnglish() {
        assertEquals("de", WebPush.locale("de-DE"));
        assertEquals("en", WebPush.locale("fr"));
        assertEquals("en", WebPush.locale(null));
    }

    @Test
    public void registerKeepsAtMostTwentyTokensPerUser() throws Exception {
        FakeTokens tokens = new FakeTokens();
        WebPush push = new WebPush(tokens, null);
        for (int i = 0; i < 25; i++) push.register(7, "t" + i, "ANDROID", "de-DE", "1.2 (4)");
        assertEquals(20, tokens.count(7));
        assertFalse(tokens.devices.containsKey("t0"));
        assertTrue(tokens.devices.containsKey("t24"));
        assertEquals("de", tokens.devices.get("t24").locale);
    }

    @Test
    public void sendsToUsersAndGroupMembersInTheirLanguage() throws Exception {
        FakeTokens tokens = new FakeTokens();
        tokens.add("a", 1, "de");
        tokens.add("b", 2, "en");
        tokens.add("c", 3, "de");
        tokens.groups.put(100L, Arrays.asList(2L, 4L));
        FakeTransport transport = new FakeTransport();
        WebPush.Result result = new WebPush(tokens, transport).send(Arrays.asList(1L, 100L), WebPush.Kind.READING_ORDER, 4711L,
                params("name", "Rundgang Nord", "count", "12", "due", "2026-12-05"));
        assertTrue(result.configured);
        assertEquals(2, result.users);
        assertEquals(2, result.devices);
        assertEquals(2, result.sent);
        assertEquals("Ablesung fällig", transport.sent.get(0)[1]);
        assertEquals("Rundgang Nord: 12 Zähler bis 05.12.2026", transport.sent.get(0)[2]);
        assertEquals("Reading due", transport.sent.get(1)[1]);
        assertEquals("Rundgang Nord: 12 meters by 2026-12-05", transport.sent.get(1)[2]);
        assertEquals("READING_ORDER", transport.data.get(0).get("type"));
        assertEquals("4711", transport.data.get(0).get("id"));
        assertEquals("readings", transport.data.get(0).get("channel"));
    }

    @Test
    public void invalidTokensAreRemovedFailuresAreCounted() throws Exception {
        FakeTokens tokens = new FakeTokens();
        tokens.add("gone", 1, "de");
        tokens.add("down", 1, "de");
        tokens.add("ok", 1, "de");
        FakeTransport transport = new FakeTransport();
        transport.invalid.add("gone");
        transport.failing.add("down");
        WebPush.Result result = new WebPush(tokens, transport).send(Collections.singletonList(1L), WebPush.Kind.ALARM, 9L,
                params("name", "Alarm Konfiguration", "count", "3"));
        assertEquals(1, result.sent);
        assertEquals(2, result.failed);
        assertFalse(tokens.devices.containsKey("gone"));
        assertTrue(tokens.devices.containsKey("down"));
        assertEquals("Alarm: Alarm Konfiguration", transport.sent.get(0)[1]);
        assertEquals("3 neue Alarme", transport.sent.get(0)[2]);
        assertEquals("alarms", transport.data.get(0).get("channel"));
    }

    @Test
    public void notConfiguredSendsNothing() throws Exception {
        FakeTokens tokens = new FakeTokens();
        tokens.add("a", 1, "de");
        WebPush.Result result = new WebPush(tokens, null).send(Collections.singletonList(1L), WebPush.Kind.ALARM, null, params());
        assertFalse(result.configured);
        assertEquals(0, result.sent);
        assertFalse(new WebPush(tokens, null).readingSummary(Collections.emptyList(), TODAY).configured);
    }

    @Test
    public void readingSummaryCountsOpenMetersOncePerDay() throws Exception {
        FakeTokens tokens = new FakeTokens();
        tokens.add("a", 1, "de");
        tokens.add("b", 2, "en");
        tokens.groups.put(100L, Arrays.asList(1L, 2L));
        FakeTransport transport = new FakeTransport();
        WebPush push = new WebPush(tokens, transport);
        List<Map<String, Object>> rounds = Arrays.asList(
                round(10, "OPEN", true, 2, 10, 1),          // user 1: 8 due
                round(11, "LATE", true, 1, 4, 100),         // users 1, 2: 3 late
                round(12, "ESCALATED", true, 0, 2, 2),      // user 2: 2 late
                round(13, "OPEN", false, 0, 5, 1),          // disabled
                round(14, "DONE", true, 5, 5, 1),           // done
                round(15, "NOT_STARTED", true, 0, 5, 2),    // not due yet
                round(16, "OPEN", true, 0, 3, 3));          // reader without device

        WebPush.Result first = push.readingSummary(rounds, TODAY);
        assertEquals(2, first.users);
        assertEquals(2, first.sent);
        assertEquals("Ablesungen", transport.sent.get(0)[1]);
        assertEquals("8 fällig, 3 überfällig", transport.sent.get(0)[2]);
        assertEquals("0 due, 5 overdue", transport.sent.get(1)[2]);
        assertEquals("READING_SUMMARY", transport.data.get(0).get("type"));
        assertNull(transport.data.get(0).get("id"));

        WebPush.Result second = push.readingSummary(rounds, TODAY);
        assertEquals(0, second.sent);
        assertEquals(2, second.skipped);
        assertEquals(2, push.readingSummary(rounds, TODAY.plusDays(1)).sent);
    }

    @Test
    public void summaryIsNotMarkedWhenNothingWasDelivered() throws Exception {
        FakeTokens tokens = new FakeTokens();
        tokens.add("down", 1, "de");
        FakeTransport transport = new FakeTransport();
        transport.failing.add("down");
        WebPush push = new WebPush(tokens, transport);
        List<Map<String, Object>> rounds = Collections.singletonList(round(10, "OPEN", true, 0, 1, 1));
        assertEquals(1, push.readingSummary(rounds, TODAY).failed);
        transport.failing.clear();
        assertEquals(1, push.readingSummary(rounds, TODAY).sent);
    }

    @Test
    public void textsOfAllKinds() {
        Map<String, String> p = params("name", "Rundgang Süd", "count", "4", "due", "2026-11-30", "subject", "Keine Daten seit 24 h");
        assertEquals("Rundgang Süd: 4 Zähler seit 30.11.2026 offen", WebPush.text(WebPush.Kind.READING_REMINDER, "de", p)[1]);
        assertEquals("Ablesung überfällig", WebPush.text(WebPush.Kind.READING_ESCALATION, "de", p)[0]);
        assertEquals("Reading overdue", WebPush.text(WebPush.Kind.READING_ESCALATION, "en", p)[0]);
        assertEquals("Datenausfall: Rundgang Süd", WebPush.text(WebPush.Kind.OUTAGE, "de", p)[0]);
        assertEquals("Keine Daten seit 24 h", WebPush.text(WebPush.Kind.OUTAGE, "de", p)[1]);
        assertEquals("Tageszusammenfassung Alarme", WebPush.text(WebPush.Kind.ALARM_SUMMARY, "de", p)[0]);
        assertEquals("Ohne Namen: 0 Zähler bis ", WebPush.text(WebPush.Kind.READING_ORDER, "de", null)[1]);
        String longName = String.join("", Collections.nCopies(300, "x"));
        assertEquals(120, WebPush.text(WebPush.Kind.ALARM_SUMMARY, "de", params("name", longName))[1].length());
    }

    @Test
    public void fcmAnswersMapToOutcomes() {
        assertEquals(WebPush.Outcome.SENT, FcmSender.outcome(200, "{}"));
        assertEquals(WebPush.Outcome.INVALID_TOKEN, FcmSender.outcome(404, "{\"error\":{\"status\":\"NOT_FOUND\"}}"));
        assertEquals(WebPush.Outcome.INVALID_TOKEN, FcmSender.outcome(400,
                "{\"error\":{\"message\":\"The registration token is not a valid FCM registration token\"}}"));
        assertEquals(WebPush.Outcome.FAILED, FcmSender.outcome(400, "{\"error\":{\"message\":\"Invalid JSON payload\"}}"));
        assertEquals(WebPush.Outcome.FAILED, FcmSender.outcome(500, "oops"));
        assertEquals(WebPush.Outcome.FAILED, FcmSender.outcome(403, null));
    }

    @Test
    public void installationIdsAreToldApartFromTokens() {
        assertTrue(FcmSender.isInstallationId("cXk1Zf9tQ0aBcDeFgHiJkL"));
        assertTrue(FcmSender.isInstallationId("f_-AbCdEfGhIjKlMnOpQrS"));
        assertFalse(FcmSender.isInstallationId("aXk1Zf9tQ0aBcDeFgHiJkL"));
        assertFalse(FcmSender.isInstallationId("cXk1Zf9tQ0aBcDeFgHiJk"));
        assertFalse(FcmSender.isInstallationId("cXk1Zf9tQ0a:APA91bHPRgkF3JUikC4ENAHEeMrd41Zxv3hVZjC9KtT8OvPVGJ"));
        assertFalse(FcmSender.isInstallationId(null));
        assertEquals(WebPush.Outcome.INVALID_TOKEN, FcmSender.outcome(400,
                "{\"error\":{\"message\":\"Invalid value at 'message.fid' (TYPE_STRING)\"}}"));
    }

    @Test
    public void readsThePrivateKeyOfAServiceAccount() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        PrivateKey key = FcmSender.privateKey(pem);
        assertArrayEquals(pair.getPrivate().getEncoded(), key.getEncoded());
        try {
            FcmSender.privateKey("-----BEGIN PRIVATE KEY-----\nnope\n-----END PRIVATE KEY-----");
            fail();
        } catch (java.io.IOException expected) {
            /* invalid key */
        }
    }
}
