/**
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
package org.jevis.jeconfig.dialog;

import org.jevis.commons.report.template.StandardReportTemplate;

import java.util.*;

/**
 * Tender point 07: the rules the report wizard shares with the web report editor (JEWebService
 * {@code ResourceWebEditReports}), without JavaFX:
 * <ul>
 *     <li>a report's template is the generated standard template if there is none yet or the latest "Template"
 *     sample has the note {@value StandardReportTemplate#NOTE};</li>
 *     <li>new rows of such a report get the next free variable {@code r<n>} (neither {@code r<n>} nor
 *     {@code r<n>_vj} used);</li>
 *     <li>the template rows: a link whose variable ends with {@code _vj} and whose base variable is another link is the
 *     previous-year companion of that link, not a row of its own.</li>
 * </ul>
 */
public final class ReportTemplateRows {

    /** variable prefix of generated rows */
    static final String PREFIX = "r";

    private ReportTemplateRows() {
    }

    /** one report link: its template variable and title (the link object's name) */
    public static final class Link {
        public final String variable;
        public final String title;

        public Link(String variable, String title) {
            this.variable = variable;
            this.title = title;
        }
    }

    /**
     * @param hasTemplate whether "Template" has a sample
     * @param note        the note of the latest "Template" sample
     * @return true if the wizard may (re)generate the standard template
     */
    public static boolean isStandard(boolean hasTemplate, String note) {
        return !hasTemplate || StandardReportTemplate.NOTE.equals(note);
    }

    /**
     * @param used the variables of the report's links; the returned one is added
     * @return the next free {@code r<n>} (n from 1)
     */
    public static String nextVariable(Set<String> used) {
        int n = 1;
        while (used.contains(PREFIX + n) || used.contains(PREFIX + n + StandardReportTemplate.PREVIOUS_YEAR_SUFFIX)) n++;
        String variable = PREFIX + n;
        used.add(variable);
        return variable;
    }

    /**
     * @param links the links in row order (companions anywhere); links without variable and repeated variables are
     *              left out
     * @return the rows of the standard template, companions paired with their base row
     */
    public static List<StandardReportTemplate.Row> rows(List<Link> links) {
        String suffix = StandardReportTemplate.PREVIOUS_YEAR_SUFFIX;
        Map<String, Link> byVariable = new LinkedHashMap<>();
        for (Link link : links) {
            String v = trimmed(link.variable);
            if (v != null) byVariable.putIfAbsent(v, link);
        }
        Map<String, String> companionOf = new HashMap<>();
        Set<String> companions = new HashSet<>();
        for (String v : byVariable.keySet()) {
            if (!v.endsWith(suffix) || v.length() == suffix.length()) continue;
            String base = v.substring(0, v.length() - suffix.length());
            if (byVariable.containsKey(base) && !companionOf.containsKey(base)) {
                companionOf.put(base, v);
                companions.add(v);
            }
        }
        List<StandardReportTemplate.Row> rows = new ArrayList<>();
        for (Map.Entry<String, Link> entry : byVariable.entrySet()) {
            String v = entry.getKey();
            if (companions.contains(v)) continue;
            rows.add(new StandardReportTemplate.Row(v, entry.getValue().title, companionOf.get(v)));
        }
        return rows;
    }

    /**
     * @param links          the links as stored (link id order)
     * @param variables      the stored variable of each link (same index)
     * @param templateOrder  the variables in the order the current template uses them (may be empty)
     * @return the links in template order, links the template does not use at the end in their order
     */
    public static <T> List<T> inTemplateOrder(List<T> links, List<String> variables, List<String> templateOrder) {
        List<Integer> index = new ArrayList<>();
        for (int i = 0; i < links.size(); i++) index.add(i);
        index.sort(Comparator.comparingInt(i -> {
            String v = trimmed(variables.get(i));
            int position = v != null ? templateOrder.indexOf(v) : -1;
            return position >= 0 ? position : Integer.MAX_VALUE;
        }));
        List<T> sorted = new ArrayList<>();
        for (int i : index) sorted.add(links.get(i));
        return sorted;
    }

    /** the file name of the generated template, as the web service writes it */
    public static String fileName(String reportName) {
        String name = String.valueOf(reportName).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replace("..", ".").trim();
        if (name.isEmpty()) name = "Bericht";
        if (name.length() > 100) name = name.substring(0, 100);
        return name + ".xlsx";
    }

    private static String trimmed(String s) {
        return s != null && !s.trim().isEmpty() ? s.trim() : null;
    }
}
