/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.report.template;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tender point 07: checks a report template against the template variables of the report's rows.
 * <ul>
 *     <li>{@link #variables(byte[])}: the variable names a workbook uses: the first name of each path in
 *     {@code ${…}} cells and in the {@code items}/{@code condition}/{@code select} parameters of {@code jx:} comments;
 *     loop variables ({@code var="…"}) and the report facts ({@code report}) are left out;</li>
 *     <li>{@link #check(byte[], byte[], Set)}: {@code unknown} = used but no row, {@code unused} = row not used. A Word
 *     template's placeholders refer to workbook cells, so it is only opened.</li>
 * </ul>
 */
public final class TemplateCheck {

    /** context variables JEReport always provides */
    public static final Set<String> BUILT_IN = Collections.unmodifiableSet(new HashSet<>(Collections.singletonList("report")));

    private static final Pattern EXPRESSION = Pattern.compile("\\$\\{([^}]*)}");
    private static final Pattern PARAMETER = Pattern.compile("\\b(items|condition|select|varIndex|var)\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern NAME = Pattern.compile("(?<![\\w.$])([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern STRING = Pattern.compile("'[^']*'|\"[^\"]*\"");
    /** JEXL operators, literals and keywords that look like names */
    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList("and", "or", "not", "eq", "ne", "lt", "gt",
            "le", "ge", "empty", "size", "true", "false", "null", "new", "var", "if", "else", "for", "while", "function",
            "return", "div", "mod", "in", "NaN"));

    private TemplateCheck() {
    }

    /** the result of {@link #check} */
    public static final class Result {
        /** variables the template uses that are no row */
        public final List<String> unknown;
        /** row variables the template does not use */
        public final List<String> unused;
        /** null if the files could be read, else a short text */
        public final String error;

        Result(List<String> unknown, List<String> unused, String error) {
            this.unknown = unknown;
            this.unused = unused;
            this.error = error;
        }
    }

    /**
     * @return the variable names used in the workbook (sorted)
     * @throws IllegalArgumentException if the bytes are no XLSX workbook
     */
    public static Set<String> variables(byte[] xlsx) {
        return new TreeSet<>(variablesInOrder(xlsx));
    }

    /**
     * @return the variable names used in the workbook in the order they first appear (sheet by sheet, row by row), e.g.
     * the order of the rows in the standard template
     * @throws IllegalArgumentException if the bytes are no XLSX workbook
     */
    public static List<String> variablesInOrder(byte[] xlsx) {
        Set<String> used = new LinkedHashSet<>();
        Set<String> loops = new HashSet<>();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                XSSFSheet sheet = workbook.getSheetAt(s);
                for (org.apache.poi.ss.usermodel.Row row : sheet) {
                    for (Cell cell : row) {
                        if (cell.getCellType() == CellType.STRING) expressions(cell.getStringCellValue(), used);
                    }
                }
                Map<CellAddress, ? extends Comment> comments = sheet.getCellComments();
                for (Comment comment : comments.values()) {
                    String text = comment.getString() != null ? comment.getString().getString() : null;
                    if (text != null && text.contains("jx:")) commands(text, used, loops);
                }
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("The file is no Excel workbook (XLSX)", e);
        }
        used.removeAll(loops);
        used.removeAll(BUILT_IN);
        return new ArrayList<>(used);
    }

    static void expressions(String text, Set<String> used) {
        if (text == null || !text.contains("${")) return;
        Matcher m = EXPRESSION.matcher(text);
        while (m.find()) names(m.group(1), used);
    }

    static void commands(String text, Set<String> used, Set<String> loops) {
        Matcher m = PARAMETER.matcher(text);
        while (m.find()) {
            if ("var".equals(m.group(1)) || "varIndex".equals(m.group(1))) loops.add(m.group(2).trim());
            else names(m.group(2), used);
        }
    }

    /** the first name of each path in an expression */
    static void names(String expression, Set<String> used) {
        String plain = STRING.matcher(expression).replaceAll(" ");
        Matcher m = NAME.matcher(plain);
        while (m.find()) {
            String name = m.group(1);
            /* a namespace (fn:x) or a function call such as size(x) is no variable */
            if (m.end() < plain.length() && plain.charAt(m.end()) == ':') continue;
            int after = m.end();
            while (after < plain.length() && plain.charAt(after) == ' ') after++;
            if (KEYWORDS.contains(name) || (after < plain.length() && plain.charAt(after) == '(')) continue;
            used.add(name);
        }
    }

    /**
     * @param xlsx          the workbook template (required)
     * @param docx          the Word template or null
     * @param rowVariables  the template variables of the report's links (companions included)
     */
    public static Result check(byte[] xlsx, byte[] docx, Set<String> rowVariables) {
        Set<String> rows = rowVariables != null ? rowVariables : Collections.emptySet();
        if (docx != null) {
            try (XWPFDocument ignored = new XWPFDocument(new ByteArrayInputStream(docx))) {
                /* opens */
            } catch (Exception e) {
                return new Result(new ArrayList<>(), new ArrayList<>(), "The Word template cannot be read (DOCX expected)");
            }
        }
        if (xlsx == null) return new Result(new ArrayList<>(), new ArrayList<>(new TreeSet<>(rows)), null);
        Set<String> used;
        try {
            used = variables(xlsx);
        } catch (IllegalArgumentException e) {
            return new Result(new ArrayList<>(), new ArrayList<>(), e.getMessage());
        }
        List<String> unknown = new ArrayList<>();
        for (String name : used) if (!rows.contains(name)) unknown.add(name);
        List<String> unused = new ArrayList<>();
        for (String name : new TreeSet<>(rows)) if (!used.contains(name)) unused.add(name);
        return new Result(unknown, unused, null);
    }
}
