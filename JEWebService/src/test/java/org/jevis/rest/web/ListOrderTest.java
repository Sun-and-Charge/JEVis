/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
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

import org.junit.Test;

import java.util.*;

import static org.junit.Assert.assertEquals;

/** The hierarchical order of the module lists (reports, contracts, costs, alarm configurations) and data sources. */
public class ListOrderTest {

    private static Map<String, Object> entry(long id, String name, String path, List<String> siteAbove, String site) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", id);
        json.put("name", name);
        json.put("path", path);
        if (site != null) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("id", 100L + id);
            s.put("name", site);
            s.put("path", siteAbove);
            json.put("site", s);
        }
        return json;
    }

    private static List<String> names(List<Map<String, Object>> list) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> m : list) names.add((String) m.get("name"));
        return names;
    }

    @Test
    public void moduleListsBySiteHierarchyThenTreeOrder() {
        List<Map<String, Object>> list = new ArrayList<>(Arrays.asList(
                entry(1, "ohne Standort", null, null, null),
                entry(2, "Bericht 10", null, Collections.singletonList("Org A"), "Werk 2"),
                entry(3, "Bericht 9", null, Collections.singletonList("Org A"), "Werk 2"),
                entry(4, "Monat", "Archiv", Collections.singletonList("Org A"), "Werk 2"),
                entry(5, "Zähler", null, Collections.singletonList("Org A"), "Werk 10"),
                entry(6, "anlage", null, Collections.singletonList("Org B"), "Ärztehaus"),
                entry(7, "Wochen", null, Collections.singletonList("Org A"), "werk 2")));
        list.sort(ResourceWebReports.order());
        /* Org A › Werk 2 (folder "Archiv" sorts with the entries by name), Org A › Werk 10, Org B, no site last;
         * "werk 2" equals "Werk 2" for the user and stays next to it */
        assertEquals(Arrays.asList("Monat", "Bericht 9", "Bericht 10", "Wochen", "Zähler", "anlage", "ohne Standort"),
                names(list));
    }

    @Test
    public void dataSourcesByPathThenName() {
        List<Map<String, Object>> list = new ArrayList<>();
        String[][] rows = {{"Org B", "Werk 1", "FTP"}, {"Org A", "Werk 10", "FTP"}, {"Org A", "Werk 2", "SFTP 10"},
                {"Org A", "Werk 2", "SFTP 9"}};
        long id = 1;
        for (String[] r : rows) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", id++);
            json.put("name", r[2]);
            json.put("path", Arrays.asList(r[0], r[1]));
            list.add(json);
        }
        list.sort(WebDataSources.ORDER);
        List<String> result = new ArrayList<>();
        for (Map<String, Object> m : list) result.add(String.join("/", WebDataSources.pathOf(m)) + "/" + m.get("name"));
        assertEquals(Arrays.asList("Org A/Werk 2/SFTP 9", "Org A/Werk 2/SFTP 10", "Org A/Werk 10/FTP", "Org B/Werk 1/FTP"),
                result);
    }
}
