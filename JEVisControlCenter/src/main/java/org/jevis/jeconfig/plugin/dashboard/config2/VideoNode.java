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

/**
 * Stored block {@code "video"} of the video widget (tender point 05): the "File" child object of the dashboard holding
 * the video ({@code objectID} a string like the image widget, "-1" = none) and the playback settings.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({"objectID", "autoplay", "loop", "muted", "controls"})
public class VideoNode {
    private String objectID = "-1";
    private boolean autoplay = true;
    private boolean loop = true;
    private boolean muted = true;
    private boolean controls = false;

    @JsonProperty("objectID")
    public String getObjectID() {
        return objectID;
    }

    @JsonProperty("objectID")
    public void setObjectID(String objectID) {
        this.objectID = objectID != null ? objectID : "-1";
    }

    /** @return the file object id, -1 without video */
    @JsonIgnore
    public long getFileObjectID() {
        try {
            return Long.parseLong(objectID.trim());
        } catch (Exception e) {
            return -1L;
        }
    }

    @JsonIgnore
    public void setFileObjectID(long id) {
        this.objectID = String.valueOf(id > 0 ? id : -1L);
    }

    public boolean isAutoplay() {
        return autoplay;
    }

    public void setAutoplay(boolean autoplay) {
        this.autoplay = autoplay;
    }

    public boolean isLoop() {
        return loop;
    }

    public void setLoop(boolean loop) {
        this.loop = loop;
    }

    public boolean isMuted() {
        return muted;
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    public boolean isControls() {
        return controls;
    }

    public void setControls(boolean controls) {
        this.controls = controls;
    }
}
