/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.Chart.ChartElements;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisSample;
import org.jevis.commons.alarm.Alarm;
import org.jevis.commons.alarm.AlarmType;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.json.JsonDeltaConfig;
import org.jevis.commons.json.JsonLimitsConfig;
import org.jevis.jeconfig.application.Chart.data.MarkStyle;

import static org.jevis.commons.constants.NoteConstants.Calc.CALC_INFINITE;
import static org.jevis.commons.constants.NoteConstants.Deltas.*;
import static org.jevis.commons.constants.NoteConstants.Differential.COUNTER_OVERFLOW;
import static org.jevis.commons.constants.NoteConstants.Forecast.FORECAST_1;
import static org.jevis.commons.constants.NoteConstants.Forecast.FORECAST_2;
import static org.jevis.commons.constants.NoteConstants.Gap.GAP;
import static org.jevis.commons.constants.NoteConstants.Limits.*;
import static org.jevis.commons.constants.NoteConstants.User.USER_NOTES;
import static org.jevis.commons.constants.NoteConstants.User.USER_VALUE;

public class Note {

    private static final Logger logger = LogManager.getLogger(Note.class);
    private String noteString = null;
    /** the classic labels without the R12 mark label */
    private String baseLabel = null;
    /** R12: marks of the value (split, est, gap, limit, ...) */
    private ValueMarks marks = ValueMarks.NONE;

    /** a note without the R12 marks (rows and widgets show them only when switched on) */
    public Note(JEVisSample sample, JEVisSample noteSample, Alarm alarm) throws JEVisException {
        this(sample, noteSample, alarm, false);
    }

    /**
     * @param showMarks R12: the row shows the marks of estimated values (analysis row key "showEstimated"); without it
     *                  the value gets no "~38%" / "MX" label and no tag, like before the marks
     */
    public Note(JEVisSample sample, JEVisSample noteSample, Alarm alarm, boolean showMarks) throws JEVisException {
        String note = sample.getNote();
        if (note == null) note = "";
        String rawNote = note;

        if (noteSample != null && !note.contains(USER_NOTES)) {
            note += "," + USER_NOTES;
        }

        if (alarm != null) {
            note += "," + alarm.getAlarmType();
        }

        if (note != null) {

            boolean changed = false;
            StringBuilder sb = new StringBuilder();
            int noOfNotes = 0;
            String toolTipString = "";

            if (note.contains(LIMIT_STEP1)) {
                try {
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.limit1"));
                    noOfNotes++;
                    changed = true;

                    try {
                        CleanDataObject cleanDataObject = new CleanDataObject(sample.getAttribute().getObject());
                        JsonLimitsConfig l1Config = cleanDataObject.getLimitsConfig().get(0);
                        toolTipString += "L1 Min: " + l1Config.getMin() + " L1 Max: " + l1Config.getMax();
                    } catch (Exception e) {

                    }
                } catch (Exception e) {
                }
            }

            if (note.contains(LIMIT_DEFAULT) || note.contains(LIMIT_STATIC) || note.contains(LIMIT_AVERAGE)
                    || note.contains(LIMIT_MEDIAN) || note.contains(LIMIT_INTERPOLATION) || note.contains(LIMIT_MIN) || note.contains(LIMIT_MAX)) {
                try {
                    if (noOfNotes > 0) {
                        sb = new StringBuilder();
                        toolTipString += " ";
                    }
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.limit2"));
                    noOfNotes++;
                    changed = true;

                    try {
                        CleanDataObject cleanDataObject = new CleanDataObject(sample.getAttribute().getObject());
                        JsonLimitsConfig l2Config = cleanDataObject.getLimitsConfig().get(1);
                        toolTipString += "L2 Min: " + l2Config.getMin() + " L2 Max: " + l2Config.getMax();
                    } catch (Exception e) {

                    }
                } catch (Exception e) {
                }
            }

            if (note.contains(DELTA_STEP1)) {
                try {
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.delta1"));
                    noOfNotes++;
                    changed = true;

                    try {
                        CleanDataObject cleanDataObject = new CleanDataObject(sample.getAttribute().getObject());
                        JsonDeltaConfig l1Config = cleanDataObject.getDeltaConfig();
                        toolTipString += "D1: " + l1Config.getMin();
                    } catch (Exception e) {

                    }
                } catch (Exception e) {
                }
            }

            if (note.contains(DELTA_DEFAULT) || note.contains(DELTA_STATIC) || note.contains(DELTA_AVERAGE)
                    || note.contains(DELTA_MEDIAN) || note.contains(DELTA_INTERPOLATION) || note.contains(DELTA_MIN) || note.contains(DELTA_MAX)) {
                try {
                    if (noOfNotes > 0) {
                        sb = new StringBuilder();
                        toolTipString += " ";
                    }
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.delta2"));
                    noOfNotes++;
                    changed = true;

                    try {
                        CleanDataObject cleanDataObject = new CleanDataObject(sample.getAttribute().getObject());
                        JsonLimitsConfig l2Config = cleanDataObject.getLimitsConfig().get(1);
                        toolTipString += "D2: " + l2Config.getMax();
                    } catch (Exception e) {

                    }
                } catch (Exception e) {
                }
            }

            if (note.contains(GAP)) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.gap"));
                    noOfNotes++;

                    changed = true;
                } catch (Exception e) {
                }
            }

            if (note.contains(FORECAST_1)) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.forecast1"));
                    noOfNotes++;

                    changed = true;
                } catch (Exception e) {
                }
            }

            if (note.contains(FORECAST_2)) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.forecast2"));
                    noOfNotes++;

                    changed = true;
                } catch (Exception e) {
                }
            }

            if (note.contains(COUNTER_OVERFLOW)) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.counteroverflow"));
                    noOfNotes++;
                    changed = true;
                } catch (Exception e) {
                }
            }

            if (note.contains(CALC_INFINITE)) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.div0"));
                    noOfNotes++;

                    changed = true;

                    toolTipString += I18n.getInstance().getString("plugin.graph.chart.note.div0.long");
                } catch (Exception e) {
                }
            }

            if (note.contains(USER_NOTES)) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append("N");
                    noOfNotes++;

                    changed = true;
                    toolTipString += noteSample.getValueAsString();

                } catch (Exception e) {
                }
            }

            if (note.contains(USER_VALUE)) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append("U");
                    noOfNotes++;

                    changed = true;

                } catch (Exception e) {
                }
            }

            if (note.contains(AlarmType.DYNAMIC.toString())) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.dynamic"));
                    noOfNotes++;

                    changed = true;

                    toolTipString += I18n.getInstance().getString("plugin.alarm.table.translation.dynamic");
                } catch (Exception e) {
                }
            }

            if (note.contains(AlarmType.STATIC.toString())) {
                try {
                    if (noOfNotes > 0) sb.append(", ");
                    sb.append(I18n.getInstance().getString("plugin.graph.chart.note.static"));
                    noOfNotes++;

                    changed = true;

                    toolTipString += I18n.getInstance().getString("plugin.alarm.table.translation.static");
                } catch (Exception e) {
                }
            }


            if (changed) {
                this.baseLabel = sb.toString();
            }
            /* R12: split / aggregated estimated values ("~38%") and meter exchanges ("MX") get a label too */
            this.marks = MarkStyle.marks(rawNote, showMarks);
            this.noteString = MarkStyle.join(", ", baseLabel, showMarks ? MarkStyle.chartLabel(rawNote) : null);
        }
    }

    public String getNoteAsString() {
        return noteString;
    }

    /** R12: the marks of the value ({@link ValueMarks#NONE} when unmarked) */
    public ValueMarks getMarks() {
        return marks;
    }

    /** R12: readable text of the marks in the language of the Control Center, null when unmarked */
    public String getMarkText() {
        return marks.isEmpty() ? null : marks.text(MarkStyle.language());
    }

    /** R12: text of the note column of the chart table: the classic labels plus "geschätzt 38 %" / "estimated 38 %" */
    public String getTableNote() {
        return MarkStyle.join(", ", baseLabel, MarkStyle.tag(marks, MarkStyle.language()));
    }

}
