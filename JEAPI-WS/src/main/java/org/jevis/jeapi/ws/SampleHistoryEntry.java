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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.joda.time.DateTime;
import org.joda.time.format.ISODateTimeFormat;

/**
 * One entry of the correction history of a sample (R11, docs/CORRECTIONS.md), as returned unformatted by
 * {@code GET /objects/{id}/attributes/{att}/history}. Time stamps are ISO-8601 strings (epoch milliseconds are
 * accepted as well).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class SampleHistoryEntry {

    public static final String KIND_UPDATE = "UPDATE";
    public static final String KIND_DELETE = "DELETE";

    private Long id;
    private String timestamp;
    private String kind;
    private String oldValue;
    private String oldNote;
    private String newValue;
    private String newNote;
    private String changedAt;
    private String user;
    private String reason;
    private String source;

    public SampleHistoryEntry() {
    }

    /** parses an ISO-8601 time stamp or epoch milliseconds; null when empty or unreadable */
    public static DateTime parseTime(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        String v = value.trim();
        try {
            if (v.matches("-?\\d{10,}")) return new DateTime(Long.parseLong(v));
            return ISODateTimeFormat.dateTimeParser().withOffsetParsed().parseDateTime(v);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** the time stamp of the corrected sample */
    public DateTime getTimestampAsDateTime() {
        return parseTime(timestamp);
    }

    /** when the correction was made */
    public DateTime getChangedAtAsDateTime() {
        return parseTime(changedAt);
    }

    public boolean isDelete() {
        return KIND_DELETE.equalsIgnoreCase(kind);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(String timestamp) {
        this.timestamp = timestamp;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getOldValue() {
        return oldValue;
    }

    public void setOldValue(String oldValue) {
        this.oldValue = oldValue;
    }

    public String getOldNote() {
        return oldNote;
    }

    public void setOldNote(String oldNote) {
        this.oldNote = oldNote;
    }

    public String getNewValue() {
        return newValue;
    }

    public void setNewValue(String newValue) {
        this.newValue = newValue;
    }

    public String getNewNote() {
        return newNote;
    }

    public void setNewNote(String newNote) {
        this.newNote = newNote;
    }

    public String getChangedAt() {
        return changedAt;
    }

    public void setChangedAt(String changedAt) {
        this.changedAt = changedAt;
    }

    public String getUser() {
        return user;
    }

    public void setUser(String user) {
        this.user = user;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    @Override
    public String toString() {
        return "SampleHistoryEntry{" + "id=" + id + ", timestamp='" + timestamp + '\'' + ", kind='" + kind + '\'' + '}';
    }
}
