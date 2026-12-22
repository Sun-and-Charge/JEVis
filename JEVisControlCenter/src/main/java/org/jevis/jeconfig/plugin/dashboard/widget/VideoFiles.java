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
package org.jevis.jeconfig.plugin.dashboard.widget;

import java.nio.charset.StandardCharsets;

/**
 * Recognises the video files of the video widget by their content (the same rule as the web service's upload check):
 * MP4 (ISO BMFF {@code ftyp} with an MP4 brand) and WebM (EBML header with DocType webm), at most 50 MB.
 */
public final class VideoFiles {

    public static final int MAX_SIZE = 50 * 1024 * 1024;

    private VideoFiles() {
    }

    /** @return "mp4", "webm" or null for other content */
    public static String type(byte[] b) {
        if (b == null || b.length < 12) return null;
        if (b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            String brand = new String(b, 8, 4, StandardCharsets.ISO_8859_1);
            if (brand.startsWith("mp4") || brand.startsWith("iso") || brand.equals("avc1") || brand.startsWith("M4V")
                    || brand.equals("dash") || brand.equals("mmp4")) {
                return "mp4";
            }
            return null;
        }
        if ((b[0] & 0xff) == 0x1a && (b[1] & 0xff) == 0x45 && (b[2] & 0xff) == 0xdf && (b[3] & 0xff) == 0xa3) {
            String head = new String(b, 0, Math.min(b.length, 64), StandardCharsets.ISO_8859_1);
            return head.contains("webm") ? "webm" : null;
        }
        return null;
    }
}
