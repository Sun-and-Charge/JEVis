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
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.mqtt.MqttBrowser;
import org.jevis.mqtt.MqttSettings;
import org.jevis.mqtt.MqttTypes;
import org.jevis.mqtt.TopicFilter;

import java.util.*;

/**
 * The MQTT topic browser of the data source page: connects with the settings of an
 * MQTT Broker source for a few seconds and lists the topics with their last payload and numeric JSON paths.
 */
final class WebMqtt {

    static final String CODE_NOT_MQTT = "NOT_MQTT";
    static final String CODE_INVALID = "INVALID";
    static final String CODE_MQTT_CONNECT = "MQTT_CONNECT";
    static final String CODE_BUSY = "BUSY";
    static final String LOG_BROWSE = "admin-datasource-mqtt-browse";
    static final String DEFAULT_FILTER = "#";
    static final int DEFAULT_SECONDS = 5;
    static final int MAX_SECONDS = 30;
    /** the browse waits at most this long for the connection, whatever the source says */
    static final int MAX_CONNECT_SECONDS = 10;

    private static final String[] TEXT_ATTRIBUTES = {MqttTypes.HOST, MqttTypes.PORT, MqttTypes.TLS, MqttTypes.USER,
            MqttTypes.PASSWORD, MqttTypes.CLIENT_ID, MqttTypes.KEEP_ALIVE, MqttTypes.MQTT_VERSION, MqttTypes.CONNECTION_TIMEOUT};

    /** the connection to the broker (replaced in tests) */
    interface Browser {
        MqttBrowser.Result browse(MqttSettings settings, String filter, int seconds) throws MqttBrowser.BrowseException, InterruptedException;
    }

    static Browser browser = MqttBrowser::browse;
    /** browses hold a request thread up to about a minute: only a few at a time */
    static final java.util.concurrent.Semaphore RUNNING = new java.util.concurrent.Semaphore(3);

    private WebMqtt() {
    }

    /** {@code POST datasources/{id}/mqtt/browse} */
    static WebEdit.Reply browse(WebObjects.Ctx ctx, long id, String body) throws Exception {
        WebObjects.requireInteractive(ctx.env);
        JsonObject source = WebDataSources.requireSource(ctx, id);
        if (!ctx.env.canWrite(source)) throw WebAdmin.stop(403, WebObjects.CODE_RIGHTS, "No write right on this data source");
        if (!ctx.isA(source.getJevisClass(), MqttTypes.BROKER_CLASS)) throw WebAdmin.stop(400, CODE_NOT_MQTT, "Not an MQTT Broker");

        JsonNode request = body == null || body.trim().isEmpty() ? null : WebEdit.body(body);
        String filter = request != null ? WebEdit.text(request, "filter") : null;
        filter = filter == null || filter.trim().isEmpty() ? DEFAULT_FILTER : filter.trim();
        String problem = TopicFilter.problem(filter);
        if (problem != null) throw WebAdmin.stop(400, CODE_INVALID, problem);
        int seconds = seconds(request);

        MqttSettings settings = settings(ctx.env, id);
        if (settings.host == null || settings.host.isEmpty()) throw WebAdmin.stop(400, CODE_INVALID, "Host is empty");

        ctx.env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, WebEdit.objectLog(id, source.getName(), LOG_BROWSE));
        if (!RUNNING.tryAcquire()) throw WebAdmin.stop(429, CODE_BUSY, "Other topic searches are running, please try again shortly");
        MqttBrowser.Result result;
        try {
            result = browser.browse(settings, filter, seconds);
        } catch (MqttBrowser.BrowseException e) {
            throw WebAdmin.stop(502, CODE_MQTT_CONNECT, e.getMessage());
        } finally {
            RUNNING.release();
        }
        return WebEdit.Reply.ok(json(result));
    }

    static int seconds(JsonNode request) throws WebEdit.Stop {
        JsonNode node = request != null ? request.get("seconds") : null;
        if (node == null || node.isNull()) return DEFAULT_SECONDS;
        if (!node.isNumber()) throw WebAdmin.stop(400, CODE_INVALID, "Invalid seconds");
        return (int) Math.max(1, Math.min(MAX_SECONDS, node.asLong()));
    }

    /** the connection settings from the latest values and files of the source */
    static MqttSettings settings(WebObjects.Env env, long id) throws Exception {
        Map<String, String> values = new HashMap<>();
        for (String attribute : TEXT_ATTRIBUTES) {
            String value = env.latestValues(Collections.singletonList(id), attribute).get(id);
            if (value != null) values.put(attribute, value);
        }
        Map<String, byte[]> files = new HashMap<>();
        for (String attribute : MqttTypes.FILE_ATTRIBUTES) {
            List<JsonSample> latest = env.latestSamples(id, attribute, 1);
            if (latest == null || latest.isEmpty()) continue;
            byte[] content = env.file(id, attribute, latest.get(0));
            if (content != null && content.length > 0) files.put(attribute, content);
        }
        Integer timeout = connectTimeout(values.get(MqttTypes.CONNECTION_TIMEOUT));
        return MqttSettings.builder().from(values, files)
                .connectTimeout(timeout == null ? MAX_CONNECT_SECONDS : Math.min(timeout, MAX_CONNECT_SECONDS))
                .build();
    }

    /** the connection timeout of the source in whole seconds, null if not set or not a positive number */
    static Integer connectTimeout(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            int value = (int) Math.round(Double.parseDouble(text.trim().replace(',', '.')));
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Map<String, Object> json(MqttBrowser.Result result) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("filter", result.filter);
        json.put("seconds", result.seconds);
        json.put("messages", result.messages);
        json.put("more", result.more);
        List<Map<String, Object>> topics = new ArrayList<>();
        for (MqttBrowser.TopicInfo info : result.topics) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("topic", info.topic);
            t.put("count", info.count);
            t.put("retained", info.retained);
            t.put("payload", info.payloadText());
            t.put("encoding", info.encoding());
            t.put("truncated", info.truncated());
            t.put("format", info.format());
            t.put("numeric", info.numeric());
            List<Map<String, Object>> paths = new ArrayList<>();
            for (MqttBrowser.Item item : info.paths()) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("path", item.name);
                p.put("value", item.value);
                paths.add(p);
            }
            t.put("paths", paths);
            List<Map<String, Object>> metrics = new ArrayList<>();
            for (MqttBrowser.Item item : result.metrics(info)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", item.name);
                m.put("value", item.value);
                m.put("type", item.type);
                metrics.add(m);
            }
            t.put("metrics", metrics);
            topics.add(t);
        }
        json.put("topics", topics);
        return json;
    }
}
