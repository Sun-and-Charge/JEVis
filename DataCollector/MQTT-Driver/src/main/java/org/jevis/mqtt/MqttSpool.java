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

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Messages a connection received but did not import yet, kept in a file when the JEDataCollector stops. The broker
 * acknowledged them already and will not send them again, so without the file they would be lost. The next connection
 * of the source reads the file back into its buffers and deletes it.
 */
public final class MqttSpool {

    private static final Logger logger = LogManager.getLogger(MqttSpool.class);
    private static final int MAGIC = 0x4D515331; // "MQS1"

    private static volatile Path directory = Paths.get(System.getProperty("user.home"), ".jevis", "mqtt-spool");

    private MqttSpool() {
    }

    /** the directory of the spool files (tests) */
    static void setDirectory(Path dir) {
        directory = dir;
    }

    static Path file(long sourceId) {
        return directory.resolve(sourceId + ".spool");
    }

    /** writes the messages per channel of the source; nothing (and no file) if there are none */
    static void write(long sourceId, Map<Long, List<MqttMessage>> messages) throws IOException {
        int count = 0;
        for (List<MqttMessage> list : messages.values()) count += list.size();
        if (count == 0) return;
        Files.createDirectories(directory);
        Path target = file(sourceId);
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(messages.size());
            for (Map.Entry<Long, List<MqttMessage>> e : messages.entrySet()) {
                out.writeLong(e.getKey());
                out.writeInt(e.getValue().size());
                for (MqttMessage m : e.getValue()) {
                    out.writeUTF(m.topic);
                    out.writeInt(m.payload.length);
                    out.write(m.payload);
                    out.writeLong(m.receivedMillis);
                    out.writeBoolean(m.retained);
                    out.writeBoolean(m.queued);
                    out.writeInt(m.aliases.size());
                    for (Map.Entry<Long, String> a : m.aliases.entrySet()) {
                        out.writeLong(a.getKey());
                        out.writeUTF(a.getValue());
                    }
                }
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        logger.info("MQTT source {}: {} messages not imported yet kept in {}", sourceId, count, target);
    }

    /** the messages per channel from the file of the source, which is deleted; empty if there is none */
    static Map<Long, List<MqttMessage>> take(long sourceId) {
        Path f = file(sourceId);
        if (!Files.exists(f)) return Collections.emptyMap();
        Map<Long, List<MqttMessage>> result = new LinkedHashMap<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(f)))) {
            if (in.readInt() != MAGIC) throw new IOException("not a spool file");
            int channels = in.readInt();
            for (int c = 0; c < channels; c++) {
                long channel = in.readLong();
                int n = in.readInt();
                List<MqttMessage> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    String topic = in.readUTF();
                    byte[] payload = new byte[in.readInt()];
                    in.readFully(payload);
                    long received = in.readLong();
                    boolean retained = in.readBoolean();
                    boolean queued = in.readBoolean();
                    int aliasCount = in.readInt();
                    Map<Long, String> aliases = aliasCount == 0 ? null : new HashMap<>();
                    for (int a = 0; a < aliasCount; a++) aliases.put(in.readLong(), in.readUTF());
                    list.add(new MqttMessage(topic, payload, received, retained, aliases, queued));
                }
                result.put(channel, list);
            }
        } catch (IOException e) {
            logger.error("MQTT source {}: spool file {} could not be read, it is kept as {}.bad", sourceId, f, f.getFileName(), e);
            try {
                Files.move(f, f.resolveSibling(f.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignore) {
                /* left in place */
            }
            return Collections.emptyMap();
        }
        try {
            Files.delete(f);
        } catch (IOException e) {
            /* would be read twice: better lose the file than import twice */
            logger.error("MQTT source {}: spool file {} could not be deleted, its messages are not used", sourceId, f);
            return Collections.emptyMap();
        }
        return result;
    }
}
