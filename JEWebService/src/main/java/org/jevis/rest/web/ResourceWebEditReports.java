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
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.glassfish.jersey.media.multipart.FormDataBodyPart;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.dataprocessing.FixedPeriod;
import org.jevis.commons.report.PeriodMode;
import org.jevis.commons.report.RunNowPeriod;
import org.jevis.commons.report.template.StandardReportTemplate;
import org.jevis.commons.report.template.TemplateCheck;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.commons.ws.json.JsonObject;
import org.jevis.commons.ws.json.JsonSample;
import org.jevis.commons.ws.sql.Config;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.ISODateTimeFormat;

import javax.security.sasl.AuthenticationException;
import java.io.InputStream;
import java.util.*;

/**
 * Tender point 07: the report editor of the web app (docs/REPORT-EDITOR.md, docs/WEB-API.md "Reports"). A "Periodic
 * Report" is edited as general settings, rows ("Datenreihen", one "Report Link" with its "Report Attribute" and
 * "Report Period Configuration" each, written as the Control Center's report wizard writes them), recipients (its
 * "E-Mail Notification", as the alarm notification editor) and template (the generated standard template or an own
 * XLSX, optionally a Word template).
 * <ul>
 *     <li>{@code GET reports/directories}: the report folders the caller may create reports in</li>
 *     <li>{@code POST reports} (in {@link ResourceWebReports}) {@code {directoryId, name}}: a new report</li>
 *     <li>{@code GET|PUT reports/{id}/config}, {@code DELETE reports/{id}?version=}</li>
 *     <li>{@code POST reports/{id}/template} (multipart {@code file}, {@code kind}), {@code DELETE
 *     reports/{id}/template/docx}, {@code POST reports/{id}/template/standard}, {@code GET
 *     reports/{id}/template?kind=}</li>
 * </ul>
 * Rights are the object rights of the caller ({@link WebEdit.Store}); writes are logged with the actions
 * {@code web:report-*}.
 */
@Path("/JEWebService/v1/web")
public class ResourceWebEditReports {

    static final String ACTION_CREATE = "report-create";
    static final String ACTION_SAVE = "report-save";
    static final String ACTION_DELETE = "report-delete";
    static final String ACTION_TEMPLATE = "report-template";

    static final String CLASS_REPORT_DIRECTORY = "Report Directory";
    static final String CLASS_PERIODIC = ResourceWebReports.CLASS_PERIODIC_REPORT;
    static final String CLASS_LINK_DIRECTORY = "Report Link Directory";
    static final String CLASS_LINK = "Report Link";
    static final String CLASS_DATA = "Data";
    static final String CLASS_CLEAN_DATA = "Clean Data";
    /** link kinds JEReport fills by their "Template Name" (not edited here, but known to the template check) */
    static final String[] OTHER_LINK_CLASSES = {"Alarm Link", "Energy Management Link"};
    static final String OTHER_LINK_TEMPLATE_NAME = "Template Name";
    static final String CLASS_ATTRIBUTE = "Report Attribute";
    static final String CLASS_PERIOD_CONFIGURATION = "Report Period Configuration";
    static final String CLASS_EMAIL = ResourceWebEditAlarms.CLASS_EMAIL;
    static final String CLASS_CUSTOM_PERIOD = "Custom Period";

    static final String ATTRIBUTE_ENABLED = "Enabled";
    static final String ATTRIBUTE_SCHEDULE = "Schedule";
    static final String ATTRIBUTE_START_RECORD = "Start Record";
    static final String ATTRIBUTE_TIME_ZONE = "Time Zone";
    static final String ATTRIBUTE_PDF = "PDF";
    static final String ATTRIBUTE_CUSTOM_SCHEDULE = "Custom Schedule Object";
    static final String ATTRIBUTE_TEMPLATE = "Template";
    static final String ATTRIBUTE_TEMPLATE_DOCX = "Template DOCX";
    static final String ATTRIBUTE_RUN_STATUS = ResourceWebReports.ATTRIBUTE_RUN_STATUS;
    static final String ATTRIBUTE_LAST_REPORT = ResourceWebReports.ATTRIBUTE_XLSX;
    static final String ATTRIBUTE_LAST_REPORT_PDF = ResourceWebReports.ATTRIBUTE_PDF;

    static final String LINK_JEVIS_ID = "JEVis ID";
    static final String LINK_OPTIONAL = "Optional";
    static final String LINK_CALCULATION = "Calculation";
    static final String LINK_VARIABLE = "Template Variable Name";
    static final String ATTRIBUTE_NAME = "Attribute Name";
    static final String PERIOD_AGGREGATION = "Aggregation";
    static final String PERIOD_MANIPULATION = "Manipulation";
    static final String PERIOD_PERIOD = "Period";
    static final String PERIOD_FIXED = "Fixed Period";
    static final String PERIOD_OVERRIDE = "Override Schedule";

    /** the report attributes the version is taken from (not the JEReport outputs and not the templates) */
    static final List<String> REPORT_ATTRIBUTES = Collections.unmodifiableList(Arrays.asList(ATTRIBUTE_ENABLED,
            ATTRIBUTE_SCHEDULE, ATTRIBUTE_START_RECORD, ATTRIBUTE_TIME_ZONE, ATTRIBUTE_PDF, ATTRIBUTE_CUSTOM_SCHEDULE));
    static final List<String> LINK_ATTRIBUTES = Collections.unmodifiableList(Arrays.asList(LINK_JEVIS_ID, LINK_OPTIONAL,
            LINK_VARIABLE));
    static final List<String> PERIOD_ATTRIBUTES = Collections.unmodifiableList(Arrays.asList(PERIOD_AGGREGATION,
            PERIOD_MANIPULATION, PERIOD_PERIOD, PERIOD_FIXED));
    /** the notification attributes of the version ("Attachments" is written by JEReport on every run) */
    static final List<String> MAIL_ATTRIBUTES = Collections.unmodifiableList(Arrays.asList(ResourceWebEditAlarms.MAIL_ENABLED,
            ResourceWebEditAlarms.MAIL_RECIPIENTS, ResourceWebEditAlarms.MAIL_USERS, ResourceWebEditAlarms.MAIL_GROUPS,
            ResourceWebEditAlarms.MAIL_CC, ResourceWebEditAlarms.MAIL_BCC, ResourceWebEditAlarms.MAIL_SUBJECT,
            ResourceWebEditAlarms.MAIL_MESSAGE, ResourceWebEditAlarms.MAIL_HTML));

    static final List<String> SCHEDULES = Collections.unmodifiableList(Arrays.asList("DAILY", "WEEKLY", "MONTHLY",
            "QUARTERLY", "YEARLY", "CUSTOM"));
    static final String SCHEDULE_CUSTOM = "CUSTOM";
    static final List<String> AGGREGATIONS = Collections.unmodifiableList(Arrays.asList("NONE", "HOURLY", "DAILY",
            "WEEKLY", "MONTHLY", "QUARTERLY", "YEARLY"));
    static final List<String> MANIPULATIONS = Collections.unmodifiableList(Arrays.asList("NONE", "AVERAGE", "SUM", "MIN",
            "MAX", "MEDIAN", "RUNNING_MEAN", "CENTRIC_RUNNING_MEAN", "SORTED_MIN", "SORTED_MAX", "CUMULATE",
            "GEOMETRIC_MEAN"));
    static final String DEFAULT_ATTRIBUTE = "Value";
    static final String DEFAULT_PERIOD = PeriodMode.CURRENT.name();
    static final String NONE = "NONE";
    static final String KIND_XLSX = "xlsx";
    static final String KIND_DOCX = "docx";
    /** Start Record as JEReport writes it ({@code ReportConfiguration.DATE_FORMAT}) */
    static final String START_RECORD_FORMAT = "yyyy-MM-dd'T'HH:mm:ss.SSSZ";
    static final int MAX_ROWS = 100;
    static final int MAX_TITLE_LENGTH = 100;
    static final int MAX_TEMPLATE_SIZE = 20 * 1024 * 1024;
    static final DateTime FIRST = new DateTime(0L, DateTimeZone.UTC);
    static final DateTime LAST = new DateTime(4102444800000L, DateTimeZone.UTC);

    private static final Object CREATE_LOCK = new Object();
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Logger logger = LogManager.getLogger(ResourceWebEditReports.class);

    // ---------------------------------------------------------------- endpoints

    @GET
    @Path("reports/directories")
    @Produces(MediaType.APPLICATION_JSON)
    public Response directories(@Context HttpHeaders httpHeaders) {
        return WebEdit.run(httpHeaders, "load the report folders", ResourceWebEditReports::directories);
    }

    @GET
    @Path("reports/{id}/config")
    @Produces(MediaType.APPLICATION_JSON)
    public Response config(@Context HttpHeaders httpHeaders, @PathParam("id") long id) {
        return WebEdit.run(httpHeaders, "load the report " + id, store -> config(store, id, DateTime.now()));
    }

    @PUT
    @Path("reports/{id}/config")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response update(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("lang") String lang,
                           String body) {
        String language = WebEdit.language(lang, httpHeaders);
        return WebEdit.run(httpHeaders, "save the report " + id, store -> update(store, id, body, language, DateTime.now()));
    }

    @DELETE
    @Path("reports/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response delete(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("version") String version) {
        return WebEdit.run(httpHeaders, "delete the report " + id, store -> delete(store, id, version));
    }

    @POST
    @Path("reports/{id}/template")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    public Response upload(@Context HttpHeaders httpHeaders, @PathParam("id") long id,
                           @FormDataParam("file") FormDataBodyPart file, @FormDataParam("kind") String kind) {
        return WebEdit.run(httpHeaders, "upload a template of report " + id, store -> {
            String name = file != null && file.getContentDisposition() != null
                    ? ResourceWebEditIso.headerFileName(file.getContentDisposition().getFileName()) : null;
            try (InputStream in = file != null ? file.getValueAs(InputStream.class) : null) {
                byte[] bytes = in != null ? ResourceWebEditIso.read(in, MAX_TEMPLATE_SIZE) : null;
                if (in != null && bytes == null) {
                    return new WebEdit.Reply(413, "The file is larger than " + (MAX_TEMPLATE_SIZE / (1024 * 1024)) + " MB");
                }
                return upload(store, id, kind, name, bytes, DateTime.now());
            }
        });
    }

    @DELETE
    @Path("reports/{id}/template/docx")
    @Produces(MediaType.APPLICATION_JSON)
    public Response deleteDocx(@Context HttpHeaders httpHeaders, @PathParam("id") long id) {
        return WebEdit.run(httpHeaders, "delete the Word template of report " + id, store -> deleteDocx(store, id));
    }

    @POST
    @Path("reports/{id}/template/standard")
    @Produces(MediaType.APPLICATION_JSON)
    public Response standard(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("lang") String lang) {
        String language = WebEdit.language(lang, httpHeaders);
        return WebEdit.run(httpHeaders, "regenerate the template of report " + id,
                store -> standard(store, id, language, DateTime.now()));
    }

    @GET
    @Path("reports/{id}/template")
    public Response download(@Context HttpHeaders httpHeaders, @PathParam("id") long id, @QueryParam("kind") String kind) {
        SQLDataSource ds = null;
        try {
            ds = new SQLDataSource(httpHeaders::getRequestHeader);
            Object result = download(WebEdit.sqlStore(ds), id, kind);
            if (result instanceof WebEdit.Reply) return ((WebEdit.Reply) result).toResponse();
            Download file = (Download) result;
            return Response.ok(file.bytes).type(file.type)
                    .header("Content-Disposition", ResourceWebIso.contentDisposition(file.name, false))
                    .header("X-Content-Type-Options", "nosniff")
                    .header("Cache-Control", "private, no-store")
                    .header("Content-Security-Policy", "default-src 'none'; sandbox").build();
        } catch (AuthenticationException ex) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(ex.getMessage()).build();
        } catch (Exception ex) {
            logger.error("Could not read the template of report {}", id, ex);
            return Response.serverError().build();
        } finally {
            Config.CloseDS(ds);
        }
    }

    // ---------------------------------------------------------------- stored structure

    /** one stored "Report Link" with its attribute and period configuration */
    static final class Link {
        final JsonObject object;
        JsonObject attribute;
        JsonObject period;
        String variable;
        /** the data row of "JEVis ID", null if not set or invalid */
        Long target;
        String attributeName;
        String aggregation;
        String manipulation;
        String periodMode;
        String fixedPeriod;
        boolean optional;
        /** the previous-year companion of a row, null if none (or this is one) */
        Link companion;

        Link(JsonObject object) {
            this.object = object;
        }

        /** the period as the editor shows it: {@code CURRENT}, {@code LAST}, … or {@code <mode>/<fixed period>} */
        String period() {
            return periodText(periodMode, fixedPeriod);
        }
    }

    /** the stored report: links (rows and companions), notification, templates */
    static final class Stored {
        final JsonObject report;
        final List<JsonObject> linkDirectories = new ArrayList<>();
        /** all readable links outside the recycle bin, companions included */
        final List<Link> links = new ArrayList<>();
        /** the rows in template order (companions not listed) */
        final List<Link> rows = new ArrayList<>();
        /** the "E-Mail Notification" children outside the recycle bin */
        final List<JsonObject> notifications = new ArrayList<>();
        /** template names of the other link kinds (Alarm Link, Energy Management Link): known to the template check */
        final Set<String> otherVariables = new HashSet<>();
        /** the single readable notification, else null */
        ResourceWebEditAlarms.Notification notification;
        JsonSample template;
        JsonSample templateDocx;

        Stored(JsonObject report) {
            this.report = report;
        }

        Link row(long linkId) {
            for (Link link : rows) if (link.object.getId() == linkId) return link;
            return null;
        }

        Set<String> variables() {
            Set<String> set = new HashSet<>();
            for (Link link : links) if (link.variable != null) set.add(link.variable);
            set.addAll(otherVariables);
            return set;
        }

        boolean standardTemplate() {
            return template == null || StandardReportTemplate.NOTE.equals(template.getNote());
        }
    }

    static String value(JsonSample sample) {
        return sample != null ? sample.getValue() : null;
    }

    static String periodText(String mode, String fixed) {
        String m = mode != null && !mode.trim().isEmpty() ? mode.trim().toUpperCase(Locale.ROOT) : DEFAULT_PERIOD;
        String f = fixed != null && !fixed.trim().isEmpty() ? fixed.trim().toUpperCase(Locale.ROOT) : NONE;
        boolean withFixed = PeriodMode.FIXED.name().equals(m) || PeriodMode.FIXED_TO_REPORT_END.name().equals(m)
                || PeriodMode.RELATIVE.name().equals(m);
        return withFixed && !NONE.equals(f) ? m + "/" + f : m;
    }

    /** @return {@code {mode, fixed}} of an editor period, null if invalid */
    static String[] parsePeriod(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String[] parts = text.trim().toUpperCase(Locale.ROOT).split("/");
        if (parts.length > 2) return null;
        PeriodMode mode;
        try {
            mode = PeriodMode.valueOf(parts[0]);
        } catch (IllegalArgumentException e) {
            return null;
        }
        boolean withFixed = mode == PeriodMode.FIXED || mode == PeriodMode.FIXED_TO_REPORT_END || mode == PeriodMode.RELATIVE;
        if (parts.length == 1) return withFixed ? null : new String[]{mode.name(), NONE};
        if (!withFixed) return null;
        try {
            FixedPeriod fixed = FixedPeriod.valueOf(parts[1]);
            if (fixed == FixedPeriod.NONE) return null;
            return new String[]{mode.name(), fixed.name()};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** @return the object id of a target text ({@code 123} or {@code 123:Value}), null if none */
    static Long targetId(String text) {
        if (text == null) return null;
        String id = text.split("[;:]")[0].trim();
        try {
            return id.isEmpty() ? null : Long.parseLong(id);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Set<String> withHeirs(WebEdit.Store store, String[] jevisClasses) {
        Set<String> set = new HashSet<>();
        for (String c : jevisClasses) set.addAll(withHeirs(store, c));
        return set;
    }

    private static Set<String> withHeirs(WebEdit.Store store, String jevisClass) {
        Set<String> set = new HashSet<>(store.classes().withHeirs(jevisClass));
        set.add(jevisClass);
        return set;
    }

    /** @return the readable periodic report outside the recycle bin, else null */
    static JsonObject reportObject(WebEdit.Store store, long id) throws Exception {
        JsonObject object = WebEdit.readable(store, id);
        return object != null && withHeirs(store, CLASS_PERIODIC).contains(object.getJevisClass()) ? object : null;
    }

    private static JsonObject firstChild(WebEdit.Store store, long parent, String jevisClass) throws Exception {
        Set<String> classes = withHeirs(store, jevisClass);
        List<JsonObject> children = new ArrayList<>();
        for (JsonObject child : store.lookup().readableChildren(parent)) {
            if (!ResourceWebIso.isDeleted(child) && classes.contains(child.getJevisClass())) children.add(child);
        }
        children.sort(Comparator.comparingLong(JsonObject::getId));
        return children.isEmpty() ? null : children.get(0);
    }

    static Stored stored(WebEdit.Store store, JsonObject report) throws Exception {
        Stored s = new Stored(report);
        ResourceWebModules.Lookup lookup = store.lookup();
        Set<String> linkClasses = withHeirs(store, CLASS_LINK);
        Set<String> directoryClasses = withHeirs(store, CLASS_LINK_DIRECTORY);
        Set<String> mailClasses = withHeirs(store, CLASS_EMAIL);
        List<JsonObject> linkObjects = new ArrayList<>();
        List<JsonObject> otherLinks = new ArrayList<>();
        collectLinks(lookup, report.getId(), linkClasses, directoryClasses, withHeirs(store, OTHER_LINK_CLASSES), linkObjects,
                otherLinks, s.linkDirectories, new HashSet<>(), true);
        for (JsonObject other : otherLinks) {
            String name = trimmed(value(store.latest(other.getId(), OTHER_LINK_TEMPLATE_NAME)));
            if (name != null && !name.isEmpty()) s.otherVariables.add(name);
        }
        s.linkDirectories.sort(Comparator.comparingLong(JsonObject::getId));
        for (JsonObject child : lookup.children(report.getId())) {
            if (!ResourceWebIso.isDeleted(child) && mailClasses.contains(child.getJevisClass())) s.notifications.add(child);
        }
        s.notifications.sort(Comparator.comparingLong(JsonObject::getId));
        if (s.notifications.size() == 1 && lookup.readable(s.notifications.get(0).getId()) != null) {
            s.notification = ResourceWebEditAlarms.notification(store, s.notifications.get(0));
        }
        linkObjects.sort(Comparator.comparingLong(JsonObject::getId));
        for (JsonObject object : linkObjects) s.links.add(link(store, object));
        Map<String, Link> byVariable = new HashMap<>();
        for (Link link : s.links) if (link.variable != null) byVariable.putIfAbsent(link.variable, link);
        Set<Link> companions = new HashSet<>();
        for (Link link : s.links) {
            String v = link.variable;
            if (v == null || !v.endsWith(StandardReportTemplate.PREVIOUS_YEAR_SUFFIX)) continue;
            Link main = byVariable.get(v.substring(0, v.length() - StandardReportTemplate.PREVIOUS_YEAR_SUFFIX.length()));
            if (main != null && main != link && main.companion == null) {
                main.companion = link;
                companions.add(link);
            }
        }
        s.template = store.latest(report.getId(), ATTRIBUTE_TEMPLATE);
        s.templateDocx = store.latest(report.getId(), ATTRIBUTE_TEMPLATE_DOCX);
        List<String> order = new ArrayList<>();
        byte[] xlsx = s.template != null ? store.file(report.getId(), ATTRIBUTE_TEMPLATE, s.template) : null;
        if (xlsx != null) {
            try {
                order = TemplateCheck.variablesInOrder(xlsx);
            } catch (IllegalArgumentException e) {
                logger.debug("Template of report {} not readable", report.getId());
            }
        }
        for (Link link : s.links) if (!companions.contains(link)) s.rows.add(link);
        List<String> templateOrder = order;
        s.rows.sort((a, b) -> {
            int ia = a.variable != null ? templateOrder.indexOf(a.variable) : -1;
            int ib = b.variable != null ? templateOrder.indexOf(b.variable) : -1;
            if (ia >= 0 && ib >= 0 && ia != ib) return Integer.compare(ia, ib);
            if ((ia >= 0) != (ib >= 0)) return ia >= 0 ? -1 : 1;
            int byName = NaturalOrder.compare(String.valueOf(a.variable), String.valueOf(b.variable));
            return byName != 0 ? byName : Long.compare(a.object.getId(), b.object.getId());
        });
        return s;
    }

    private static void collectLinks(ResourceWebModules.Lookup lookup, long parent, Set<String> linkClasses,
                                     Set<String> directoryClasses, Set<String> otherClasses, List<JsonObject> links,
                                     List<JsonObject> others, List<JsonObject> directories, Set<Long> visited, boolean top) {
        if (!visited.add(parent)) return;
        for (JsonObject child : lookup.readableChildren(parent)) {
            if (ResourceWebIso.isDeleted(child)) continue;
            if (linkClasses.contains(child.getJevisClass())) {
                links.add(child);
            } else if (otherClasses.contains(child.getJevisClass())) {
                others.add(child);
            } else if (directoryClasses.contains(child.getJevisClass())) {
                if (top) directories.add(child);
                collectLinks(lookup, child.getId(), linkClasses, directoryClasses, otherClasses, links, others, directories,
                        visited, false);
            }
        }
    }

    static Link link(WebEdit.Store store, JsonObject object) throws Exception {
        Link link = new Link(object);
        long id = object.getId();
        link.variable = trimmed(value(store.latest(id, LINK_VARIABLE)));
        link.target = targetId(value(store.latest(id, LINK_JEVIS_ID)));
        link.optional = ResourceWebAlarms.isTrue(store.latest(id, LINK_OPTIONAL));
        link.attribute = firstChild(store, id, CLASS_ATTRIBUTE);
        if (link.attribute != null) {
            link.attributeName = trimmed(value(store.latest(link.attribute.getId(), ATTRIBUTE_NAME)));
            link.period = firstChild(store, link.attribute.getId(), CLASS_PERIOD_CONFIGURATION);
        }
        if (link.period != null) {
            long p = link.period.getId();
            link.aggregation = trimmed(value(store.latest(p, PERIOD_AGGREGATION)));
            link.manipulation = trimmed(value(store.latest(p, PERIOD_MANIPULATION)));
            link.periodMode = trimmed(value(store.latest(p, PERIOD_PERIOD)));
            link.fixedPeriod = trimmed(value(store.latest(p, PERIOD_FIXED)));
        }
        return link;
    }

    private static String trimmed(String text) {
        return text != null && !text.trim().isEmpty() ? text.trim() : null;
    }

    /** @return the latest sample over the report's settings, its notification and its links */
    static JsonSample versionSample(WebEdit.Store store, Stored s) throws Exception {
        JsonSample latest = ResourceWebEditAlarms.latestOf(store, s.report.getId(), REPORT_ATTRIBUTES, null);
        if (s.notifications.size() == 1) {
            latest = ResourceWebEditAlarms.latestOf(store, s.notifications.get(0).getId(), MAIL_ATTRIBUTES, latest);
        }
        for (Link link : s.links) {
            latest = ResourceWebEditAlarms.latestOf(store, link.object.getId(), LINK_ATTRIBUTES, latest);
            if (link.attribute != null) {
                latest = ResourceWebEditAlarms.latestOf(store, link.attribute.getId(), Collections.singletonList(ATTRIBUTE_NAME), latest);
            }
            if (link.period != null) latest = ResourceWebEditAlarms.latestOf(store, link.period.getId(), PERIOD_ATTRIBUTES, latest);
        }
        return latest;
    }

    // ---------------------------------------------------------------- answers

    /** {@code GET reports/directories}: {@code {directories: [{id, name, path, site}]}} */
    static WebEdit.Reply directories(WebEdit.Store store) throws Exception {
        ResourceWebModules.Lookup lookup = store.lookup();
        Set<String> buildingClasses = store.classes().withHeirs(ResourceWebNavigation.CLASS_BUILDING);
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonObject directory : ResourceWebRegisters.readableOfClasses(lookup, withHeirs(store, CLASS_REPORT_DIRECTORY))) {
            if (!store.rights().canCreate(directory, CLASS_PERIODIC)) continue;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", directory.getId());
            json.put("name", directory.getName());
            json.put("path", ResourceWebNotes.path(directory, lookup, buildingClasses));
            json.put("site", ResourceWebNotes.siteJson(directory, lookup, buildingClasses));
            list.add(json);
        }
        list.sort(ResourceWebReports.order());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("directories", list);
        return WebEdit.Reply.ok(result);
    }

    /** the name a user knows a row by: a "Clean Data" row ("Bereinigte Daten") is named after its data row */
    static String rowName(JsonObject target, ResourceWebModules.Lookup lookup) {
        if (CLASS_CLEAN_DATA.equals(target.getJevisClass())) {
            Long parent = lookup.parent(target.getId());
            JsonObject data = parent != null ? lookup.readable(parent) : null;
            if (data != null && CLASS_DATA.equals(data.getJevisClass())) return data.getName();
        }
        return target.getName();
    }

    /**
     * A data row picked in the editor stands for its cleaned values, as in the Control Center wizard and the existing
     * reports: a "Data" row with a readable "Clean Data" child is stored as that child.
     */
    static JsonObject cleanRow(JsonObject object, ResourceWebModules.Lookup lookup) {
        if (object == null || !CLASS_DATA.equals(object.getJevisClass())) return object;
        List<JsonObject> clean = lookup.readableChildren(object.getId(), Collections.singletonList(CLASS_CLEAN_DATA));
        JsonObject first = null;
        for (JsonObject c : clean) {
            if (ResourceWebIso.isDeleted(c)) continue;
            if (first == null || c.getId() < first.getId()) first = c;
        }
        return first != null ? first : object;
    }

    static Map<String, Object> rowJson(Link link, ResourceWebModules.Lookup lookup, Set<String> buildingClasses) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("linkId", link.object.getId());
        JsonObject target = link.target != null ? lookup.readable(link.target) : null;
        if (target != null && ResourceWebIso.isDeleted(target)) target = null;
        Map<String, Object> object = null;
        if (link.target != null) {
            object = new LinkedHashMap<>();
            object.put("id", link.target);
            object.put("name", target != null ? rowName(target, lookup) : null);
        }
        json.put("object", object);
        json.put("objectName", target != null ? rowName(target, lookup) : null);
        json.put("objectPath", target != null ? ResourceWebNotes.path(target, lookup, buildingClasses) : null);
        json.put("missing", target == null);
        json.put("attribute", link.attributeName != null ? link.attributeName : DEFAULT_ATTRIBUTE);
        json.put("title", link.object.getName());
        json.put("variable", link.variable);
        json.put("aggregation", link.aggregation != null ? link.aggregation.toUpperCase(Locale.ROOT) : NONE);
        json.put("manipulation", link.manipulation != null ? link.manipulation.toUpperCase(Locale.ROOT) : NONE);
        json.put("period", link.period());
        json.put("optional", link.optional);
        json.put("previousYear", link.companion != null);
        return json;
    }

    static Map<String, Object> fileJson(JsonSample sample, DateTimeZone zone) {
        Long millis = sample != null ? ResourceWebNotes.millis(sample.getTs()) : null;
        if (millis == null) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("ts", WebEdit.iso(millis, zone));
        json.put("name", sample.getValue());
        return json;
    }

    /** {@code {standard, xlsx, docx, check: {unknown, unused, error}}} */
    static Map<String, Object> templateJson(WebEdit.Store store, Stored s, DateTimeZone zone) throws Exception {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("standard", s.standardTemplate());
        json.put("xlsx", fileJson(s.template, zone));
        json.put("docx", fileJson(s.templateDocx, zone));
        long id = s.report.getId();
        byte[] xlsx = s.template != null ? store.file(id, ATTRIBUTE_TEMPLATE, s.template) : null;
        byte[] docx = s.templateDocx != null ? store.file(id, ATTRIBUTE_TEMPLATE_DOCX, s.templateDocx) : null;
        Map<String, Object> check = null;
        if (xlsx != null || docx != null) {
            TemplateCheck.Result result = TemplateCheck.check(xlsx, docx, s.variables());
            check = new LinkedHashMap<>();
            check.put("unknown", result.unknown);
            check.put("unused", xlsx != null ? result.unused : Collections.emptyList());
            check.put("error", result.error);
        }
        json.put("check", check);
        return json;
    }

    static Map<String, Object> recipientsJson(ResourceWebReadingRounds.Session context, ResourceWebEditAlarms.Notification n)
            throws Exception {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("enabled", n != null && ResourceWebAlarms.isTrue(n.enabled));
        json.put("addresses", n != null ? ResourceWebEditAlarms.addresses(n.recipients) : Collections.emptyList());
        json.put("cc", n != null ? ResourceWebEditAlarms.addresses(n.cc) : Collections.emptyList());
        json.put("bcc", n != null ? ResourceWebEditAlarms.addresses(n.bcc) : Collections.emptyList());
        json.put("users", people(context, n != null ? ResourceWebEditAlarms.recipientIds(n.users) : Collections.emptyList()));
        json.put("groups", people(context, n != null ? ResourceWebEditAlarms.recipientIds(n.groups) : Collections.emptyList()));
        json.put("subject", n != null && n.subject != null ? n.subject : "");
        json.put("message", n != null && n.message != null ? n.message : "");
        json.put("canWrite", n == null ? null : context.rights.canWrite(n.object));
        return json;
    }

    private static List<Map<String, Object>> people(ResourceWebReadingRounds.Session context, List<Long> ids) throws Exception {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Long id : ids) {
            Map<String, Object> person = ResourceWebReadingRounds.person(context, id);
            if (person == null) continue;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", person.get("id"));
            json.put("name", person.get("name"));
            list.add(json);
        }
        return list;
    }

    static DateTimeZone zone(WebEdit.Store store, JsonObject report) throws Exception {
        String zone = trimmed(value(store.latest(report.getId(), ATTRIBUTE_TIME_ZONE)));
        if (zone != null) {
            try {
                return DateTimeZone.forID(zone);
            } catch (IllegalArgumentException e) {
                logger.debug("Unknown time zone {} of report {}", zone, report.getId());
            }
        }
        return store.workDay(report).zone;
    }

    /** the stored Start Record in the zone, null if none or invalid */
    static DateTime startRecord(WebEdit.Store store, long id, DateTimeZone zone) throws Exception {
        String text = trimmed(value(store.latest(id, ATTRIBUTE_START_RECORD)));
        if (text == null) return null;
        try {
            return ISODateTimeFormat.dateTimeParser().withOffsetParsed().parseDateTime(text).withZone(zone);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** {@code GET reports/{id}/config} */
    static Map<String, Object> configJson(WebEdit.Store store, JsonObject report, DateTime now) throws Exception {
        Stored s = stored(store, report);
        ResourceWebReadingRounds.Session context = new ResourceWebReadingRounds.Session(store, now);
        ResourceWebModules.Lookup lookup = store.lookup();
        Set<String> buildingClasses = store.classes().withHeirs(ResourceWebNavigation.CLASS_BUILDING);
        long id = report.getId();
        DateTimeZone zone = zone(store, report);

        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", id);
        json.put("name", report.getName());
        json.put("version", ResourceWebEditAnalysis.version(versionSample(store, s)));
        json.put("canWrite", store.rights().canWrite(report));
        json.put("canDelete", store.rights().canDelete(report));
        json.put("path", ResourceWebNotes.path(report, lookup, buildingClasses));
        json.put("site", ResourceWebNotes.siteJson(report, lookup, buildingClasses));

        Map<String, Object> general = new LinkedHashMap<>();
        general.put("enabled", ResourceWebAlarms.isTrue(store.latest(id, ATTRIBUTE_ENABLED)));
        String schedule = trimmed(value(store.latest(id, ATTRIBUTE_SCHEDULE)));
        general.put("schedule", schedule != null ? schedule.toUpperCase(Locale.ROOT) : null);
        DateTime startRecord = startRecord(store, id, zone);
        general.put("startRecord", startRecord != null ? ISODateTimeFormat.dateTime().print(startRecord) : null);
        general.put("timeZone", zone.getID());
        general.put("pdf", ResourceWebAlarms.isTrue(store.latest(id, ATTRIBUTE_PDF)));
        Long custom = targetId(value(store.latest(id, ATTRIBUTE_CUSTOM_SCHEDULE)));
        Map<String, Object> customJson = null;
        if (custom != null) {
            JsonObject customObject = WebEdit.readable(store, custom);
            customJson = new LinkedHashMap<>();
            customJson.put("id", custom);
            customJson.put("name", customObject != null ? customObject.getName() : null);
        }
        general.put("customSchedule", customJson);
        json.put("general", general);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Link link : s.rows) rows.add(rowJson(link, lookup, buildingClasses));
        json.put("rows", rows);
        json.put("recipients", s.notifications.size() > 1 || (s.notifications.size() == 1 && s.notification == null)
                ? null : recipientsJson(context, s.notification));
        json.put("multipleNotifications", s.notifications.size() > 1);
        json.put("template", templateJson(store, s, zone));
        json.put("status", ResourceWebReports.runStatus(value(store.latest(id, ATTRIBUTE_RUN_STATUS))));
        JsonSample last = store.latest(id, ATTRIBUTE_LAST_REPORT_PDF);
        if (last == null) last = store.latest(id, ATTRIBUTE_LAST_REPORT);
        Long lastMillis = last != null ? ResourceWebNotes.millis(last.getTs()) : null;
        json.put("lastReport", lastMillis != null ? Collections.singletonMap("ts", WebEdit.iso(lastMillis, zone)) : null);
        json.put("runNow", runNowPeriod(schedule, startRecord, now.withZone(zone)));
        json.put("people", ResourceWebEditAlarms.peopleOptions(store, lookup));
        return json;
    }

    /** the period "Jetzt ausführen" renders ({@code {start, end}}), null if the report cannot be run now */
    static Map<String, Object> runNowPeriod(String schedule, DateTime startRecord, DateTime now) {
        String s = schedule != null ? schedule.toUpperCase(Locale.ROOT) : null;
        DateTime start = RunNowPeriod.lastCompleteStart(s, startRecord, now);
        if (start == null) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("start", ISODateTimeFormat.dateTime().print(start));
        json.put("end", ISODateTimeFormat.dateTime().print(RunNowPeriod.step(start, s, 1)));
        return json;
    }

    static WebEdit.Reply config(WebEdit.Store store, long id, DateTime now) throws Exception {
        JsonObject report = reportObject(store, id);
        if (report == null) return WebEdit.Reply.notFound("Report not found");
        return WebEdit.Reply.ok(configJson(store, report, now));
    }

    // ---------------------------------------------------------------- input

    /** a row of a PUT */
    static final class RowChange {
        Long linkId;
        long target;
        String attribute;
        String title;
        String aggregation;
        String manipulation;
        String[] period;
        boolean optional;
        boolean previousYear;
        /** the stored link (null for a new row) */
        Link stored;
        /** the variable (stored or generated) */
        String variable;
    }

    static final class GeneralChange {
        Boolean enabled;
        String schedule;
        /** the id, 0 to clear, null if not sent */
        Long customSchedule;
        DateTime startRecord;
        String timeZone;
        Boolean pdf;
    }

    private static Boolean optionalBoolean(JsonNode json, String field, String prefix, List<String> messages) {
        JsonNode node = json.get(field);
        if (node == null || node.isNull()) return null;
        if (!node.isBoolean()) {
            messages.add(prefix + "invalid " + field);
            return null;
        }
        return node.asBoolean();
    }

    private static String optionalText(JsonNode json, String field, String prefix, List<String> messages) {
        JsonNode node = json.get(field);
        if (node == null || node.isNull()) return null;
        if (!node.isTextual()) {
            messages.add(prefix + "invalid " + field);
            return null;
        }
        return node.asText().trim();
    }

    static GeneralChange general(WebEdit.Store store, JsonNode json, JsonObject report, List<String> messages) throws Exception {
        GeneralChange change = new GeneralChange();
        String p = "general: ";
        change.enabled = optionalBoolean(json, "enabled", p, messages);
        change.pdf = optionalBoolean(json, "pdf", p, messages);
        String schedule = optionalText(json, "schedule", p, messages);
        if (schedule != null) {
            schedule = schedule.toUpperCase(Locale.ROOT);
            if (!SCHEDULES.contains(schedule)) messages.add(p + "schedule: one of " + String.join(", ", SCHEDULES) + " expected");
            else change.schedule = schedule;
        }
        JsonNode custom = json.get("customSchedule");
        if (custom != null) {
            JsonNode idNode = custom.isObject() ? custom.get("id") : custom;
            if (idNode == null || idNode.isNull()) {
                change.customSchedule = 0L;
            } else if (!idNode.isIntegralNumber() || !idNode.canConvertToLong()) {
                messages.add(p + "invalid customSchedule");
            } else {
                Long stored = targetId(value(store.latest(report.getId(), ATTRIBUTE_CUSTOM_SCHEDULE)));
                JsonObject object = WebEdit.readable(store, idNode.asLong());
                if (!Objects.equals(stored, idNode.asLong())
                        && (object == null || !withHeirs(store, CLASS_CUSTOM_PERIOD).contains(object.getJevisClass()))) {
                    messages.add(p + "customSchedule: a readable " + CLASS_CUSTOM_PERIOD + " expected");
                } else {
                    change.customSchedule = idNode.asLong();
                }
            }
        }
        String zone = optionalText(json, "timeZone", p, messages);
        if (zone != null && !zone.isEmpty()) {
            try {
                change.timeZone = DateTimeZone.forID(zone).getID();
            } catch (IllegalArgumentException e) {
                messages.add(p + "invalid timeZone");
            }
        }
        String start = optionalText(json, "startRecord", p, messages);
        if (start != null && !start.isEmpty()) {
            DateTimeZone z = change.timeZone != null ? DateTimeZone.forID(change.timeZone) : zone(store, report);
            try {
                change.startRecord = new DateTime(start, z).withZone(z);
            } catch (IllegalArgumentException e) {
                messages.add(p + "invalid startRecord");
            }
        }
        String effectiveSchedule = change.schedule != null ? change.schedule
                : trimmed(value(store.latest(report.getId(), ATTRIBUTE_SCHEDULE)));
        if (SCHEDULE_CUSTOM.equalsIgnoreCase(String.valueOf(effectiveSchedule))) {
            Long effectiveCustom = change.customSchedule != null ? change.customSchedule
                    : targetId(value(store.latest(report.getId(), ATTRIBUTE_CUSTOM_SCHEDULE)));
            if (effectiveCustom == null || effectiveCustom == 0L) messages.add(p + "schedule CUSTOM needs a customSchedule");
        }
        return change;
    }

    /**
     * @return the rows sent, in order; problems are added to the messages
     */
    static List<RowChange> rows(WebEdit.Store store, JsonNode node, Stored s, List<String> messages) throws Exception {
        if (!node.isArray()) {
            messages.add("rows: array expected");
            return null;
        }
        if (node.size() > MAX_ROWS) {
            messages.add("rows: at most " + MAX_ROWS + " rows");
            return null;
        }
        ResourceWebModules.Lookup lookup = store.lookup();
        Set<String> rowClasses = new HashSet<>(ResourceWebEditAnalysis.ROW_CLASSES);
        List<RowChange> list = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        int n = 0;
        for (JsonNode entry : node) {
            n++;
            String p = "rows[" + n + "]: ";
            if (!entry.isObject()) {
                messages.add(p + "object expected");
                continue;
            }
            RowChange row = new RowChange();
            JsonNode linkNode = entry.get("linkId");
            if (linkNode != null && !linkNode.isNull()) {
                if (!linkNode.isIntegralNumber() || !linkNode.canConvertToLong()) {
                    messages.add(p + "invalid linkId");
                    continue;
                }
                row.linkId = linkNode.asLong();
                row.stored = s.row(row.linkId);
                if (row.stored == null) {
                    messages.add(p + "linkId " + row.linkId + " is no row of this report");
                    continue;
                }
                if (!seen.add(row.linkId)) {
                    messages.add(p + "linkId " + row.linkId + " is listed twice");
                    continue;
                }
                row.variable = row.stored.variable;
            }
            JsonNode objectNode = entry.get("object");
            if (objectNode != null && objectNode.isObject()) objectNode = objectNode.get("id");
            if (objectNode == null || !objectNode.isIntegralNumber() || !objectNode.canConvertToLong()) {
                messages.add(p + "object (id of a data row) expected");
                continue;
            }
            long objectId = objectNode.asLong();
            if (row.stored != null && row.stored.target != null && row.stored.target == objectId) {
                row.target = objectId;
            } else {
                JsonObject object = WebEdit.readable(store, objectId);
                if (object != null && WebObjects.CLASS_LINK.equals(object.getJevisClass())) {
                    /* tender point 15: a link in the row picker stands for its target */
                    object = ResourceWebEditAnalysis.linkTarget(lookup, object);
                }
                if (object == null || !rowClasses.contains(object.getJevisClass())) {
                    messages.add(p + "object " + objectId + " is no readable data row");
                    continue;
                }
                object = cleanRow(object, lookup);
                row.target = object.getId();
            }
            String attribute = optionalText(entry, "attribute", p, messages);
            row.attribute = attribute == null || attribute.isEmpty() ? DEFAULT_ATTRIBUTE : attribute;
            if (row.attribute.contains(";") || row.attribute.contains(":") || row.attribute.length() > 100) {
                messages.add(p + "invalid attribute");
            }
            String title = optionalText(entry, "title", p, messages);
            if (title == null || title.isEmpty()) {
                JsonObject target = lookup.readable(row.target);
                title = target != null ? rowName(target, lookup) : row.stored != null ? row.stored.object.getName() : null;
            }
            if (title == null || title.isEmpty()) {
                messages.add(p + "title missing");
            } else if (title.length() > MAX_TITLE_LENGTH) {
                messages.add(p + "title longer than " + MAX_TITLE_LENGTH + " characters");
            } else {
                for (int i = 0; i < title.length(); i++) {
                    if (Character.isISOControl(title.charAt(i))) {
                        messages.add(p + "invalid characters in title");
                        break;
                    }
                }
            }
            row.title = title;
            row.aggregation = choice(entry, "aggregation", AGGREGATIONS, row.stored != null ? row.stored.aggregation : null, p, messages);
            row.manipulation = choice(entry, "manipulation", MANIPULATIONS, row.stored != null ? row.stored.manipulation : null, p, messages);
            String period = optionalText(entry, "period", p, messages);
            if (period == null || period.isEmpty()) {
                row.period = new String[]{DEFAULT_PERIOD, NONE};
            } else {
                row.period = parsePeriod(period);
                if (row.period == null) {
                    messages.add(p + "invalid period " + period + " (CURRENT, LAST, ALL or FIXED|FIXED_TO_REPORT_END|RELATIVE/<fixed period>)");
                }
            }
            Boolean optional = optionalBoolean(entry, "optional", p, messages);
            row.optional = optional != null && optional;
            Boolean previous = optionalBoolean(entry, "previousYear", p, messages);
            row.previousYear = previous != null && previous;
            list.add(row);
        }
        return list;
    }

    /** an upper-case value of the list, or the stored value unchanged; NONE if not sent */
    private static String choice(JsonNode entry, String field, List<String> allowed, String stored, String p,
                                 List<String> messages) {
        String value = optionalText(entry, field, p, messages);
        if (value == null || value.isEmpty()) return NONE;
        String upper = value.toUpperCase(Locale.ROOT);
        if (allowed.contains(upper)) return upper;
        if (stored != null && stored.equalsIgnoreCase(value)) return stored;
        messages.add(p + field + ": one of " + String.join(", ", allowed) + " expected");
        return NONE;
    }

    /**
     * Gives the new rows the next free variables {@code r<n>} (not used by any link of the report, its companion
     * {@code r<n>_vj} neither)
     */
    static void assignVariables(List<RowChange> rows, Stored s) {
        Set<String> used = s.variables();
        for (RowChange row : rows) if (row.variable != null) used.add(row.variable);
        int n = 1;
        for (RowChange row : rows) {
            if (row.variable != null) continue;
            while (used.contains("r" + n) || used.contains("r" + n + StandardReportTemplate.PREVIOUS_YEAR_SUFFIX)) n++;
            row.variable = "r" + n;
            used.add(row.variable);
        }
    }

    // ---------------------------------------------------------------- writing

    private static void write(WebEdit.Store store, JsonObject object, String attribute, int fallback, String value,
                              DateTime now, String action) throws Exception {
        WebEdit.writeSample(store, object.getId(), attribute, WebEdit.primitiveType(store, object, attribute, fallback),
                WebEdit.sample(now, value, null), action);
    }

    /** writes the text if it differs from the latest value */
    private static void writeText(WebEdit.Store store, JsonObject object, String attribute, String text, DateTime now,
                                  String action) throws Exception {
        if (text == null) return;
        JsonSample latest = store.latest(object.getId(), attribute);
        if (latest == null || !Objects.equals(latest.getValue(), text)) {
            write(store, object, attribute, JEVisConstants.PrimitiveType.STRING, text, now, action);
        }
    }

    private static void writeBoolean(WebEdit.Store store, JsonObject object, String attribute, Boolean value, DateTime now,
                                     String action) throws Exception {
        if (value == null) return;
        JsonSample latest = store.latest(object.getId(), attribute);
        if (latest == null || ResourceWebAlarms.isTrue(latest) != value) {
            write(store, object, attribute, JEVisConstants.PrimitiveType.BOOLEAN, String.valueOf(value), now, action);
        }
    }

    static String startRecordText(DateTime time) {
        return DateTimeFormat.forPattern(START_RECORD_FORMAT).print(time);
    }

    private static JsonObject create(WebEdit.Store store, String name, String jevisClass, long parent, String action)
            throws Exception {
        JsonObject object = store.createObject(name, jevisClass, parent);
        store.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), action));
        store.lookup().addReadable(object, parent);
        return object;
    }

    private static void rename(WebEdit.Store store, JsonObject object, String name, String action) throws Exception {
        if (name == null || name.equals(object.getName())) return;
        store.rename(object, name);
        store.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, WebEdit.objectLog(object.getId(), name, action));
        object.setName(name);
    }

    private static void recycle(WebEdit.Store store, JsonObject object, String action) throws Exception {
        store.recycle(object);
        store.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), action));
    }

    static String attributeObjectName(String language) {
        return "de".equals(language) ? "Berichtsattribut" : "Report Attribute";
    }

    static String periodObjectName(String language) {
        return "de".equals(language) ? "Berichts Perioden Konfiguration" : "Report Period Configuration";
    }

    static String linkDirectoryName(String language) {
        return "de".equals(language) ? "Berichtsverknüpfungs Ordner" : "Report Link Directory";
    }

    static String notificationName(String language) {
        return "de".equals(language) ? "E-Mail Benachrichtigung" : "E-Mail Notification";
    }

    static String companionTitle(String title, String language) {
        return title + ("de".equals(language) ? " (Vorjahr)" : " (previous year)");
    }

    /** the values of one link to write */
    static final class LinkValues {
        String title;
        String variable;
        long target;
        String attribute;
        String aggregation;
        String manipulation;
        String periodMode;
        String fixedPeriod;
        boolean optional;
    }

    static LinkValues values(RowChange row) {
        LinkValues v = new LinkValues();
        v.title = row.title;
        v.variable = row.variable;
        v.target = row.target;
        v.attribute = row.attribute;
        v.aggregation = row.aggregation;
        v.manipulation = row.manipulation;
        v.periodMode = row.period[0];
        v.fixedPeriod = row.period[1];
        v.optional = row.optional;
        return v;
    }

    /** the previous-year companion of a row: same data, period RELATIVE / YEAR, optional */
    static LinkValues companionValues(RowChange row, String language) {
        LinkValues v = values(row);
        v.title = companionTitle(row.title, language);
        v.variable = row.variable + StandardReportTemplate.PREVIOUS_YEAR_SUFFIX;
        v.periodMode = PeriodMode.RELATIVE.name();
        v.fixedPeriod = FixedPeriod.YEAR.name();
        v.optional = true;
        return v;
    }

    /** creates a link with its attribute and period configuration (as the Control Center's report wizard) */
    static Link createLink(WebEdit.Store store, long directory, LinkValues v, String language, DateTime now,
                           String action) throws Exception {
        Link link = new Link(create(store, v.title, CLASS_LINK, directory, action));
        writeLink(store, link, v, language, now, action);
        return link;
    }

    /** writes the changed values of a link, creating a missing attribute or period configuration */
    static void writeLink(WebEdit.Store store, Link link, LinkValues v, String language, DateTime now, String action)
            throws Exception {
        rename(store, link.object, v.title, action);
        if (link.target == null || link.target != v.target) {
            write(store, link.object, LINK_JEVIS_ID, JEVisConstants.PrimitiveType.STRING, String.valueOf(v.target), now, action);
            link.target = v.target;
        }
        writeBoolean(store, link.object, LINK_OPTIONAL, v.optional, now, action);
        if (store.latest(link.object.getId(), LINK_CALCULATION) == null) {
            writeBoolean(store, link.object, LINK_CALCULATION, false, now, action);
        }
        writeText(store, link.object, LINK_VARIABLE, v.variable, now, action);
        if (link.attribute == null) {
            link.attribute = create(store, attributeObjectName(language), CLASS_ATTRIBUTE, link.object.getId(), action);
        }
        writeText(store, link.attribute, ATTRIBUTE_NAME, v.attribute, now, action);
        if (link.period == null) {
            link.period = create(store, periodObjectName(language), CLASS_PERIOD_CONFIGURATION, link.attribute.getId(), action);
        }
        writeText(store, link.period, PERIOD_AGGREGATION, v.aggregation, now, action);
        writeText(store, link.period, PERIOD_MANIPULATION, v.manipulation, now, action);
        writeText(store, link.period, PERIOD_PERIOD, v.periodMode, now, action);
        writeText(store, link.period, PERIOD_FIXED, v.fixedPeriod, now, action);
        /* JEReport reads "Override Schedule" for RELATIVE periods and fails without a value */
        if (store.latest(link.period.getId(), PERIOD_OVERRIDE) == null) {
            writeText(store, link.period, PERIOD_OVERRIDE, NONE, now, action);
        }
    }

    /** the rows of the template in order */
    static List<StandardReportTemplate.Row> templateRows(List<RowChange> rows) {
        List<StandardReportTemplate.Row> list = new ArrayList<>();
        for (RowChange row : rows) {
            list.add(new StandardReportTemplate.Row(row.variable, row.title,
                    row.previousYear ? row.variable + StandardReportTemplate.PREVIOUS_YEAR_SUFFIX : null));
        }
        return list;
    }

    static List<StandardReportTemplate.Row> templateRows(Stored s) {
        List<StandardReportTemplate.Row> list = new ArrayList<>();
        for (Link link : s.rows) {
            if (link.variable == null) continue;
            list.add(new StandardReportTemplate.Row(link.variable, link.object.getName(),
                    link.companion != null ? link.companion.variable : null));
        }
        return list;
    }

    static String fileName(String reportName, String extension) {
        String name = String.valueOf(reportName).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replace("..", ".").trim();
        if (name.isEmpty()) name = "Bericht";
        if (name.length() > 100) name = name.substring(0, 100);
        return name + "." + extension;
    }

    /** writes the generated standard template with the note {@link StandardReportTemplate#NOTE} */
    static void writeStandardTemplate(WebEdit.Store store, JsonObject report, List<StandardReportTemplate.Row> rows,
                                      String language, DateTime now, String action) throws Exception {
        byte[] xlsx = StandardReportTemplate.build(report.getName(), rows, "de".equals(language) ? Locale.GERMAN : Locale.ENGLISH);
        int count = store.writeFile(report.getId(), ATTRIBUTE_TEMPLATE, now.withMillisOfSecond(0),
                fileName(report.getName(), KIND_XLSX), xlsx, StandardReportTemplate.NOTE);
        store.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(report.getId(), ATTRIBUTE_TEMPLATE, count, action));
    }

    // ---------------------------------------------------------------- create

    /**
     * {@code POST reports} {@code {directoryId, name}}: a "Periodic Report" (Enabled false, Schedule MONTHLY, Start
     * Record = first day of the current month in the site zone, Time Zone of the site, PDF true) with its "Report
     * Link Directory", a disabled "E-Mail Notification" and the standard template; 409 when the name exists.
     */
    static WebEdit.Reply create(WebEdit.Store store, String body, String language, DateTime now) throws Exception {
        JsonNode json = WebEdit.body(body);
        List<String> messages = new ArrayList<>();
        JsonNode directoryNode = json.get("directoryId");
        JsonObject directory = null;
        if (directoryNode == null || directoryNode.isNull()) {
            messages.add("Missing directoryId");
        } else if (!directoryNode.isIntegralNumber() || !directoryNode.canConvertToLong()) {
            messages.add("Invalid directoryId");
        } else {
            directory = WebEdit.readable(store, directoryNode.asLong());
            if (directory == null) return WebEdit.Reply.notFound("Report folder not found");
            if (!withHeirs(store, CLASS_REPORT_DIRECTORY).contains(directory.getJevisClass())) {
                messages.add("directoryId: a " + CLASS_REPORT_DIRECTORY + " expected");
            }
        }
        String name = ResourceWebEditAnalysis.name(json, messages, true);
        if (!messages.isEmpty()) throw ResourceWebEditIso.invalid(messages);
        if (!store.rights().canCreate(directory, CLASS_PERIODIC)) {
            return WebEdit.Reply.forbidden("Not allowed to create a report here");
        }
        DateTimeZone zone = store.workDay(directory).zone;
        DateTime start = now.withZone(zone).withDayOfMonth(1).withTimeAtStartOfDay();
        JsonObject report;
        synchronized (CREATE_LOCK) {
            List<String> unique = new ArrayList<>();
            ResourceWebEditContracts.checkUnique(store.lookup(), directory.getId(), name, null, unique);
            if (!unique.isEmpty()) return WebEdit.Reply.conflict("A report named \"" + name + "\" already exists in this folder");
            report = create(store, name, CLASS_PERIODIC, directory.getId(), ACTION_CREATE);
            List<JsonObject> created = new ArrayList<>();
            try {
                writeBoolean(store, report, ATTRIBUTE_ENABLED, false, now, ACTION_CREATE);
                write(store, report, ATTRIBUTE_SCHEDULE, JEVisConstants.PrimitiveType.STRING, "MONTHLY", now, ACTION_CREATE);
                write(store, report, ATTRIBUTE_START_RECORD, JEVisConstants.PrimitiveType.STRING, startRecordText(start), now, ACTION_CREATE);
                write(store, report, ATTRIBUTE_TIME_ZONE, JEVisConstants.PrimitiveType.STRING, zone.getID(), now, ACTION_CREATE);
                writeBoolean(store, report, ATTRIBUTE_PDF, true, now, ACTION_CREATE);
                created.add(create(store, linkDirectoryName(language), CLASS_LINK_DIRECTORY, report.getId(), ACTION_CREATE));
                JsonObject mail = create(store, notificationName(language), CLASS_EMAIL, report.getId(), ACTION_CREATE);
                created.add(mail);
                writeBoolean(store, mail, ResourceWebEditAlarms.MAIL_ENABLED, false, now, ACTION_CREATE);
                writeStandardTemplate(store, report, Collections.emptyList(), language, now, ACTION_CREATE);
            } catch (Exception e) {
                Collections.reverse(created);
                for (JsonObject object : created) rollback(store, object);
                rollback(store, report);
                throw e;
            }
        }
        return WebEdit.Reply.created(configJson(store, report, now));
    }

    private static void rollback(WebEdit.Store store, JsonObject object) {
        try {
            store.deleteObject(object);
            store.log(SQLDataSource.LOG_EVENT.DELETE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), ACTION_CREATE + "-rollback"));
        } catch (Exception e) {
            logger.error("Could not remove {} after a failed create", object.getId(), e);
        }
    }

    // ---------------------------------------------------------------- update

    /**
     * {@code PUT reports/{id}/config} {@code {version, name?, general?, rows?, recipients?}}: missing blocks stay
     * unchanged. Rows are matched by {@code linkId}; removed rows go to the recycle bin with their companion; a
     * standard (or missing) template is regenerated from the rows.
     */
    static WebEdit.Reply update(WebEdit.Store store, long id, String body, String language, DateTime now) throws Exception {
        JsonNode json = WebEdit.body(body);
        JsonObject report = reportObject(store, id);
        if (report == null) return WebEdit.Reply.notFound("Report not found");
        if (!store.rights().canWrite(report)) return WebEdit.Reply.forbidden("Not allowed to change this report");
        String version = WebEdit.text(json, "version");
        if (version == null || version.trim().isEmpty()) return WebEdit.Reply.badRequest("version missing");

        Stored s = stored(store, report);
        List<String> messages = new ArrayList<>();
        String name = json.has("name") ? ResourceWebEditAnalysis.name(json, messages, true) : null;
        if (name != null && messages.isEmpty() && !name.equals(report.getName())) {
            Long parent = store.lookup().parent(id);
            if (parent != null) ResourceWebEditContracts.checkUnique(store.lookup(), parent, name, id, messages);
        }
        GeneralChange general = null;
        JsonNode generalNode = json.get("general");
        if (generalNode != null && !generalNode.isNull()) {
            if (!generalNode.isObject()) messages.add("Invalid general");
            else general = general(store, generalNode, report, messages);
        }
        List<RowChange> rows = null;
        JsonNode rowsNode = json.get("rows");
        if (rowsNode != null && !rowsNode.isNull()) rows = rows(store, rowsNode, s, messages);
        ResourceWebEditAlarms.MailChange mail = null;
        JsonNode recipientsNode = json.get("recipients");
        if (recipientsNode != null && !recipientsNode.isNull()) {
            if (!recipientsNode.isObject()) {
                messages.add("Invalid recipients");
            } else if (s.notification == null && !s.notifications.isEmpty()) {
                messages.add(s.notifications.size() > 1
                        ? "The report has several notifications; they can only be changed in the Control Center"
                        : "The notification of this report can only be changed in the Control Center");
            } else {
                mail = ResourceWebEditAlarms.mailChange(store, alarmNotationOf(recipientsNode), s.notification, messages);
            }
        }
        if (!messages.isEmpty()) throw ResourceWebEditIso.invalid(messages);
        if (!ResourceWebEditAnalysis.sameVersion(version, versionSample(store, s))) {
            return WebEdit.Reply.conflict(configJson(store, report, now));
        }

        /* rights of the parts before anything is written */
        List<Link> removed = new ArrayList<>();
        JsonObject directory = s.linkDirectories.isEmpty() ? null : s.linkDirectories.get(0);
        if (rows != null) {
            Set<Long> kept = new HashSet<>();
            boolean anyNew = false;
            for (RowChange row : rows) {
                if (row.stored != null) {
                    kept.add(row.stored.object.getId());
                    if (!store.rights().canWrite(row.stored.object)) {
                        return WebEdit.Reply.forbidden("Not allowed to change the row " + row.stored.object.getName());
                    }
                    if (!row.previousYear && row.stored.companion != null && !store.rights().canDelete(row.stored.companion.object)) {
                        return WebEdit.Reply.forbidden("Not allowed to remove the previous year of " + row.stored.object.getName());
                    }
                    if (row.previousYear && row.stored.companion == null) anyNew = true;
                } else {
                    anyNew = true;
                }
            }
            for (Link link : s.rows) {
                if (kept.contains(link.object.getId())) continue;
                if (!store.rights().canDelete(link.object)) {
                    return WebEdit.Reply.forbidden("Not allowed to remove the row " + link.object.getName());
                }
                removed.add(link);
            }
            if (anyNew && (directory != null ? !store.rights().canCreate(directory, CLASS_LINK)
                    : !store.rights().canCreate(report, CLASS_LINK_DIRECTORY))) {
                return WebEdit.Reply.forbidden("Not allowed to add rows to this report");
            }
        }
        if (mail != null) {
            if (s.notification != null && !store.rights().canWrite(s.notification.object)) {
                return WebEdit.Reply.forbidden("Not allowed to change the e-mail notification");
            }
            if (s.notification == null && !store.rights().canCreate(report, CLASS_EMAIL)) {
                return WebEdit.Reply.forbidden("Not allowed to create the e-mail notification");
            }
        }

        rename(store, report, name, ACTION_SAVE);
        if (general != null) writeGeneral(store, report, general, now);
        if (rows != null) {
            assignVariables(rows, s);
            for (Link link : removed) {
                recycle(store, link.object, ACTION_SAVE);
                if (link.companion != null) recycle(store, link.companion.object, ACTION_SAVE);
            }
            for (RowChange row : rows) {
                Link companion = row.stored != null ? row.stored.companion : null;
                if (row.stored != null) {
                    writeLink(store, row.stored, values(row), language, now, ACTION_SAVE);
                } else {
                    if (directory == null) {
                        directory = create(store, linkDirectoryName(language), CLASS_LINK_DIRECTORY, report.getId(), ACTION_SAVE);
                    }
                    row.stored = createLink(store, directory.getId(), values(row), language, now, ACTION_SAVE);
                }
                if (row.previousYear && companion != null) {
                    writeLink(store, companion, companionValues(row, language), language, now, ACTION_SAVE);
                } else if (row.previousYear) {
                    Long parent = store.lookup().parent(row.stored.object.getId());
                    createLink(store, parent != null ? parent : report.getId(), companionValues(row, language), language, now, ACTION_SAVE);
                } else if (companion != null) {
                    recycle(store, companion.object, ACTION_SAVE);
                }
            }
            if (s.standardTemplate()) writeStandardTemplate(store, report, templateRows(rows), language, now, ACTION_SAVE);
        } else if (s.template == null) {
            writeStandardTemplate(store, report, templateRows(s), language, now, ACTION_SAVE);
        }
        if (mail != null) {
            if (s.notification != null) {
                ResourceWebEditAlarms.writeNotification(store, s.notification.object, mail, now, ACTION_SAVE);
            } else {
                JsonObject created = create(store, notificationName(language), CLASS_EMAIL, report.getId(), ACTION_SAVE);
                if (mail.enabled == null) mail.enabled = false;
                if (mail.html == null) mail.html = false;
                ResourceWebEditAlarms.writeNotification(store, created, mail, now, ACTION_SAVE);
            }
        }
        return WebEdit.Reply.ok(configJson(store, report, now));
    }

    /** the recipients block in the field names of the alarm notification editor */
    static JsonNode alarmNotationOf(JsonNode recipients) {
        ObjectNode node = MAPPER.createObjectNode();
        copy(recipients, "enabled", node, "enabled");
        copy(recipients, "addresses", node, "recipients");
        copy(recipients, "cc", node, "cc");
        copy(recipients, "bcc", node, "bcc");
        copy(recipients, "users", node, "recipientUsers");
        copy(recipients, "groups", node, "recipientGroups");
        copy(recipients, "subject", node, "subject");
        copy(recipients, "message", node, "message");
        return node;
    }

    private static void copy(JsonNode from, String field, ObjectNode to, String as) {
        if (from.has(field)) to.set(as, from.get(field));
    }

    static void writeGeneral(WebEdit.Store store, JsonObject report, GeneralChange change, DateTime now) throws Exception {
        writeBoolean(store, report, ATTRIBUTE_ENABLED, change.enabled, now, ACTION_SAVE);
        writeBoolean(store, report, ATTRIBUTE_PDF, change.pdf, now, ACTION_SAVE);
        writeText(store, report, ATTRIBUTE_SCHEDULE, change.schedule, now, ACTION_SAVE);
        writeText(store, report, ATTRIBUTE_TIME_ZONE, change.timeZone, now, ACTION_SAVE);
        if (change.customSchedule != null) {
            Long stored = targetId(value(store.latest(report.getId(), ATTRIBUTE_CUSTOM_SCHEDULE)));
            if (change.customSchedule == 0L && stored != null) {
                write(store, report, ATTRIBUTE_CUSTOM_SCHEDULE, JEVisConstants.PrimitiveType.STRING, "", now, ACTION_SAVE);
            } else if (change.customSchedule != 0L && !change.customSchedule.equals(stored)) {
                write(store, report, ATTRIBUTE_CUSTOM_SCHEDULE, JEVisConstants.PrimitiveType.STRING,
                        String.valueOf(change.customSchedule), now, ACTION_SAVE);
            }
        }
        if (change.startRecord != null) {
            DateTime stored = startRecord(store, report.getId(), change.startRecord.getZone());
            if (stored == null || stored.getMillis() != change.startRecord.getMillis()) {
                write(store, report, ATTRIBUTE_START_RECORD, JEVisConstants.PrimitiveType.STRING,
                        startRecordText(change.startRecord), now, ACTION_SAVE);
            }
        }
    }

    // ---------------------------------------------------------------- delete

    /** {@code DELETE reports/{id}?version=}: the report (with its links and notification) to the recycle bin */
    static WebEdit.Reply delete(WebEdit.Store store, long id, String version) throws Exception {
        JsonObject report = reportObject(store, id);
        if (report == null) return WebEdit.Reply.notFound("Report not found");
        if (!store.rights().canDelete(report)) return WebEdit.Reply.forbidden("Not allowed to delete this report");
        if (version == null || version.trim().isEmpty()) return WebEdit.Reply.badRequest("version missing");
        if (!ResourceWebEditAnalysis.sameVersion(version, versionSample(store, stored(store, report)))) {
            return WebEdit.Reply.conflict(configJson(store, report, DateTime.now()));
        }
        recycle(store, report, ACTION_DELETE);
        return WebEdit.Reply.noContent();
    }

    // ---------------------------------------------------------------- templates

    private static JsonObject writableReport(WebEdit.Store store, long id) throws Exception {
        JsonObject report = reportObject(store, id);
        if (report == null) throw new WebEdit.Stop(WebEdit.Reply.notFound("Report not found"));
        if (!store.rights().canWrite(report)) {
            throw new WebEdit.Stop(WebEdit.Reply.forbidden("Not allowed to change the templates of this report"));
        }
        return report;
    }

    /**
     * {@code POST reports/{id}/template} (multipart {@code file}, {@code kind} xlsx|docx): stores an own template (with
     * the note {@value StandardReportTemplate#NOTE_UPLOADED}); the answer is the template block with the check.
     */
    static WebEdit.Reply upload(WebEdit.Store store, long id, String kind, String fileName, byte[] bytes, DateTime now)
            throws Exception {
        JsonObject report = writableReport(store, id);
        String k = kind != null ? kind.trim().toLowerCase(Locale.ROOT) : "";
        if (!KIND_XLSX.equals(k) && !KIND_DOCX.equals(k)) return WebEdit.Reply.badRequest("kind: xlsx or docx expected");
        if (bytes == null || bytes.length == 0) return WebEdit.Reply.badRequest("Missing file");
        TemplateCheck.Result check = KIND_XLSX.equals(k) ? TemplateCheck.check(bytes, null, Collections.emptySet())
                : TemplateCheck.check(null, bytes, Collections.emptySet());
        if (check.error != null) return WebEdit.Reply.badRequest(check.error);
        String name = fileName != null ? fileName(stripExtension(fileName), k) : fileName(report.getName(), k);
        String attribute = KIND_XLSX.equals(k) ? ATTRIBUTE_TEMPLATE : ATTRIBUTE_TEMPLATE_DOCX;
        int count = store.writeFile(id, attribute, now.withMillisOfSecond(0), name, bytes, StandardReportTemplate.NOTE_UPLOADED);
        store.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(id, attribute, count, ACTION_TEMPLATE));
        return WebEdit.Reply.ok(templateJson(store, stored(store, report), zone(store, report)));
    }

    private static String stripExtension(String fileName) {
        String name = fileName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** {@code DELETE reports/{id}/template/docx}: removes the Word template (all samples of "Template DOCX") */
    static WebEdit.Reply deleteDocx(WebEdit.Store store, long id) throws Exception {
        JsonObject report = writableReport(store, id);
        if (store.latest(id, ATTRIBUTE_TEMPLATE_DOCX) != null) {
            WebEdit.deleteSamples(store, id, ATTRIBUTE_TEMPLATE_DOCX, FIRST, LAST, ACTION_TEMPLATE);
        }
        return WebEdit.Reply.ok(templateJson(store, stored(store, report), zone(store, report)));
    }

    /** {@code POST reports/{id}/template/standard}: regenerates the standard template from the stored rows */
    static WebEdit.Reply standard(WebEdit.Store store, long id, String language, DateTime now) throws Exception {
        JsonObject report = writableReport(store, id);
        writeStandardTemplate(store, report, templateRows(stored(store, report)), language, now, ACTION_TEMPLATE);
        return WebEdit.Reply.ok(templateJson(store, stored(store, report), zone(store, report)));
    }

    /** a template file to download */
    static final class Download {
        final byte[] bytes;
        final String name;
        final String type;

        Download(byte[] bytes, String name, String type) {
            this.bytes = bytes;
            this.name = name;
            this.type = type;
        }
    }

    /** {@code GET reports/{id}/template?kind=xlsx|docx}: a {@link Download} or a {@link WebEdit.Reply} */
    static Object download(WebEdit.Store store, long id, String kind) throws Exception {
        String k = kind == null || kind.trim().isEmpty() ? KIND_XLSX : kind.trim().toLowerCase(Locale.ROOT);
        if (!KIND_XLSX.equals(k) && !KIND_DOCX.equals(k)) return WebEdit.Reply.badRequest("kind: xlsx or docx expected");
        JsonObject report = reportObject(store, id);
        if (report == null) return WebEdit.Reply.notFound("Report not found");
        String attribute = KIND_XLSX.equals(k) ? ATTRIBUTE_TEMPLATE : ATTRIBUTE_TEMPLATE_DOCX;
        JsonSample sample = store.latest(id, attribute);
        byte[] bytes = sample != null ? store.file(id, attribute, sample) : null;
        if (bytes == null) return WebEdit.Reply.notFound("Template not found");
        String name = sample.getValue() != null && !sample.getValue().trim().isEmpty() ? sample.getValue() : fileName(report.getName(), k);
        return new Download(bytes, name, KIND_XLSX.equals(k) ? ResourceWebReports.TYPE_XLSX : ResourceWebReports.TYPE_DOCX);
    }
}
