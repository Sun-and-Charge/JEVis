/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.docx;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ooxml.POIXMLDocumentPart;
import org.apache.poi.xddf.usermodel.chart.XDDFCategoryDataSource;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory;
import org.apache.poi.xddf.usermodel.chart.XDDFNumericalDataSource;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xwpf.usermodel.*;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTText;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * R04: fills a Word template (DOCX) from the computed report workbook, so all numbers come from the Excel template and
 * Word only does the layout.
 * <ul>
 * <li>{@code {{Übersicht!B4}}}, {@code {{'Sheet 1'!B4}}} or {@code {{DefinedName}}}: the formatted value of the cell
 * (number format of the cell, language of the Word template)</li>
 * <li>{@code {{#tabelle Monatswerte!A1:F13}}} (or {@code #table}) alone in a paragraph: a table with the range, first
 * row as header, in the font of the placeholder</li>
 * <li>{@code {{#zeilen Monatswerte!A2:F13}}} (or {@code #rows}) in a row of a Word table: the row is repeated for each
 * row of the range, its cells get the columns in order (the formatting of the row stays)</li>
 * <li>a Word chart whose alternative text is {@code {{#diagramm Monatswerte!A1:C13}}} (or {@code #chart}): first column
 * = categories, first row = series names, further columns = series</li>
 * </ul>
 * An unknown reference becomes {@code #REF!} so the author sees it in the result.
 */
public final class DocxFiller {
    private static final Logger logger = LogManager.getLogger(DocxFiller.class);
    static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");
    static final String UNKNOWN = "#REF!";
    private static final String W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private DocxFiller() {
    }

    /**
     * @param template the DOCX template
     * @param workbook the computed report (XLSX, formulas evaluated)
     * @return the filled DOCX
     */
    public static byte[] fill(byte[] template, byte[] workbook) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(template));
             XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(workbook))) {
            fill(doc, new WorkbookValues(wb, language(doc)));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    static void fill(XWPFDocument doc, WorkbookValues values) {
        fillCharts(doc, values);
        fillBody(doc, values);
        for (XWPFHeader header : doc.getHeaderList()) fillBody(header, values);
        for (XWPFFooter footer : doc.getFooterList()) fillBody(footer, values);
    }

    /**
     * @return the language of the template (document defaults, e.g. de-DE), German if none
     */
    static Locale language(XWPFDocument doc) {
        try {
            XmlObject[] langs = doc.getStyle().selectPath("declare namespace w='" + W_NS + "' .//w:docDefaults//w:lang");
            for (XmlObject lang : langs) {
                try (XmlCursor cursor = lang.newCursor()) {
                    String value = cursor.getAttributeText(new javax.xml.namespace.QName(W_NS, "val"));
                    if (value != null && !value.trim().isEmpty()) return Locale.forLanguageTag(value.trim());
                }
            }
        } catch (Exception e) {
            logger.debug("No document language", e);
        }
        return Locale.GERMANY;
    }

    // ---------------------------------------------------------------- text, tables

    private static void fillBody(IBody body, WorkbookValues values) {
        for (IBodyElement element : new ArrayList<>(body.getBodyElements())) {
            if (element instanceof XWPFParagraph) {
                XWPFParagraph paragraph = (XWPFParagraph) element;
                String directive = soleDirective(paragraph, "#tabelle", "#table");
                if (directive != null && body instanceof XWPFDocument) {
                    insertTable((XWPFDocument) body, paragraph, values.range(directive));
                } else {
                    fillParagraph(paragraph, values);
                }
            } else if (element instanceof XWPFTable) {
                fillTable((XWPFTable) element, values);
            }
        }
    }

    private static void fillTable(XWPFTable table, WorkbookValues values) {
        for (int r = 0; r < table.getNumberOfRows(); r++) {
            XWPFTableRow row = table.getRow(r);
            String rows = rowDirective(row);
            if (rows != null) {
                List<List<String>> range = values.range(rows);
                repeatRow(table, r, range);
                r += range.size() - 1;
                continue;
            }
            for (XWPFTableCell cell : row.getTableCells()) fillBody(cell, values);
        }
    }

    /**
     * @return the reference of {@code {{#zeilen ref}}} in one of the cells of the row, null if none
     */
    private static String rowDirective(XWPFTableRow row) {
        for (XWPFTableCell cell : row.getTableCells()) {
            Matcher m = PLACEHOLDER.matcher(cell.getText());
            while (m.find()) {
                String ref = directiveRef(m.group(1), "#zeilen", "#rows");
                if (ref != null) return ref;
            }
        }
        return null;
    }

    private static void repeatRow(XWPFTable table, int index, List<List<String>> range) {
        XWPFTableRow template = table.getRow(index);
        for (int i = 0; i < range.size(); i++) {
            CTRow copy = (CTRow) template.getCtRow().copy();
            XWPFTableRow row = new XWPFTableRow(copy, table);
            List<String> cells = range.get(i);
            List<XWPFTableCell> wordCells = row.getTableCells();
            for (int c = 0; c < wordCells.size(); c++) setCellText(wordCells.get(c), c < cells.size() ? cells.get(c) : "");
            /* addRow copies the XML of the row into the table, so it is filled first */
            table.addRow(row, index + 1 + i);
        }
        table.removeRow(index);
    }

    /**
     * Text of the first paragraph of the cell (first run keeps its formatting), further runs and paragraphs removed.
     */
    private static void setCellText(XWPFTableCell cell, String text) {
        while (cell.getParagraphs().size() > 1) cell.removeParagraph(1);
        XWPFParagraph paragraph = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
        while (paragraph.getRuns().size() > 1) paragraph.removeRun(1);
        XWPFRun run = paragraph.getRuns().isEmpty() ? paragraph.createRun() : paragraph.getRuns().get(0);
        setRunText(run, text);
    }

    private static void insertTable(XWPFDocument doc, XWPFParagraph paragraph, List<List<String>> range) {
        /* the table takes the font of the placeholder (font, size, colour) */
        CTRPr font = paragraph.getRuns().isEmpty() ? null : paragraph.getRuns().get(0).getCTR().getRPr();
        if (!range.isEmpty()) {
            XWPFTable table;
            try (XmlCursor cursor = paragraph.getCTP().newCursor()) {
                table = doc.insertNewTbl(cursor);
            }
            if (doc.getStyles() != null && doc.getStyles().styleExist("TableGrid")) {
                table.setStyleID("TableGrid");
            } else {
                table.setInsideHBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "BFBFBF");
                table.setInsideVBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "BFBFBF");
                table.setTopBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "BFBFBF");
                table.setBottomBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "BFBFBF");
                table.setLeftBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "BFBFBF");
                table.setRightBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "BFBFBF");
            }
            table.setWidth("100%");
            int columns = 0;
            for (List<String> row : range) columns = Math.max(columns, row.size());
            for (int r = 0; r < range.size(); r++) {
                XWPFTableRow row = r == 0 ? table.getRow(0) : table.createRow();
                while (row.getTableCells().size() < columns) row.addNewTableCell();
                for (int c = 0; c < columns; c++) {
                    String text = c < range.get(r).size() ? range.get(r).get(c) : "";
                    XWPFTableCell cell = row.getCell(c);
                    setCellText(cell, text);
                    XWPFParagraph p = cell.getParagraphs().get(0);
                    p.setSpacingAfter(0);
                    if (font != null) p.getRuns().get(0).getCTR().setRPr((CTRPr) font.copy());
                    if (r == 0) p.getRuns().get(0).setBold(true);
                    if (r > 0 && c > 0 && looksNumeric(text)) p.setAlignment(ParagraphAlignment.RIGHT);
                }
                if (r == 0) row.setRepeatHeader(true);
            }
        }
        doc.removeBodyElement(doc.getPosOfParagraph(paragraph));
    }

    static boolean looksNumeric(String text) {
        return text != null && text.matches("[-+−]?[\\d.,\\s  ]*\\d[\\d.,\\s  ]*\\s*(%|[^\\d\\s]{0,12})?");
    }

    /**
     * @return the reference if the paragraph holds only one placeholder that is one of the directives, else null
     */
    private static String soleDirective(XWPFParagraph paragraph, String... names) {
        String text = paragraph.getText().trim();
        Matcher m = PLACEHOLDER.matcher(text);
        if (!m.matches()) return null;
        return directiveRef(m.group(1), names);
    }

    static String directiveRef(String content, String... names) {
        String c = content.trim();
        for (String name : names) {
            if (c.regionMatches(true, 0, name, 0, name.length())
                    && (c.length() == name.length() || Character.isWhitespace(c.charAt(name.length())))) {
                return c.substring(name.length()).trim();
            }
        }
        return null;
    }

    /**
     * Replaces the placeholders of the paragraph, also when Word split them over several runs; the replacement takes
     * the formatting of the run where the placeholder starts.
     */
    static void fillParagraph(XWPFParagraph paragraph, WorkbookValues values) {
        if (!paragraph.getText().contains("{{")) return;
        List<XWPFRun> runs = paragraph.getRuns();
        List<String> texts = new ArrayList<>();
        StringBuilder all = new StringBuilder();
        for (XWPFRun run : runs) {
            String t = runText(run);
            texts.add(t);
            all.append(t);
        }
        Matcher m = PLACEHOLDER.matcher(all);
        List<int[]> matches = new ArrayList<>();
        List<String> replacements = new ArrayList<>();
        while (m.find()) {
            if (m.group(1).trim().startsWith("#")) continue;
            matches.add(new int[]{m.start(), m.end()});
            replacements.add(values.text(m.group(1)));
        }
        for (int k = matches.size() - 1; k >= 0; k--) {
            int start = matches.get(k)[0];
            int end = matches.get(k)[1];
            int offset = 0;
            int first = -1;
            int last = -1;
            int firstOffset = 0;
            int lastOffset = 0;
            for (int i = 0; i < texts.size(); i++) {
                int len = texts.get(i).length();
                if (first < 0 && start < offset + len) {
                    first = i;
                    firstOffset = offset;
                }
                if (first >= 0 && end <= offset + len) {
                    last = i;
                    lastOffset = offset;
                    break;
                }
                offset += len;
            }
            if (first < 0 || last < 0) continue;
            String head = texts.get(first).substring(0, start - firstOffset);
            String tail = texts.get(last).substring(end - lastOffset);
            if (first == last) {
                texts.set(first, head + replacements.get(k) + tail);
            } else {
                texts.set(first, head + replacements.get(k));
                for (int i = first + 1; i < last; i++) texts.set(i, "");
                texts.set(last, tail);
            }
        }
        for (int i = 0; i < runs.size(); i++) {
            if (!texts.get(i).equals(runText(runs.get(i)))) setRunText(runs.get(i), texts.get(i));
        }
    }

    private static String runText(XWPFRun run) {
        StringBuilder sb = new StringBuilder();
        for (CTText t : run.getCTR().getTList()) sb.append(t.getStringValue());
        return sb.toString();
    }

    private static void setRunText(XWPFRun run, String text) {
        CTR ctr = run.getCTR();
        while (ctr.sizeOfTArray() > 0) ctr.removeT(0);
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) run.addBreak();
            run.setText(lines[i]);
        }
    }

    // ---------------------------------------------------------------- charts

    /**
     * Fills every chart whose alternative text (title or description of the drawing) is a chart directive.
     */
    private static void fillCharts(XWPFDocument doc, WorkbookValues values) {
        for (XWPFParagraph paragraph : allParagraphs(doc)) {
            for (XWPFRun run : paragraph.getRuns()) {
                for (XmlObject drawing : run.getCTR().selectPath("declare namespace wp='http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing' .//wp:inline|.//wp:anchor")) {
                    String alt = altText(drawing);
                    if (alt == null) continue;
                    Matcher m = PLACEHOLDER.matcher(alt);
                    if (!m.find()) continue;
                    String ref = directiveRef(m.group(1), "#diagramm", "#chart");
                    if (ref == null) continue;
                    XWPFChart chart = chartOf(doc, drawing);
                    if (chart == null) {
                        logger.warn("Chart directive {} is not on a chart", alt);
                        continue;
                    }
                    try {
                        fillChart(chart, values.chartRange(ref));
                    } catch (Exception e) {
                        logger.warn("Could not fill the chart {}", alt, e);
                    }
                }
            }
        }
    }

    private static List<XWPFParagraph> allParagraphs(XWPFDocument doc) {
        List<XWPFParagraph> list = new ArrayList<>();
        collect(doc, list);
        return list;
    }

    private static void collect(IBody body, List<XWPFParagraph> list) {
        for (IBodyElement element : body.getBodyElements()) {
            if (element instanceof XWPFParagraph) list.add((XWPFParagraph) element);
            if (element instanceof XWPFTable) {
                for (XWPFTableRow row : ((XWPFTable) element).getRows()) {
                    for (XWPFTableCell cell : row.getTableCells()) collect(cell, list);
                }
            }
        }
    }

    private static String altText(XmlObject drawing) {
        XmlObject[] docPr = drawing.selectPath("declare namespace wp='http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing' ./wp:docPr");
        if (docPr.length == 0) return null;
        try (XmlCursor cursor = docPr[0].newCursor()) {
            String descr = cursor.getAttributeText(new javax.xml.namespace.QName("descr"));
            if (descr != null && descr.contains("{{")) return descr;
            String title = cursor.getAttributeText(new javax.xml.namespace.QName("title"));
            return title != null && title.contains("{{") ? title : descr;
        }
    }

    private static XWPFChart chartOf(XWPFDocument doc, XmlObject drawing) {
        XmlObject[] charts = drawing.selectPath("declare namespace c='http://schemas.openxmlformats.org/drawingml/2006/chart' .//c:chart");
        if (charts.length == 0) return null;
        String id;
        try (XmlCursor cursor = charts[0].newCursor()) {
            id = cursor.getAttributeText(new javax.xml.namespace.QName(
                    "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id"));
        }
        POIXMLDocumentPart part = id != null ? doc.getRelationById(id) : null;
        return part instanceof XWPFChart ? (XWPFChart) part : null;
    }

    /**
     * Range: first row = header (series names from column 2), first column = categories. Existing series keep their
     * formatting; missing ones are added, surplus ones removed. The embedded workbook gets the same data, so editing
     * the chart in Word shows them.
     */
    static void fillChart(XWPFChart chart, List<List<Object>> range) throws Exception {
        if (range.size() < 2 || range.get(0).size() < 2) return;
        int rows = range.size() - 1;
        int seriesCount = range.get(0).size() - 1;
        XSSFWorkbook embedded = null;
        try {
            embedded = chart.getWorkbook();
        } catch (Exception e) {
            logger.debug("Chart without embedded workbook", e);
        }
        String sheetName = embedded != null && embedded.getNumberOfSheets() > 0 ? embedded.getSheetAt(0).getSheetName() : "Sheet1";
        if (embedded != null) writeSheet(embedded.getNumberOfSheets() > 0 ? embedded.getSheetAt(0) : embedded.createSheet(sheetName), range);

        String[] categories = new String[rows];
        for (int r = 0; r < rows; r++) {
            Object v = range.get(r + 1).isEmpty() ? null : range.get(r + 1).get(0);
            categories[r] = v != null ? String.valueOf(v) : "";
        }
        XDDFCategoryDataSource cat = XDDFDataSourcesFactory.fromArray(categories,
                new CellRangeAddress(1, rows, 0, 0).formatAsString(sheetName, true));

        List<XDDFChartData> datas = chart.getChartSeries();
        if (datas.isEmpty()) return;
        int s = 0;
        for (int d = 0; d < datas.size(); d++) {
            XDDFChartData data = datas.get(d);
            boolean lastData = d == datas.size() - 1;
            int existing = data.getSeriesCount();
            int take = lastData ? seriesCount - s : Math.min(existing, seriesCount - s);
            for (int i = 0; i < take; i++, s++) {
                Double[] numbers = new Double[rows];
                for (int r = 0; r < rows; r++) {
                    List<Object> row = range.get(r + 1);
                    Object v = s + 1 < row.size() ? row.get(s + 1) : null;
                    numbers[r] = v instanceof Number ? ((Number) v).doubleValue() : null;
                }
                XDDFNumericalDataSource<Double> val = XDDFDataSourcesFactory.fromArray(numbers,
                        new CellRangeAddress(1, rows, s + 1, s + 1).formatAsString(sheetName, true));
                XDDFChartData.Series series = i < existing ? data.getSeries(i) : data.addSeries(cat, val);
                if (i < existing) series.replaceData(cat, val);
                Object name = range.get(0).get(s + 1);
                series.setTitle(name != null ? String.valueOf(name) : "", new CellReference(sheetName, 0, s + 1, true, true));
            }
            while (data.getSeriesCount() > take) data.removeSeries(data.getSeriesCount() - 1);
            chart.plot(data);
        }
        if (embedded != null) chart.saveWorkbook(embedded);
    }

    private static void writeSheet(XSSFSheet sheet, List<List<Object>> range) {
        for (int r = sheet.getLastRowNum(); r >= 0; r--) {
            if (sheet.getRow(r) != null) sheet.removeRow(sheet.getRow(r));
        }
        for (int r = 0; r < range.size(); r++) {
            org.apache.poi.xssf.usermodel.XSSFRow row = sheet.createRow(r);
            List<Object> values = range.get(r);
            for (int c = 0; c < values.size(); c++) {
                Object v = values.get(c);
                if (v instanceof Number) row.createCell(c).setCellValue(((Number) v).doubleValue());
                else if (v != null) row.createCell(c).setCellValue(String.valueOf(v));
            }
        }
    }
}
