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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.commons.utils.NaturalOrder;
import org.jevis.api.JEVisConstants;
import org.jevis.commons.constants.GUIConstants;
import org.jevis.commons.dataprocessing.ValueMarks;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.json.JsonAlarmConfig;
import org.jevis.commons.json.JsonDeltaConfig;
import org.jevis.commons.json.JsonGapFillingConfig;
import org.jevis.commons.json.JsonLimitsConfig;
import org.jevis.commons.json.JsonScheduler;
import org.jevis.commons.object.plugin.RangingValues;
import org.jevis.commons.unit.CommonUnits;
import org.jevis.commons.unit.JEVisUnitImp;
import org.jevis.commons.utils.JEVisDates;
import org.jevis.commons.ws.json.*;
import org.jevis.commons.ws.sql.SQLDataSource;
import org.jevis.commons.ws.sql.SampleHistory;
import org.jevis.commons.ws.sql.auth.PasswordResetPolicy;
import org.jevis.commons.ws.sql.tables.SampleTable;
import org.jevis.rest.SecretFiles;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stage E10.2 (docs/WEB-API.md "E10.2 object tree and generic attribute form"): the object tree, the generic
 * attribute form, create, rename, move, delete, link and copy (as a server job), on an {@link Env} so the logic can
 * be tested without a database.
 * <p>
 * Rights are always those of the caller: reading needs the read right, attribute values the write right, deleting
 * samples or objects the delete right, creating the create right below the parent, moving the delete right on the
 * object and the create right below the new parent (E10.0). Writes are refused for API key logins.
 */
final class WebObjects {

    private static final Logger logger = LogManager.getLogger(WebObjects.class);

    static final String CLASS_DIRECTORY = "Directory";
    static final String CLASS_LINK = "Link";
    static final String CLASS_DATA = "Data";
    static final String CLASS_CLEAN_DATA = "Clean Data";
    static final String CLASS_CALCULATION = "Calculation";
    static final String CLASS_INPUT = "Input";
    static final String CLASS_ENUM = "Enum";
    static final String CLASS_CONSTANTS = "Constants";
    static final String CLASS_USER = "User";

    static final String ATTRIBUTE_VALUE = "Value";
    static final String ATTRIBUTE_PERIOD = "Period";
    static final String ATTRIBUTE_EXPRESSION = "Expression";
    static final String INPUT_IDENTIFIER = "Identifier";
    static final String INPUT_DATA = "Input Data";
    static final String INPUT_TYPE = "Input Data Type";

    static final String CODE_CLASS_NOT_ALLOWED = "CLASS_NOT_ALLOWED";
    static final String CODE_INTO_ITSELF = "INTO_ITSELF";
    static final String CODE_RIGHTS = WebAdmin.CODE_RIGHTS;
    static final String CODE_SYS_ADMIN = WebAdmin.CODE_SYS_ADMIN;
    static final String CODE_SELF = WebAdmin.CODE_SELF;
    static final String CODE_PASSWORD = WebAdmin.CODE_PASSWORD;
    static final String CODE_INVALID_VALUE = "INVALID_VALUE";
    static final String CODE_JOB_RUNNING = "JOB_RUNNING";

    /** samples per read/write while copying */
    static final int CHUNK = 50_000;
    static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    static final String DEFAULT_PERIOD = "PT15M";
    static final String WEB_LOG = "admin-object";

    private static final ObjectMapper LENIENT = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final ObjectMapper PRETTY = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final Pattern TARGET_PART = Pattern.compile("^\\s*(\\d+)\\s*(?::(.*))?$");
    private static final Pattern VARIABLE = Pattern.compile("#\\{([^}]*)}");

    private WebObjects() {
    }

    // ---------------------------------------------------------------- environment

    /**
     * Data access and rights of one request or job (production: {@link WebObjectsSql}).
     */
    interface Env {
        /** time zone of the site of the object ({@code WorkDays}), null if unknown */
        default DateTimeZone siteZone(JsonObject object) {
            return null;
        }

        long userId();

        boolean sysAdmin();

        /** false for API key logins */
        boolean interactive();

        /** all objects including the recycle bin */
        Collection<JsonObject> objects();

        JsonObject object(long id);

        Long parent(long id);

        /** ids of the children (parent relationship), readable or not */
        List<Long> children(long id);

        boolean canRead(JsonObject object);

        boolean canWrite(JsonObject object);

        /** create right below the parent; {@code jevisClass} null = any class */
        boolean canCreate(JsonObject parent, String jevisClass);

        boolean canDelete(JsonObject object);

        /** the target of a Link object (LINK relationship from the link), null if none */
        Long linkTarget(long linkId);

        /** class definitions by name (types include inherited ones) */
        Map<String, JsonJEVisClass> classes();

        List<JsonI18nClass> i18n();

        /** the attributes of the object (stored ones and class defaults) with latest value and sample count */
        List<JsonAttribute> attributes(long id);

        /** samples in the time frame (both inclusive, null = open), oldest first */
        List<JsonSample> samples(long id, String attribute, DateTime from, DateTime until, long limit) throws Exception;

        /** the latest samples, newest first */
        List<JsonSample> latestSamples(long id, String attribute, int limit) throws Exception;

        /** inserts or replaces (same time stamp) samples */
        int writeSamples(long id, String attribute, int primitiveType, List<JsonSample> samples) throws Exception;

        void deleteSamples(long id, String attribute, DateTime from, DateTime until) throws Exception;

        /** R11: reason and source recorded with the corrections of the following writes and deletes */
        default void correction(String reason, String source) {
        }

        /** R11: whether overwriting or deleting samples of the attribute is recorded (default: by class only) */
        default boolean correctionsRecorded(JsonObject object, String attribute) {
            return object != null && SampleHistory.appliesTo(object.getJevisClass(), attribute, classes());
        }

        /** R11: number of recorded corrections per sample time stamp (ms) in the frame (null = open) */
        default Map<Long, Integer> correctionCounts(long id, String attribute, Long from, Long until) throws Exception {
            return new HashMap<>();
        }

        /** the stored file of a FILE sample, null if missing */
        byte[] file(long id, String attribute, JsonSample sample) throws Exception;

        /** size of the stored file of a FILE sample, null if missing */
        Long fileSize(long id, String attribute, JsonSample sample);

        /** stores the file and its FILE sample at the time stamp */
        void writeFile(long id, String attribute, DateTime timestamp, String fileName, byte[] content) throws Exception;

        /** units and sample rates of an attribute */
        void setSettings(long id, JsonAttribute attribute) throws Exception;

        /** creates the object below the parent; owners are copied from the parent */
        JsonObject create(long parent, String jevisClass, String name, Map<String, String> localNames) throws Exception;

        void update(JsonObject object, String name, boolean isPublic, Map<String, String> localNames) throws Exception;

        /** {@code SQLDataSource.moveObject} */
        void move(JsonObject object, long newParent) throws Exception;

        /** restores an object of the recycle bin below the parent */
        void restore(JsonObject object, long parent) throws Exception;

        /** into the recycle bin with its subtree */
        void recycle(JsonObject object) throws Exception;

        /** the places the object was deleted from (DELETED_PARENT relationships), empty if it went with its parent */
        List<Long> deletedParents(long id);

        /** {@code SQLDataSource.deleteObject}: the object and its subtree for good */
        void deleteForever(JsonObject object) throws Exception;

        void addRelationship(long from, long to, int type) throws Exception;

        void log(SQLDataSource.LOG_EVENT event, String details);

        /** E10.3: number, first and last time stamp and min/max value of the samples in the frame (null = open) */
        default SampleTable.Stats stats(long id, String attribute, DateTime from, DateTime until) throws Exception {
            List<JsonSample> list = samples(id, attribute, from, until, Long.MAX_VALUE);
            if (list == null || list.isEmpty()) return new SampleTable.Stats(0, null, null, null, null);
            Double min = null, max = null;
            for (JsonSample sample : list) {
                double value;
                try {
                    value = Double.parseDouble(sample.getValue().trim());
                } catch (Exception e) {
                    value = 0;
                }
                if (min == null || value < min) min = value;
                if (max == null || value > max) max = value;
            }
            return new SampleTable.Stats(list.size(), JsonFactory.sampleDTF.parseDateTime(list.get(0).getTs()),
                    JsonFactory.sampleDTF.parseDateTime(list.get(list.size() - 1).getTs()), min, max);
        }

        /** E10.3: the latest value of the attribute per object (missing = none) */
        default Map<Long, String> latestValues(Collection<Long> ids, String attribute) throws Exception {
            Map<Long, String> result = new HashMap<>();
            for (Long id : ids) {
                List<JsonSample> latest = latestSamples(id, attribute, 1);
                if (latest != null && !latest.isEmpty() && latest.get(0).getValue() != null) result.put(id, latest.get(0).getValue());
            }
            return result;
        }

        /** E10.4: the time stamps (ms) of the samples in the frame (both inclusive, null = open) */
        default Set<Long> timestamps(long id, String attribute, DateTime from, DateTime until) throws Exception {
            Set<Long> result = new HashSet<>();
            List<JsonSample> list = samples(id, attribute, from, until, Long.MAX_VALUE);
            if (list == null) return result;
            for (JsonSample sample : list) result.add(JsonFactory.sampleDTF.parseDateTime(sample.getTs()).getMillis());
            return result;
        }

        /** E10.5: the first and the last time stamp (ms) of the attribute per object (missing = no samples) */
        default Map<Long, long[]> timeRanges(Collection<Long> ids, String attribute) throws Exception {
            Map<Long, long[]> result = new HashMap<>();
            for (Long id : new LinkedHashSet<>(ids)) {
                SampleTable.Stats stats = stats(id, attribute, null, null);
                if (stats != null && stats.count > 0 && stats.first != null && stats.last != null) {
                    result.put(id, new long[]{stats.first.getMillis(), stats.last.getMillis()});
                }
            }
            return result;
        }

        /** releases the data source of a job */
        default void close() {
        }

        /** finer site roles ({@link AreaRules}) of the caller; null (no areas) is meant for tests */
        default AreaRules areaRules() {
            return null;
        }
    }

    /** opens the environment a copy job runs in (its own data source with the caller's rights) */
    interface Opener {
        Env open() throws Exception;
    }

    // ---------------------------------------------------------------- request context

    /**
     * Language, class metadata and labels of one request.
     */
    static final class Ctx {
        final Env env;
        final String lang;
        final DateTimeZone zone;
        final Map<String, JsonJEVisClass> classes;
        private Map<String, JsonI18nClass> labels;
        private List<JsonClassRelationship> classRelationships;
        /** origin of rows ({@link WebOrigin}), built on first use */
        WebOrigin origin;

        Ctx(Env env, String lang) {
            this.env = env;
            this.lang = lang == null || lang.trim().isEmpty() ? "en" : lang.trim();
            this.zone = DateTimeZone.getDefault();
            this.classes = env.classes() != null ? env.classes() : Collections.emptyMap();
        }

        JsonI18nClass i18n(String jevisClass) {
            if (labels == null) {
                labels = new HashMap<>();
                List<JsonI18nClass> list = env.i18n();
                if (list != null) {
                    for (JsonI18nClass c : list) {
                        if (c != null && c.getJevisclass() != null) labels.put(c.getJevisclass(), c);
                    }
                }
            }
            return jevisClass == null ? null : labels.get(jevisClass);
        }

        String pick(Map<String, String> names, String fallback) {
            if (names != null) {
                String value = names.get(lang);
                if (value == null || value.trim().isEmpty()) value = names.get("en");
                if (value != null && !value.trim().isEmpty()) return value;
            }
            return fallback;
        }

        String classLabel(String jevisClass) {
            JsonI18nClass c = i18n(jevisClass);
            return pick(c != null ? c.getNames() : null, jevisClass);
        }

        JsonI18nType i18nType(String jevisClass, JsonType type) {
            for (String cls : Arrays.asList(jevisClass, type.getJevisClass())) {
                JsonI18nClass c = i18n(cls);
                if (c == null || c.getTypes() == null) continue;
                for (JsonI18nType t : c.getTypes()) {
                    if (t != null && type.getName().equalsIgnoreCase(t.getType())) return t;
                }
            }
            return null;
        }

        List<JsonClassRelationship> classRelationships() {
            if (classRelationships == null) {
                Map<String, JsonClassRelationship> all = new LinkedHashMap<>();
                for (JsonJEVisClass c : classes.values()) {
                    if (c.getRelationships() == null) continue;
                    for (JsonClassRelationship rel : c.getRelationships()) {
                        all.put(rel.getStart() + ":" + rel.getEnd() + ":" + rel.getType(), rel);
                    }
                }
                classRelationships = new ArrayList<>(all.values());
            }
            return classRelationships;
        }

        String superClass(String jevisClass) {
            for (JsonClassRelationship rel : classRelationships()) {
                if (rel.getType() == JEVisConstants.ClassRelationship.INHERIT && jevisClass.equals(rel.getStart())) {
                    return rel.getEnd();
                }
            }
            return null;
        }

        /** all classes inheriting from the class (not the class itself) */
        List<String> heirs(String jevisClass) {
            List<String> heirs = new ArrayList<>();
            Deque<String> todo = new ArrayDeque<>(Collections.singletonList(jevisClass));
            while (!todo.isEmpty()) {
                String current = todo.pop();
                for (JsonClassRelationship rel : classRelationships()) {
                    if (rel.getType() == JEVisConstants.ClassRelationship.INHERIT && current.equals(rel.getEnd())
                            && !heirs.contains(rel.getStart()) && !rel.getStart().equals(jevisClass)) {
                        heirs.add(rel.getStart());
                        todo.push(rel.getStart());
                    }
                }
            }
            return heirs;
        }

        boolean isA(String jevisClass, String ancestor) {
            Set<String> seen = new HashSet<>();
            String current = jevisClass;
            while (current != null && seen.add(current)) {
                if (current.equals(ancestor)) return true;
                current = superClass(current);
            }
            return false;
        }

        /** a class inheriting from "Directory" (as {@code JEVisClassWS.getValidChildren}) */
        boolean isDirectory(String jevisClass) {
            return jevisClass != null && !CLASS_DIRECTORY.equals(jevisClass) && isA(jevisClass, CLASS_DIRECTORY);
        }

        /** {@code JEVisClassWS.getValidChildren}: OK_PARENT to the class, a directory also below itself */
        List<String> validChildren(String parentClass) {
            List<String> result = new ArrayList<>();
            for (JsonClassRelationship rel : classRelationships()) {
                if (rel.getType() == JEVisConstants.ClassRelationship.OK_PARENT && parentClass.equals(rel.getEnd())
                        && !result.contains(rel.getStart()) && classes.containsKey(rel.getStart())) {
                    result.add(rel.getStart());
                }
            }
            if (isDirectory(parentClass) && !result.contains(parentClass)) result.add(parentClass);
            Collections.sort(result);
            return result;
        }

        /** {@code JEVisClassWS.getValidParents}: inherited valid parents plus the heirs of each valid parent */
        Set<String> validParents(String jevisClass) {
            Set<String> result = new LinkedHashSet<>();
            Set<String> seen = new HashSet<>();
            String current = jevisClass;
            while (current != null && seen.add(current)) {
                for (JsonClassRelationship rel : classRelationships()) {
                    if (rel.getType() == JEVisConstants.ClassRelationship.OK_PARENT && current.equals(rel.getStart())) {
                        result.add(rel.getEnd());
                        result.addAll(heirs(rel.getEnd()));
                    }
                }
                current = superClass(current);
            }
            return result;
        }

        boolean unique(String jevisClass) {
            JsonJEVisClass c = classes.get(jevisClass);
            return c != null && c.getUnique();
        }

        /** the types of the class in GUI order */
        List<JsonType> types(String jevisClass) {
            JsonJEVisClass c = classes.get(jevisClass);
            if (c == null || c.getTypes() == null) return Collections.emptyList();
            List<JsonType> types = new ArrayList<>(c.getTypes());
            types.sort(Comparator.comparingInt(JsonType::getGUIPosition));
            return types;
        }

        JsonType type(String jevisClass, String name) {
            for (JsonType type : types(jevisClass)) {
                if (type.getName().equals(name)) return type;
            }
            return null;
        }
    }

    // ---------------------------------------------------------------- small helpers

    static void requireInteractive(Env env) throws WebEdit.Stop {
        if (!env.interactive()) throw new WebEdit.Stop(WebEdit.Reply.forbidden("Not allowed for API keys"));
    }

    static boolean deleted(JsonObject object) {
        return WebAdmin.deleted(object);
    }

    /** readable and not in the recycle bin, else null */
    static JsonObject readable(Env env, long id) {
        JsonObject object = env.object(id);
        return deleted(object) || !env.canRead(object) ? null : object;
    }

    static JsonObject require(Env env, long id) throws WebEdit.Stop {
        JsonObject object = readable(env, id);
        if (object == null) throw WebEdit.Stop.notFound("Object not found");
        return object;
    }

    /** whether the object is the ancestor or lies below it */
    static boolean atOrBelow(Env env, long id, long ancestor) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            if (current == ancestor) return true;
            current = env.parent(current);
        }
        return false;
    }

    /** whether the object or one of its parents is one of the roots */
    static boolean atOrBelowAny(Env env, long id, Set<Long> roots) {
        Set<Long> seen = new HashSet<>();
        Long current = id;
        while (current != null && seen.add(current)) {
            if (roots.contains(current)) return true;
            current = env.parent(current);
        }
        return false;
    }

    /** tender point 15: the view classes whose totals follow the links below them (all other scopes are physical) */
    static final List<String> LINK_SCOPES = Collections.unmodifiableList(Arrays.asList(CLASS_LINK, "View Directory",
            "Cost Center Directory", "Cost Center", "Equipment Register", "Equipment Directory", "Building Equipment"));

    /** whether totals of an object of the class follow links (the class or a parent class is a view class) */
    static boolean followsLinks(Ctx ctx, String jevisClass) {
        if (jevisClass == null) return false;
        for (String cls : LINK_SCOPES) if (ctx.isA(jevisClass, cls)) return true;
        return false;
    }

    /**
     * The readable, not deleted targets of the readable links at or below the object; links inside a target's subtree
     * are followed too, each object once.
     */
    static Set<Long> linkedTargets(Env env, long below) {
        Set<Long> targets = new LinkedHashSet<>();
        Set<Long> visited = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        queue.add(below);
        while (!queue.isEmpty()) {
            long id = queue.poll();
            if (!visited.add(id)) continue;
            JsonObject object = readable(env, id);
            if (object == null) continue;
            if (CLASS_LINK.equals(object.getJevisClass())) {
                Long target = env.linkTarget(id);
                if (target != null && readable(env, target) != null && !visited.contains(target)) {
                    targets.add(target);
                    queue.add(target);
                }
                continue;
            }
            for (JsonObject child : readableChildren(env, id)) queue.add(child.getId());
        }
        targets.remove(below);
        return targets;
    }

    static Map<String, String> localNames(JsonObject object) {
        Map<String, String> names = new TreeMap<>();
        if (object.getI18n() != null) {
            for (JsonI18n i18n : object.getI18n()) {
                if (i18n != null && i18n.getKey() != null && i18n.getValue() != null && !i18n.getValue().trim().isEmpty()) {
                    names.put(i18n.getKey(), i18n.getValue());
                }
            }
        }
        return names;
    }

    static String localName(JsonObject object, String lang) {
        String name = localNames(object).get(lang);
        return name != null ? name : object.getName();
    }

    static String objectVersion(Env env, JsonObject object) {
        StringBuilder names = new StringBuilder();
        for (Map.Entry<String, String> e : localNames(object).entrySet()) names.append(e.getKey()).append('=').append(e.getValue()).append(';');
        return WebAdmin.version(object.getName(), names.toString(), String.valueOf(object.getisPublic()),
                String.valueOf(env.parent(object.getId())), String.valueOf(object.getDeleteTS()));
    }

    static String sampleVersion(JsonSample latest) {
        return latest == null ? WebAdmin.version("-") : WebAdmin.version(latest.getTs(), latest.getValue(), latest.getNote());
    }

    static String text(JsonNode node) {
        return node == null || node.isNull() ? null : node.isTextual() ? node.asText() : node.toString();
    }

    private static int count(JsonNode body) throws WebEdit.Stop {
        JsonNode node = body.get("count");
        if (node == null || node.isNull()) return 1;
        if (!node.canConvertToInt() || node.asInt() < 1 || node.asInt() > 99) throw WebEdit.Stop.badRequest("count must be 1 to 99");
        return node.asInt();
    }

    static Long id(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isObject()) node = node.get("id");
        if (node == null) return null;
        if (node.canConvertToLong()) return node.asLong();
        if (node.isTextual()) {
            try {
                return Long.parseLong(node.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static String name(JsonNode body, String field, String fallback) throws WebEdit.Stop {
        String name = WebEdit.text(body, field);
        if (name == null || name.trim().isEmpty()) name = fallback;
        if (name == null || name.trim().isEmpty()) throw WebEdit.Stop.badRequest(field + " missing");
        name = name.trim();
        if (name.length() > 255) throw WebEdit.Stop.badRequest(field + " too long");
        return name;
    }

    /** {@code {lang: name}} of the body, empty names dropped */
    private static Map<String, String> localNamesOf(JsonNode node) throws WebEdit.Stop {
        Map<String, String> names = new TreeMap<>();
        if (node == null || node.isNull()) return names;
        if (!node.isObject()) throw WebEdit.Stop.badRequest("Invalid localNames");
        Iterator<Map.Entry<String, JsonNode>> it = node.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String value = text(e.getValue());
            if (e.getKey().trim().isEmpty() || value == null || value.trim().isEmpty()) continue;
            names.put(e.getKey().trim(), value.trim());
        }
        return names;
    }

    // ---------------------------------------------------------------- navigation

    /**
     * {@code admin.objects} of the navigation: Sys Admin or {@code canManage} on a site (E10.1 scope: write right on a
     * group directory below a readable organisation or building).
     */
    static boolean managesObjects(boolean sysAdmin, Collection<JsonObject> all, Collection<JsonObject> readable,
                                  Map<Long, Long> parents, Predicate<JsonObject> canWrite) {
        if (sysAdmin) return true;
        Map<Long, JsonObject> byId = new HashMap<>();
        for (JsonObject object : all) byId.put(object.getId(), object);
        Set<Long> readableIds = new HashSet<>();
        for (JsonObject object : readable) readableIds.add(object.getId());
        for (JsonObject dir : readable) {
            if (!WebAdmin.CLASS_GROUP_DIRECTORY.equals(dir.getJevisClass()) || deleted(dir) || !canWrite.test(dir)) continue;
            Set<Long> seen = new HashSet<>();
            Long current = dir.getId();
            while (current != null && seen.add(current)) {
                JsonObject object = byId.get(current);
                if (object == null) break;
                if (WebAdmin.SITE_CLASSES.contains(object.getJevisClass())) {
                    if (readableIds.contains(object.getId())) return true;
                    break;
                }
                current = parents.get(current);
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- tree

    static Map<String, Object> item(Ctx ctx, JsonObject object) {
        Env env = ctx.env;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", object.getId());
        json.put("name", object.getName());
        json.put("localName", localName(object, ctx.lang));
        json.put("jevisClass", object.getJevisClass());
        json.put("classLabel", ctx.classLabel(object.getJevisClass()));
        boolean isLink = CLASS_LINK.equals(object.getJevisClass());
        JsonObject target = isLink ? linkTarget(env, object) : null;
        json.put("icon", target != null ? target.getJevisClass() : object.getJevisClass());
        json.put("isDirectory", ctx.isDirectory(object.getJevisClass()));
        json.put("isLink", isLink);
        json.put("origin", WebOrigin.of(ctx).origin(target != null ? target : object));
        if (target != null) {
            Map<String, Object> link = new LinkedHashMap<>();
            link.put("id", target.getId());
            link.put("name", localName(target, ctx.lang));
            link.put("jevisClass", target.getJevisClass());
            json.put("link", link);
        } else if (isLink && deletedLinkTarget(env, object) != null) {
            /* the target lies in the recycle bin: the form says so instead of "no attributes" */
            JsonObject gone = deletedLinkTarget(env, object);
            Map<String, Object> link = new LinkedHashMap<>();
            link.put("id", gone.getId());
            link.put("name", localName(gone, ctx.lang));
            link.put("jevisClass", gone.getJevisClass());
            link.put("deleted", true);
            json.put("link", link);
        } else {
            json.put("link", null);
        }
        json.put("hasChildren", !readableChildren(env, object.getId()).isEmpty());
        json.put("canWrite", env.canWrite(object));
        json.put("canCreate", env.canCreate(object, null));
        json.put("canDelete", deletable(env, object));
        return json;
    }

    /** the readable target of a link, null if none */
    static JsonObject linkTarget(Env env, JsonObject link) {
        Long target = env.linkTarget(link.getId());
        return target != null ? readable(env, target) : null;
    }

    /** the target of a link if it lies in the recycle bin and the caller may read it, else null */
    static JsonObject deletedLinkTarget(Env env, JsonObject link) {
        Long target = env.linkTarget(link.getId());
        JsonObject object = target != null ? env.object(target) : null;
        return object != null && deleted(object) && env.canRead(object) ? object : null;
    }

    /** the local name of the readable parent of an object, null if none */
    static String parentName(Ctx ctx, long id) {
        Long parent = ctx.env.parent(id);
        JsonObject object = parent != null ? readable(ctx.env, parent) : null;
        return object != null ? localName(object, ctx.lang) : null;
    }

    static List<JsonObject> readableChildren(Env env, long id) {
        List<JsonObject> result = new ArrayList<>();
        for (Long child : env.children(id)) {
            JsonObject object = readable(env, child);
            if (object != null) result.add(object);
        }
        return result;
    }

    private static void sort(Ctx ctx, List<JsonObject> objects) {
        objects.sort(Comparator.comparing((JsonObject o) -> !ctx.isDirectory(o.getJevisClass()))
                .thenComparing(o -> localName(o, ctx.lang), NaturalOrder.NAMES)
                .thenComparing(JsonObject::getId));
    }

    /** {@code GET tree?parent=}: readable children, or the roots (readable objects without readable parent) */
    static List<Map<String, Object>> tree(Ctx ctx, Long parent) throws WebEdit.Stop {
        Env env = ctx.env;
        List<JsonObject> objects;
        if (parent != null) {
            JsonObject object = require(env, parent);
            objects = readableChildren(env, object.getId());
        } else {
            objects = new ArrayList<>();
            for (JsonObject object : env.objects()) {
                if (deleted(object) || !env.canRead(object)) continue;
                Long p = env.parent(object.getId());
                if (p == null || readable(env, p) == null) objects.add(object);
            }
        }
        sort(ctx, objects);
        List<Map<String, Object>> result = new ArrayList<>();
        for (JsonObject object : objects) {
            Map<String, Object> item = item(ctx, object);
            if (parent == null) item.put("rootGroup", rootGroup(ctx, object, Boolean.TRUE.equals(item.get("hasChildren"))));
            result.add(item);
        }
        return result;
    }

    static final String CLASS_CC_PLUGIN = "Control Center Plugin";
    static final String CLASS_CC = "Control Center";
    static final String CLASS_GROUP = "Group";
    static final String CLASS_ORGANIZATION = "Organization";
    static final String CLASS_BUILDING = "Building";

    /**
     * For a root of {@code GET tree}: the virtual folder a client may collect it in, or null when it is a real root.
     * Real roots have no parent (System, recycle bin), are organisations/buildings, or have readable children.
     * Objects that are only on top because their parent is not readable become PLUGINS (Control Center modules),
     * GROUPS (user groups) or OTHER. Display only: the list itself is unchanged.
     */
    static String rootGroup(Ctx ctx, JsonObject object, boolean hasChildren) {
        if (ctx.env.parent(object.getId()) == null) return null;
        String c = object.getJevisClass();
        if (ctx.isA(c, CLASS_CC_PLUGIN) || ctx.isA(c, CLASS_CC)) return "PLUGINS";
        if (ctx.isA(c, CLASS_GROUP)) return "GROUPS";
        if (ctx.isA(c, CLASS_ORGANIZATION) || ctx.isA(c, CLASS_BUILDING) || hasChildren) return null;
        return "OTHER";
    }

    /** the readable ancestors from the top down, without the object */
    static List<JsonObject> ancestors(Env env, long id) {
        LinkedList<JsonObject> path = new LinkedList<>();
        Set<Long> seen = new HashSet<>(Collections.singletonList(id));
        Long current = env.parent(id);
        while (current != null && seen.add(current)) {
            JsonObject object = readable(env, current);
            if (object == null) break;
            path.addFirst(object);
            current = env.parent(current);
        }
        return path;
    }

    /** {@code GET tree/path?id=}: the ids from the root to the object */
    static Map<String, Object> path(Ctx ctx, long id) throws WebEdit.Stop {
        JsonObject object = require(ctx.env, id);
        List<Long> ids = new ArrayList<>();
        for (JsonObject a : ancestors(ctx.env, id)) ids.add(a.getId());
        ids.add(object.getId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ids", ids);
        return result;
    }

    /** {@code GET tree/search?q=&class=&limit=} */
    static List<Map<String, Object>> search(Ctx ctx, String q, String jevisClass, Integer limit) {
        Env env = ctx.env;
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        int max = limit == null || limit < 1 ? 50 : Math.min(limit, 500);
        Set<String> classes = null;
        if (jevisClass != null && !jevisClass.trim().isEmpty()) {
            classes = new HashSet<>(ctx.heirs(jevisClass.trim()));
            classes.add(jevisClass.trim());
        }
        List<JsonObject> hits = new ArrayList<>();
        for (JsonObject object : env.objects()) {
            if (deleted(object) || !env.canRead(object)) continue;
            if (classes != null && !classes.contains(object.getJevisClass())) continue;
            if (!query.isEmpty() && !matches(object, query)) continue;
            hits.add(object);
        }
        hits.sort(Comparator.comparing((JsonObject o) -> localName(o, ctx.lang), NaturalOrder.NAMES).thenComparing(JsonObject::getId));
        List<Map<String, Object>> result = new ArrayList<>();
        for (JsonObject object : hits) {
            if (result.size() >= max) break;
            Map<String, Object> json = item(ctx, object);
            List<String> path = new ArrayList<>();
            for (JsonObject a : ancestors(env, object.getId())) path.add(localName(a, ctx.lang));
            json.put("path", path);
            result.add(json);
        }
        return result;
    }

    private static boolean matches(JsonObject object, String query) {
        if (String.valueOf(object.getId()).equals(query)) return true;
        if (object.getName() != null && object.getName().toLowerCase(Locale.ROOT).contains(query)) return true;
        for (String name : localNames(object).values()) {
            if (name.toLowerCase(Locale.ROOT).contains(query)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- object and form

    /** {@code GET objects/{id}} */
    static Map<String, Object> object(Ctx ctx, long id) throws Exception {
        Env env = ctx.env;
        ctx.origin = null; /* the detail is read after changes of the same request (create, save) */
        JsonObject object = require(env, id);
        Map<String, Object> json = item(ctx, object);
        json.put("localNames", localNames(object));
        json.put("isPublic", object.getisPublic());
        Long parentId = env.parent(id);
        JsonObject parent = parentId != null ? readable(env, parentId) : null;
        json.put("parent", parent != null ? WebAdmin.ref(parent) : null);

        JsonObject form = object;
        if (CLASS_LINK.equals(object.getJevisClass())) {
            JsonObject target = linkTarget(env, object);
            if (target != null) form = target;
        }
        boolean readOnly = !env.canWrite(form);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("object", json);
        result.put("attributes", form == object && CLASS_LINK.equals(object.getJevisClass()) ? new ArrayList<>() : fields(ctx, form, readOnly));
        result.put("attributesOf", form != object ? WebAdmin.ref(form) : null);
        result.put("version", objectVersion(env, object));
        result.put("canWrite", env.canWrite(object));
        result.put("canDelete", deletable(env, object));
        result.put("canCreate", env.canCreate(object, null));
        /* E10.3: calculation output and progress of data rows */
        WebDataSettings.addBlocks(ctx, form, result);
        /* E10.4: the data source channels that write into a data row */
        WebDataSources.addBlocks(ctx, form, result);
        /* where the values come from and which calculations use them */
        WebOrigin.addBlocks(ctx, form, result);
        return result;
    }

    static List<Map<String, Object>> fields(Ctx ctx, JsonObject object, boolean readOnly) throws Exception {
        Map<String, JsonAttribute> attributes = new HashMap<>();
        for (JsonAttribute attribute : ctx.env.attributes(object.getId())) attributes.put(attribute.getType(), attribute);
        List<Map<String, Object>> fields = new ArrayList<>();
        /* the types of the class, not the attributes: deleted types are not shown (as the CC) */
        for (JsonType type : ctx.types(object.getJevisClass())) {
            JsonAttribute attribute = attributes.get(type.getName());
            if (attribute == null) continue;
            /* finer site roles: "Konfiguration" (edit) is enough for the settings of a row (rule "settings") */
            fields.add(field(ctx, object, type, attribute, readOnly && !settingsGrant(ctx.env, object, type.getName())));
        }
        return fields;
    }

    /**
     * The editor of a type, as {@code GenericAttributeExtension.getEditor}.
     */
    static String editor(String jevisClass, JsonType type) {
        String gui = type.getGuiType();
        switch (type.getPrimitiveType()) {
            case JEVisConstants.PrimitiveType.STRING:
                if (CLASS_CALCULATION.equals(jevisClass) && ATTRIBUTE_EXPRESSION.equals(type.getName())) return "expression";
                if (gui == null || gui.equalsIgnoreCase(GUIConstants.BASIC_TEXT.getId())) return "text";
                if (gui.equalsIgnoreCase(GUIConstants.BASIC_TEXT_MULTI.getId())) return "textarea";
                if (gui.equalsIgnoreCase(GUIConstants.BASIC_TEXT_DATE_FULL.getId())) return "date";
                if (gui.equalsIgnoreCase(GUIConstants.TARGET_OBJECT.getId())) return "objectTarget";
                if (gui.equalsIgnoreCase(GUIConstants.TARGET_ATTRIBUTE.getId())) return "attributeTarget";
                if (gui.equalsIgnoreCase(GUIConstants.BASIC_PASSWORD.getId())) return "password";
                if (gui.equalsIgnoreCase(GUIConstants.DATE_TIME.getId())) return "datetime";
                if (gui.equalsIgnoreCase(GUIConstants.BASIC_TEXT_TIME.getId())) return "time";
                if (gui.equalsIgnoreCase(GUIConstants.TIME_ZONE.getId())) return "timezone";
                if (gui.equalsIgnoreCase(GUIConstants.BASIC_ENUM.getId())) return "enum";
                if (gui.equalsIgnoreCase(GUIConstants.DYNAMIC_ENUM.getId())) return "dynamicEnum";
                if (gui.equalsIgnoreCase(GUIConstants.LOCALE.getId())) return "language";
                if (gui.equalsIgnoreCase(GUIConstants.CALENDAR.getId())) return "calendar";
                if (gui.equalsIgnoreCase(GUIConstants.PERIOD.getId())) return "period";
                if (schema(type) != null) return "json";
                return "text";
            case JEVisConstants.PrimitiveType.BOOLEAN:
                return "boolean";
            case JEVisConstants.PrimitiveType.FILE:
                if (gui != null && gui.equals(GUIConstants.HTML_FORMAT.getId())) return "html";
                if (gui != null && gui.equalsIgnoreCase(GUIConstants.GPS.getId())) return "gps";
                return "file";
            case JEVisConstants.PrimitiveType.DOUBLE:
                return "number";
            case JEVisConstants.PrimitiveType.PASSWORD_PBKDF2:
                return "passwordHash";
            case JEVisConstants.PrimitiveType.LONG:
                return "integer";
            case JEVisConstants.PrimitiveType.SELECTION:
                return "selection";
            case JEVisConstants.PrimitiveType.MULTI_SELECTION:
                return "multiSelection";
            default:
                return "text";
        }
    }

    /** the JSON model of a configuration type, null if none */
    static String schema(JsonType type) {
        String gui = type.getGuiType();
        if (gui == null || type.getPrimitiveType() != JEVisConstants.PrimitiveType.STRING) return null;
        if (gui.equalsIgnoreCase(GUIConstants.GAP_FILLING_CONFIG.getId())) return "gapFilling";
        if (gui.equalsIgnoreCase(GUIConstants.LIMITS_CONFIG.getId())) return "limits";
        if (gui.equalsIgnoreCase(GUIConstants.DELTA_CONFIG.getId())) return "delta";
        if (gui.equalsIgnoreCase(GUIConstants.ALARM_CONFIG.getId())) return "alarm";
        if (gui.equalsIgnoreCase(GUIConstants.RANGING_VALUE.getId())) return "rangingValue";
        if (gui.equalsIgnoreCase(GUIConstants.SCHEDULE.getId())) return "schedule";
        if (gui.equalsIgnoreCase(GUIConstants.WEB_VIEW.getId())) return "webView";
        if (gui.equalsIgnoreCase(GUIConstants.OPC_PROTOCOL.getId())) return "opcProtocol";
        return null;
    }

    static boolean isTargetSelector(JsonType type) {
        return type.getPrimitiveType() == JEVisConstants.PrimitiveType.LONG && type.getGuiType() != null
                && type.getGuiType().equalsIgnoreCase(GUIConstants.BASIC_TARGET_LONG.getId());
    }

    /** a STRING target attribute or a LONG target selector (values may be remapped by a copy) */
    static boolean isTarget(JsonType type) {
        String editor = editor(type.getJevisClass(), type);
        return "objectTarget".equals(editor) || "attributeTarget".equals(editor) || isTargetSelector(type);
    }

    static Map<String, Object> field(Ctx ctx, JsonObject object, JsonType type, JsonAttribute attribute, boolean readOnly) throws Exception {
        Env env = ctx.env;
        String editor = editor(object.getJevisClass(), type);
        JsonSample latest = attribute.getLatestValue();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("name", type.getName());
        JsonI18nType i18n = ctx.i18nType(object.getJevisClass(), type);
        json.put("label", ctx.pick(i18n != null ? i18n.getNames() : null, type.getName()));
        json.put("description", ctx.pick(i18n != null ? i18n.getDescriptions() : null, type.getDescription()));
        json.put("primitiveType", type.getPrimitiveType());
        json.put("guiType", type.getGuiType());
        json.put("editor", editor);
        json.put("validity", type.getValidity() == JEVisConstants.Validity.AT_DATE || validFrom(object.getJevisClass(), type.getName())
                ? "AT_DATE" : "LAST");
        json.put("schema", "json".equals(editor) ? schema(type) : null);
        boolean password = "password".equals(editor) || "passwordHash".equals(editor);
        if (password) {
            json.put("value", null);
            json.put("isSet", latest != null && latest.getValue() != null && !latest.getValue().isEmpty());
        } else {
            json.put("value", value(ctx, object, type, editor, latest));
        }
        json.put("ts", latest != null ? isoTs(latest.getTs(), ctx.zone) : null);
        json.put("note", latest != null ? latest.getNote() : null);
        json.put("sampleCount", attribute.getSampleCount());
        json.put("inputUnit", attribute.getInputUnit());
        json.put("displayUnit", attribute.getDisplayUnit());
        json.put("inputSampleRate", attribute.getInputSampleRate());
        json.put("displaySampleRate", attribute.getDisplaySampleRate());
        json.put("options", options(ctx, object, type, editor));
        json.put("target", targets(ctx, editor, type, latest));
        json.put("readOnly", readOnly);
        json.put("version", sampleVersion(latest));
        return json;
    }

    /** E10.3: Clean Data attributes edited with a valid-from date in the CC ({@code CleanDataExtension}) */
    static final List<String> CLEAN_DATA_VALID_FROM = Collections.unmodifiableList(Arrays.asList(
            ATTRIBUTE_PERIOD, "Conversion to Differential", "Value Multiplier"));

    static boolean validFrom(String jevisClass, String attribute) {
        return CLASS_CLEAN_DATA.equals(jevisClass) && CLEAN_DATA_VALID_FROM.contains(attribute);
    }

    static String isoTs(String sampleTs, DateTimeZone zone) {
        Long millis = sampleTs != null ? ResourceWebNotes.millis(sampleTs) : null;
        return millis != null ? WebEdit.iso(millis, zone) : sampleTs;
    }

    private static Object value(Ctx ctx, JsonObject object, JsonType type, String editor, JsonSample latest) throws Exception {
        if ("expression".equals(editor)) return expression(ctx, object, latest);
        if (latest == null || latest.getValue() == null) return null;
        String raw = latest.getValue();
        switch (editor) {
            case "number":
                try {
                    return Double.parseDouble(raw.trim());
                } catch (NumberFormatException e) {
                    return raw;
                }
            case "integer":
                try {
                    return Long.parseLong(raw.trim());
                } catch (NumberFormatException e) {
                    return raw;
                }
            case "boolean":
                return WebAdmin.bool(raw);
            case "file":
            case "html":
            case "gps":
                return fileValue(ctx, object, type, editor, latest);
            default:
                return raw;
        }
    }

    private static Map<String, Object> fileValue(Ctx ctx, JsonObject object, JsonType type, String editor, JsonSample latest) throws Exception {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("fileName", latest.getValue());
        Long size = ctx.env.fileSize(object.getId(), type.getName(), latest);
        json.put("size", size);
        if (SecretFiles.isSecret(object.getJevisClass(), type.getName()) && !ctx.env.canWrite(object)) {
            /* secret key file: name and size only, no download without write right */
            json.put("url", null);
            json.put("locked", true);
            return json;
        }
        json.put("url", "objects/" + object.getId() + "/attributes/" + type.getName() + "/file?ts=" + isoTs(latest.getTs(), DateTimeZone.UTC));
        if ("html".equals(editor) && size != null && size <= 1024 * 1024) {
            byte[] content = ctx.env.file(object.getId(), type.getName(), latest);
            json.put("content", content != null ? new String(content, StandardCharsets.UTF_8) : null);
        } else if ("gps".equals(editor) && size != null && size <= 1024 * 1024) {
            byte[] content = ctx.env.file(object.getId(), type.getName(), latest);
            Map<String, Double> point = content != null ? gpxPoint(content) : null;
            if (point != null) json.putAll(point);
        }
        return json;
    }

    private static List<Map<String, Object>> options(Ctx ctx, JsonObject object, JsonType type, String editor) {
        List<Map<String, Object>> options = new ArrayList<>();
        if ("enum".equals(editor)) {
            /* the entries of the Enum objects, labelled from /i18n like the dynamic enums (else the entry itself) */
            JsonI18nType i18n = ctx.i18nType(object.getJevisClass(), type);
            Map<String, Json18nEnum> labels = i18n != null && i18n.getEnums() != null ? i18n.getEnums() : Collections.emptyMap();
            for (String entry : enumEntries(ctx, object.getJevisClass(), type.getName())) {
                Map<String, Object> option = new LinkedHashMap<>();
                option.put("value", entry);
                Json18nEnum label = labels.get(entry);
                option.put("label", ctx.pick(label != null ? label.getNames() : null, entry));
                options.add(option);
            }
            return options;
        }
        if ("dynamicEnum".equals(editor)) {
            JsonI18nType i18n = ctx.i18nType(object.getJevisClass(), type);
            return i18n != null ? enumOptions(ctx, i18n) : options;
        }
        return null;
    }

    /** the entries of an i18n type as {@code {value, label}} in the order of the language */
    static List<Map<String, Object>> enumOptions(Ctx ctx, JsonI18nType i18n) {
        List<Map<String, Object>> options = new ArrayList<>();
        if (i18n == null || i18n.getEnums() == null) return options;
        List<Map.Entry<String, Json18nEnum>> entries = new ArrayList<>(i18n.getEnums().entrySet());
        entries.sort(Comparator.comparing((Map.Entry<String, Json18nEnum> e) -> position(e.getValue(), ctx.lang)).thenComparing(Map.Entry::getKey));
        for (Map.Entry<String, Json18nEnum> e : entries) {
            Map<String, Object> option = new LinkedHashMap<>();
            option.put("value", e.getKey());
            option.put("label", ctx.pick(e.getValue() != null ? e.getValue().getNames() : null, e.getKey()));
            options.add(option);
        }
        return options;
    }

    /** CalcInputType: the values of "Input Data Type" of class Input */
    static final List<String> INPUT_TYPES = Collections.unmodifiableList(Arrays.asList("PERIODIC", "STATIC", "NON_PERIODIC", "ASYNC"));

    /** the input types of a calculation input with the labels of /i18n (Input → Input Data Type), else the values */
    static List<Map<String, Object>> inputTypes(Ctx ctx) {
        JsonType type = ctx.type(CLASS_INPUT, INPUT_TYPE);
        JsonI18nType i18n = null;
        if (type != null) {
            i18n = ctx.i18nType(CLASS_INPUT, type);
        } else {
            JsonI18nClass c = ctx.i18n(CLASS_INPUT);
            if (c != null && c.getTypes() != null) {
                for (JsonI18nType t : c.getTypes()) {
                    if (t != null && INPUT_TYPE.equalsIgnoreCase(t.getType())) i18n = t;
                }
            }
        }
        List<Map<String, Object>> options = enumOptions(ctx, i18n);
        for (String value : INPUT_TYPES) {
            boolean known = false;
            for (Map<String, Object> o : options) known |= value.equals(o.get("value"));
            if (known) continue;
            Map<String, Object> option = new LinkedHashMap<>();
            option.put("value", value);
            option.put("label", value);
            options.add(option);
        }
        return options;
    }

    private static int position(Json18nEnum value, String lang) {
        if (value == null || value.getPositions() == null) return Integer.MAX_VALUE;
        Integer p = value.getPositions().get(lang);
        if (p == null) p = value.getPositions().get("en");
        if (p == null && !value.getPositions().isEmpty()) p = value.getPositions().values().iterator().next();
        return p != null ? p : Integer.MAX_VALUE;
    }

    /** {@code EnumEditor.getEnumList}: the entries of the "Constants" of the "Enum" objects of the class */
    static List<String> enumEntries(Ctx ctx, String jevisClass, String attribute) {
        Env env = ctx.env;
        List<String> entries = new ArrayList<>();
        Set<String> enumClasses = new HashSet<>(ctx.heirs(CLASS_ENUM));
        enumClasses.add(CLASS_ENUM);
        Set<String> constantClasses = new HashSet<>(ctx.heirs(CLASS_CONSTANTS));
        constantClasses.add(CLASS_CONSTANTS);
        try {
            for (JsonObject enumObject : env.objects()) {
                if (deleted(enumObject) || !enumClasses.contains(enumObject.getJevisClass())) continue;
                if (!jevisClass.equals(latestValue(env, enumObject.getId(), "JEVisClass"))) continue;
                for (Long child : env.children(enumObject.getId())) {
                    JsonObject constants = env.object(child);
                    if (deleted(constants) || !constantClasses.contains(constants.getJevisClass())) continue;
                    if (!attribute.equals(latestValue(env, child, "Attribute"))) continue;
                    String list = latestValue(env, child, "Entries");
                    if (list != null) {
                        for (String entry : list.split(";")) {
                            if (!entry.isEmpty() && !entries.contains(entry)) entries.add(entry);
                        }
                    }
                }
            }
        } catch (Exception e) {
            return entries;
        }
        return entries;
    }

    static String latestValue(Env env, long id, String attribute) throws Exception {
        List<JsonSample> latest = env.latestSamples(id, attribute, 1);
        return latest != null && !latest.isEmpty() ? latest.get(0).getValue() : null;
    }

    /** one target of a target string */
    static final class Target {
        final long id;
        final String attribute;

        Target(long id, String attribute) {
            this.id = id;
            this.attribute = attribute;
        }
    }

    /** {@code "<id>:<attribute>"}, several separated by ";" ({@code TargetHelper}) */
    static List<Target> parseTargets(String value) {
        List<Target> targets = new ArrayList<>();
        if (value == null) return targets;
        for (String part : value.split(";")) {
            if (part.trim().isEmpty()) continue;
            Matcher m = TARGET_PART.matcher(part);
            if (!m.matches()) return null;
            String attribute = m.group(2) != null && !m.group(2).trim().isEmpty() ? m.group(2).trim() : null;
            targets.add(new Target(Long.parseLong(m.group(1)), attribute));
        }
        return targets;
    }

    /** rewrites the ids of a target string that are in the map (a copy points to the copies) */
    static String remapTargets(String value, Map<Long, Long> ids) {
        if (value == null || ids.isEmpty()) return value;
        StringBuilder result = new StringBuilder();
        String[] parts = value.split(";", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) result.append(';');
            Matcher m = TARGET_PART.matcher(parts[i]);
            if (m.matches()) {
                Long mapped = ids.get(Long.parseLong(m.group(1)));
                if (mapped != null) {
                    result.append(mapped);
                    if (m.group(2) != null) result.append(':').append(m.group(2));
                    continue;
                }
            }
            result.append(parts[i]);
        }
        return result.toString();
    }

    private static List<Map<String, Object>> targets(Ctx ctx, String editor, JsonType type, JsonSample latest) {
        boolean target = "objectTarget".equals(editor) || "attributeTarget".equals(editor) || isTargetSelector(type);
        if (!target) return null;
        List<Map<String, Object>> result = new ArrayList<>();
        List<Target> targets = latest != null ? parseTargets(latest.getValue()) : null;
        if (targets == null) return result;
        for (Target t : targets) {
            JsonObject object = readable(ctx.env, t.id);
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", t.id);
            json.put("attribute", t.attribute);
            json.put("name", object != null ? localName(object, ctx.lang) : null);
            json.put("parentName", object != null ? parentName(ctx, object.getId()) : null);
            json.put("jevisClass", object != null ? object.getJevisClass() : null);
            json.put("readable", object != null);
            result.add(json);
        }
        return result;
    }

    // ---------------------------------------------------------------- calculation expression

    static List<JsonObject> inputs(Env env, long calculation) {
        List<JsonObject> inputs = new ArrayList<>();
        for (JsonObject child : readableChildren(env, calculation)) {
            if (CLASS_INPUT.equals(child.getJevisClass())) inputs.add(child);
        }
        inputs.sort(Comparator.comparing(JsonObject::getId));
        return inputs;
    }

    private static Map<String, Object> expression(Ctx ctx, JsonObject calculation, JsonSample latest) throws Exception {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("expression", latest != null ? latest.getValue() : null);
        List<Map<String, Object>> list = new ArrayList<>();
        Set<String> identifiers = new HashSet<>(Arrays.asList("Pi", "E"));
        for (JsonObject input : inputs(ctx.env, calculation.getId())) {
            Map<String, Object> i = new LinkedHashMap<>();
            i.put("id", input.getId());
            String identifier = latestValue(ctx.env, input.getId(), INPUT_IDENTIFIER);
            if (identifier != null) identifiers.add(identifier);
            i.put("identifier", identifier);
            String target = latestValue(ctx.env, input.getId(), INPUT_DATA);
            i.put("target", target);
            List<Target> targets = parseTargets(target);
            JsonObject targetObject = targets != null && !targets.isEmpty() ? readable(ctx.env, targets.get(0).id) : null;
            i.put("targetName", targetObject != null ? localName(targetObject, ctx.lang) : null);
            i.put("targetParentName", targetObject != null ? parentName(ctx, targetObject.getId()) : null);
            i.put("inputType", latestValue(ctx.env, input.getId(), INPUT_TYPE));
            i.put("canWrite", ctx.env.canWrite(input));
            list.add(i);
        }
        json.put("inputs", list);
        json.put("inputTypes", inputTypes(ctx));
        List<String> unknown = new ArrayList<>();
        if (latest != null && latest.getValue() != null) {
            Matcher m = VARIABLE.matcher(latest.getValue());
            while (m.find()) {
                if (!identifiers.contains(m.group(1)) && !unknown.contains(m.group(1))) unknown.add(m.group(1));
            }
        }
        json.put("unknownVariables", unknown);
        return json;
    }

    // ---------------------------------------------------------------- writing values

    /** the object whose attributes the form shows: the target of a link, else the object */
    static JsonObject formObject(Env env, long id) throws WebEdit.Stop {
        JsonObject object = require(env, id);
        if (CLASS_LINK.equals(object.getJevisClass())) {
            JsonObject target = linkTarget(env, object);
            if (target == null) throw WebEdit.Stop.notFound("Link target not found");
            return target;
        }
        return object;
    }

    static JsonAttribute attribute(Env env, long id, String name) {
        for (JsonAttribute attribute : env.attributes(id)) {
            if (name.equals(attribute.getType())) return attribute;
        }
        return null;
    }

    /**
     * Finer site roles, rule "settings" (user 2026-12-17 "Konfiguration is enough"): the write right on the object, or
     * {@link AreaRules#settingsGrant} for a settings attribute of a row.
     *
     * @param attribute null for unit and sample rate (any attribute)
     */
    static boolean canWriteSettings(Env env, JsonObject object, String attribute) {
        return env.canWrite(object) || settingsGrant(env, object, attribute);
    }

    /** the delete right as the tree and the form show it: area directories of a site are deleted by Sys Admins only */
    static boolean deletable(Env env, JsonObject object) {
        if (!env.canDelete(object)) return false;
        AreaRules rules = env.areaRules();
        return rules == null || rules.protectedDirectory(object) == null;
    }

    /** like {@link #canWriteSettings} for deleting samples ({@link AreaRules#settingsDeleteGrant}) */
    static boolean canDeleteSettings(Env env, JsonObject object, String attribute) {
        if (env.canDelete(object)) return true;
        AreaRules rules = env.areaRules();
        return rules != null && rules.settingsDeleteGrant(object, attribute);
    }

    /**
     * Whether the derived values of the row may be reset (recalculation, dependents after an entry or a deletion):
     * the write right, or (finer site roles) "Konfiguration" edit for the settings of the row. Only derived values are
     * deleted, so the delete right is not needed (E10.3).
     */
    static boolean canReset(Env env, JsonObject row) {
        return env.canWrite(row) || settingsGrant(env, row, null);
    }

    static boolean settingsGrant(Env env, JsonObject object, String attribute) {
        AreaRules rules = env.areaRules();
        return rules != null && rules.settingsGrant(object, attribute);
    }

    private static JsonType requireType(Ctx ctx, JsonObject object, String name) throws WebEdit.Stop {
        JsonType type = ctx.type(object.getJevisClass(), name);
        if (type == null) throw WebEdit.Stop.notFound("Attribute not found");
        return type;
    }

    static Map<String, Object> currentField(Ctx ctx, JsonObject object, JsonType type) throws Exception {
        JsonAttribute attribute = attribute(ctx.env, object.getId(), type.getName());
        if (attribute == null) attribute = new JsonAttribute();
        return field(ctx, object, type, attribute, !canWriteSettings(ctx.env, object, type.getName()));
    }

    static WebEdit.Stop invalid(String message) {
        return WebAdmin.stop(400, CODE_INVALID_VALUE, message);
    }

    /**
     * {@code PUT objects/{id}/attributes/{name}} {@code {value, from?, note?, version?}}: a new sample at {@code from}
     * (default now); a sample at the same time is replaced. {@code version} (of the field) is checked if given.
     */
    static WebEdit.Reply setValue(Ctx ctx, long id, String name, String body) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        JsonObject object = formObject(env, id);
        JsonType type = requireType(ctx, object, name);
        if (!canWriteSettings(env, object, name)) throw WebAdmin.stop(403, CODE_RIGHTS, "No write right on this object");
        String version = WebEdit.text(json, "version");
        if (version != null && !version.trim().isEmpty()) {
            /* the same source as the version the form got (field): the latest value of the attribute list. The sample
               table gives booleans as "0"/"1", the attribute list as "false"/"true", so a check against the samples
               refused every change of a checkbox that had a value */
            JsonAttribute current = attribute(env, object.getId(), name);
            if (!version.trim().equals(sampleVersion(current != null ? current.getLatestValue() : null))) {
                return WebEdit.Reply.conflict(currentField(ctx, object, type));
            }
        }
        DateTime from = json.hasNonNull("from") ? WebEdit.timestamp(WebEdit.text(json, "from"), ctx.zone, "from") : DateTime.now(ctx.zone);
        String note = WebEdit.text(json, "note");
        String editor = editor(object.getJevisClass(), type);
        JsonNode value = json.get("value");

        if ("expression".equals(editor) && value != null && value.isObject()) {
            String expression = text(value.get("expression"));
            syncInputs(ctx, object, value.get("inputs"));
            if (expression != null) writeValue(env, object, type, from, expression, note);
            return WebEdit.Reply.ok(currentField(ctx, object, type));
        }
        if ("file".equals(editor)) throw invalid("Files are uploaded with POST …/file");
        if ("html".equals(editor)) {
            String html = text(value);
            if (html == null) throw invalid("value missing");
            writeFile(env, object, type, from, name.replaceAll("[^A-Za-z0-9_-]", "_") + ".html", html.getBytes(StandardCharsets.UTF_8));
            return WebEdit.Reply.ok(currentField(ctx, object, type));
        }
        if ("gps".equals(editor)) {
            if (value == null || !value.isObject()) throw invalid("value must be {lat, lon, ele}");
            Double lat = number(value.get("lat")), lon = number(value.get("lon")), ele = number(value.get("ele"));
            if (lat == null || lon == null || lat < -90 || lat > 90 || lon < -180 || lon > 180) throw invalid("Invalid coordinates");
            writeFile(env, object, type, from, "location.gpx", gpx(lat, lon, ele == null ? 0d : ele));
            return WebEdit.Reply.ok(currentField(ctx, object, type));
        }
        if ("passwordHash".equals(editor) && CLASS_USER.equals(object.getJevisClass())) {
            if (object.getId() == env.userId()) throw WebAdmin.stop(400, CODE_SELF, "Change your own password in your account settings");
            if (!PasswordResetPolicy.isValidPassword(text(value))) {
                throw WebAdmin.stop(400, CODE_PASSWORD, "The password does not meet the password policy (at least "
                        + PasswordResetPolicy.MIN_PASSWORD_LENGTH + " characters)");
            }
        }
        String stored = validate(ctx, object, type, editor, value);
        if (env.correctionsRecorded(object, name)) {
            /* R11: overwriting a value of a raw data row needs a reason */
            List<JsonSample> atTime = env.samples(object.getId(), name, from, from, 1);
            String reason = WebEdit.reason(json, "reason");
            if (atTime != null && !atTime.isEmpty() && reason == null) return WebEdit.Reply.reasonRequired();
            env.correction(reason, SampleHistory.SOURCE_ADMIN);
        }
        writeValue(env, object, type, from, stored, note);
        if ("boolean".equals(editor) && "true".equals(stored)) writeDefaultConfig(ctx, object, name, from);
        return WebEdit.Reply.ok(currentField(ctx, object, type));
    }

    /** E10.3: the configuration attribute switched on by an "… Enabled" attribute of Clean Data */
    static final Map<String, String> ENABLED_CONFIGS;

    static {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("Limits Enabled", "Limits Configuration");
        map.put("Delta Enabled", "Delta Config");
        map.put("GapFilling Enabled", "Gap Filling Config");
        ENABLED_CONFIGS = Collections.unmodifiableMap(map);
    }

    /**
     * Switching Limits/Delta/GapFilling on while the configuration has no sample writes the default configuration
     * of the CC editors ({@code createDefaultConfig}).
     */
    private static void writeDefaultConfig(Ctx ctx, JsonObject object, String enabledAttribute, DateTime from) throws Exception {
        String configName = ENABLED_CONFIGS.get(enabledAttribute);
        if (configName == null) return;
        JsonType configType = ctx.type(object.getJevisClass(), configName);
        if (configType == null) return;
        List<JsonSample> latest = ctx.env.latestSamples(object.getId(), configName, 1);
        if (latest != null && !latest.isEmpty() && latest.get(0).getValue() != null && !latest.get(0).getValue().trim().isEmpty()) return;
        String config = defaultConfig(schema(configType), ctx.lang);
        if (config != null) writeValue(ctx.env, object, configType, from, config, null);
    }

    /** the name of a configuration step ({@code newobject.title1}, {@code newobject.title2}) in the language */
    static String stepName(int step, String lang) {
        String fallback = "Level " + step;
        try {
            Map<String, String> names = I18n.getInstance().getTranslationMap("newobject.title" + step);
            String name = names.get(lang);
            if (name == null || name.startsWith("*")) name = names.get("en");
            return name != null && !name.startsWith("*") ? name : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    /** {@code JsonGapFillingConfig} of the CC defaults: interpolation up to one hour, else average of the weekday */
    static JsonGapFillingConfig gapEntry(int step, String lang) {
        JsonGapFillingConfig config = new JsonGapFillingConfig();
        config.setName(stepName(step, lang));
        if (step == 1) {
            config.setType("INTERPOLATION");
            config.setBoundary("3600000");
        } else {
            config.setType("AVERAGE");
            config.setBoundary("2592000000");
            config.setBindtospecific("WEEKDAY");
            config.setReferenceperiodcount("1");
            config.setReferenceperiod("MONTH");
        }
        return config;
    }

    /** the CC default configuration of a schema ({@code LimitEditor}, {@code DeltaEditor}, {@code GapFillingEditor}) */
    static String defaultConfig(String schema, String lang) {
        try {
            switch (schema == null ? "" : schema) {
                case "limits": {
                    List<JsonLimitsConfig> list = new ArrayList<>();
                    for (int step = 1; step <= 2; step++) {
                        JsonLimitsConfig config = new JsonLimitsConfig();
                        config.setName(stepName(step, lang));
                        list.add(config);
                    }
                    return PRETTY.writeValueAsString(list);
                }
                case "gapFilling":
                    return PRETTY.writeValueAsString(Arrays.asList(gapEntry(1, lang), gapEntry(2, lang)));
                case "delta": {
                    JsonDeltaConfig config = new JsonDeltaConfig();
                    config.setName("Delta Configuration");
                    config.setMin("0");
                    config.setMax("0");
                    config.setMaxConfig(gapEntry(2, lang));
                    return PRETTY.writeValueAsString(config);
                }
                default:
                    return null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    static Double number(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isNumber()) return node.asDouble();
        try {
            return Double.parseDouble(node.asText().trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static void writeValue(Env env, JsonObject object, JsonType type, DateTime from, String value, String note) throws Exception {
        int count = env.writeSamples(object.getId(), type.getName(), type.getPrimitiveType(),
                new ArrayList<>(Collections.singletonList(WebEdit.sample(from, value, note))));
        env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(object.getId(), type.getName(), count, WEB_LOG + "-value"));
    }

    private static void writeFile(Env env, JsonObject object, JsonType type, DateTime from, String fileName, byte[] content) throws Exception {
        if (content.length > MAX_FILE_BYTES) throw invalid("The file is larger than 20 MB");
        try {
            WebEdit.storedFile(object.getId(), type.getName(), from, fileName);
        } catch (java.io.IOException e) {
            throw invalid("Invalid file name");
        } catch (Exception e) {
            /* the file directory is not configured (tests) */
        }
        env.writeFile(object.getId(), type.getName(), from, fileName, content);
        env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(object.getId(), type.getName(), 1, WEB_LOG + "-file"));
    }

    /**
     * Checks a value for its editor and returns the text to store.
     *
     * @throws WebEdit.Stop {@code 400 INVALID_VALUE}
     */
    static String validate(Ctx ctx, JsonObject object, JsonType type, String editor, JsonNode value) throws WebEdit.Stop {
        if (value == null || value.isNull()) throw invalid("value missing");
        String text = text(value);
        switch (editor) {
            case "number": {
                Double number = number(value);
                if (number == null || number.isNaN() || number.isInfinite()) throw invalid("Not a number");
                double[] range = coordinateRange(type.getName());
                if (range != null && (number < range[0] || number > range[1])) {
                    throw invalid("Not between " + (long) range[0] + " and " + (long) range[1]);
                }
                return number.toString();
            }
            case "integer": {
                long number;
                try {
                    number = value.isIntegralNumber() ? value.asLong() : Long.parseLong(text.trim());
                } catch (NumberFormatException e) {
                    throw invalid("Not an integer");
                }
                if (isTargetSelector(type) && readable(ctx.env, number) == null) throw invalid("Target not found or not readable");
                return String.valueOf(number);
            }
            case "boolean":
                if (value.isBoolean()) return String.valueOf(value.asBoolean());
                if ("true".equalsIgnoreCase(text.trim()) || "1".equals(text.trim())) return "true";
                if ("false".equalsIgnoreCase(text.trim()) || "0".equals(text.trim())) return "false";
                throw invalid("Not a boolean");
            case "date":
            case "datetime":
            case "time":
                try {
                    return JEVisDates.printDefaultDate(dateValue(text.trim(), ctx.zone));
                } catch (Exception e) {
                    throw invalid("Not a date");
                }
            case "period":
                try {
                    return Period.parse(text.trim()).toString();
                } catch (Exception e) {
                    throw invalid("Not an ISO period (e.g. PT15M)");
                }
            case "timezone":
                try {
                    return DateTimeZone.forID(text.trim()).getID();
                } catch (Exception e) {
                    throw invalid("Unknown time zone");
                }
            case "language":
                if (!text.trim().matches("[a-zA-Z]{2,3}([_-][a-zA-Z]{2})?")) throw invalid("Not a language code");
                return text.trim();
            case "enum": {
                List<String> entries = enumEntries(ctx, object.getJevisClass(), type.getName());
                if (!entries.isEmpty() && !entries.contains(text)) throw invalid("Not one of the options");
                return text;
            }
            case "dynamicEnum": {
                List<Map<String, Object>> options = options(ctx, object, type, editor);
                if (options != null && !options.isEmpty() && options.stream().noneMatch(o -> text.equals(o.get("value")))) {
                    throw invalid("Not one of the options");
                }
                return text;
            }
            case "objectTarget":
            case "attributeTarget":
                return validateTargets(ctx, text, "attributeTarget".equals(editor));
            case "json":
                return validateJson(schema(type), value);
            case "password":
            case "passwordHash":
                if (text.isEmpty()) throw invalid("Empty password");
                return text;
            case "multiSelection":
                if (value.isArray()) {
                    List<String> parts = new ArrayList<>();
                    for (JsonNode part : value) parts.add(part.asText());
                    return String.join(";", parts);
                }
                return text;
            default:
                return text;
        }
    }

    static final String ATTRIBUTE_LATITUDE = "Latitude";
    static final String ATTRIBUTE_LONGITUDE = "Longitude";

    /**
     * Tender point 06: the valid range of the map coordinates (WGS84 degrees), null for other attributes
     */
    static double[] coordinateRange(String attribute) {
        if (ATTRIBUTE_LATITUDE.equals(attribute)) return new double[]{-90d, 90d};
        if (ATTRIBUTE_LONGITUDE.equals(attribute)) return new double[]{-180d, 180d};
        return null;
    }

    private static final Pattern PLAIN_DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern PLAIN_TIME = Pattern.compile("^(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$");

    /**
     * The instant of a date, date-time or time value. The Control Center stores all three as a full ISO date-time
     * ({@link JEVisDates#printDefaultDate}); accepted are any ISO date-time (with or without milliseconds and offset),
     * {@code yyyy-MM-dd HH:mm:ss}, a plain date {@code yyyy-MM-dd} (midnight, as {@code DateEditor}) and a plain time
     * {@code HH:mm[:ss]} (today, as {@code TimeEditor}), all in the server's zone when no offset is given.
     */
    static DateTime dateValue(String text, DateTimeZone zone) {
        if (PLAIN_DATE.matcher(text).matches()) return org.joda.time.LocalDate.parse(text).toDateTimeAtStartOfDay(zone);
        Matcher time = PLAIN_TIME.matcher(text);
        if (time.matches()) {
            return DateTime.now(zone).withTime(Integer.parseInt(time.group(1)), Integer.parseInt(time.group(2)),
                    time.group(3) != null ? Integer.parseInt(time.group(3)) : 0, 0);
        }
        try {
            return new DateTime(text, zone).withZone(zone);
        } catch (IllegalArgumentException e) {
            return JEVisDates.parseDefaultDate(text).withZone(zone);
        }
    }

    /** targets must exist and be readable; attribute targets must name a type of the target's class */
    static String validateTargets(Ctx ctx, String text, boolean attributes) throws WebEdit.Stop {
        if (text.trim().isEmpty()) return "";
        List<Target> targets = parseTargets(text);
        if (targets == null) throw invalid("Invalid target (<id>:<attribute>, several with ;)");
        for (Target t : targets) {
            JsonObject target = readable(ctx.env, t.id);
            if (target == null) throw invalid("Target " + t.id + " not found or not readable");
            if (attributes && t.attribute != null && ctx.type(target.getJevisClass(), t.attribute) == null
                    && !CLASS_LINK.equals(target.getJevisClass())) {
                throw invalid("Target " + t.id + " has no attribute " + t.attribute);
            }
        }
        return text.trim();
    }

    /** parses the JSON with its model class and returns it formatted */
    static String validateJson(String schema, JsonNode value) throws WebEdit.Stop {
        JsonNode node;
        String formatted;
        try {
            node = value.isTextual() ? (value.asText().trim().isEmpty() ? null : LENIENT.readTree(value.asText())) : value;
            if (node == null) return "";
            Class<?> model;
            switch (schema == null ? "" : schema) {
                case "gapFilling":
                    model = JsonGapFillingConfig[].class;
                    break;
                case "limits":
                    /* a single object is read as step 1 */
                    model = node.isArray() ? JsonLimitsConfig[].class : JsonLimitsConfig.class;
                    break;
                case "delta":
                    model = JsonDeltaConfig.class;
                    break;
                case "alarm":
                    model = node.isArray() ? JsonAlarmConfig[].class : JsonAlarmConfig.class;
                    break;
                case "rangingValue":
                    model = RangingValues.class;
                    break;
                case "schedule":
                    model = JsonScheduler.class;
                    break;
                default:
                    model = null;
            }
            if (model != null) LENIENT.treeToValue(node, model);
            formatted = PRETTY.writeValueAsString(node);
        } catch (Exception e) {
            if (value.isTextual() && ("webView".equals(schema) || "opcProtocol".equals(schema))) {
                /* plain text (e.g. a URL) */
                return value.asText();
            }
            throw invalid("Invalid JSON for " + schema + ": " + String.valueOf(e.getMessage()).split("\n")[0]);
        }
        checkConfig(schema, node);
        return formatted;
    }

    /** E10.3: the gap filling types the processor handles (REGRESSION is forecast only) */
    static final List<String> GAP_TYPES = Collections.unmodifiableList(Arrays.asList(
            "NONE", "STATIC", "INTERPOLATION", "DEFAULT_VALUE", "MINIMUM", "MAXIMUM", "MEDIAN", "AVERAGE", "DELETE"));
    static final List<String> GAP_REFERENCE_PERIODS = Collections.unmodifiableList(Arrays.asList("DAY", "WEEK", "MONTH", "YEAR", "ALL", "NONE"));
    static final List<String> GAP_BIND_TO = Collections.unmodifiableList(Arrays.asList("NONE", "WEEKDAY", "WEEKOFYEAR", "MONTHOFYEAR"));

    /** E10.3: value checks of the clean data configurations (numbers, gap filling options) */
    static void checkConfig(String schema, JsonNode node) throws WebEdit.Stop {
        if (schema == null || node == null) return;
        switch (schema) {
            case "limits": {
                List<JsonNode> entries = new ArrayList<>();
                if (node.isArray()) node.forEach(entries::add);
                else entries.add(node);
                for (int i = 0; i < entries.size(); i++) {
                    String where = "Limits step " + (i + 1);
                    checkNumber(entries.get(i), "min", where);
                    checkNumber(entries.get(i), "max", where);
                }
                break;
            }
            case "gapFilling":
                for (int i = 0; i < node.size(); i++) checkGapEntry(node.get(i), "Gap filling entry " + (i + 1));
                break;
            case "delta":
                checkNumber(node, "min", "Delta");
                checkNumber(node, "max", "Delta");
                JsonNode maxConfig = node.get("maxConfig");
                if (maxConfig != null && !maxConfig.isNull()) checkGapEntry(maxConfig, "Delta substitution");
                break;
            default:
        }
    }

    private static boolean blank(JsonNode node) {
        return node == null || node.isNull() || (node.isTextual() && node.asText().trim().isEmpty());
    }

    private static void checkNumber(JsonNode entry, String field, String where) throws WebEdit.Stop {
        if (entry == null || !entry.isObject()) throw invalid(where + " is not an object");
        JsonNode value = entry.get(field);
        if (blank(value)) return;
        Double number = value.isNumber() ? Double.valueOf(value.asDouble()) : null;
        if (value.isTextual()) {
            try {
                number = Double.parseDouble(value.asText().trim());
            } catch (NumberFormatException e) {
                number = null;
            }
        }
        if (number == null || number.isNaN() || number.isInfinite()) throw invalid(where + ": " + field + " is not a number");
    }

    private static Long integer(JsonNode value) {
        if (value.isIntegralNumber()) return value.asLong();
        if (value.isTextual() && value.asText().trim().matches("-?\\d{1,18}")) return Long.parseLong(value.asText().trim());
        return null;
    }

    private static void checkOption(JsonNode entry, String field, List<String> allowed, String where) throws WebEdit.Stop {
        JsonNode value = entry.get(field);
        if (blank(value)) return;
        String text = value.asText().trim().toUpperCase(Locale.ROOT).replace(' ', '_');
        if (!allowed.contains(text)) throw invalid(where + ": " + field + " must be one of " + String.join(", ", allowed));
    }

    static void checkGapEntry(JsonNode entry, String where) throws WebEdit.Stop {
        if (entry == null || !entry.isObject()) throw invalid(where + " is not an object");
        checkOption(entry, "type", GAP_TYPES, where);
        JsonNode boundary = entry.get("boundary");
        if (!blank(boundary)) {
            Long ms = integer(boundary);
            if (ms == null || ms < 0) throw invalid(where + ": boundary must be an integer >= 0 (milliseconds)");
        }
        checkNumber(entry, "defaultvalue", where);
        checkOption(entry, "referenceperiod", GAP_REFERENCE_PERIODS, where);
        checkOption(entry, "bindtospecific", GAP_BIND_TO, where);
        JsonNode count = entry.get("referenceperiodcount");
        if (!blank(count)) {
            Long n = integer(count);
            if (n == null || n < 1 || n > 6) throw invalid(where + ": referenceperiodcount must be 1 to 6");
        }
    }

    /**
     * The inputs of a calculation: {@code [{id?, identifier, target, inputType}]}; listed ones are changed or created
     * (class "Input"), the others are moved to the recycle bin.
     */
    static void syncInputs(Ctx ctx, JsonObject calculation, JsonNode inputs) throws Exception {
        if (inputs == null || inputs.isNull()) return;
        if (!inputs.isArray()) throw invalid("inputs must be a list");
        Env env = ctx.env;
        Map<Long, JsonObject> existing = new LinkedHashMap<>();
        for (JsonObject input : inputs(env, calculation.getId())) existing.put(input.getId(), input);
        Set<String> identifiers = new HashSet<>();
        for (JsonNode input : inputs) {
            String identifier = text(input.get("identifier"));
            if (identifier == null || identifier.trim().isEmpty()) throw invalid("identifier missing");
            if (!identifiers.add(identifier.trim())) throw invalid("identifier " + identifier + " twice");
            String target = text(input.get("target"));
            if (target != null && !target.trim().isEmpty()) validateTargets(ctx, target, true);
        }
        Set<Long> kept = new HashSet<>();
        for (JsonNode node : inputs) {
            Long inputId = id(node.get("id"));
            JsonObject input;
            if (inputId != null) {
                input = existing.get(inputId);
                if (input == null) throw invalid("Input " + inputId + " is not an input of this calculation");
                if (!env.canWrite(input)) throw WebAdmin.stop(403, CODE_RIGHTS, "No write right on input " + inputId);
                kept.add(inputId);
            } else {
                if (!env.canCreate(calculation, CLASS_INPUT)) throw WebAdmin.stop(403, CODE_RIGHTS, "No right to create inputs");
                String identifier = text(node.get("identifier")).trim();
                input = env.create(calculation.getId(), CLASS_INPUT, identifier, Collections.emptyMap());
                env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(input.getId(), identifier, WEB_LOG + "-input"));
            }
            setIfChanged(ctx, input, INPUT_IDENTIFIER, text(node.get("identifier")).trim());
            String target = text(node.get("target"));
            if (target != null) setIfChanged(ctx, input, INPUT_DATA, target.trim());
            String inputType = text(node.get("inputType"));
            if (inputType != null) setIfChanged(ctx, input, INPUT_TYPE, inputType.trim());
        }
        for (JsonObject input : existing.values()) {
            if (kept.contains(input.getId())) continue;
            if (!env.canDelete(input)) throw WebAdmin.stop(403, CODE_RIGHTS, "No delete right on input " + input.getId());
            env.recycle(input);
            env.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(input.getId(), input.getName(), WEB_LOG + "-input"));
        }
    }

    private static void setIfChanged(Ctx ctx, JsonObject object, String attribute, String value) throws Exception {
        if (Objects.equals(value, latestValue(ctx.env, object.getId(), attribute))) return;
        JsonType type = ctx.type(object.getJevisClass(), attribute);
        int primitive = type != null ? type.getPrimitiveType() : JEVisConstants.PrimitiveType.STRING;
        int count = ctx.env.writeSamples(object.getId(), attribute, primitive,
                new ArrayList<>(Collections.singletonList(WebEdit.sample(DateTime.now(ctx.zone), value, null))));
        ctx.env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(object.getId(), attribute, count, WEB_LOG + "-input"));
    }

    /** {@code POST objects/{id}/attributes/{name}/file?from=&filename=} (raw bytes) */
    static WebEdit.Reply uploadFile(Ctx ctx, long id, String name, String fromText, String fileName, byte[] content) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonObject object = formObject(env, id);
        JsonType type = requireType(ctx, object, name);
        if (type.getPrimitiveType() != JEVisConstants.PrimitiveType.FILE) throw invalid("Not a file attribute");
        if (!canWriteSettings(env, object, name)) throw WebAdmin.stop(403, CODE_RIGHTS, "No write right on this object");
        if (fileName == null || fileName.trim().isEmpty()) throw WebEdit.Stop.badRequest("filename missing");
        if (content == null || content.length == 0) throw WebEdit.Stop.badRequest("Empty file");
        DateTime from = fromText != null && !fromText.trim().isEmpty() ? WebEdit.timestamp(fromText, ctx.zone, "from") : DateTime.now(ctx.zone);
        writeFile(env, object, type, from.withMillisOfSecond(0), fileName.trim(), content);
        return WebEdit.Reply.ok(currentField(ctx, object, type));
    }

    /** a stored file with its name */
    static final class FileContent {
        final String name;
        final byte[] content;

        FileContent(String name, byte[] content) {
            this.name = name;
            this.content = content;
        }
    }

    /** {@code GET objects/{id}/attributes/{name}/file?ts=} (latest without ts) */
    static FileContent file(Ctx ctx, long id, String name, String ts) throws Exception {
        Env env = ctx.env;
        JsonObject object = formObject(env, id);
        JsonType type = requireType(ctx, object, name);
        if (type.getPrimitiveType() != JEVisConstants.PrimitiveType.FILE) throw invalid("Not a file attribute");
        if (SecretFiles.isSecret(object.getJevisClass(), name) && !env.canWrite(object))
            throw WebAdmin.stop(403, CODE_RIGHTS, SecretFiles.MESSAGE);
        JsonSample sample;
        if (ts != null && !ts.trim().isEmpty()) {
            DateTime time = WebEdit.timestamp(ts, ctx.zone, "ts");
            List<JsonSample> samples = env.samples(object.getId(), name, time, time, 1);
            sample = samples.isEmpty() ? null : samples.get(0);
        } else {
            List<JsonSample> latest = env.latestSamples(object.getId(), name, 1);
            sample = latest.isEmpty() ? null : latest.get(0);
        }
        byte[] content = sample != null ? env.file(object.getId(), name, sample) : null;
        if (content == null) throw WebEdit.Stop.notFound("File not found");
        return new FileContent(sample.getValue(), content);
    }

    /** {@code PUT objects/{id}/attributes/{name}/settings} {@code {inputUnit, displayUnit, inputSampleRate, displaySampleRate}} */
    static WebEdit.Reply setSettings(Ctx ctx, long id, String name, String body) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        JsonObject object = formObject(env, id);
        JsonType type = requireType(ctx, object, name);
        /* unit and sample rate: any attribute of the row, also "Value" (rule "settings") */
        if (!canWriteSettings(env, object, null)) throw WebAdmin.stop(403, CODE_RIGHTS, "No write right on this object");
        JsonAttribute current = attribute(env, object.getId(), name);
        JsonAttribute changed = new JsonAttribute();
        changed.setType(name);
        changed.setObjectID(object.getId());
        changed.setPrimitiveType(type.getPrimitiveType());
        changed.setInputUnit(current != null ? current.getInputUnit() : null);
        changed.setDisplayUnit(current != null ? current.getDisplayUnit() : null);
        changed.setInputSampleRate(current != null ? current.getInputSampleRate() : null);
        changed.setDisplaySampleRate(current != null ? current.getDisplaySampleRate() : null);
        if (json.has("inputUnit")) changed.setInputUnit(unit(json.get("inputUnit")));
        if (json.has("displayUnit")) changed.setDisplayUnit(unit(json.get("displayUnit")));
        if (json.has("inputSampleRate")) changed.setInputSampleRate(rate(json.get("inputSampleRate")));
        if (json.has("displaySampleRate")) changed.setDisplaySampleRate(rate(json.get("displaySampleRate")));
        env.setSettings(object.getId(), changed);
        env.log(SQLDataSource.LOG_EVENT.UPDATE_ATTRIBUTE, String.format("%s:%s|%s%s", object.getId(), name, WebEdit.ACTION_PREFIX, WEB_LOG + "-settings"));
        return WebEdit.Reply.ok(currentField(ctx, object, type));
    }

    /**
     * A unit of the settings: the server's own shape {@code {formula, label, prefix}} (an entry of {@code GET units}
     * or an unchanged unit), or a label: a label of {@code GET units} becomes that unit, any other text the label of
     * a unit whose formula is parsed from it ({@code "one"} else). An empty prefix is stored as {@code "NONE"} like
     * the Control Center does.
     */
    static JsonUnit unit(JsonNode node) throws WebEdit.Stop {
        if (node == null || node.isNull()) return null;
        if (node.isTextual()) {
            String text = node.asText().trim();
            if (text.isEmpty()) return null;
            for (UnitOption option : units()) {
                if (option.label.equals(text)) return option.json();
            }
            JsonUnit unit = new JsonUnit();
            unit.setLabel(text);
            unit.setPrefix(NO_PREFIX);
            String formula;
            try {
                formula = new JEVisUnitImp(text, text, "").getFormula();
            } catch (Exception | Error e) {
                formula = null;
            }
            unit.setFormula(formula == null || formula.isEmpty() ? "one" : formula);
            return unit;
        }
        try {
            JsonUnit unit = LENIENT.treeToValue(node, JsonUnit.class);
            if (unit.getPrefix() == null || unit.getPrefix().trim().isEmpty()) unit.setPrefix(NO_PREFIX);
            if (unit.getFormula() == null || unit.getFormula().trim().isEmpty()) unit.setFormula("one");
            if (unit.getLabel() == null) unit.setLabel("");
            return unit;
        } catch (Exception e) {
            throw invalid("Invalid unit");
        }
    }

    /** the prefix of a unit without prefix, as {@code CustomPrefix.NONE} is stored by the Control Center */
    static final String NO_PREFIX = "NONE";

    /** one unit of {@code GET units} */
    static final class UnitOption {
        final String group;
        final String label;
        final String formula;
        final String prefix;

        UnitOption(String group, String label, String formula, String prefix) {
            this.group = group;
            this.label = label;
            this.formula = formula;
            this.prefix = prefix;
        }

        JsonUnit json() {
            JsonUnit unit = new JsonUnit();
            unit.setLabel(label);
            unit.setFormula(formula);
            unit.setPrefix(prefix);
            return unit;
        }

        Map<String, Object> toMap() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("group", group);
            json.put("label", label);
            json.put("formula", formula);
            json.put("prefix", prefix);
            return json;
        }
    }

    private static volatile List<UnitOption> unitOptions;

    /**
     * The units offered by the web form: the common units of the Control Center's unit chooser (the labels of
     * {@code ChartUnits.parseUnit} and the quantities of {@code UnitManager}), each as the Control Center stores it
     * ({@code JsonFactory.buildUnit}: formula of the unit, prefix of the unit or {@code NONE}) with its usual label.
     */
    static List<UnitOption> units() {
        List<UnitOption> list = unitOptions;
        if (list != null) return list;
        list = new ArrayList<>();
        javax.measure.Unit<?> hour = tech.units.indriya.unit.Units.HOUR;
        javax.measure.Unit<?> watt = tech.units.indriya.unit.Units.WATT;
        javax.measure.Unit<?> m3 = tech.units.indriya.unit.Units.CUBIC_METRE;
        javax.measure.Unit<?> litre = tech.units.indriya.unit.Units.LITRE;
        javax.measure.Unit<?> kg = tech.units.indriya.unit.Units.KILOGRAM;
        /* tonne and bar as the Control Center's ChartUnits define them */
        javax.measure.Unit<?> t = new tech.units.indriya.unit.TransformedUnit<>("t", "Tonne", tech.units.indriya.unit.Units.KILOGRAM,
                tech.units.indriya.function.MultiplyConverter.ofRational(1000, 1));
        addUnit(list, "none", "", tech.units.indriya.AbstractUnit.ONE);
        /* energy as the Control Center's chooser builds it: prefixed power times hour ("kW·h") */
        addUnit(list, "energy", "Wh", watt.multiply(hour));
        addUnit(list, "energy", "kWh", javax.measure.MetricPrefix.KILO(watt).multiply(hour));
        addUnit(list, "energy", "MWh", javax.measure.MetricPrefix.MEGA(watt).multiply(hour));
        addUnit(list, "energy", "GWh", javax.measure.MetricPrefix.GIGA(watt).multiply(hour));
        addUnit(list, "energy", "kvarh", javax.measure.MetricPrefix.KILO(watt.alternate("var")).multiply(hour));
        addUnit(list, "energy", "kvah", javax.measure.MetricPrefix.KILO(watt.alternate("va")).multiply(hour));
        addUnit(list, "energy", "J", tech.units.indriya.unit.Units.JOULE);
        addUnit(list, "energy", "kWh/m²", javax.measure.MetricPrefix.KILO(watt).multiply(hour).divide(tech.units.indriya.unit.Units.SQUARE_METRE));
        addUnit(list, "power", "W", tech.units.indriya.unit.Units.WATT);
        addUnit(list, "power", "kW", javax.measure.MetricPrefix.KILO(tech.units.indriya.unit.Units.WATT));
        addUnit(list, "power", "MW", javax.measure.MetricPrefix.MEGA(tech.units.indriya.unit.Units.WATT));
        addUnit(list, "power", "GW", javax.measure.MetricPrefix.GIGA(tech.units.indriya.unit.Units.WATT));
        addUnit(list, "power", "kvar", javax.measure.MetricPrefix.KILO(tech.units.indriya.unit.Units.WATT.alternate("var")));
        addUnit(list, "power", "kva", javax.measure.MetricPrefix.KILO(tech.units.indriya.unit.Units.WATT.alternate("va")));
        addUnit(list, "power", "W/m²", tech.units.indriya.unit.Units.WATT.divide(tech.units.indriya.unit.Units.SQUARE_METRE));
        addUnit(list, "volume", "m³", m3);
        addUnit(list, "volume", "Nm³", m3.alternate("Nm³"));
        addUnit(list, "volume", "L", litre);
        addUnit(list, "flow", "m³/h", m3.divide(hour));
        addUnit(list, "flow", "m³/s", m3.divide(tech.units.indriya.unit.Units.SECOND));
        addUnit(list, "flow", "L/h", litre.divide(hour));
        addUnit(list, "flow", "L/min", litre.divide(tech.units.indriya.unit.Units.MINUTE));
        addUnit(list, "flow", "L/s", litre.divide(tech.units.indriya.unit.Units.SECOND));
        addUnit(list, "flow", "kg/h", kg.divide(hour));
        addUnit(list, "flow", "t/h", t.divide(hour));
        addUnit(list, "mass", "g", tech.units.indriya.unit.Units.GRAM);
        addUnit(list, "mass", "kg", kg);
        addUnit(list, "mass", "t", t);
        addUnit(list, "temperature", "°C", tech.units.indriya.unit.Units.CELSIUS);
        addUnit(list, "temperature", "K", tech.units.indriya.unit.Units.KELVIN);
        addUnit(list, "pressure", "Pa", tech.units.indriya.unit.Units.PASCAL);
        addUnit(list, "pressure", "bar", new tech.units.indriya.unit.TransformedUnit<>("bar", "Bar", tech.units.indriya.unit.Units.PASCAL,
                tech.units.indriya.function.MultiplyConverter.ofRational(100000, 1)));
        addUnit(list, "electric", "V", tech.units.indriya.unit.Units.VOLT);
        addUnit(list, "electric", "A", tech.units.indriya.unit.Units.AMPERE);
        addUnit(list, "electric", "Hz", tech.units.indriya.unit.Units.HERTZ);
        addUnit(list, "time", "s", tech.units.indriya.unit.Units.SECOND);
        addUnit(list, "time", "min", tech.units.indriya.unit.Units.MINUTE);
        addUnit(list, "time", "h", hour);
        addUnit(list, "time", "d", tech.units.indriya.unit.Units.DAY);
        addUnit(list, "length", "m", tech.units.indriya.unit.Units.METRE);
        addUnit(list, "length", "km", javax.measure.MetricPrefix.KILO(tech.units.indriya.unit.Units.METRE));
        addUnit(list, "length", "m²", tech.units.indriya.unit.Units.SQUARE_METRE);
        addUnit(list, "length", "m/s", tech.units.indriya.unit.Units.METRE_PER_SECOND);
        addUnit(list, "other", "%", tech.units.indriya.unit.Units.PERCENT);
        addUnit(list, "other", "€", org.jevis.commons.unit.Currencies.EUR);
        addUnit(list, "other", "Stk", tech.units.indriya.AbstractUnit.ONE);
        unitOptions = list = Collections.unmodifiableList(list);
        return list;
    }

    private static void addUnit(List<UnitOption> list, String group, String label, javax.measure.Unit<?> unit) {
        if (unit == null) return;
        String formula;
        String prefix;
        try {
            JsonUnit json = JsonFactory.buildUnit(new JEVisUnitImp(unit));
            formula = json.getFormula();
            prefix = json.getPrefix();
        } catch (Exception | Error e) {
            logger.warn("Unit {} not available: {}", label, e.toString());
            return;
        }
        if (formula == null || formula.isEmpty()) formula = "one";
        if (prefix == null || prefix.trim().isEmpty()) prefix = NO_PREFIX;
        list.add(new UnitOption(group, label, formula, prefix));
    }

    /** {@code GET units} */
    static List<Map<String, Object>> unitList() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (UnitOption option : units()) result.add(option.toMap());
        return result;
    }

    private static String rate(JsonNode node) throws WebEdit.Stop {
        String text = text(node);
        if (text == null || text.trim().isEmpty()) return Period.ZERO.toString();
        try {
            return Period.parse(text.trim()).toString();
        } catch (Exception e) {
            throw invalid("Not an ISO period (e.g. PT15M)");
        }
    }

    // ---------------------------------------------------------------- history

    /** {@code GET objects/{id}/attributes/{name}/samples?from=&until=&limit=}, newest first */
    static Map<String, Object> samples(Ctx ctx, long id, String name, String fromText, String untilText, Integer limit) throws Exception {
        Env env = ctx.env;
        JsonObject object = formObject(env, id);
        JsonType type = requireType(ctx, object, name);
        String editor = editor(object.getJevisClass(), type);
        int max = limit == null || limit < 1 ? 100 : Math.min(limit, 10_000);
        List<JsonSample> list;
        if (fromText == null && untilText == null) {
            list = env.latestSamples(object.getId(), name, max);
        } else {
            DateTime from = fromText != null ? WebEdit.timestamp(fromText, ctx.zone, "from") : null;
            DateTime until = untilText != null ? WebEdit.timestamp(untilText, ctx.zone, "until") : null;
            List<JsonSample> ascending = env.samples(object.getId(), name, from, until, 100_000);
            list = new ArrayList<>();
            for (int i = ascending.size() - 1; i >= 0 && list.size() < max; i--) list.add(ascending.get(i));
        }
        boolean password = "password".equals(editor) || "passwordHash".equals(editor);
        boolean file = type.getPrimitiveType() == JEVisConstants.PrimitiveType.FILE;
        /* R11: number of corrections per time stamp of the listed samples */
        Map<Long, Integer> corrected = new HashMap<>();
        if (!list.isEmpty() && env.correctionsRecorded(object, name)) {
            Long first = null, last = null;
            for (JsonSample sample : list) {
                Long millis = SampleHistory.millis(sample.getTs());
                if (millis == null) continue;
                first = first == null ? millis : Math.min(first, millis);
                last = last == null ? millis : Math.max(last, millis);
            }
            try {
                if (first != null) corrected = env.correctionCounts(object.getId(), name, first, last);
            } catch (Exception e) {
                corrected = new HashMap<>();
            }
        }
        List<Map<String, Object>> samples = new ArrayList<>();
        for (JsonSample sample : list) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("ts", isoTs(sample.getTs(), ctx.zone));
            if (password) {
                s.put("value", null);
            } else if (file) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("fileName", sample.getValue());
                if (SecretFiles.isSecret(object.getJevisClass(), name) && !env.canWrite(object)) {
                    f.put("url", null);
                    f.put("locked", true);
                } else {
                    f.put("url", "objects/" + object.getId() + "/attributes/" + name + "/file?ts=" + isoTs(sample.getTs(), DateTimeZone.UTC));
                }
                s.put("value", f);
            } else {
                s.put("value", sample.getValue());
            }
            s.put("note", sample.getNote());
            /* R12: marks of estimated values (split, gap filling, replacement, ...) */
            Map<String, Object> mark = password || file ? null : ValueMarks.of(sample.getNote()).toJson(ctx.lang);
            if (mark != null) s.put("mark", mark);
            Integer count = corrected.get(SampleHistory.millis(sample.getTs()));
            if (count != null && count > 0) s.put("corrected", count);
            samples.add(s);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("attribute", name);
        result.put("editor", editor);
        result.put("samples", samples);
        result.put("canWrite", canWriteSettings(env, object, name));
        result.put("canDelete", canDeleteSettings(env, object, name));
        return result;
    }

    /** {@code DELETE objects/{id}/attributes/{name}/samples?ts=} or {@code ?from=&until=}: delete right */
    static WebEdit.Reply deleteSamples(Ctx ctx, long id, String name, String ts, String fromText, String untilText) throws Exception {
        return deleteSamples(ctx, id, name, ts, fromText, untilText, false, null);
    }

    /**
     * Like {@link #deleteSamples(Ctx, long, String, String, String, String)}; E10.3 {@code dependents=true} also resets
     * the derived dependents from {@code from} on (write right on each) and answers {@code dependents: {rows, samples}}.
     */
    static WebEdit.Reply deleteSamples(Ctx ctx, long id, String name, String ts, String fromText, String untilText,
                                       boolean dependents, String reason) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonObject object = formObject(env, id);
        JsonType type = requireType(ctx, object, name);
        if (!canDeleteSettings(env, object, name)) throw WebAdmin.stop(403, CODE_RIGHTS, "No delete right on this object");
        DateTime from, until;
        if (ts != null && !ts.trim().isEmpty()) {
            from = WebEdit.timestamp(ts, ctx.zone, "ts");
            until = from;
        } else {
            if (fromText == null || untilText == null) throw WebEdit.Stop.badRequest("ts or from and until missing");
            from = WebEdit.timestamp(fromText, ctx.zone, "from");
            until = WebEdit.timestamp(untilText, ctx.zone, "until");
            if (until.isBefore(from)) throw WebEdit.Stop.badRequest("until before from");
        }
        if (env.correctionsRecorded(object, name)) {
            /* R11: deleting values of a raw data row needs a reason */
            if (SampleHistory.reason(reason) == null) return WebEdit.Reply.reasonRequired();
            env.correction(reason, SampleHistory.SOURCE_ADMIN);
        }
        env.deleteSamples(object.getId(), name, from, until);
        env.log(SQLDataSource.LOG_EVENT.DELETE_SAMPLE, WebEdit.deleteLog(object.getId(), name, from, until, WEB_LOG + "-samples"));
        Map<String, Object> field = currentField(ctx, object, type);
        if (dependents) field.put("dependents", WebDataSettings.resetDependents(ctx, object, from));
        return WebEdit.Reply.ok(field);
    }

    // ---------------------------------------------------------------- classes, templates, create

    /**
     * A template of {@code NewObjectDialog} ({@code Templates}): a "Data" row with a "Clean Data" child, units,
     * 15 minutes and clean data settings.
     */
    static final class Template {
        final String id;
        final String key;
        final String unit;
        final boolean differential;
        final boolean quantity;
        final int multiplier;
        final String stage2;

        Template(String id, String key, String unit, boolean differential, boolean quantity, int multiplier, String stage2) {
            this.id = id;
            this.key = key;
            this.unit = unit;
            this.differential = differential;
            this.quantity = quantity;
            this.multiplier = multiplier;
            this.stage2 = stage2;
        }

        String label(String lang) {
            Map<String, String> names = I18n.getInstance().getTranslationMap(key);
            String label = names.get(lang);
            if (label == null || label.startsWith("*")) label = names.get("en");
            return label != null && !label.startsWith("*") ? label : id;
        }

        /** the gap filling of the CC templates: interpolation up to one hour, then {@link #stage2} up to 30 days */
        String gapFilling() {
            String second = "AVERAGE".equals(stage2)
                    ? "\"type\" : \"AVERAGE\",\n  \"boundary\" : \"2592000000\",\n  \"defaultvalue\" : null,\n  \"referenceperiod\" : \"MONTH\",\n  \"bindtospecific\" : \"WEEKDAY\",\n  \"referenceperiodcount\" : \"1\"\n"
                    : "\"type\" : \"" + stage2 + "\",\n  \"boundary\" : \"2592000000\",\n  \"defaultvalue\" : null,\n  \"referenceperiod\" : null,\n  \"bindtospecific\" : null,\n  \"referenceperiodcount\" : null\n";
            return "[{\n  \"name\" : \"Stufe 1\",\n  \"type\" : \"INTERPOLATION\",\n  \"boundary\" : \"3600000\",\n  \"defaultvalue\" : null,\n"
                    + "  \"referenceperiod\" : null,\n  \"bindtospecific\" : null,\n  \"referenceperiodcount\" : null\n}, {\n  \"name\" : \"Stufe 2\",\n  "
                    + second + "}]";
        }
    }

    /** the meter and temperature templates of the CC (values as there); the building template is not offered yet */
    static final List<Template> TEMPLATES = Collections.unmodifiableList(Arrays.asList(
            new Template("electricCounter", "datarow.template.electriccounter", "kWh", true, true, 1, "INTERPOLATION"),
            new Template("electricKwh", "datarow.template.electrickwh", "kWh", false, true, 1, "AVERAGE"),
            new Template("electricKw", "datarow.template.electrickw", "kW", false, true, 4, "AVERAGE"),
            new Template("volumeCounterCubic", "datarow.template.volumemetercountercubic", "m3", false, true, 1, "INTERPOLATION"),
            new Template("volumeCubic", "datarow.template.volumemetercubic", "m3", false, true, 1, "AVERAGE"),
            new Template("volumeCounterLiter", "datarow.template.volumemetercounterliter", "l", true, true, 1, "Interpolation"),
            new Template("volumeLiter", "datarow.template.volumemeterliter", "l", false, true, 1, "AVERAGE"),
            new Template("temperature", "datarow.template.temperatur", "celsius", false, false, 1, "AVERAGE")));

    static Template template(String id) {
        for (Template t : TEMPLATES) {
            if (t.id.equals(id)) return t;
        }
        return null;
    }

    static JsonUnit unit(String name) {
        try {
            switch (name) {
                case "kWh":
                    return JsonFactory.buildUnit(CommonUnits.kWH.jevisUnit);
                case "kW":
                    return JsonFactory.buildUnit(CommonUnits.kW.jevisUnit);
                case "m3":
                    return JsonFactory.buildUnit(CommonUnits.m3.jevisUnit);
                case "l":
                    return JsonFactory.buildUnit(new JEVisUnitImp(tech.units.indriya.unit.Units.LITRE));
                case "celsius":
                    return JsonFactory.buildUnit(CommonUnits.celsius.jevisUnit);
                default:
                    return null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** {@code JEVisObjectWS.getAllowedChildrenClasses}: valid children, unique classes only once */
    static List<String> allowedChildren(Ctx ctx, JsonObject parent) {
        List<String> result = new ArrayList<>();
        for (String cls : ctx.validChildren(parent.getJevisClass())) {
            if (ctx.unique(cls) && hasChildOfClass(ctx.env, parent.getId(), cls, null)) continue;
            result.add(cls);
        }
        return result;
    }

    private static boolean hasChildOfClass(Env env, long parent, String cls, Long except) {
        for (Long child : env.children(parent)) {
            JsonObject object = env.object(child);
            if (object != null && !deleted(object) && cls.equals(object.getJevisClass()) && !child.equals(except)) return true;
        }
        return false;
    }

    /** OK_PARENT with inheritance; a directory may also go below a directory of its own class (as when creating) */
    static boolean classAllowedUnder(Ctx ctx, String cls, String parentClass) {
        return ctx.validParents(cls).contains(parentClass) || (ctx.isDirectory(cls) && cls.equals(parentClass));
    }

    /** {@code JEVisObjectWS.isAllowedUnder} (move) */
    static boolean allowedUnder(Ctx ctx, JsonObject object, JsonObject parent) {
        String cls = object.getJevisClass();
        if (!classAllowedUnder(ctx, cls, parent.getJevisClass())) return false;
        if (!ctx.unique(cls) || !hasChildOfClass(ctx.env, parent.getId(), cls, object.getId())) return true;
        return ctx.isDirectory(cls) && cls.equals(parent.getJevisClass());
    }

    /** {@code NewObjectDialog.getDefaultChildClass} */
    static String defaultChildClass(Env env, JsonObject parent, List<String> options) {
        Map<String, String> defaults = new HashMap<>();
        defaults.put("Data Directory", CLASS_DATA);
        defaults.put("Calculation Directory", CLASS_CALCULATION);
        defaults.put(CLASS_DATA, CLASS_CLEAN_DATA);
        String preset = defaults.get(parent.getJevisClass());
        if (preset != null && options.contains(preset)) return preset;
        Map<String, Integer> count = new HashMap<>();
        for (Long child : env.children(parent.getId())) {
            JsonObject object = env.object(child);
            if (object != null && !deleted(object) && options.contains(object.getJevisClass())) count.merge(object.getJevisClass(), 1, Integer::sum);
        }
        String best = null;
        for (Map.Entry<String, Integer> e : new TreeMap<>(count).entrySet()) {
            if (best == null || e.getValue() > count.get(best)) best = e.getKey();
        }
        return best;
    }

    /** {@code GET objects/{id}/classes} */
    static List<Map<String, Object>> classes(Ctx ctx, long id) throws WebEdit.Stop {
        JsonObject parent = require(ctx.env, id);
        List<String> allowed = allowedChildren(ctx, parent);
        String preset = defaultChildClass(ctx.env, parent, allowed);
        List<Map<String, Object>> result = new ArrayList<>();
        for (String cls : allowed) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("name", cls);
            json.put("label", ctx.classLabel(cls));
            json.put("icon", cls);
            json.put("isDirectory", ctx.isDirectory(cls));
            json.put("unique", ctx.unique(cls));
            json.put("canCreate", ctx.env.canCreate(parent, cls));
            List<Map<String, Object>> templates = new ArrayList<>();
            if (CLASS_DATA.equals(cls)) {
                for (Template t : TEMPLATES) {
                    Map<String, Object> tj = new LinkedHashMap<>();
                    tj.put("id", t.id);
                    tj.put("label", t.label(ctx.lang));
                    templates.add(tj);
                }
            }
            json.put("templates", templates);
            json.put("default", cls.equals(preset));
            result.add(json);
        }
        result.sort(Comparator.comparing(c -> (String) c.get("label"), NaturalOrder.NAMES));
        return result;
    }

    /**
     * {@code POST objects} {@code {parent, jevisClass, name, localNames?, count?, withCleanData?, template?}}: the web
     * call enforces OK_PARENT and unique classes; defaults as {@code NewObject.createDefaultValues}.
     */
    static WebEdit.Reply create(Ctx ctx, String body) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        Long parentId = id(json.get("parent"));
        if (parentId == null) throw WebEdit.Stop.badRequest("parent missing");
        JsonObject parent = require(env, parentId);
        String cls = WebEdit.text(json, "jevisClass");
        if (cls == null || !ctx.classes.containsKey(cls)) throw WebEdit.Stop.badRequest("Unknown class");
        int count = count(json);
        if (!allowedChildren(ctx, parent).contains(cls) || (ctx.unique(cls) && count > 1)) {
            throw WebAdmin.stop(400, CODE_CLASS_NOT_ALLOWED, "This class is not allowed below " + parent.getName());
        }
        if (CLASS_USER.equals(cls)) {
            throw WebAdmin.stop(400, CODE_CLASS_NOT_ALLOWED, "Users are created in the user administration");
        }
        if (!env.canCreate(parent, cls)) throw WebAdmin.stop(403, CODE_RIGHTS, "No right to create objects here");
        String name = name(json, "name", null);
        Map<String, String> localNames = localNamesOf(json.get("localNames"));
        Template template = null;
        String templateId = WebEdit.text(json, "template");
        if (templateId != null && !templateId.trim().isEmpty()) {
            template = template(templateId.trim());
            if (template == null || !CLASS_DATA.equals(cls)) throw WebEdit.Stop.badRequest("Unknown template for this class");
        }
        boolean withCleanData = WebEdit.optionalBool(json, "withCleanData");

        List<Map<String, Object>> created = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            String suffix = count > 1 ? " " + i : "";
            Map<String, String> names = new TreeMap<>();
            for (Map.Entry<String, String> e : localNames.entrySet()) names.put(e.getKey(), e.getValue() + suffix);
            /* the name in the user's language is the base name (LocalNameDialog) */
            names.put(ctx.lang, name + suffix);
            JsonObject object = env.create(parent.getId(), cls, name + suffix, names);
            env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), WEB_LOG + "-create"));
            if (template != null) applyTemplate(ctx, object, template);
            else applyDefaults(ctx, object, withCleanData);
            created.add(item(ctx, object));
        }
        return WebEdit.Reply.created(created);
    }

    private static DateTime defaultStart(Ctx ctx) {
        return new DateTime(1990, 1, 1, 0, 0, 0, 0, ctx.zone);
    }

    static void set(Ctx ctx, JsonObject object, String attribute, DateTime ts, String value) throws Exception {
        JsonType type = ctx.type(object.getJevisClass(), attribute);
        if (type == null) return;
        int count = ctx.env.writeSamples(object.getId(), attribute, type.getPrimitiveType(),
                new ArrayList<>(Collections.singletonList(WebEdit.sample(ts, value, null))));
        ctx.env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(object.getId(), attribute, count, WEB_LOG + "-create"));
    }

    static void rates(Ctx ctx, JsonObject object, String period, JsonUnit unit) throws Exception {
        JsonType type = ctx.type(object.getJevisClass(), ATTRIBUTE_VALUE);
        if (type == null) return;
        JsonAttribute current = attribute(ctx.env, object.getId(), ATTRIBUTE_VALUE);
        JsonAttribute settings = new JsonAttribute();
        settings.setType(ATTRIBUTE_VALUE);
        settings.setObjectID(object.getId());
        settings.setPrimitiveType(type.getPrimitiveType());
        settings.setInputSampleRate(period);
        settings.setDisplaySampleRate(period);
        settings.setInputUnit(unit != null ? unit : current != null ? current.getInputUnit() : null);
        settings.setDisplayUnit(unit != null ? unit : current != null ? current.getDisplayUnit() : null);
        ctx.env.setSettings(object.getId(), settings);
    }

    /** {@code NewObject.createDefaultValues}: Data/Clean Data period and rates, Data with clean data, Calculation zeros */
    static void applyDefaults(Ctx ctx, JsonObject object, boolean withCleanData) throws Exception {
        applyDefaults(ctx, object, withCleanData, DEFAULT_PERIOD);
    }

    /** like {@link #applyDefaults(Ctx, JsonObject, boolean)} with another period of Data and Clean Data */
    static void applyDefaults(Ctx ctx, JsonObject object, boolean withCleanData, String period) throws Exception {
        String cls = object.getJevisClass();
        if (CLASS_DATA.equals(cls) || CLASS_CLEAN_DATA.equals(cls)) {
            rates(ctx, object, period, null);
            set(ctx, object, ATTRIBUTE_PERIOD, defaultStart(ctx), period);
            if (CLASS_DATA.equals(cls) && withCleanData && ctx.env.canCreate(object, CLASS_CLEAN_DATA)) {
                Map<String, String> names = cleanDataNames();
                String name = names.getOrDefault(ctx.lang, names.getOrDefault("en", CLASS_CLEAN_DATA));
                JsonObject clean = ctx.env.create(object.getId(), CLASS_CLEAN_DATA, name, names);
                ctx.env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(clean.getId(), clean.getName(), WEB_LOG + "-create"));
                applyDefaults(ctx, clean, false, period);
            }
        } else if (CLASS_CALCULATION.equals(cls)) {
            set(ctx, object, "Static Value", defaultStart(ctx), "0");
            set(ctx, object, "All Zero Value", defaultStart(ctx), "0");
        }
    }

    static Map<String, String> cleanDataNames() {
        Map<String, String> names = new TreeMap<>();
        try {
            for (Map.Entry<String, String> e : I18n.getInstance().getTranslationMap("tree.treehelper.cleandata.name").entrySet()) {
                if (e.getValue() != null && !e.getValue().startsWith("*")) names.put(e.getKey(), e.getValue());
            }
        } catch (Exception e) {
            /* no translations */
        }
        if (names.isEmpty()) names.put("en", CLASS_CLEAN_DATA);
        return names;
    }

    /** the CC template: the created Data plus a Clean Data child with units and clean data settings */
    static void applyTemplate(Ctx ctx, JsonObject data, Template template) throws Exception {
        JsonUnit unit = unit(template.unit);
        DateTime start = defaultStart(ctx);
        rates(ctx, data, DEFAULT_PERIOD, unit);
        set(ctx, data, ATTRIBUTE_PERIOD, start, DEFAULT_PERIOD);
        if (!ctx.env.canCreate(data, CLASS_CLEAN_DATA)) return;
        Map<String, String> names = new TreeMap<>();
        JsonI18nClass i18n = ctx.i18n(CLASS_CLEAN_DATA);
        if (i18n != null && i18n.getNames() != null) names.putAll(i18n.getNames());
        JsonObject clean = ctx.env.create(data.getId(), CLASS_CLEAN_DATA, ctx.classLabel(CLASS_CLEAN_DATA), names);
        ctx.env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(clean.getId(), clean.getName(), WEB_LOG + "-create"));
        rates(ctx, clean, DEFAULT_PERIOD, unit);
        set(ctx, clean, ATTRIBUTE_PERIOD, start, DEFAULT_PERIOD);
        set(ctx, clean, "Conversion to Differential", start, String.valueOf(template.differential));
        set(ctx, clean, "Enabled", start, "true");
        set(ctx, clean, "GapFilling Enabled", start, "true");
        set(ctx, clean, "Period Alignment", start, "true");
        set(ctx, clean, "Value is a Quantity", start, String.valueOf(template.quantity));
        set(ctx, clean, "Value Multiplier", start, String.valueOf((double) template.multiplier));
        set(ctx, clean, "Value Offset", start, "0.0");
        set(ctx, clean, "Gap Filling Config", start, template.gapFilling());
    }

    // ---------------------------------------------------------------- rename, move, delete, link

    static void checkVersion(Env env, JsonObject object, String version, Ctx ctx) throws Exception {
        if (version == null || version.trim().isEmpty()) throw WebEdit.Stop.badRequest("version missing");
        if (!version.trim().equals(objectVersion(env, object))) throw new WebEdit.Stop(WebEdit.Reply.conflict(object(ctx, object.getId())));
    }

    /** {@code PUT objects/{id}} {@code {name, localNames, isPublic?, version}} */
    static WebEdit.Reply rename(Ctx ctx, long id, String body) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        JsonObject object = require(env, id);
        if (!env.canWrite(object)) throw WebAdmin.stop(403, CODE_RIGHTS, "No write right on this object");
        checkVersion(env, object, WebEdit.text(json, "version"), ctx);
        String name = name(json, "name", null);
        Map<String, String> names = json.has("localNames") ? localNamesOf(json.get("localNames")) : localNames(object);
        names.put(ctx.lang, name);
        boolean isPublic = object.getisPublic();
        if (json.hasNonNull("isPublic")) {
            boolean wanted = WebEdit.bool(json, "isPublic");
            if (wanted != isPublic && !env.sysAdmin()) throw WebAdmin.stop(403, CODE_SYS_ADMIN, "Only Sys Admins change the public flag");
            isPublic = wanted;
        }
        env.update(object, name, isPublic, names);
        env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, WebEdit.objectLog(object.getId(), name, WEB_LOG + "-rename"));
        return WebEdit.Reply.ok(object(ctx, id));
    }

    /**
     * {@code POST objects/{id}/move} {@code {parent, version}}: the server move with the rights of E10.0 and
     * OK_PARENT; objects of the recycle bin are restored below the parent.
     */
    static WebEdit.Reply move(Ctx ctx, long id, String body) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        Long parentId = id(json.get("parent"));
        if (parentId == null) throw WebEdit.Stop.badRequest("parent missing");
        JsonObject object = env.object(id);
        if (object == null || !env.canRead(object)) throw WebEdit.Stop.notFound("Object not found");
        JsonObject parent = require(env, parentId);
        if (atOrBelow(env, parent.getId(), object.getId())) throw WebAdmin.stop(400, CODE_INTO_ITSELF, "An object can not be moved into itself");
        if (deleted(object)) {
            if (!env.canDelete(object) || !env.canCreate(parent, object.getJevisClass())) {
                throw WebAdmin.stop(403, CODE_RIGHTS, "Restoring needs the delete right on the object and the create right here");
            }
            env.restore(object, parent.getId());
            env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, String.format("restore %s:%s|%s%s", object.getId(), object.getName(), WebEdit.ACTION_PREFIX, WEB_LOG + "-restore"));
            /* R19: object groups follow moved, restored or deleted rows */
            WebGroups.syncAffected(ctx, WEB_LOG + "-restore");
            return WebEdit.Reply.ok(object(ctx, id));
        }
        checkVersion(env, object, WebEdit.text(json, "version"), ctx);
        Long oldParent = env.parent(id);
        if (oldParent != null && oldParent == parent.getId()) return WebEdit.Reply.ok(object(ctx, id));
        if (!allowedUnder(ctx, object, parent)) {
            throw WebAdmin.stop(400, CODE_CLASS_NOT_ALLOWED, "This class is not allowed below " + parent.getName());
        }
        if (!env.canDelete(object) || !env.canCreate(parent, object.getJevisClass())) {
            throw WebAdmin.stop(403, CODE_RIGHTS, "Moving needs the delete right on the object and the create right below the new parent");
        }
        env.move(object, parent.getId());
        env.log(SQLDataSource.LOG_EVENT.UPDATE_OBJECT, String.format("move %s:%s from %s to %s|%s%s", object.getId(), object.getName(),
                oldParent, parent.getId(), WebEdit.ACTION_PREFIX, WEB_LOG + "-move"));
        /* R19: object groups follow moved, restored or deleted rows */
        WebGroups.syncAffected(ctx, WEB_LOG + "-move");
        return WebEdit.Reply.ok(object(ctx, id));
    }

    /** {@code DELETE objects/{id}?version=}: into the recycle bin with the subtree */
    static WebEdit.Reply delete(Ctx ctx, long id, String version) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonObject object = require(env, id);
        if (version != null && !version.trim().isEmpty()) checkVersion(env, object, version, ctx);
        if (!env.canDelete(object)) throw WebAdmin.stop(403, CODE_RIGHTS, "No delete right on this object");
        env.recycle(object);
        env.log(SQLDataSource.LOG_EVENT.MARK_AS_DELETE_OBJECT, WebEdit.objectLog(object.getId(), object.getName(), WEB_LOG + "-delete"));
        /* R19: object groups follow moved, restored or deleted rows */
        WebGroups.syncAffected(ctx, WEB_LOG + "-delete");
        return WebEdit.Reply.noContent();
    }

    /** {@code POST objects/{id}/link} {@code {parent, name}}: a "Link" object with a LINK relationship to the source */
    static WebEdit.Reply link(Ctx ctx, long id, String body) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        JsonObject source = require(env, id);
        Long parentId = id(json.get("parent"));
        if (parentId == null) throw WebEdit.Stop.badRequest("parent missing");
        JsonObject parent = require(env, parentId);
        if (!env.canCreate(parent, CLASS_LINK)) throw WebAdmin.stop(403, CODE_RIGHTS, "No right to create objects here");
        String name = name(json, "name", localName(source, ctx.lang));
        Map<String, String> names = new TreeMap<>();
        names.put(ctx.lang, name);
        JsonObject link = env.create(parent.getId(), CLASS_LINK, name, names);
        env.addRelationship(link.getId(), source.getId(), JEVisConstants.ObjectRelationship.LINK);
        env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(link.getId(), name, WEB_LOG + "-link"));
        env.log(SQLDataSource.LOG_EVENT.CREATE_RELATIONSHIP, WebAdmin.relationshipLog(link.getId(), source.getId(),
                JEVisConstants.ObjectRelationship.LINK, WEB_LOG + "-link"));
        return WebEdit.Reply.created(item(ctx, link));
    }

    // ---------------------------------------------------------------- copy jobs

    /** the state of one copy job */
    static final class Job {
        final String id;
        final long userId;
        volatile String state = "running";
        volatile long objects;
        volatile long samples;
        volatile long total;
        volatile long totalObjects;
        volatile String current;
        final List<Map<String, Object>> created = Collections.synchronizedList(new ArrayList<>());
        final List<String> errors = Collections.synchronizedList(new ArrayList<>());
        volatile boolean cancelled;
        volatile long finished;

        Job(String id, long userId) {
            this.id = id;
            this.userId = userId;
        }

        boolean running() {
            return "running".equals(state);
        }

        synchronized Map<String, Object> json() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("job", id);
            json.put("state", state);
            json.put("objects", objects);
            json.put("totalObjects", totalObjects);
            json.put("samples", samples);
            json.put("total", total);
            json.put("current", current);
            synchronized (created) {
                json.put("created", new ArrayList<>(created));
            }
            synchronized (errors) {
                json.put("errors", new ArrayList<>(errors));
            }
            return json;
        }
    }

    /** in-memory job registry: one running job per user, results kept one hour */
    static final class Jobs {
        static final long KEEP_MILLIS = 60 * 60 * 1000L;
        private final Map<String, Job> jobs = new ConcurrentHashMap<>();
        private final Executor executor;

        Jobs(Executor executor) {
            this.executor = executor;
        }

        static Jobs server() {
            ExecutorService service = Executors.newFixedThreadPool(2, r -> {
                Thread thread = new Thread(r, "web-copy-job");
                thread.setDaemon(true);
                return thread;
            });
            return new Jobs(service);
        }

        private void cleanUp() {
            long now = System.currentTimeMillis();
            jobs.values().removeIf(job -> !job.running() && job.finished > 0 && now - job.finished > KEEP_MILLIS);
        }

        synchronized Job start(long userId) throws WebEdit.Stop {
            cleanUp();
            for (Job job : jobs.values()) {
                if (job.userId == userId && job.running()) throw WebAdmin.stop(409, CODE_JOB_RUNNING, "A copy job is still running");
            }
            Job job = new Job(UUID.randomUUID().toString(), userId);
            jobs.put(job.id, job);
            return job;
        }

        void submit(Runnable runnable) {
            executor.execute(runnable);
        }

        Job get(String id, long userId) throws WebEdit.Stop {
            cleanUp();
            Job job = id != null ? jobs.get(id) : null;
            if (job == null || job.userId != userId) throw WebEdit.Stop.notFound("Job not found");
            return job;
        }
    }

    static final Jobs JOBS = Jobs.server();

    /** the options of a copy */
    static final class CopyRequest {
        long source;
        long parent;
        String name;
        int count = 1;
        boolean recursive;
        boolean withValues;
        boolean withSettings = true;
        boolean remapTargets = true;
        String lang = "en";
    }

    /** {@code GET jobs/{job}} */
    static Map<String, Object> job(Jobs jobs, Env env, String id) throws WebEdit.Stop {
        return jobs.get(id, env.userId()).json();
    }

    /** {@code DELETE jobs/{job}}: stops after the current chunk, created objects stay */
    static Map<String, Object> cancel(Jobs jobs, Env env, String id) throws WebEdit.Stop {
        Job job = jobs.get(id, env.userId());
        job.cancelled = true;
        return job.json();
    }

    /**
     * {@code POST objects/{id}/copy} {@code {parent, name?, count?, recursive, withValues, withSettings, remapTargets}}:
     * checks and starts a copy job in its own environment.
     */
    static WebEdit.Reply startCopy(Ctx ctx, Jobs jobs, Opener opener, long id, String body) throws Exception {
        Env env = ctx.env;
        requireInteractive(env);
        JsonNode json = WebEdit.body(body);
        JsonObject source = require(env, id);
        Long parentId = id(json.get("parent"));
        if (parentId == null) throw WebEdit.Stop.badRequest("parent missing");
        JsonObject parent = require(env, parentId);
        CopyRequest request = new CopyRequest();
        request.source = source.getId();
        request.parent = parent.getId();
        request.name = name(json, "name", source.getName());
        request.count = count(json);
        request.recursive = json.hasNonNull("recursive") && WebEdit.bool(json, "recursive");
        request.withValues = json.hasNonNull("withValues") && WebEdit.bool(json, "withValues");
        request.withSettings = !json.hasNonNull("withSettings") || WebEdit.bool(json, "withSettings");
        request.remapTargets = !json.hasNonNull("remapTargets") || WebEdit.bool(json, "remapTargets");
        request.lang = ctx.lang;
        if (request.recursive && atOrBelow(env, parent.getId(), source.getId())) {
            throw WebAdmin.stop(400, CODE_INTO_ITSELF, "An object can not be copied into its own subtree");
        }
        boolean link = CLASS_LINK.equals(source.getJevisClass());
        if (!link && (!classAllowedUnder(ctx, source.getJevisClass(), parent.getJevisClass())
                || (ctx.unique(source.getJevisClass()) && (request.count > 1 || hasChildOfClass(env, parent.getId(), source.getJevisClass(), null))))) {
            throw WebAdmin.stop(400, CODE_CLASS_NOT_ALLOWED, "This class is not allowed below " + parent.getName());
        }
        if (!env.canCreate(parent, source.getJevisClass())) throw WebAdmin.stop(403, CODE_RIGHTS, "No right to create objects here");
        Job job = jobs.start(env.userId());
        Env jobEnv;
        try {
            jobEnv = opener.open();
        } catch (Exception e) {
            job.state = "failed";
            job.finished = System.currentTimeMillis();
            throw e;
        }
        jobs.submit(() -> {
            try {
                copy(new Ctx(jobEnv, request.lang), request, job);
            } finally {
                jobEnv.close();
            }
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("job", job.id);
        return new WebEdit.Reply(202, result);
    }

    /** one object of the copied subtree and the object it was copied to */
    private static final class Node {
        final JsonObject source;
        final Long parentSource;
        JsonObject copy;

        Node(JsonObject source, Long parentSource) {
            this.source = source;
            this.parentSource = parentSource;
        }
    }

    private static boolean copiesSamples(CopyRequest request, JsonType type) {
        if (type.getPrimitiveType() == JEVisConstants.PrimitiveType.PASSWORD_PBKDF2) return false;
        return ATTRIBUTE_VALUE.equals(type.getName()) ? request.withValues : request.withSettings;
    }

    /** runs a copy job (in the job thread; tests call it directly) */
    static void copy(Ctx ctx, CopyRequest request, Job job) {
        Env env = ctx.env;
        try {
            List<Node> nodes = new ArrayList<>();
            JsonObject source = readable(env, request.source);
            if (source == null) throw new IllegalStateException("Source not found");
            collect(env, source, null, request.recursive, nodes);
            long total = 0;
            for (Node node : nodes) {
                if (CLASS_LINK.equals(node.source.getJevisClass())) continue;
                Map<String, JsonAttribute> attributes = new HashMap<>();
                for (JsonAttribute a : env.attributes(node.source.getId())) attributes.put(a.getType(), a);
                for (JsonType type : ctx.types(node.source.getJevisClass())) {
                    JsonAttribute a = attributes.get(type.getName());
                    if (a != null && copiesSamples(request, type)) total += a.getSampleCount();
                }
            }
            job.total = total * request.count;
            job.totalObjects = (long) nodes.size() * request.count;

            for (int i = 1; i <= request.count && !job.cancelled; i++) {
                String name = request.count > 1 ? request.name + " " + i : request.name;
                for (Node node : nodes) node.copy = null;
                Map<Long, Long> ids = createCopies(ctx, request, job, nodes, name);
                for (Node node : nodes) {
                    if (job.cancelled) break;
                    if (node.copy == null || CLASS_LINK.equals(node.source.getJevisClass())) continue;
                    copySamples(ctx, request, job, node, request.remapTargets ? ids : Collections.emptyMap());
                }
            }
            job.state = job.cancelled ? "cancelled" : "done";
        } catch (Exception e) {
            job.errors.add(e.getMessage() != null ? e.getMessage() : e.toString());
            job.state = job.cancelled ? "cancelled" : "failed";
        } finally {
            job.current = null;
            job.finished = System.currentTimeMillis();
        }
    }

    /** the readable subtree in pre-order; links are copied as links, not descended into */
    private static void collect(Env env, JsonObject object, Long parentSource, boolean recursive, List<Node> nodes) {
        nodes.add(new Node(object, parentSource));
        if (!recursive || CLASS_LINK.equals(object.getJevisClass())) return;
        List<JsonObject> children = readableChildren(env, object.getId());
        children.sort(Comparator.comparing(JsonObject::getId));
        for (JsonObject child : children) collect(env, child, object.getId(), true, nodes);
    }

    private static Map<Long, Long> createCopies(Ctx ctx, CopyRequest request, Job job, List<Node> nodes, String name) throws Exception {
        Env env = ctx.env;
        Map<Long, Long> ids = new HashMap<>();
        Map<Long, JsonObject> copies = new HashMap<>();
        for (Node node : nodes) {
            if (job.cancelled) break;
            JsonObject newParent = node.parentSource == null ? env.object(request.parent) : copies.get(node.parentSource);
            if (newParent == null) continue;
            String cls = node.source.getJevisClass();
            job.current = node.source.getName();
            if (!env.canCreate(newParent, cls)) {
                job.errors.add("No right to create " + node.source.getName() + " below " + newParent.getName());
                continue;
            }
            Map<String, String> names = localNames(node.source);
            String newName = node.source.getName();
            if (node.parentSource == null) {
                newName = name;
                names.put(request.lang, name);
            }
            JsonObject copy = env.create(newParent.getId(), cls, newName, names);
            env.log(SQLDataSource.LOG_EVENT.CREATE_OBJECT, WebEdit.objectLog(copy.getId(), newName, WEB_LOG + "-copy"));
            node.copy = copy;
            copies.put(node.source.getId(), copy);
            ids.put(node.source.getId(), copy.getId());
            job.objects++;
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("id", copy.getId());
            ref.put("name", newName);
            ref.put("source", node.source.getId());
            job.created.add(ref);

            if (CLASS_LINK.equals(cls)) {
                /* links stay links: the copy points to the same target */
                Long target = env.linkTarget(node.source.getId());
                if (target != null) {
                    env.addRelationship(copy.getId(), target, JEVisConstants.ObjectRelationship.LINK);
                    env.log(SQLDataSource.LOG_EVENT.CREATE_RELATIONSHIP, WebAdmin.relationshipLog(copy.getId(), target,
                            JEVisConstants.ObjectRelationship.LINK, WEB_LOG + "-copy"));
                }
                continue;
            }
            /* units and sample rates are always copied */
            for (JsonAttribute attribute : env.attributes(node.source.getId())) {
                if (ctx.type(cls, attribute.getType()) == null) continue;
                if (!hasSettings(attribute)) continue;
                JsonAttribute settings = new JsonAttribute();
                settings.setType(attribute.getType());
                settings.setObjectID(copy.getId());
                settings.setPrimitiveType(attribute.getPrimitiveType());
                settings.setInputUnit(attribute.getInputUnit());
                settings.setDisplayUnit(attribute.getDisplayUnit());
                settings.setInputSampleRate(attribute.getInputSampleRate());
                settings.setDisplaySampleRate(attribute.getDisplaySampleRate());
                env.setSettings(copy.getId(), settings);
            }
            /* without the configuration only the class defaults are set */
            if (!request.withSettings) applyDefaults(ctx, copy, false);
        }
        return ids;
    }

    private static boolean hasSettings(JsonAttribute attribute) {
        boolean rates = (attribute.getInputSampleRate() != null && !attribute.getInputSampleRate().isEmpty() && !"PT0S".equals(attribute.getInputSampleRate()))
                || (attribute.getDisplaySampleRate() != null && !attribute.getDisplaySampleRate().isEmpty() && !"PT0S".equals(attribute.getDisplaySampleRate()));
        return rates || nonEmptyUnit(attribute.getInputUnit()) || nonEmptyUnit(attribute.getDisplayUnit());
    }

    private static boolean nonEmptyUnit(JsonUnit unit) {
        return unit != null && ((unit.getLabel() != null && !unit.getLabel().isEmpty())
                || (unit.getFormula() != null && !unit.getFormula().isEmpty() && !"one".equalsIgnoreCase(unit.getFormula()))
                || (unit.getPrefix() != null && !unit.getPrefix().isEmpty()));
    }

    private static void copySamples(Ctx ctx, CopyRequest request, Job job, Node node, Map<Long, Long> ids) throws Exception {
        Env env = ctx.env;
        long from = node.source.getId();
        long to = node.copy.getId();
        job.current = node.source.getName();
        for (JsonType type : ctx.types(node.source.getJevisClass())) {
            if (!copiesSamples(request, type)) continue;
            String attribute = type.getName();
            boolean file = type.getPrimitiveType() == JEVisConstants.PrimitiveType.FILE;
            boolean target = isTarget(type);
            DateTime start = null;
            long copied = 0;
            while (!job.cancelled) {
                List<JsonSample> chunk = env.samples(from, attribute, start, null, CHUNK);
                if (chunk == null || chunk.isEmpty()) break;
                if (file && SecretFiles.isSecret(node.source.getJevisClass(), attribute) && !env.canWrite(node.source)) {
                    job.errors.add("Secret file not copied (needs write right): " + node.source.getName() + " / " + attribute);
                    break;
                }
                if (file) {
                    for (JsonSample sample : chunk) {
                        byte[] content = env.file(from, attribute, sample);
                        if (content == null) {
                            job.errors.add("File missing: " + node.source.getName() + " / " + attribute + " " + sample.getTs());
                            continue;
                        }
                        env.writeFile(to, attribute, JsonFactory.sampleDTF.parseDateTime(sample.getTs()), sample.getValue(), content);
                    }
                } else {
                    List<JsonSample> copies = new ArrayList<>(chunk.size());
                    for (JsonSample sample : chunk) {
                        JsonSample copy = new JsonSample();
                        copy.setTs(sample.getTs());
                        copy.setNote(sample.getNote());
                        copy.setValue(target ? remapTargets(sample.getValue(), ids) : sample.getValue());
                        copies.add(copy);
                    }
                    env.writeSamples(to, attribute, type.getPrimitiveType(), copies);
                }
                copied += chunk.size();
                job.samples += chunk.size();
                if (chunk.size() < CHUNK) break;
                start = JsonFactory.sampleDTF.parseDateTime(chunk.get(chunk.size() - 1).getTs()).plusMillis(1);
            }
            if (copied > 0) {
                env.log(SQLDataSource.LOG_EVENT.CREATE_SAMPLE, WebEdit.sampleLog(to, attribute, (int) Math.min(copied, Integer.MAX_VALUE), WEB_LOG + "-copy"));
            }
        }
    }

    // ---------------------------------------------------------------- GPX

    /** the first point of a GPX file, null if none */
    static Map<String, Double> gpxPoint(byte[] content) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(content));
            for (String tag : Arrays.asList("trkpt", "wpt", "rtept")) {
                NodeList nodes = document.getElementsByTagNameNS("*", tag);
                if (nodes.getLength() == 0) nodes = document.getElementsByTagName(tag);
                if (nodes.getLength() == 0) continue;
                Element point = (Element) nodes.item(0);
                Map<String, Double> json = new LinkedHashMap<>();
                json.put("lat", Double.parseDouble(point.getAttribute("lat")));
                json.put("lon", Double.parseDouble(point.getAttribute("lon")));
                NodeList ele = point.getElementsByTagNameNS("*", "ele");
                if (ele.getLength() == 0) ele = point.getElementsByTagName("ele");
                json.put("ele", ele.getLength() > 0 ? Double.parseDouble(ele.item(0).getTextContent().trim()) : null);
                return json;
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    /** a GPX file with one track point ({@code GPSEditor.getNewFile}) */
    static byte[] gpx(double lat, double lon, double ele) {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<gpx version=\"1.1\" creator=\"JEVis\" xmlns=\"http://www.topografix.com/GPX/1/1\">"
                + "<trk><trkseg><trkpt lat=\"" + lat + "\" lon=\"" + lon + "\"><ele>" + ele + "</ele></trkpt></trkseg></trk></gpx>\n";
        return xml.getBytes(StandardCharsets.UTF_8);
    }
}
