/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEStatus.
 * <p>
 * JEStatus is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEStatus is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEStatus. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEStatus is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jestatus;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.alarm.AlarmTable;
import org.jevis.commons.driver.FailedFiles;
import org.jevis.commons.i18n.I18n;
import org.joda.time.DateTime;

import java.util.*;

/**
 * Short section of the status mail: files a parser could not read in the last {@value #DAYS} days. The data collector
 * keeps them at the channel ("Failed Files", {@link FailedFiles}); the web app lists them with download on the data
 * source page.
 */
public class FailedFilesTable extends AlarmTable {
    private static final Logger logger = LogManager.getLogger(FailedFilesTable.class);
    /** the same window as the services page of the web app */
    static final int DAYS = 7;
    /** at most this many lines in the mail */
    static final int MAX_LINES = 30;

    static final class Line {
        final JEVisObject channel;
        final DateTime time;
        final String file;
        final String firstError;

        Line(JEVisObject channel, DateTime time, String file, String firstError) {
            this.channel = channel;
            this.time = time;
            this.file = file;
            this.firstError = firstError;
        }
    }

    private final List<Line> lines;

    public FailedFilesTable(JEVisDataSource ds, JEVisObject entryPoint, DateTime now) {
        super(ds);
        List<Line> found = new ArrayList<>();
        try {
            found = collect(channelsBelow(ds, entryPoint), now);
        } catch (Exception e) {
            logger.error("Could not list the files with parser errors", e);
        }
        lines = found;
        setTableString(lines.isEmpty() ? "" : html());
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    /** the files kept in the last {@value #DAYS} days, newest first */
    static List<Line> collect(Collection<JEVisObject> channels, DateTime now) {
        List<Line> result = new ArrayList<>();
        for (JEVisObject channel : channels) {
            try {
                JEVisAttribute attribute = channel.getAttribute(FailedFiles.ATTRIBUTE);
                if (attribute == null || !attribute.hasSample()) continue;
                for (JEVisSample sample : attribute.getSamples(now.minusDays(DAYS), now)) {
                    String note = sample.getNote();
                    String file = sample.getValueAsString();
                    String firstError = "";
                    if (note != null) {
                        String[] parts = note.split("\n");
                        for (int i = 1; i < parts.length; i++) {
                            /* skip the "part of a delivery" line */
                            if (parts[i].startsWith("Teil einer Lieferung") || parts[i].trim().isEmpty()) continue;
                            firstError = parts[i];
                            break;
                        }
                    }
                    result.add(new Line(channel, sample.getTimestamp(), file, firstError));
                }
            } catch (Exception e) {
                logger.warn("Could not read the files with parser errors of {}", channel.getID(), e);
            }
        }
        result.sort(Comparator.comparing((Line l) -> l.time, Comparator.nullsLast(Comparator.reverseOrder())));
        return result;
    }

    private static List<JEVisObject> channelsBelow(JEVisDataSource ds, JEVisObject entryPoint) throws JEVisException {
        JEVisClass channelClass = ds.getJEVisClass("Channel");
        if (channelClass == null) return Collections.emptyList();
        List<JEVisObject> result = new ArrayList<>();
        for (JEVisObject channel : ds.getObjects(channelClass, true)) {
            if (entryPoint == null || isBelow(channel, entryPoint)) result.add(channel);
        }
        return result;
    }

    static boolean isBelow(JEVisObject object, JEVisObject root) throws JEVisException {
        Set<Long> seen = new HashSet<>();
        for (JEVisObject o = object; o != null && seen.add(o.getID()); ) {
            if (o.getID().equals(root.getID())) return true;
            List<JEVisObject> parents = o.getParents();
            o = parents == null || parents.isEmpty() ? null : parents.get(0);
        }
        return false;
    }

    private String html() {
        StringBuilder sb = new StringBuilder();
        sb.append("<br><br><h2>").append(I18n.getInstance().getString("status.table.title.failedfiles")).append("</h2>");
        sb.append("<p>").append(I18n.getInstance().getString("status.table.failedfiles.hint")).append("</p>");
        sb.append("<table style=\"").append(tableCSS).append("\" border=\"1\" >");
        sb.append("<tr style=\"").append(headerCSS).append("\" >");
        sb.append("<th>").append(I18n.getInstance().getString("status.table.captions.organisation")).append("</th>");
        sb.append("<th>").append(I18n.getInstance().getString("status.table.captions.channel")).append("</th>");
        sb.append("<th>").append(I18n.getInstance().getString("status.table.captions.failedfile")).append("</th>");
        sb.append("<th>").append(I18n.getInstance().getString("status.table.captions.failederror")).append("</th>");
        sb.append("<th>").append(I18n.getInstance().getString("status.table.captions.lasttimestamp")).append("</th>");
        sb.append("</tr>");
        boolean odd = false;
        for (Line line : lines.subList(0, Math.min(MAX_LINES, lines.size()))) {
            String css = rowCss + (odd ? highlight : "");
            odd = !odd;
            sb.append("<tr>");
            cell(sb, css, getParentName(line.channel, getOrganizationClass()));
            cell(sb, css, line.channel.getName() + ":" + line.channel.getID());
            cell(sb, css, line.file);
            cell(sb, css, line.firstError);
            cell(sb, css, line.time != null ? dtf.print(line.time) : "");
            sb.append("</tr>");
        }
        sb.append("</table>");
        if (lines.size() > MAX_LINES) {
            sb.append("<p>").append(I18n.getInstance().getString("status.table.failedfiles.more").replace("{0}", String.valueOf(lines.size() - MAX_LINES))).append("</p>");
        }
        return sb.toString();
    }

    private static void cell(StringBuilder sb, String css, String text) {
        sb.append("<td style=\"").append(css).append("\">").append(escape(text)).append("</td>");
    }

    static String escape(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
