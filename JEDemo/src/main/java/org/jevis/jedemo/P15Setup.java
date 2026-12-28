/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisConstants;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisRelationship;
import org.jevis.commons.CommonObjectTasks;
import org.jevis.commons.permission.SiteAreas;
import org.joda.time.DateTime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Demo setup of tender point 15 (option {@code -o p15Setup=dryrun|apply}, single mode with the demo organisation):
 * parallel structures in the site "Musterwerk" where existing data rows appear a second time through links instead of
 * copies: the cost centres KST 100/200/300 below "Kostenstellen", the views "Sichten" → Strom / Gas / Wärme with the
 * main meters, and links below two plants. Totals of these view objects follow their links (web service), site and
 * building totals stay physical.
 * <p>
 * "Kostenstellen" belongs to the site area Finanzen, "Sichten" to Auswertungen (user decision 2026-12-28): right after
 * creating such a folder the setup makes the area group its owner (new links below copy the owners of their parent);
 * if the group is not readable for the service account or the server refuses, a manual step "Freigaben → Vorschau →
 * Übernehmen" takes its place.
 * <p>
 * Objects and links are written through the REST API like the cost demo setup. The five demo accounts of the role
 * matrix need a user login (API keys may not manage accounts) and are printed as manual steps. Each step looks up its
 * result by name (links by target) first, so a second run does nothing; the dry run only reports.
 */
public final class P15Setup {

    public static final String DRY_RUN = "dryrun";
    public static final String APPLY = "apply";

    static final String SITE = "Musterwerk";
    static final String CLASS_COST_DIR = "Cost Center Directory";
    static final String CLASS_COST_CENTER = "Cost Center";
    static final String CLASS_VIEW = "View Directory";
    static final String CLASS_LINK = "Link";
    static final String CLASS_DATA = "Data";
    static final String CLASS_EQUIPMENT = "Building Equipment";
    static final String A_NUMBER = "Number";
    static final String A_DESCRIPTION = "Description";

    static final String COST_DIR = "Kostenstellen";
    /** name, cost centre number, linked data rows */
    static final Object[][] COST_CENTERS = {
            {"KST 100 Verwaltung", "100", new String[]{"Strom - Verwaltung - Administration", "Strom - Verwaltung - Sales & Marketing", "Gas - Verwaltung"}},
            {"KST 200 Produktion", "200", new String[]{"Strom - Produktion - Fertigung", "Strom - Produktion - Verpackung", "Strom - Produktion - QS-Labor"}},
            {"KST 300 Lager", "300", new String[]{"Strom - Produktion - Logistik"}},
    };
    static final String VIEWS = "Sichten";
    /** view name, linked main meter rows */
    static final Object[][] VIEW_LINKS = {
            {"Strom", new String[]{"Strom - Gesamt"}},
            {"Gas", new String[]{"Gas - Hauptzähler (Energie)"}},
            {"Wärme", new String[]{"Fernwärme - Außenlager Süd"}},
    };
    /** keyword in the plant's name or class name (first unused match; no match = left out), linked row */
    static final String[][] PLANT_LINKS = {
            {"linie b", "Strom - Produktion - Fertigung - Linie B"},
            {"line a", "Strom - Produktion - Fertigung - Linie A"},
            {"compressor", "Strom - Produktion - Fertigung"},
            {"heat", "Gas - Hauptzähler (Energie)"},
    };
    /** account, role text for the manual step (levels per area as on the page "Freigaben") */
    static final String[][] ACCOUNTS = {
            {"demo-standortleitung", "Standortleitung: Verwalten (alle Bereiche Bearbeiten inkl. Löschen, Benutzer, Gruppen, Freigaben)"},
            {"demo-iso", "ISO-Bearbeitung: ISO 50001 Bearbeiten inkl. Löschen, Betrieb Bearbeiten, Daten und Auswertungen Ansehen"},
            {"demo-finanzen", "Finanzen: Finanzen Bearbeiten inkl. Löschen, Auswertungen Ansehen (Daten Ansehen inbegriffen)"},
            {"demo-datenerfassung", "Datenerfassung: Daten Bearbeiten, Betrieb Ansehen"},
            {"demo-lesen", "Nur lesen: alle sechs Bereiche Ansehen"},
    };

    private static final Logger logger = LogManager.getLogger(P15Setup.class);

    /** a light copy of the object tree for planning (built from the data source, or by tests) */
    static final class Node {
        final long id;
        final String name;
        final String cls;
        final Long linkTarget;
        final List<Node> children = new ArrayList<>();
        /** groups owning the object (OWNER relationships) */
        final Set<Long> owners = new HashSet<>();

        Node(long id, String name, String cls, Long linkTarget) {
            this.id = id;
            this.name = name;
            this.cls = cls;
            this.linkTarget = linkTarget;
        }

        Node add(Node child) {
            children.add(child);
            return child;
        }
    }

    /** one planned write; the parent is an existing object or the result of an earlier step */
    static final class Step {
        final String kind;
        final String cls;
        final String name;
        final Long parentId;
        final Integer parentStep;
        final Long target;
        final String number;
        final String text;

        Step(String kind, String cls, String name, Long parentId, Integer parentStep, Long target, String number, String text) {
            this.kind = kind;
            this.cls = cls;
            this.name = name;
            this.parentId = parentId;
            this.parentStep = parentStep;
            this.target = target;
            this.number = number;
            this.text = text;
        }
    }

    /** the plan: steps to write plus report lines (CREATE/SKIP/WARN/PROBLEM/MANUAL) */
    static final class Plan {
        final List<Step> steps = new ArrayList<>();
        final List<String> lines = new ArrayList<>();
        final List<String> manual = new ArrayList<>();
        int problems;

        void line(String kind, String text) {
            lines.add(String.format("%-6s %s", kind, text));
        }

        void problem(String text) {
            problems++;
            line("PROBLEM", text);
        }
    }

    private final JEVisDataSource ds;
    private final boolean apply;
    private final List<String> report = new ArrayList<>();
    private final List<String> manual = new ArrayList<>();
    private int problems;

    public P15Setup(JEVisDataSource ds, boolean apply) {
        this.ds = ds;
        this.apply = apply;
    }

    public List<String> getReport() {
        return report;
    }

    public List<String> getManualSteps() {
        return manual;
    }

    public int getProblems() {
        return problems;
    }

    /** writes the report as text file, returns its path */
    public Path write(Path dir, String name) throws IOException {
        Files.createDirectories(dir);
        Path file = dir.resolve(name + ".txt");
        Files.write(file, report, StandardCharsets.UTF_8);
        return file;
    }

    public void run(long organisationId) throws JEVisException {
        log("INFO", (apply ? "apply" : "dry run") + " of the tender point 15 demo setup for organisation " + organisationId);
        JEVisObject org = ds.getObject(organisationId);
        if (org == null || !DemoConfig.isDemoName(org.getName())) {
            problem("organisation " + organisationId + " is missing or its name does not contain \"Demo\", nothing done");
            return;
        }
        for (String cls : new String[]{CLASS_COST_DIR, CLASS_COST_CENTER, CLASS_VIEW, CLASS_LINK}) {
            if (ds.getJEVisClass(cls) == null) {
                problem("class \"" + cls + "\" is missing on the server (deploy var/classes and restart the web service), nothing done");
                return;
            }
        }
        Set<String> equipmentClasses = new HashSet<>();
        JEVisClass equipment = ds.getJEVisClass(CLASS_EQUIPMENT);
        if (equipment != null) {
            equipmentClasses.add(equipment.getName());
            for (JEVisClass heir : equipment.getHeirs()) equipmentClasses.add(heir.getName());
        }
        Plan plan = plan(tree(org), equipmentClasses);
        for (String l : plan.lines) log(l);
        problems += plan.problems;
        manual.addAll(plan.manual);
        if (!apply || plan.problems > 0) {
            if (apply) log("INFO", "nothing written because of the problems above");
            log("INFO", "done: " + problems + " problem(s), " + plan.steps.size() + " write(s) planned, " + manual.size() + " manual step(s)");
            return;
        }
        int written = execute(plan);
        log("INFO", "done: " + problems + " problem(s), " + written + " of " + plan.steps.size() + " write(s), " + manual.size() + " manual step(s)");
    }

    // ------------------------------------------------------------------------------------------------------- plan

    /** the steps for the demo below the organisation (pure, see the tests) */
    static Plan plan(Node org, Set<String> equipmentClasses) {
        Plan plan = new Plan();
        Node site = find(org, "Building", SITE);
        if (site == null) {
            plan.problem("site \"" + SITE + "\" not found");
            return plan;
        }
        plan.line("INFO", "site " + site.name + " [" + site.id + "]");
        Map<SiteAreas.Area, Node> areaGroups = areaGroups(site);

        /* cost centres */
        Node costDir = child(site, CLASS_COST_DIR, COST_DIR);
        Integer costDirStep = null;
        if (costDir != null) plan.line("SKIP", "folder \"" + COST_DIR + "\" [" + costDir.id + "] exists");
        else costDirStep = create(plan, CLASS_COST_DIR, COST_DIR, site.id, null, null, "folder \"" + COST_DIR + "\" below " + site.name);
        owner(plan, site, costDir, costDirStep, COST_DIR, SiteAreas.Area.FINANCE, areaGroups.get(SiteAreas.Area.FINANCE));
        for (Object[] cc : COST_CENTERS) {
            String name = (String) cc[0];
            Node existing = costDir != null ? child(costDir, CLASS_COST_CENTER, name) : null;
            Integer step = null;
            if (existing != null) plan.line("SKIP", "cost centre \"" + name + "\" [" + existing.id + "] exists");
            else step = create(plan, CLASS_COST_CENTER, name, costDir != null ? costDir.id : null, costDirStep, (String) cc[1],
                    "cost centre \"" + name + "\" (Kostenstellennummer " + cc[1] + ") below \"" + COST_DIR + "\"");
            links(plan, org, existing, step, name, (String[]) cc[2]);
        }

        /* views */
        Node views = child(site, CLASS_VIEW, VIEWS);
        Integer viewsStep = null;
        if (views != null) plan.line("SKIP", "view \"" + VIEWS + "\" [" + views.id + "] exists");
        else viewsStep = create(plan, CLASS_VIEW, VIEWS, site.id, null, null, "view \"" + VIEWS + "\" below " + site.name);
        owner(plan, site, views, viewsStep, VIEWS, SiteAreas.Area.ANALYSIS, areaGroups.get(SiteAreas.Area.ANALYSIS));
        for (Object[] v : VIEW_LINKS) {
            String name = (String) v[0];
            Node existing = views != null ? child(views, CLASS_VIEW, name) : null;
            Integer step = null;
            if (existing != null) plan.line("SKIP", "view \"" + VIEWS + " / " + name + "\" [" + existing.id + "] exists");
            else step = create(plan, CLASS_VIEW, name, views != null ? views.id : null, viewsStep, null,
                    "view \"" + VIEWS + " / " + name + "\"");
            links(plan, org, existing, step, VIEWS + " / " + name, (String[]) v[1]);
        }

        /* plants */
        List<Node> plants = new ArrayList<>();
        collect(site, equipmentClasses, plants);
        Set<Long> used = new HashSet<>();
        for (String[] p : PLANT_LINKS) {
            Node plant = null;
            for (Node n : plants) {
                if (!used.contains(n.id) && (n.cls.toLowerCase(Locale.ROOT).contains(p[0])
                        || n.name.toLowerCase(Locale.ROOT).contains(p[0]))) {
                    plant = n;
                    break;
                }
            }
            if (plant == null) {
                plan.line("INFO", "no plant matching \"" + p[0] + "\" for the link to \"" + p[1] + "\", left out");
                continue;
            }
            used.add(plant.id);
            links(plan, org, plant, null, "plant \"" + plant.name + "\" (" + plant.cls + ")", new String[]{p[1]});
        }

        /* accounts */
        for (String[] a : ACCOUNTS) {
            String text = "account \"" + a[0] + "\" for " + site.name + " – " + a[1]
                    + ": web app > Verwaltung > Benutzer > Neuer Benutzer (password set by you), then Verwaltung > Freigaben";
            plan.manual.add(text);
            plan.line("MANUAL", text);
        }
        return plan;
    }

    /** the area groups of the site that are visible in the tree (by name, as {@link SiteAreas} finds them) */
    static Map<SiteAreas.Area, Node> areaGroups(Node site) {
        Map<SiteAreas.Area, Node> groups = new HashMap<>();
        List<Node> all = new ArrayList<>();
        collectClass(site, "Group", all);
        for (Node g : all) {
            SiteAreas.Area area = SiteAreas.areaOfGroupName(g.name);
            if (area != null && g.name.startsWith(site.name) && !groups.containsKey(area)) groups.put(area, g);
        }
        return groups;
    }

    /** the area group becomes owner of the (existing or planned) folder; manual step if the group is not visible */
    private static void owner(Plan plan, Node site, Node folder, Integer folderStep, String folderName, SiteAreas.Area area, Node group) {
        if (group == null) {
            String text = "ownership of \"" + folderName + "\" (area " + area.german + "): web app > Verwaltung > Freigaben > "
                    + site.name + " > Vorschau with \"Bereichsgruppen auch zu Eigentümern der vorhandenen Inhalte ihrer Ordner machen\" > Übernehmen (also done when the five accounts "
                    + "are given their levels there)";
            plan.manual.add(text);
            plan.line("MANUAL", text);
            return;
        }
        if (folder != null && folder.owners.contains(group.id)) {
            plan.line("SKIP", "\"" + group.name + "\" [" + group.id + "] owns \"" + folderName + "\"");
            return;
        }
        plan.steps.add(new Step("OWNER", null, group.name, folder != null ? folder.id : null, folderStep, group.id, null, null));
        plan.line("CREATE", "owner \"" + group.name + "\" [" + group.id + "] on \"" + folderName + "\" (area " + area.german
                + "; links created below take it over; manual step if refused)");
    }

    private static void collectClass(Node parent, String cls, List<Node> result) {
        for (Node c : parent.children) {
            if (cls.equals(c.cls)) result.add(c);
            if (!CLASS_LINK.equals(c.cls)) collectClass(c, cls, result);
        }
    }

    /** links below an existing or planned parent to the data rows (searched in the whole organisation by name) */
    private static void links(Plan plan, Node org, Node parent, Integer parentStep, String parentText, String[] rows) {
        for (String row : rows) {
            Node target = find(org, CLASS_DATA, row);
            if (target == null) {
                plan.line("WARN", "row \"" + row + "\" not found, no link below " + parentText);
                continue;
            }
            if (parent != null) {
                Node existing = null;
                for (Node c : parent.children) if (CLASS_LINK.equals(c.cls) && Long.valueOf(target.id).equals(c.linkTarget)) existing = c;
                if (existing != null) {
                    plan.line("SKIP", "link to \"" + row + "\" [" + target.id + "] below " + parentText + " exists [" + existing.id + "]");
                    continue;
                }
            }
            plan.steps.add(new Step("LINK", CLASS_LINK, row, parent != null ? parent.id : null, parentStep, target.id, null, null));
            plan.line("CREATE", "link \"" + row + "\" -> [" + target.id + "] below " + parentText);
        }
    }

    private static Integer create(Plan plan, String cls, String name, Long parentId, Integer parentStep, String number, String text) {
        plan.steps.add(new Step("OBJECT", cls, name, parentId, parentStep, null, number, text));
        plan.line("CREATE", text);
        return plan.steps.size() - 1;
    }

    private static void collect(Node parent, Set<String> classes, List<Node> result) {
        for (Node c : parent.children) {
            if (classes.contains(c.cls)) result.add(c);
            if (!CLASS_LINK.equals(c.cls)) collect(c, classes, result);
        }
    }

    static Node child(Node parent, String cls, String name) {
        for (Node c : parent.children) if (cls.equals(c.cls) && name.equals(c.name)) return c;
        return null;
    }

    /** depth-first search for an object of the class with exactly that name (links are not followed) */
    static Node find(Node parent, String cls, String name) {
        for (Node c : parent.children) if (cls.equals(c.cls) && name.equals(c.name)) return c;
        for (Node c : parent.children) {
            if (CLASS_LINK.equals(c.cls)) continue;
            Node hit = find(c, cls, name);
            if (hit != null) return hit;
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------------------- execute

    private Node tree(JEVisObject object) throws JEVisException {
        Long target = null;
        if (CLASS_LINK.equals(object.getJEVisClassName())) {
            JEVisObject linked = object.getLinkedObject();
            target = linked != null ? linked.getID() : null;
        }
        Node node = new Node(object.getID(), object.getName(), object.getJEVisClassName(), target);
        try {
            for (JEVisRelationship r : object.getRelationships(JEVisConstants.ObjectRelationship.OWNER, JEVisConstants.Direction.FORWARD)) {
                node.owners.add(r.getEndID());
            }
        } catch (Exception e) {
            logger.debug("Owners of {} not readable", object.getID(), e);
        }
        if (target == null) for (JEVisObject child : object.getChildren()) node.add(tree(child));
        return node;
    }

    private int execute(Plan plan) {
        Map<Integer, Long> created = new HashMap<>();
        int written = 0;
        for (int i = 0; i < plan.steps.size(); i++) {
            Step step = plan.steps.get(i);
            Long parentId = step.parentId != null ? step.parentId : created.get(step.parentStep);
            try {
                JEVisObject parent = parentId != null ? ds.getObject(parentId) : null;
                if (parent == null) {
                    problem("parent of \"" + step.name + "\" missing (earlier step failed), left out");
                    continue;
                }
                if ("OWNER".equals(step.kind)) {
                    JEVisObject group = ds.getObject(step.target);
                    JEVisRelationship rel = group != null
                            ? parent.buildRelationship(group, JEVisConstants.ObjectRelationship.OWNER, JEVisConstants.Direction.FORWARD) : null;
                    if (rel == null) {
                        String text = "ownership of \"" + parent.getName() + "\" [" + parentId + "] by \"" + step.name
                                + "\" refused for the service account: web app > Verwaltung > Freigaben > " + SITE
                                + " > Vorschau with \"Bereichsgruppen auch zu Eigentümern der vorhandenen Inhalte ihrer Ordner machen\" > Übernehmen";
                        manual.add(text);
                        log("MANUAL", text);
                    } else {
                        log("INFO", "\"" + step.name + "\" [" + step.target + "] owns [" + parentId + "]");
                        written++;
                    }
                    continue;
                }
                JEVisObject object = parent.buildObject(step.name, ds.getJEVisClass(step.cls));
                object.commit();
                created.put(i, object.getID());
                if ("LINK".equals(step.kind)) {
                    JEVisObject target = ds.getObject(step.target);
                    if (target == null || CommonObjectTasks.createLink(object, target) == null) {
                        problem("link [" + object.getID() + "] \"" + step.name + "\" created, but its target [" + step.target + "] could not be set");
                        continue;
                    }
                    log("INFO", "link [" + object.getID() + "] \"" + step.name + "\" -> [" + step.target + "] created below [" + parentId + "]");
                } else {
                    if (step.number != null) value(object, A_NUMBER, step.number);
                    if (CLASS_COST_CENTER.equals(step.cls)) value(object, A_DESCRIPTION, "Demo-Kostenstelle, Datenreihen per Verknüpfung");
                    log("INFO", step.cls + " [" + object.getID() + "] \"" + step.name + "\" created below [" + parentId + "]");
                }
                written++;
            } catch (Exception e) {
                logger.error("Step {} failed", step.name, e);
                problem("\"" + step.name + "\": " + e.getMessage());
            }
        }
        return written;
    }

    private static void value(JEVisObject object, String attribute, String value) throws JEVisException {
        JEVisAttribute a = object.getAttribute(attribute);
        if (a == null) return;
        a.addSamples(Collections.singletonList(a.buildSample(new DateTime(), value)));
    }

    private void log(String kind, String text) {
        log(String.format("%-6s %s", kind, text));
    }

    private void log(String line) {
        report.add(line);
        logger.info(line);
    }

    private void problem(String text) {
        problems++;
        log("PROBLEM", text);
    }
}
