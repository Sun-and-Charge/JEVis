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
import org.jevis.api.JEVisConstants.ClassRelationship;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.jevis.rest.web.ResourceWebCo2Test.*;
import static org.jevis.rest.web.WebObjectsTest.cls;
import static org.jevis.rest.web.WebObjectsTest.classRel;
import static org.junit.Assert.*;

/**
 * Tender point 15: totals of view scopes (cost centre, view, plant) follow the links below them; site and building
 * totals stay physical, each row counts once.
 */
public class WebLinksTest {

    static final long CC_DIR = 100, CC_ADMIN = 101, LINK_MAIN = 102, LINK_DIR = 103, CC_EMPTY = 104, LINK_GONE = 105;
    static final long BUILDING_DIR = 110, LINK_IN_BUILDING = 111, VIEW = 120, VIEW_GAS = 121, LINK_GAS = 122;
    static final long PLANT = 130, LINK_PLANT = 131, LINK_HEAT = 132;

    WebObjectsTest.Fake env;
    WebObjects.Ctx ctx;

    static void linkClasses(WebObjectsTest.Fake env) {
        for (String c : new String[]{"Link", "Cost Center", "Cost Center Directory", "View Directory", "Building Equipment", "Compressor"}) {
            cls(env, c, false);
        }
        classRel(env, "Cost Center Directory", "Directory", ClassRelationship.INHERIT);
        classRel(env, "View Directory", "Directory", ClassRelationship.INHERIT);
        classRel(env, "Compressor", "Building Equipment", ClassRelationship.INHERIT);
        classRel(env, "Cost Center Directory", "Building", ClassRelationship.OK_PARENT);
        classRel(env, "Cost Center", "Cost Center Directory", ClassRelationship.OK_PARENT);
        classRel(env, "Link", "Cost Center", ClassRelationship.OK_PARENT);
    }

    void link(long id, String name, long parent, long target) {
        env.add(id, name, "Link", parent);
        env.links.put(id, target);
        env.rights(id, true, true, true, true);
    }

    @Before
    public void setUp() {
        env = fixture();
        linkClasses(env);
        ctx = new WebObjects.Ctx(env, "de");
        env.add(CC_DIR, "Kostenstellen", "Cost Center Directory", BUILDING);
        env.add(CC_ADMIN, "KST 100 Verwaltung", "Cost Center", CC_DIR);
        env.add(CC_EMPTY, "KST 300 Lager", "Cost Center", CC_DIR);
        env.add(BUILDING_DIR, "Ordner", "Directory", BUILDING);
        env.add(VIEW, "Sichten", "View Directory", BUILDING);
        env.add(VIEW_GAS, "Gas", "View Directory", VIEW);
        env.add(PLANT, "Kompressor 1", "Compressor", BUILDING);
        for (long id : new long[]{CC_DIR, CC_ADMIN, CC_EMPTY, BUILDING_DIR, VIEW, VIEW_GAS, PLANT}) env.rights(id, true, true, true, true);
        link(LINK_MAIN, "Hauptzähler Strom", CC_ADMIN, MAIN);
        link(LINK_IN_BUILDING, "Hauptzähler Strom", BUILDING_DIR, MAIN);
        link(LINK_GAS, "Gas", VIEW_GAS, GAS);
        link(LINK_PLANT, "Hauptzähler Strom", PLANT, MAIN_CLEAN);
    }

    List<Long> rows(long scope) throws Exception {
        List<Long> ids = new ArrayList<>();
        for (WebCo2.Row row : new WebCo2.Model(ctx).rows(scope)) ids.add(row.clean.getId());
        return ids;
    }

    @Test
    public void viewScopesFollowLinks() throws Exception {
        assertTrue(WebObjects.followsLinks(ctx, "Cost Center"));
        assertTrue(WebObjects.followsLinks(ctx, "Compressor"));
        assertFalse(WebObjects.followsLinks(ctx, "Building"));
        assertFalse(WebObjects.followsLinks(ctx, "Directory"));
        /* a link to a data row brings its clean data (and the clean data of the sub meter below it) */
        assertEquals(List.of(MAIN_CLEAN, SUB_CLEAN), rows(CC_ADMIN));
        assertEquals(List.of(MAIN_CLEAN, SUB_CLEAN), rows(CC_DIR));
        assertEquals(List.of(GAS_CLEAN), rows(VIEW));
        /* a link to a clean data row */
        assertEquals(List.of(MAIN_CLEAN), rows(PLANT));
        assertEquals(List.of(), rows(CC_EMPTY));
        /* a link itself as scope (group member) */
        assertEquals(List.of(GAS_CLEAN), rows(LINK_GAS));
    }

    @Test
    public void physicalScopesIgnoreLinks() throws Exception {
        /* the building holds only links (in a folder, a view, a cost centre, below a plant): no row of its own */
        assertEquals(List.of(), rows(BUILDING));
        /* the organisation counts each row once, at its physical place */
        List<Long> org = rows(ORG);
        assertEquals(org.size(), new java.util.HashSet<>(org).size());
        assertTrue(org.contains(MAIN_CLEAN));
    }

    @Test
    public void linkToAnObjectBringsItsRowsOnce() throws Exception {
        link(LINK_DIR, "Alle Daten", CC_ADMIN, DATA_DIR);
        List<Long> ids = rows(CC_ADMIN);
        assertEquals(ids.size(), new java.util.HashSet<>(ids).size());
        assertTrue(ids.contains(MAIN_CLEAN));
        assertTrue(ids.contains(GAS_CLEAN));
        assertEquals(rows(ORG).size(), ids.size());
    }

    @Test
    public void unreadableOrMissingTargetsAreLeftOut() throws Exception {
        link(LINK_GONE, "Weg", CC_EMPTY, 9999);
        assertEquals(List.of(), rows(CC_EMPTY));
        env.unreadable.add(GAS);
        assertEquals(List.of(), rows(VIEW));
    }

    @Test
    public void compareTotalOfACostCenter() throws Exception {
        JsonNode result = json(ResourceWebTargets.compare(ctx,
                "{\"objectId\":" + CC_ADMIN + ",\"kind\":\"CONSUMPTION\",\"year\":2025,\"medium\":\"ELECTRICITY\"}"));
        List<Long> ids = new ArrayList<>();
        for (JsonNode r : result.get("rows")) ids.add(r.get("id").asLong());
        assertEquals(List.of(MAIN_CLEAN, SUB_CLEAN), ids);
    }

    @Test
    public void directlyLinkedRowCountsInTheViewOnly() throws Exception {
        /* "Wärme" has no "Counts to Total": placed in the cost centre by a link it counts there, not in the site total */
        link(LINK_HEAT, "Wärme", CC_EMPTY, HEAT);
        JsonNode cc = json(ResourceWebTargets.compare(ctx,
                "{\"objectId\":" + CC_EMPTY + ",\"kind\":\"CONSUMPTION\",\"year\":2025,\"medium\":\"HEAT\"}"));
        List<Long> ids = new ArrayList<>();
        for (JsonNode r : cc.get("rows")) ids.add(r.get("id").asLong());
        assertEquals(List.of(HEAT_CLEAN), ids);
        JsonNode org = json(ResourceWebTargets.compare(ctx,
                "{\"objectId\":" + ORG + ",\"kind\":\"CONSUMPTION\",\"year\":2025,\"medium\":\"HEAT\"}"));
        assertEquals(0, org.get("rows").size());
        /* a row below a linked row still needs "Counts to Total" */
        for (WebCo2.Row r : new WebCo2.Model(ctx).rows(CC_ADMIN)) assertEquals(r.clean.getId() == MAIN_CLEAN, r.linked);
    }
}
