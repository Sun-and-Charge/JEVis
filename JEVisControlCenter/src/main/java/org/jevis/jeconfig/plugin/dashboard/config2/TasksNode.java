/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.plugin.dashboard.config2;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Stored block {@code "tasks"} of the tasks widget (tender point 05): sources, optional scope object ("-1" = all),
 * status filter, days ahead, maximum number of entries and the shown columns.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({"sources", "objectID", "status", "days", "limit", "showSite", "showResponsible"})
public class TasksNode {
    public static final List<String> ALL_SOURCES = Arrays.asList("ACTION", "NONCONFORMITY", "MAINTENANCE", "APPOINTMENT", "READING");
    public static final List<String> STATUSES = Arrays.asList("DUE", "OVERDUE", "OPEN");

    private List<String> sources = new ArrayList<>(ALL_SOURCES);
    private String objectID = "-1";
    private String status = "DUE";
    private int days = 14;
    private int limit = 10;
    private boolean showSite = true;
    private boolean showResponsible = true;

    public List<String> getSources() {
        return sources;
    }

    public void setSources(List<String> sources) {
        this.sources = sources != null ? new ArrayList<>(sources) : new ArrayList<>();
    }

    @JsonProperty("objectID")
    public String getObjectID() {
        return objectID;
    }

    @JsonProperty("objectID")
    public void setObjectID(String objectID) {
        this.objectID = objectID != null ? objectID : "-1";
    }

    /** @return the scope object id, -1 = all */
    @JsonIgnore
    public long getScopeID() {
        try {
            long id = Long.parseLong(objectID.trim());
            return id > 0 ? id : -1L;
        } catch (Exception e) {
            return -1L;
        }
    }

    @JsonIgnore
    public void setScopeID(long id) {
        this.objectID = String.valueOf(id > 0 ? id : -1L);
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status != null && STATUSES.contains(status.toUpperCase()) ? status.toUpperCase() : "DUE";
    }

    public int getDays() {
        return days;
    }

    public void setDays(int days) {
        this.days = Math.max(0, Math.min(366, days));
    }

    public int getLimit() {
        return limit;
    }

    public void setLimit(int limit) {
        this.limit = Math.max(1, Math.min(100, limit));
    }

    public boolean isShowSite() {
        return showSite;
    }

    public void setShowSite(boolean showSite) {
        this.showSite = showSite;
    }

    public boolean isShowResponsible() {
        return showResponsible;
    }

    public void setShowResponsible(boolean showResponsible) {
        this.showResponsible = showResponsible;
    }

    /**
     * @return the resource of {@code GET /web/tasks} for these settings, below {@code JEWebService/v1/}; null without
     * a known source (nothing to ask)
     */
    @JsonIgnore
    public String query(String language) {
        List<String> known = new ArrayList<>();
        for (String source : sources) {
            if (source != null && ALL_SOURCES.contains(source.toUpperCase()) && !known.contains(source.toUpperCase())) {
                known.add(source.toUpperCase());
            }
        }
        if (known.isEmpty()) return null;
        StringBuilder q = new StringBuilder("web/tasks?sources=").append(String.join(",", known));
        if (getScopeID() > 0) q.append("&scope=").append(getScopeID());
        q.append("&status=").append(status).append("&days=").append(days).append("&limit=").append(limit);
        if (language != null && !language.isEmpty()) {
            q.append("&lang=").append(URLEncoder.encode(language, StandardCharsets.UTF_8));
        }
        return q.toString();
    }
}
