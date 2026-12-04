/**
 * Copyright (C) JEVis contributors
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.data.report;

/**
 *
 * @author broder
 */
public interface ReportAttributes {

    String NAME = "Report";
    String SCHEDULE = "Schedule";
    String TEMPLATE = "Template";
    String LAST_REPORT = "Last Report";
    String LAST_REPORT_PDF = "Last Report PDF";
    /** R04: optional Word template, filled from the computed workbook */
    String TEMPLATE_DOCX = "Template DOCX";
    String LAST_REPORT_DOCX = "Last Report DOCX";
    String ENABLED = "Enabled";
    String START_RECORD = "Start Record";
    String PDF = "PDF";
    String TIMEZONE = "Time Zone";
    String PAGESPDF = "PDF Pages";
}
