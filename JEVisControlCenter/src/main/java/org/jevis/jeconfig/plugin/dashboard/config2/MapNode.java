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
import java.util.Locale;

/**
 * Stored block {@code "map"} of the map widget (tender point 06), the same as the web app writes and the server's
 * {@code DashboardReader.map} reads: scope object ({@code objectID}, -1 = all places), zoom (-1 = fit to the markers,
 * else 1..18), centre ({@code lat}/{@code lon}, both or none) and the status colours.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({"objectID", "zoom", "lat", "lon", "showStatus"})
public class MapNode {
    public static final int MIN_ZOOM = 1;
    public static final int MAX_ZOOM = 18;

    private long objectID = -1L;
    private int zoom = -1;
    private Double lat;
    private Double lon;
    private boolean showStatus = true;

    /** @return the scope as stored: a string like the other widget blocks, "-1" = all places */
    @JsonProperty("objectID")
    public String getObjectIDText() {
        return String.valueOf(objectID);
    }

    @JsonProperty("objectID")
    public void setObjectIDText(String objectID) {
        long id;
        try {
            id = objectID == null ? -1L : (long) Double.parseDouble(objectID.trim());
        } catch (NumberFormatException e) {
            id = -1L;
        }
        setObjectID(id);
    }

    /** @return the scope object id, -1 = all places */
    @JsonIgnore
    public long getObjectID() {
        return objectID;
    }

    @JsonIgnore
    public void setObjectID(long objectID) {
        this.objectID = objectID > 0 ? objectID : -1L;
    }

    public int getZoom() {
        return zoom;
    }

    /** a zoom outside 1..18 means automatic (-1) */
    public void setZoom(int zoom) {
        this.zoom = zoom >= MIN_ZOOM && zoom <= MAX_ZOOM ? zoom : -1;
    }

    /** @return the latitude of the centre, null without a valid centre (both or none, as the server reads it) */
    public Double getLat() {
        return hasCentre() ? lat : null;
    }

    public void setLat(Double lat) {
        this.lat = lat;
    }

    public Double getLon() {
        return hasCentre() ? lon : null;
    }

    public void setLon(Double lon) {
        this.lon = lon;
    }

    /** Sets the centre: both valid WGS84 degrees, else none. */
    @JsonIgnore
    public void setCentre(Double lat, Double lon) {
        boolean valid = lat != null && lon != null && Double.isFinite(lat) && Double.isFinite(lon)
                && Math.abs(lat) <= 90d && Math.abs(lon) <= 180d;
        this.lat = valid ? lat : null;
        this.lon = valid ? lon : null;
    }

    @JsonIgnore
    public boolean hasCentre() {
        return lat != null && lon != null && Double.isFinite(lat) && Double.isFinite(lon)
                && Math.abs(lat) <= 90d && Math.abs(lon) <= 180d;
    }

    public boolean isShowStatus() {
        return showStatus;
    }

    public void setShowStatus(boolean showStatus) {
        this.showStatus = showStatus;
    }

    /**
     * @return the address of the embed page below the server base, e.g.
     * {@code /app/embed/map?scope=12&zoom=-1} (without token; it goes into the fragment)
     */
    @JsonIgnore
    public String embedPath() {
        StringBuilder path = new StringBuilder("/app/embed/map?scope=");
        if (objectID > 0) path.append(objectID);
        path.append("&zoom=").append(zoom);
        if (hasCentre()) {
            path.append("&lat=").append(String.format(Locale.ROOT, "%.6f", lat))
                    .append("&lon=").append(String.format(Locale.ROOT, "%.6f", lon));
        }
        if (!showStatus) path.append("&status=false");
        return path.toString();
    }

    /** @return {@code #token=…} for the embed page, empty without token */
    public static String tokenFragment(String token) {
        if (token == null || token.isEmpty()) return "";
        return "#token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
    }
}
