/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jevis.commons.iso.ActionItem;
import org.jevis.commons.iso.IsoJson;
import org.jevis.commons.regression.RegressionModel;
import org.jevis.commons.savings.MeasureSavings;
import org.jevis.commons.ws.json.JsonFactory;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;

import java.util.*;

/**
 * Measured saving of an action against a baseline (tender point R19 part 3, docs/R19-ALLOCATION-GROUPS-SAVINGS.md 3):
 * the key "Baseline" of the action JSON (validated when written with {@code PUT /actions/items/{id}}, optionally with a
 * Data Note at the start of the measure) and {@code GET /actions/items/{id}/savings}.
 */
final class WebSavings {

    static final String KEY = "Baseline";
    static final String ACTION_NOTE = "action-savings-note";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private WebSavings() {
    }

    // ---------------------------------------------------------------- writing

    /** a validated field: the baseline to store (null = remove the key) and whether a note is wanted */
    static final class Field {
        ObjectNode baseline;
        boolean writeNote;
    }

    /**
     * Checks the field "Baseline" of a PUT: mode MODEL (an Erwartungswert calculation the user can read, optional
     * measured row) or ROW (a readable data row), from yyyy-MM-dd or empty, baselineMonths 1–36. The note id is kept
     * from the stored baseline; {@code writeNote} is not stored.
     */
    static Field validate(WebEdit.Store store, JsonNode value, JsonNode stored) throws Exception {
        Field field = new Field();
        if (value == null || value.isNull()) return field;
        List<String> messages = new ArrayList<>();
        if (!value.isObject()) throw ResourceWebEditIso.invalid(Collections.singletonList("Invalid " + KEY));
        ObjectNode b = MAPPER.createObjectNode();
        String mode = value.path("mode").asText("");
        b.put("mode", mode);
        if (MeasureSavings.MODE_MODEL.equals(mode)) {
            Long model = WebObjects.id(value.get("model"));
            if (model == null || modelOf(store, model) == null) messages.add(KEY + ".model must be a readable regression model (Erwartungswert calculation)");
            else b.put("model", model);
            b.putNull("row");
            Long measured = WebObjects.id(value.get("measured"));
            if (measured != null && !readableRow(store, measured)) messages.add(KEY + ".measured must be a readable data row");
            if (measured != null) b.put("measured", measured);
            else b.putNull("measured");
        } else if (MeasureSavings.MODE_ROW.equals(mode)) {
            Long row = WebObjects.id(value.get("row"));
            if (row == null || !readableRow(store, row)) messages.add(KEY + ".row must be a readable data row");
            else b.put("row", row);
            b.putNull("model");
            b.putNull("measured");
        } else {
            messages.add(KEY + ".mode must be MODEL or ROW");
        }
        JsonNode from = value.get("from");
        if (from == null || from.isNull() || from.asText("").trim().isEmpty()) {
            b.putNull("from");
        } else {
            try {
                b.put("from", LocalDate.parse(from.asText().trim()).toString());
            } catch (Exception e) {
                messages.add(KEY + ".from must be yyyy-MM-dd");
            }
        }
        JsonNode months = value.get("baselineMonths");
        int n = months == null || months.isNull() ? 12 : months.canConvertToInt() && months.isIntegralNumber() ? months.asInt() : -1;
        if (n < MeasureSavings.MIN_BASELINE_MONTHS || n > MeasureSavings.MAX_BASELINE_MONTHS) messages.add(KEY + ".baselineMonths must be 1 to 36");
        b.put("baselineMonths", n);
        JsonNode note = stored != null ? stored.get("note") : null;
        if (note != null && !note.isNull()) b.set("note", note);
        else b.putNull("note");
        if (!messages.isEmpty()) throw ResourceWebEditIso.invalid(messages);
        field.baseline = b;
        field.writeNote = value.path("writeNote").asBoolean(false);
        return field;
    }

    static boolean readableRow(WebEdit.Store store, long id) throws Exception {
        JsonObject o = WebEdit.readable(store, id);
        return o != null && store.classes().withHeirs(WebObjects.CLASS_DATA).contains(o.getJevisClass());
    }

    /** the model of an Erwartungswert calculation the user can read, null otherwise */
    static RegressionModel modelOf(WebEdit.Store store, long calcId) throws Exception {
        JsonObject calc = WebEdit.readable(store, calcId);
        if (calc == null || !WebObjects.CLASS_CALCULATION.equals(calc.getJevisClass())) return null;
        JsonSample sample = store.latest(calcId, RegressionModel.ATTRIBUTE);
        if (sample == null || sample.getValue() == null) return null;
        try {
            RegressionModel model = MAPPER.readValue(sample.getValue(), RegressionModel.class);
            return RegressionModel.ROLE_EXPECTED.equals(model.role) && model.coefficients != null ? model : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** the row the saving is measured on: MODEL the override or the model's target, ROW the row */
    static Long measuredRow(WebEdit.Store store, JsonNode baseline) throws Exception {
        if (MeasureSavings.MODE_ROW.equals(baseline.path("mode").asText())) return WebObjects.id(baseline.get("row"));
        Long measured = WebObjects.id(baseline.get("measured"));
        if (measured != null) return measured;
        Long modelId = WebObjects.id(baseline.get("model"));
        RegressionModel model = modelId != null ? modelOf(store, modelId) : null;
        return model != null ? model.target : null;
    }

    /** the start of the saving: "from", else the done date, else the planned date; [date, done?] */
    static Object[] start(JsonNode baseline, ObjectNode tree, DateTimeZone zone) {
        String from = baseline != null ? baseline.path("from").asText("") : "";
        if (!from.isEmpty()) return new Object[]{LocalDate.parse(from), true};
        DateTime done = IsoJson.parseDate(tree.path("Done Date").asText(null));
        if (done != null) return new Object[]{done.withZone(zone).toLocalDate(), true};
        DateTime planned = IsoJson.parseDate(tree.path("Planned Date").asText(null));
        if (planned != null) return new Object[]{planned.withZone(zone).toLocalDate(), false};
        return new Object[]{null, false};
    }

    /**
     * Writes (or moves) the Data Note "Maßnahme <Nr> <Title> umgesetzt" on the measured row at the start of the saving
     * and stores its id ({@code <notes object>-<ms>}) in the baseline. A foreign note at that time is not overwritten:
     * the note moves one minute later.
     */
    static void writeNote(WebEdit.Store store, ResourceWebEditIso.Plan plan, ObjectNode tree, ObjectNode baseline, String language,
                          String action) throws Exception {
        Long rowId = measuredRow(store, baseline);
        LocalDate from = (LocalDate) start(baseline, tree, plan.zone)[0];
        if (rowId == null || from == null) throw ResourceWebEditIso.invalid(Collections.singletonList(KEY + ": no row or date for the note"));
        ResourceWebNotes.NotesTarget target = ResourceWebNotes.notesTarget(rowId, store.lookup(), store.classes());
        if (target == null) throw ResourceWebEditIso.invalid(Collections.singletonList(KEY + ": the measured row takes no notes"));
        if (!ResourceWebNotes.canAddNote(target, store.rights())) {
            throw new WebEdit.Stop(WebEdit.Reply.forbidden("Not allowed to add notes to the measured row"));
        }
        DateTime timestamp = from.toDateTimeAtStartOfDay(plan.zone);
        String previous = baseline.path("note").asText(null);
        JsonObject oldNotes = previous != null ? ResourceWebEditNotes.notesObject(store, previous) : null;
        long oldMillis = previous != null && previous.contains("-") ? parseMillis(previous) : -1;
        if (oldNotes != null && (oldNotes.getId() != (target.notesObject != null ? target.notesObject.getId() : -1) || oldMillis != timestamp.getMillis())) {
            removeNote(store, oldNotes, oldMillis, plan.zone, action);
        }
        JsonObject notesObject = ResourceWebEditNotes.ensureNotesObject(store, target, action);
        ResourceWebNotes.Note existing = ResourceWebEditNotes.noteAt(store, notesObject.getId(), timestamp.getMillis());
        String ownId = notesObject.getId() + "-" + timestamp.getMillis();
        if (existing != null && !ownId.equals(previous)) timestamp = timestamp.plusMinutes(1);
        String number = String.format("%s %03d", Objects.toString(plan.attribute(ActionItem.PLAN_ATTRIBUTE_PREFIX), "").trim(), tree.path("No").asInt(tree.path("Nr").asInt(0))).trim();
        String title = tree.path("Title").asText("").trim();
        String text = ("de".equals(language) ? "Maßnahme " : "Measure ") + number + (title.isEmpty() ? "" : " " + title)
                + ("de".equals(language) ? " umgesetzt" : " implemented");
        ResourceWebNotes.Note note = ResourceWebEditNotes.writeNote(store, notesObject, target.row, timestamp, text, null, action);
        baseline.put("note", note.notesObject + "-" + note.millis);
    }

    private static long parseMillis(String noteId) {
        try {
            return Long.parseLong(noteId.substring(noteId.indexOf('-') + 1));
        } catch (Exception e) {
            return -1;
        }
    }

    private static void removeNote(WebEdit.Store store, JsonObject notesObject, long millis, DateTimeZone zone, String action) throws Exception {
        if (millis < 0 || !WebEdit.canDeleteNotes(store.rights(), notesObject)) return;
        DateTime ts = new DateTime(millis, zone);
        for (String attribute : Arrays.asList(ResourceWebNotes.ATTRIBUTE_VALUE, ResourceWebNotes.ATTRIBUTE_TAG, ResourceWebNotes.ATTRIBUTE_USER)) {
            WebEdit.deleteSamples(store, notesObject.getId(), attribute, ts, ts, action);
        }
        Long rowId = store.lookup().parent(notesObject.getId());
        JsonObject row = rowId != null ? WebEdit.readable(store, rowId) : null;
        if (row != null) ResourceWebEditNotes.marker(store, row, ts, false, action);
    }

    // ---------------------------------------------------------------- reading

    /** monthly sums (yyyy-MM → Σ Value) of a row's samples in [from, until) in the zone */
    static Map<String, Double> monthly(WebEdit.Store store, long rowId, DateTime from, DateTime until) throws Exception {
        return monthly(store, rowId, from, until, false);
    }

    /**
     * monthly sums; {@code atLeastZero} cuts each step at 0 first (expected rows of models fitted before expected values
     * were cut at 0 in the formula, user decision 2026-12-25)
     */
    static Map<String, Double> monthly(WebEdit.Store store, long rowId, DateTime from, DateTime until, boolean atLeastZero) throws Exception {
        Map<String, Double> sums = new TreeMap<>();
        List<JsonSample> samples = store.samples(rowId, WebObjects.ATTRIBUTE_VALUE, from, until.minusMillis(1), Long.MAX_VALUE);
        if (samples == null) return sums;
        for (JsonSample s : samples) {
            Double v = WebCo2.number(s.getValue());
            if (v == null) continue;
            if (atLeastZero && v < 0) v = 0d;
            DateTime ts = JsonFactory.sampleDTF.parseDateTime(s.getTs()).withZone(from.getZone());
            sums.merge(MeasureSavings.key(ts.toLocalDate()), v, Double::sum);
        }
        return sums;
    }

    /** the period a model was fitted on, [from, to) days; RELATIVE: the period before the fit */
    static LocalDate[] modelPeriod(RegressionModel model) {
        RegressionModel.ModelPeriod p = model.period;
        if (p == null) return null;
        try {
            if (RegressionModel.MODE_FIXED.equals(p.mode) && p.from != null && p.to != null) return new LocalDate[]{LocalDate.parse(p.from), LocalDate.parse(p.to)};
            DateTime fitted = model.fittedAt != null ? DateTime.parse(model.fittedAt) : null;
            if (fitted == null) return null;
            LocalDate to = fitted.toLocalDate();
            LocalDate from = to.minusMonths(p.months != null ? p.months : 0).minusWeeks(p.weeks != null ? p.weeks : 0).minusDays(p.days != null ? p.days : 0);
            return new LocalDate[]{from, to};
        } catch (Exception e) {
            return null;
        }
    }

    /** {@code GET actions/items/{id}/savings?until=} */
    static WebEdit.Reply savings(WebEdit.Store store, long id, String untilText, DateTime now) throws Exception {
        ResourceWebEditIso.Item item = ResourceWebEditIso.item(store, ResourceWebEditIso.Kind.ACTIONS, id);
        if (item == null) return WebEdit.Reply.notFound("Action not found");
        DateTimeZone zone = item.plan.zone;
        LocalDate today = now.withZone(zone).toLocalDate();
        LocalDate until = today;
        if (untilText != null && !untilText.trim().isEmpty()) {
            try {
                until = LocalDate.parse(untilText.trim());
            } catch (Exception e) {
                return WebStoredCalcs.error(400, null, Collections.singletonList("until must be yyyy-MM-dd"));
            }
        }
        Map<String, Object> json = new LinkedHashMap<>();
        JsonNode baseline = item.tree.get(KEY);
        Map<String, Object> planned = new LinkedHashMap<>();
        JsonNode consumption = item.tree.path("Consumption");
        planned.put("diff", consumption.path("Diff").isNumber() ? consumption.path("Diff").asDouble() : null);
        json.put("planned", planned);
        if (baseline == null || baseline.isNull() || !baseline.isObject()) {
            json.put("status", MeasureSavings.NO_BASELINE);
            json.put("months", Collections.emptyList());
            return WebEdit.Reply.ok(json);
        }
        String mode = baseline.path("mode").asText();
        Object[] start = start(baseline, item.tree, zone);
        LocalDate from = (LocalDate) start[0];
        boolean done = (Boolean) start[1];
        json.put("mode", mode);
        json.put("from", from != null ? from.toString() : null);
        json.put("until", until.toString());
        json.put("forecastOnly", !done);
        json.put("note", baseline.get("note"));
        Long measuredId = measuredRow(store, baseline);
        if (measuredId == null || WebEdit.readable(store, measuredId) == null) return WebEdit.Reply.forbidden("The measured row is not readable");
        json.put("measuredRow", measuredId);
        json.put("unit", store.unit(measuredId, WebObjects.ATTRIBUTE_VALUE));
        if (from == null || !done) {
            json.put("status", from == null ? MeasureSavings.NO_BASELINE : MeasureSavings.NOT_STARTED);
            json.put("months", Collections.emptyList());
            return WebEdit.Reply.ok(json);
        }
        DateTime fromTs = from.toDateTimeAtStartOfDay(zone);
        DateTime untilTs = until.plusDays(1).toDateTimeAtStartOfDay(zone);
        Map<String, Double> expected, measured = monthly(store, measuredId, fromTs, untilTs);
        LocalDate[] modelPeriod = null;
        if (MeasureSavings.MODE_MODEL.equals(mode)) {
            Long modelId = WebObjects.id(baseline.get("model"));
            RegressionModel model = modelId != null ? modelOf(store, modelId) : null;
            if (model == null) return WebEdit.Reply.forbidden("The regression model is not readable");
            Long expectedRow = model.outputs.get("expected");
            if (expectedRow == null || WebEdit.readable(store, expectedRow) == null) return WebEdit.Reply.forbidden("The expected row is not readable");
            expected = monthly(store, expectedRow, fromTs, untilTs, true);
            modelPeriod = modelPeriod(model);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", modelId);
            m.put("name", model.name);
            m.put("rSquared", model.rSquared);
            m.put("cvRmse", model.cvRmse);
            Map<String, Object> period = new LinkedHashMap<>();
            period.put("from", modelPeriod != null ? modelPeriod[0].toString() : null);
            period.put("to", modelPeriod != null ? modelPeriod[1].toString() : null);
            m.put("period", period);
            m.put("expectedRow", expectedRow);
            json.put("model", m);
        } else {
            int months = baseline.path("baselineMonths").asInt(12);
            DateTime baseFrom = from.withDayOfMonth(1).minusMonths(months).toDateTimeAtStartOfDay(zone);
            Double base = MeasureSavings.baseline(monthly(store, measuredId, baseFrom, from.withDayOfMonth(1).toDateTimeAtStartOfDay(zone)), from, months);
            json.put("baseline", base);
            if (base == null) {
                json.put("status", MeasureSavings.NO_BASELINE);
                json.put("months", Collections.emptyList());
                return WebEdit.Reply.ok(json);
            }
            expected = MeasureSavings.rowExpected(base, from, until);
        }
        MeasureSavings.Result result = MeasureSavings.compute(expected, measured, from, until, today, modelPeriod);
        json.put("status", result.status);
        List<Map<String, Object>> months = new ArrayList<>();
        for (MeasureSavings.Month m : result.months) {
            Map<String, Object> mj = new LinkedHashMap<>();
            mj.put("month", m.month);
            mj.put("expected", m.expected);
            mj.put("measured", m.measured);
            mj.put("saving", m.saving);
            mj.put("savingPct", m.savingPct);
            mj.put("cumulative", m.cumulative);
            mj.put("status", m.status);
            months.add(mj);
        }
        json.put("months", months);
        Map<String, Object> total = new LinkedHashMap<>();
        total.put("saving", result.saving);
        total.put("savingPct", result.savingPct);
        total.put("days", result.days);
        total.put("perYear", result.perYear);
        json.put("total", total);
        json.put("warnings", result.warnings);
        return WebEdit.Reply.ok(json);
    }
}
