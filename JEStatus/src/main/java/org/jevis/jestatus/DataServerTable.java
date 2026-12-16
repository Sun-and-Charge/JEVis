/**
 * Copyright (C) JEVis contributors
 * <p>
 * This file is part of JEStatus.
 * <p>
 * JEStatus is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEStatus is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEStatus. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEStatus is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jestatus;

import org.apache.logging.log4j.LogManager;
import org.jevis.api.*;
import org.jevis.commons.alarm.AlarmTable;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.utils.AlphanumComparator;
import org.joda.time.DateTime;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class DataServerTable extends AlarmTable {
    private static final org.apache.logging.log4j.Logger logger = LogManager.getLogger(DataServerTable.class);
    private final JEVisDataSource ds;
    private final JEVisObject entryPoint;
    private final Long serviceHours;
    private final List<DataServerLine> dataServerLines = new ArrayList<>();

    /** @param serviceHours "Latest reported" of the JEStatus service: the limit of data sources without their own value */
    public DataServerTable(JEVisDataSource ds, JEVisObject entryPoint, Long serviceHours) {
        super(ds);
        this.ds = ds;
        this.entryPoint = entryPoint;
        this.serviceHours = serviceHours;

        try {
            createTableString();
        } catch (Exception e) {
            logger.error("Could not initialize.");
        }
    }

    private void createTableString() throws JEVisException {
        StringBuilder sb = new StringBuilder();
        sb.append("<br>");
        sb.append("<br>");

        sb.append("<h2>").append(I18n.getInstance().getString("status.table.title.dataserver")).append("</h2>");

        /**
         * Start of Table
         */
        sb.append("<table style=\"");
        sb.append(tableCSS);
        sb.append("\" border=\"1\" >");
        sb.append("<tr style=\"");
        sb.append(headerCSS);
        sb.append("\" >");
        sb.append("    <th>").append(I18n.getInstance().getString("status.table.captions.organisation")).append("</th>");
        sb.append("    <th>").append(I18n.getInstance().getString("status.table.captions.building")).append("</th>");
        sb.append("    <th>").append(I18n.getInstance().getString("status.table.captions.channel")).append("</th>");
        sb.append("    <th>").append(I18n.getInstance().getString("status.table.captions.targetdatapoint")).append("</th>");
        sb.append("    <th>").append(I18n.getInstance().getString("status.table.captions.lasttimestamp")).append("</th>");
        sb.append("  </tr>");//border=\"0\"


        /* ReadoutCheck: the same rule as the web app (data sources and services pages) */
        ReadoutScan scan = new ReadoutScan(ds, serviceHours, DateTime.now());
        List<ReadoutScan.Entry> entries = scan.scan(entryPoint);
        getListCheckedData().addAll(scan.getCheckedRows());

        boolean odd = false;
        for (ReadoutScan.Entry entry : entries) {
            DataServerLine dataServerLine = new DataServerLine();
            String css = rowCss;
            if (odd) {
                css += highlight;
            }
            odd = !odd;

            JEVisObject currentChannel = entry.targetObject;
            String name = currentChannel.getName() + ":" + currentChannel.getID().toString();
            dataServerLine.setName(name);
            dataServerLine.setId(currentChannel.getID());
            StringBuilder nameTarget = new StringBuilder();
            for (JEVisObject row : entry.rows) {
                if (nameTarget.length() > 0) nameTarget.append(", ");
                nameTarget.append(row.getName()).append(":").append(row.getID());
            }
            if (!entry.rows.isEmpty()) dataServerLine.setTargetObject(entry.rows.get(0));
            dataServerLine.setNameTarget(nameTarget.toString());

            dataServerLine.getLineString().append("<tr>");
            /**
             * Organisation Column
             */
            dataServerLine.getLineString().append("<td style=\"");
            dataServerLine.getLineString().append(css);
            dataServerLine.getLineString().append("\">");
            String organisationName = getParentName(currentChannel, getOrganizationClass());
            dataServerLine.getLineString().append(organisationName);
            dataServerLine.setOrganizationName(organisationName);
            dataServerLine.getLineString().append("</td>");
            /**
             * Building Column
             */
            dataServerLine.getLineString().append("<td style=\"");
            dataServerLine.getLineString().append(css);
            dataServerLine.getLineString().append("\">");
            String buildingName = getParentName(currentChannel, getBuildingClass());
            dataServerLine.getLineString().append(buildingName);
            dataServerLine.setBuildingName(buildingName);
            dataServerLine.getLineString().append("</td>");
            /**
             * Channel
             */
            dataServerLine.getLineString().append("<td style=\"");
            dataServerLine.getLineString().append(css);
            dataServerLine.getLineString().append("\">");
            dataServerLine.getLineString().append(name);
            dataServerLine.getLineString().append("</td>");
            /**
             * Target Data Point
             */
            dataServerLine.getLineString().append("<td style=\"");
            dataServerLine.getLineString().append(css);
            dataServerLine.getLineString().append("\">");
            dataServerLine.getLineString().append(nameTarget);
            dataServerLine.getLineString().append("</td>");
            /**
             * Last Time Stamp: the newest value of the late row, else the last readout (empty if never read)
             */
            dataServerLine.getLineString().append("<td style=\"");
            dataServerLine.getLineString().append(css);
            dataServerLine.getLineString().append("\">");
            if (entry.lastTimestamp != null) {
                dataServerLine.getLineString().append(dtf.print(entry.lastTimestamp));
                dataServerLine.setLastTimeStamp(entry.lastTimestamp);
            } else {
                dataServerLine.setLastTimeStamp(null);
            }
            dataServerLine.getLineString().append("</td>");

            dataServerLine.getLineString().append("</tr>");

            dataServerLines.add(dataServerLine);
        }

        /* never read first, then the oldest; same time by organisation, building and name */
        AlphanumComparator ac = new AlphanumComparator();
        dataServerLines.sort(Comparator.comparing(DataServerLine::getLastTimeStamp, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing((o1, o2) -> ac.compare(o1.getOrganizationName() + o1.getBuildingName() + o1.getName(),
                        o2.getOrganizationName() + o2.getBuildingName() + o2.getName())));

        for (DataServerLine dataServerLine : dataServerLines) {
            sb.append(dataServerLine.getLineString().toString());
        }

        sb.append("</tr>");
        sb.append("</tr>");
        sb.append("</table>");
        sb.append("<br>");
        sb.append("<br>");

        setTableString(sb.toString());
    }

    public List<DataServerLine> getDataServerLines() {
        return dataServerLines;
    }
}
