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

import jakarta.ws.rs.core.Response;
import org.jevis.commons.permission.Rights;
import org.jevis.commons.permission.SiteAreas.Area;
import org.jevis.commons.permission.SiteAreas.Level;
import org.jevis.commons.ws.json.JsonObject;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/** Server rules of the finer site roles on a fake lookup; neutral test data. */
public class AreaRulesTest {

    static final long ORG = 1, SITE_A = 10, ADMIN_A = 11, GROUPS_A = 12, ACCESS_A = 13, DATA_A = 14, CONFIG_A = 15, OPS_A = 16;
    static final long DATA_DIR = 20, ROW = 21, CLEAN = 22, INNER_DIR = 23, OLD_ROW = 24, ALARM_DIR = 25, ADMIN_DATA_DIR = 26;
    static final long SITE_B = 30, DATA_DIR_B = 31, ROW_B = 32, GROUP_B = 33;

    static final class FakeLookup implements AreaRules.Lookup {
        boolean sysAdmin;
        boolean apiKey;
        final Map<Long, JsonObject> objects = new HashMap<>();
        final Map<Long, Long> parents = new HashMap<>();
        final Map<Long, List<Long>> owners = new HashMap<>();
        final Map<Long, Integer> memberships = new HashMap<>();
        final Set<Long> unreadable = new HashSet<>();
        int ownerCalls;

        void add(long id, String name, String cls, Long parent) {
            JsonObject object = new JsonObject();
            object.setId(id);
            object.setName(name);
            object.setJevisClass(cls);
            objects.put(id, object);
            if (parent != null) parents.put(id, parent);
        }

        void own(long object, long group) {
            owners.computeIfAbsent(object, k -> new ArrayList<>()).add(group);
        }

        @Override
        public boolean apiKey() {
            return apiKey;
        }

        @Override
        public boolean sysAdmin() {
            return sysAdmin;
        }

        @Override
        public JsonObject object(long id) {
            return objects.get(id);
        }

        @Override
        public Long parent(long id) {
            return parents.get(id);
        }

        @Override
        public List<Long> children(long id) {
            List<Long> result = new ArrayList<>();
            for (Map.Entry<Long, Long> e : parents.entrySet()) if (e.getValue() == id) result.add(e.getKey());
            Collections.sort(result);
            return result;
        }

        @Override
        public List<Long> owners(long id) {
            ownerCalls++;
            return owners.getOrDefault(id, Collections.emptyList());
        }

        @Override
        public Map<Long, Integer> memberships() {
            return memberships;
        }

        @Override
        public boolean canRead(JsonObject object) {
            return sysAdmin || !unreadable.contains(object.getId());
        }
    }

    private FakeLookup lookup;

    /** a site with areas (A) and one without (B) */
    static FakeLookup sites() {
        FakeLookup lookup = new FakeLookup();
        lookup.add(ORG, "Example Org", "Organization", null);
        lookup.add(SITE_A, "Site A", "Building", ORG);
        lookup.add(ADMIN_A, "Administration", "Administration Directory", SITE_A);
        lookup.add(GROUPS_A, "Groups", "Group Directory", ADMIN_A);
        lookup.add(ACCESS_A, "Site A – Zugang", "Group", GROUPS_A);
        lookup.add(DATA_A, "Site A – Daten", "Group", GROUPS_A);
        lookup.add(CONFIG_A, "Site A – Konfiguration", "Group", GROUPS_A);
        lookup.add(OPS_A, "Site A – Betrieb", "Group", GROUPS_A);
        lookup.add(DATA_DIR, "Data", "Data Directory", SITE_A);
        lookup.add(ROW, "Meter 1", "Data", DATA_DIR);
        lookup.add(CLEAN, "Meter 1 clean", "Clean Data", ROW);
        lookup.add(INNER_DIR, "More data", "Data Directory", DATA_DIR);
        lookup.add(OLD_ROW, "Meter 2", "Data", DATA_DIR);
        lookup.add(ALARM_DIR, "Alarms", "Alarm Directory", SITE_A);
        lookup.add(ADMIN_DATA_DIR, "Admin data", "Data Directory", ADMIN_A);
        lookup.own(SITE_A, ACCESS_A);
        lookup.own(DATA_DIR, DATA_A);
        lookup.own(ROW, DATA_A);
        lookup.own(CLEAN, DATA_A);
        lookup.own(ALARM_DIR, OPS_A);
        lookup.add(SITE_B, "Site B", "Building", ORG);
        lookup.add(DATA_DIR_B, "Data", "Data Directory", SITE_B);
        lookup.add(ROW_B, "Meter B", "Data", DATA_DIR_B);
        lookup.add(GROUP_B, "Site B – Daten", "Group", SITE_B);
        lookup.own(ROW_B, GROUP_B);
        return lookup;
    }

    @Before
    public void setUp() {
        lookup = sites();
    }

    private AreaRules rules() {
        return new AreaRules(lookup);
    }

    private void member(long group, Level level) {
        lookup.memberships.put(group, level.mask);
    }

    // ---------------------------------------------------------------- structure

    @Test
    public void findsTheAreaGroupsOfASite() {
        AreaRules rules = rules();
        AreaRules.SiteGroups groups = rules.groups(SITE_A);
        assertNotNull(groups);
        assertEquals(ACCESS_A, groups.access);
        assertEquals(Long.valueOf(DATA_A), groups.groups.get(Area.DATA));
        assertEquals(Long.valueOf(OPS_A), groups.groups.get(Area.OPERATIONS));
        assertNull(groups.groups.get(Area.ISO));
        assertNull(rules.groups(SITE_B));
        assertTrue(rules.usesAreas(CLEAN));
        assertFalse(rules.usesAreas(ROW_B));
        /* memorised for the request */
        int calls = lookup.ownerCalls;
        rules.groups(SITE_A);
        assertEquals(calls, lookup.ownerCalls);
    }

    @Test
    public void levelIsTheMembershipInTheAreaGroup() {
        member(DATA_A, Level.EDIT);
        lookup.memberships.put(CONFIG_A, Rights.READ | Rights.WRITE);
        assertEquals(Level.EDIT, rules().level(SITE_A, Area.DATA));
        assertEquals(Level.VIEW, rules().level(SITE_A, Area.CONFIG));
        assertEquals(Level.NONE, rules().level(SITE_A, Area.ISO));
        assertEquals(Level.NONE, rules().level(SITE_B, Area.DATA));
    }

    // ---------------------------------------------------------------- settings

    @Test
    public void settingsOfDataRowsNeedConfigEdit() {
        member(DATA_A, Level.DELETE);
        JsonObject row = lookup.object(ROW);
        assertNull(rules().settingsRefusal(row, "Value"));
        assertNotNull(rules().settingsRefusal(row, "Alarm Config"));
        assertNotNull(rules().settingsRefusal(lookup.object(CLEAN), "Limits Configuration"));
        /* unit or period: any attribute, also "Value" */
        assertNotNull(rules().settingsRefusal(row, null));
        member(CONFIG_A, Level.VIEW);
        assertNotNull(rules().settingsRefusal(row, "Period"));
        member(CONFIG_A, Level.EDIT);
        assertNull(rules().settingsRefusal(row, "Period"));
        assertNull(rules().settingsRefusal(row, null));
    }

    @Test
    public void settingsRuleLeavesOtherObjectsAlone() {
        /* not owned by the area group (converted without subtree), other site, other class, Sys Admin */
        assertNull(rules().settingsRefusal(lookup.object(OLD_ROW), "Alarm Config"));
        assertNull(rules().settingsRefusal(lookup.object(ROW_B), "Alarm Config"));
        assertNull(rules().settingsRefusal(lookup.object(DATA_DIR), "Name"));
        assertNull(rules().settingsRefusal(null, "Alarm Config"));
        /* services with an API key keep writing state attributes */
        lookup.apiKey = true;
        assertNull(rules().settingsRefusal(lookup.object(ROW), "Alarm Config"));
        lookup.apiKey = false;
        lookup.sysAdmin = true;
        assertNull(rules().settingsRefusal(lookup.object(ROW), "Alarm Config"));
    }

    @Test
    public void configEditIsEnoughForSettings() {
        /* user decision 2026-12-17: Daten "Ansehen" + Konfiguration "Bearbeiten" write the settings of the row */
        member(DATA_A, Level.VIEW);
        member(CONFIG_A, Level.EDIT);
        JsonObject row = lookup.object(ROW);
        assertTrue(rules().settingsGrant(row, "Alarm Config"));
        assertTrue(rules().settingsGrant(lookup.object(CLEAN), "Limits Configuration"));
        assertTrue(rules().settingsGrant(row, null));
        /* values stay with the write right on the row */
        assertFalse(rules().settingsGrant(row, "Value"));
        /* deleting settings samples: Konfiguration "Löschen" */
        assertFalse(rules().settingsDeleteGrant(row, "Alarm Config"));
        member(CONFIG_A, Level.DELETE);
        assertTrue(rules().settingsDeleteGrant(row, "Alarm Config"));
        assertFalse(rules().settingsDeleteGrant(row, "Value"));
        /* read on the row is needed */
        lookup.unreadable.add(ROW);
        assertFalse(rules().settingsGrant(row, "Alarm Config"));
    }

    @Test
    public void settingsGrantNeedsConfigEditInASiteWithAreas() {
        /* Daten "Bearbeiten" alone: no grant, and the refusal stays */
        member(DATA_A, Level.EDIT);
        assertFalse(rules().settingsGrant(lookup.object(ROW), "Alarm Config"));
        assertNotNull(rules().settingsRefusal(lookup.object(ROW), "Alarm Config"));
        member(CONFIG_A, Level.VIEW);
        assertFalse(rules().settingsGrant(lookup.object(ROW), "Alarm Config"));
        /* not owned by the area group, site without areas, other class: the normal rights */
        member(CONFIG_A, Level.EDIT);
        assertFalse(rules().settingsGrant(lookup.object(OLD_ROW), "Alarm Config"));
        assertFalse(rules().settingsGrant(lookup.object(ROW_B), "Alarm Config"));
        assertFalse(rules().settingsGrant(lookup.object(DATA_DIR), "Name"));
        assertFalse(rules().settingsGrant(null, "Alarm Config"));
    }

    // ---------------------------------------------------------------- notes

    @Test
    public void notesNeedOperationsEditAndReadOnTheRow() {
        assertEquals(AreaRules.NoteDecision.REFUSED, rules().notes(lookup.object(ROW)));
        member(OPS_A, Level.VIEW);
        assertEquals(AreaRules.NoteDecision.REFUSED, rules().notes(lookup.object(ROW)));
        member(OPS_A, Level.EDIT);
        assertEquals(AreaRules.NoteDecision.ALLOWED, rules().notes(lookup.object(ROW)));
        assertEquals(Long.valueOf(OPS_A), rules().operationsGroup(lookup.object(ROW)));
        lookup.unreadable.add(ROW);
        assertEquals(AreaRules.NoteDecision.REFUSED, rules().notes(lookup.object(ROW)));
    }

    @Test
    public void notesRuleOnlyInSitesWithAreas() {
        assertEquals(AreaRules.NoteDecision.NOT_APPLICABLE, rules().notes(lookup.object(ROW_B)));
        assertNull(rules().operationsGroup(lookup.object(ROW_B)));
        assertEquals(AreaRules.NoteDecision.NOT_APPLICABLE, rules().notes(null));
        lookup.sysAdmin = true;
        assertEquals(AreaRules.NoteDecision.ALLOWED, rules().notes(lookup.object(ROW)));
    }

    // ---------------------------------------------------------------- area directories

    @Test
    public void areaDirectoriesAreProtected() {
        member(DATA_A, Level.DELETE);
        assertEquals(Area.DATA, rules().protectedDirectory(lookup.object(DATA_DIR)));
        assertEquals(Area.OPERATIONS, rules().protectedDirectory(lookup.object(ALARM_DIR)));
        /* below another area directory, in the administration, in a site without areas, no directory */
        assertNull(rules().protectedDirectory(lookup.object(INNER_DIR)));
        assertNull(rules().protectedDirectory(lookup.object(ADMIN_DATA_DIR)));
        assertNull(rules().protectedDirectory(lookup.object(DATA_DIR_B)));
        assertNull(rules().protectedDirectory(lookup.object(ROW)));
        lookup.sysAdmin = true;
        assertNull(rules().protectedDirectory(lookup.object(DATA_DIR)));
    }

    @Test
    public void costCentreAndViewFoldersAreAreaDirectories() {
        /* tender point 15 (user 2026-12-28): Kostenstellen → Finanzen, Sichten → Auswertungen */
        lookup.add(9001, "Kostenstellen", "Cost Center Directory", SITE_A);
        lookup.add(9002, "Sichten", "View Directory", SITE_A);
        lookup.add(9003, "Strom", "View Directory", 9002L);
        lookup.add(9004, "Kostenstellen B", "Cost Center Directory", SITE_B);
        assertEquals(Area.FINANCE, rules().protectedDirectory(lookup.object(9001)));
        assertEquals(Area.ANALYSIS, rules().protectedDirectory(lookup.object(9002)));
        assertNull("a view inside the views can be deleted by its editors", rules().protectedDirectory(lookup.object(9003)));
        assertNull("site without areas", rules().protectedDirectory(lookup.object(9004)));
    }

    // ---------------------------------------------------------------- readouts

    @Test
    public void readoutSitesNeedDataOrConfigEdit() {
        member(DATA_A, Level.VIEW);
        member(GROUP_B, Level.EDIT);
        assertTrue(rules().readoutSites().isEmpty());
        member(DATA_A, Level.EDIT);
        assertEquals(Collections.singleton(SITE_A), rules().readoutSites());
        lookup.memberships.clear();
        member(CONFIG_A, Level.DELETE);
        member(OPS_A, Level.DELETE);
        assertEquals(Collections.singleton(SITE_A), rules().readoutSites());
    }

    @Test
    public void configSitesNeedConfigEdit() {
        member(DATA_A, Level.DELETE);
        member(CONFIG_A, Level.VIEW);
        assertTrue(rules().configSites().isEmpty());
        member(CONFIG_A, Level.EDIT);
        assertEquals(Collections.singleton(SITE_A), rules().configSites());
    }

    @Test
    public void renamedSiteAndEnglishNames() {
        lookup.objects.get(SITE_A).setName("Site A new");
        lookup.objects.get(CONFIG_A).setName("Site A - Configuration");
        member(CONFIG_A, Level.EDIT);
        assertEquals(Collections.singleton(SITE_A), rules().readoutSites());
        assertNull(rules().settingsRefusal(lookup.object(ROW), "Alarm Config"));
    }

    @Test
    public void forbiddenAnswerHasTheCode() {
        Response response = AreaRules.forbidden(AreaRules.CODE_CONFIG, "no");
        assertEquals(403, response.getStatus());
        assertTrue(String.valueOf(response.getEntity()).contains("\"code\":\"AREA_CONFIG\""));
        WebEdit.Stop stop = AreaRules.stop(AreaRules.CODE_DIRECTORY, AreaRules.directoryRefusal(Area.DATA));
        assertEquals(403, stop.reply.status);
        assertEquals("AREA_DIRECTORY", ((Map<?, ?>) stop.reply.body).get("code"));
    }
}
