/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.driver.*;
import org.jevis.commons.object.plugin.TargetHelper;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.InputStream;
import java.util.*;

/**
 * Driver of the class "MQTT Broker". The JEDataCollector creates a new object per run; the MQTT
 * connection stays open between the runs in {@link MqttConnections}. A run updates the channels and subscriptions,
 * imports the buffered messages, writes "Connection Status" when it changed and fails (so "Last Run" shows the error)
 * if the broker is not connected or messages could not be read.
 */
public class MqttDataSource implements DataSource {

    private static final Logger logger = LogManager.getLogger(MqttDataSource.class);

    /** time the first run waits after the connect for the messages the broker kept for the session */
    static final long SETTLE_MILLIS = 2000;

    private JEVisObject source;
    private MqttSettings settings;
    private DateTimeZone zone = DateTimeZone.UTC;
    private final List<ChannelSettings> channels = new ArrayList<>();
    private final Map<Long, JEVisObject> channelObjects = new HashMap<>();
    /** set when the settings or channels could not be read: the run then leaves the connection and buffers alone */
    private String readFailure;

    /** an attribute that could not be read (not: an attribute without value) */
    static final class ReadFailure extends RuntimeException {
        ReadFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }

    @Override
    public void initialize(JEVisObject dataSource) {
        this.source = dataSource;
        try {
            read(dataSource);
        } catch (Exception e) {
            readFailure = e.getMessage() != null ? e.getMessage() : e.toString();
            logger.error("MQTT source {}: settings or channels could not be read, the connection is kept as it is", dataSource.getID(), e);
        }
    }

    private void read(JEVisObject dataSource) throws JEVisException {
        try {
            dataSource.getDataSource().reloadAttribute(dataSource);
        } catch (Exception e) {
            logger.warn("Could not reload the attributes of {}", dataSource.getID(), e);
        }
        Map<String, String> values = new HashMap<>();
        for (String name : new String[]{MqttTypes.HOST, MqttTypes.PORT, MqttTypes.TLS, MqttTypes.USER, MqttTypes.PASSWORD,
                MqttTypes.CLIENT_ID, MqttTypes.KEEP_ALIVE, MqttTypes.MQTT_VERSION, MqttTypes.CONNECTION_TIMEOUT}) {
            values.put(name, latest(dataSource, name));
        }
        Map<String, byte[]> files = new HashMap<>();
        for (String name : MqttTypes.FILE_ATTRIBUTES) files.put(name, file(dataSource, name));
        settings = MqttSettings.builder().from(values, files).build();
        String zoneId = latest(dataSource, MqttTypes.TIMEZONE);
        try {
            if (zoneId != null && !zoneId.trim().isEmpty()) zone = DateTimeZone.forID(zoneId.trim());
        } catch (IllegalArgumentException e) {
            logger.warn("MQTT source {}: unknown time zone '{}', using UTC", dataSource.getID(), zoneId);
        }
        JEVisDataSource ds = dataSource.getDataSource();
        collectChannels(ds, dataSource, new HashSet<>());
        logger.info("MQTT source {}: {} with {} channels", dataSource.getID(), settings, channels.size());
    }

    private void collectChannels(JEVisDataSource ds, JEVisObject parent, Set<Long> seen) throws JEVisException {
        for (JEVisObject child : parent.getChildren()) {
            if (!seen.add(child.getID())) continue;
            String cls = child.getJEVisClassName();
            if (MqttTypes.CHANNEL_CLASS.equals(cls)) {
                try {
                    ds.reloadAttribute(child);
                } catch (Exception e) {
                    logger.debug("Could not reload the attributes of {}", child.getID());
                }
                channels.add(channel(ds, child));
                channelObjects.put(child.getID(), child);
            } else if (MqttTypes.CHANNEL_DIRECTORY_CLASS.equals(cls)) {
                collectChannels(ds, child, seen);
            }
        }
    }

    private ChannelSettings channel(JEVisDataSource ds, JEVisObject object) {
        String target = latest(object, MqttTypes.TARGET_ID);
        boolean textTarget = false;
        if (target != null && !target.trim().isEmpty()) {
            try {
                TargetHelper helper = new TargetHelper(ds, target.trim());
                List<JEVisAttribute> attributes = helper.getAttribute();
                JEVisAttribute attribute = !attributes.isEmpty() ? attributes.get(0)
                        : !helper.getObject().isEmpty() ? helper.getObject().get(0).getAttribute("Value") : null;
                textTarget = attribute != null && attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.STRING;
            } catch (Exception e) {
                /* not guessed: a wrong text/number decision would make the values unreadable */
                throw new ReadFailure("target '" + target + "' of channel " + object.getID() + " could not be read", e);
            }
        }
        Integer interval = MqttSettings.parseInt(latest(object, MqttTypes.MINIMUM_INTERVAL));
        return new ChannelSettings(object.getID(), object.getName(), latest(object, MqttTypes.TOPIC),
                ChannelSettings.Format.parse(latest(object, MqttTypes.FORMAT)), latest(object, MqttTypes.VALUE_PATH),
                latest(object, MqttTypes.TIMESTAMP_PATH), latest(object, MqttTypes.TEXT_MAPPING),
                interval != null ? interval : 0, latest(object, MqttTypes.SPARKPLUG_METRIC), target, textTarget);
    }

    @Override
    public void run() {
        long id = source.getID();
        if (readFailure != null) {
            throw new IllegalStateException("MQTT: settings could not be read (" + readFailure
                    + "); connection and buffered messages kept, the next run tries again");
        }
        if (channels.isEmpty()) {
            logger.info("MQTT source {} has no channels, no connection", id);
            MqttConnections.close(id);
            return;
        }
        if (settings.host == null || settings.host.isEmpty()) {
            MqttConnections.close(id);
            throw new IllegalStateException("MQTT: no host configured");
        }
        MqttConnections.Obtained obtained = MqttConnections.obtain(id, settings, channels);
        MqttConnection connection = obtained.connection;
        if (obtained.created) {
            try {
                if (connection.awaitConnected(settings.connectTimeoutSeconds * 1000L)) Thread.sleep(SETTLE_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        Importer importer = new JEVisImporter();
        importer.initialize(source);
        MqttRun.Report report = MqttRun.process(connection, channels, zone, (channel, values) -> importValues(importer, channel, values),
                System.currentTimeMillis());
        writeStatus(connection);

        if (connection.state() != MqttConnection.State.CONNECTED) {
            String error = connection.lastError();
            throw new IllegalStateException("MQTT not connected since " + new DateTime(connection.stateSince(), zone)
                    + (error != null ? ": " + error : "") + (report.imported > 0 ? " (" + report.imported + " buffered values imported)" : ""));
        }
        if (report.hasProblems()) throw new IllegalStateException("MQTT: " + report.summary());
    }

    private boolean importValues(Importer importer, ChannelSettings channel, List<ParsedValue> values) {
        List<Result> results = new ArrayList<>();
        for (ParsedValue v : values) results.add(new Result(channel.target, v.value, v.timestamp));
        DateTime last = importer.importResult(results);
        if (last == null) return false;
        JEVisObject object = channelObjects.get(channel.id);
        if (object != null) JEVisImporterAdapter.setLastReadout(object, last);
        return true;
    }

    /** writes "Connection Status" if the text changed */
    private void writeStatus(MqttConnection connection) {
        try {
            JEVisAttribute attribute = source.getAttribute(MqttTypes.CONNECTION_STATUS);
            if (attribute == null) return;
            String text = connection.statusText(zone);
            JEVisSample latest = attribute.getLatestSample();
            if (latest != null && text.equals(latest.getValueAsString())) return;
            attribute.buildSample(DateTime.now(), text).commit();
        } catch (Exception e) {
            logger.warn("MQTT source {}: Connection Status could not be written", source.getID(), e);
        }
    }

    static String latest(JEVisObject object, String attribute) {
        try {
            JEVisAttribute a = object.getAttribute(attribute);
            if (a == null) return null;
            JEVisSample s = a.getLatestSample();
            return s != null ? s.getValueAsString() : null;
        } catch (Exception e) {
            throw new ReadFailure(attribute + " of " + object.getID() + " could not be read", e);
        }
    }

    static byte[] file(JEVisObject object, String attribute) {
        try {
            JEVisAttribute a = object.getAttribute(attribute);
            if (a == null) return null;
            JEVisSample s = a.getLatestSample();
            if (s == null) return null;
            JEVisFile f = s.getValueAsFile();
            return f != null ? f.getBytes() : null;
        } catch (Exception e) {
            throw new ReadFailure("file " + attribute + " of " + object.getID() + " could not be read", e);
        }
    }

    /** closes the connections of MQTT sources that are not enabled any more (called by the JEDataCollector) */
    public static void retainOnly(Set<Long> enabledSourceIds) {
        MqttConnections.retainOnly(enabledSourceIds);
    }

    @Override
    public List<InputStream> sendSampleRequest(JEVisObject channel) {
        return null;
    }

    @Override
    public void parse(List<InputStream> input) {
    }

    @Override
    public void importResult() {
    }
}
