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
package org.jevis.jeconfig.application.navigation;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Overdue readouts in the navigation (finer site roles, "Auslesung"): what {@code GET /web/navigation} says
 * ({@code admin.readouts}, {@code modules.readoutsOpen}, {@code modulesBySite}, {@code sites}) and the lines of the
 * read-only list from {@code GET /web/admin/datasources[?site=]} and {@code /datasources/{id}}. No JavaFX, so that it
 * is tested on its own.
 */
public final class OverdueReadouts {

    static final String KEY_OPEN = "readoutsOpen";
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    /** a site of the navigation with its nearest readable parent site */
    public static final class Site {
        public final long id;
        public final String name;
        public final Long parentId;

        Site(long id, String name, Long parentId) {
            this.id = id;
            this.name = name;
            this.parentId = parentId;
        }
    }

    private final boolean visible;
    private final int total;
    private final Map<Long, Integer> openBySite;
    private final Map<Long, Site> sites;

    private OverdueReadouts(boolean visible, int total, Map<Long, Integer> openBySite, Map<Long, Site> sites) {
        this.visible = visible;
        this.total = total;
        this.openBySite = openBySite;
        this.sites = sites;
    }

    /** nothing to show (no answer, an older server or a user without readouts) */
    public static OverdueReadouts hidden() {
        return new OverdueReadouts(false, 0, Collections.emptyMap(), Collections.emptyMap());
    }

    /**
     * @param navigation the answer of {@code GET /web/navigation}
     */
    public static OverdueReadouts of(JsonNode navigation) {
        if (navigation == null || !navigation.path("admin").path("readouts").asBoolean(false)) return hidden();
        int total = navigation.path("modules").path(KEY_OPEN).asInt(0);
        Map<Long, Integer> bySite = new LinkedHashMap<>();
        JsonNode modulesBySite = navigation.path("modulesBySite");
        Iterator<Map.Entry<String, JsonNode>> fields = modulesBySite.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            int open = entry.getValue().path(KEY_OPEN).asInt(0);
            if (open <= 0) continue;
            try {
                bySite.put(Long.parseLong(entry.getKey()), open);
            } catch (NumberFormatException e) {
                /* "none": data sources without site, only in the total */
            }
        }
        Map<Long, Site> sites = new LinkedHashMap<>();
        for (JsonNode site : navigation.path("sites")) {
            if (!site.hasNonNull("id")) continue;
            long id = site.get("id").asLong();
            Long parent = site.hasNonNull("parentId") ? site.get("parentId").asLong() : null;
            sites.put(id, new Site(id, site.path("name").asText("#" + id), parent));
        }
        return new OverdueReadouts(true, total, bySite, sites);
    }

    /** the entry is shown (Sys Admin, site manager or "Daten"/"Konfiguration" ≥ "Bearbeiten" on a site) */
    public boolean isVisible() {
        return visible;
    }

    /**
     * @param chosenSite the site of the site picker, 0 for all sites
     * @return the overdue target objects of all sites, or of the chosen site and the sites below it
     */
    public int open(long chosenSite) {
        if (!visible) return 0;
        if (chosenSite == 0) return total;
        int sum = 0;
        for (Map.Entry<Long, Integer> entry : openBySite.entrySet()) {
            if (atOrBelow(entry.getKey(), chosenSite)) sum += entry.getValue();
        }
        return sum;
    }

    /** whether the site is the chosen one or lies below it (by the parent sites of the navigation) */
    boolean atOrBelow(long siteId, long chosenSite) {
        Set<Long> seen = new HashSet<>();
        Long current = siteId;
        while (current != null && seen.add(current)) {
            if (current == chosenSite) return true;
            Site site = sites.get(current);
            current = site != null ? site.parentId : null;
        }
        return false;
    }

    /**
     * The sites with overdue readouts (at or below the chosen site), deepest first: a site's data sources are listed
     * under the nearest site, as the navigation counts them.
     */
    public List<Site> sitesToLoad(long chosenSite) {
        List<Site> result = new ArrayList<>();
        for (Long id : openBySite.keySet()) {
            if (chosenSite != 0 && !atOrBelow(id, chosenSite)) continue;
            Site site = sites.get(id);
            result.add(site != null ? site : new Site(id, "#" + id, null));
        }
        result.sort(Comparator.comparingInt((Site s) -> -depth(s.id)).thenComparing(s -> s.name));
        return result;
    }

    private int depth(long siteId) {
        int depth = 0;
        Set<Long> seen = new HashSet<>();
        Long current = siteId;
        while (current != null && seen.add(current)) {
            Site site = sites.get(current);
            current = site != null ? site.parentId : null;
            if (current != null) depth++;
        }
        return depth;
    }

    /* ------------------------------------------------------------------ list */

    /** one overdue channel or data point */
    public static final class Line {
        public final String site;
        public final String source;
        public final String channel;
        public final String target;
        public final String lastReadout;
        /** when the readout became overdue (last readout + limit), null if not known */
        public final String overdueSince;
        /** NO_READOUT, READOUT_LATE, ROW_LATE */
        public final String reason;
        public final Long limitHours;

        Line(String site, String source, String channel, String target, String lastReadout, String overdueSince,
             String reason, Long limitHours) {
            this.site = site;
            this.source = source;
            this.channel = channel;
            this.target = target;
            this.lastReadout = lastReadout;
            this.overdueSince = overdueSince;
            this.reason = reason;
            this.limitHours = limitHours;
        }
    }

    /** the ids of the data sources of a list answer that have overdue channels */
    public static List<Long> sourcesWithOverdue(JsonNode list) {
        List<Long> result = new ArrayList<>();
        for (JsonNode source : list.path("sources")) {
            if (source.path("channels").path("overdue").asInt(0) > 0 && source.hasNonNull("id")) result.add(source.get("id").asLong());
        }
        return result;
    }

    /**
     * The overdue lines of a data source.
     *
     * @param siteName name of the site the source is listed under
     * @param detail   the answer of {@code GET /web/admin/datasources/{id}}
     * @param noTarget text for a channel without target
     */
    public static List<Line> lines(String siteName, JsonNode detail, String noTarget) {
        List<Line> result = new ArrayList<>();
        String source = detail.path("name").asText("");
        Long limit = detail.hasNonNull("limitHours") ? detail.get("limitHours").asLong() : null;
        for (JsonNode target : detail.path("targets")) {
            if (!target.path("overdue").asBoolean(false)) continue;
            String name = target.path("name").asText("");
            String channelName = target.path("channel").path("name").asText("");
            String channel = channelName.isEmpty() || channelName.equals(name) ? name : name + " (" + channelName + ")";
            List<String> targets = new ArrayList<>();
            for (JsonNode row : target.path("targets")) {
                String rowName = row.hasNonNull("name") ? row.get("name").asText() : "#" + row.path("id").asText();
                String attribute = row.path("attribute").asText("Value");
                targets.add("Value".equals(attribute) ? rowName : rowName + " · " + attribute);
            }
            String lastReadout = target.hasNonNull("lastReadout") ? target.get("lastReadout").asText() : null;
            String reason = target.hasNonNull("overdueReason") ? target.get("overdueReason").asText() : null;
            String since = "READOUT_LATE".equals(reason) ? overdueSince(lastReadout, limit) : null;
            result.add(new Line(siteName, source, channel, targets.isEmpty() ? noTarget : String.join(", ", targets),
                    lastReadout, since, reason, limit));
        }
        return result;
    }

    /**
     * @return the last readout plus the limit as ISO time, null if one of them is missing or the time is not ISO
     */
    public static String overdueSince(String lastReadout, Long limitHours) {
        if (lastReadout == null || limitHours == null) return null;
        try {
            return OffsetDateTime.parse(lastReadout).plusHours(limitHours).toString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * @return an ISO time of the server as "dd.MM.yyyy HH:mm" in the zone, other texts unchanged, "–" for none
     */
    public static String format(String iso, ZoneId zone) {
        if (iso == null || iso.trim().isEmpty()) return "–";
        try {
            return OffsetDateTime.parse(iso.trim()).atZoneSameInstant(zone).format(SHOWN);
        } catch (Exception e) {
            return iso;
        }
    }
}
