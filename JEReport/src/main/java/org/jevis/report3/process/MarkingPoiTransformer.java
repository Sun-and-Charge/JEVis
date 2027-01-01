/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.process;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.usermodel.*;
import org.jxls.common.CellData;
import org.jxls.common.CellRef;
import org.jxls.common.Context;
import org.jxls.expression.ExpressionEvaluator;
import org.jxls.transform.poi.PoiTransformer;

import java.util.HashMap;
import java.util.Map;

/**
 * The JXLS transformer of JEReport that marks estimated values (R12): a template cell showing one value of a report
 * link ({@code ${link.value[0].value}}, {@code ${s.value}} in a jx:each) whose value map has {@code est} &gt; 0 gets an
 * italic grey font and an Excel comment with the mark text. Templates need no change; the PDF keeps the style (comments
 * are not printed).
 */
public class MarkingPoiTransformer extends PoiTransformer {
    private static final Logger logger = LogManager.getLogger(MarkingPoiTransformer.class);
    static final short GREY = IndexedColors.GREY_50_PERCENT.getIndex();

    /** marked copy of a cell style, by the index of the original style */
    private final Map<Short, CellStyle> markedStyles = new HashMap<>();

    public MarkingPoiTransformer(Workbook workbook) {
        super(workbook, false);
    }

    @Override
    protected void transformCell(CellRef srcCellRef, CellRef targetCellRef, Context context, boolean updateRowColHeight,
                                 CellData cellData, Sheet destSheet, Row destRow) {
        super.transformCell(srcCellRef, targetCellRef, context, updateRowColHeight, cellData, destSheet, destRow);
        String owner = ReportMarks.valueOwner(cellData.getCellValue());
        if (owner == null) return;
        try {
            ExpressionEvaluator evaluator = getTransformationConfig().getExpressionEvaluator();
            Map<String, Object> vars = context.toMap();
            double share = ReportMarks.share(evaluate(evaluator, owner + "." + ReportMarks.EST, vars));
            Cell cell = destRow.getCell(targetCellRef.getCol());
            if (cell == null) return;
            if (!(share > 0)) {
                /* R07: a measured value of a merged series keeps its style and gets the sources as comment */
                Object source = evaluate(evaluator, owner + "." + ReportMarks.SOURCE, vars);
                if (source != null && !source.toString().isEmpty()) comment(cell, source.toString());
                return;
            }
            Object mark = evaluate(evaluator, owner + "." + ReportMarks.MARK, vars);
            mark(cell, mark == null ? null : mark.toString());
        } catch (Exception e) {
            logger.debug("No mark for {}: {}", targetCellRef, e.getMessage());
        }
    }

    private static Object evaluate(ExpressionEvaluator evaluator, String expression, Map<String, Object> vars) {
        try {
            return evaluator.evaluate(expression, vars);
        } catch (Exception e) {
            return null;
        }
    }

    /** italic grey font and a comment with the text */
    void mark(Cell cell, String text) {
        cell.setCellStyle(markedStyle(cell.getCellStyle()));
        comment(cell, text);
    }

    /** a comment with the text (none when the cell has one) */
    void comment(Cell cell, String text) {
        if (text == null || text.isEmpty() || cell.getCellComment() != null) return;
        Sheet sheet = cell.getSheet();
        Workbook workbook = sheet.getWorkbook();
        CreationHelper helper = workbook.getCreationHelper();
        ClientAnchor anchor = helper.createClientAnchor();
        anchor.setCol1(cell.getColumnIndex() + 1);
        anchor.setCol2(cell.getColumnIndex() + 4);
        anchor.setRow1(cell.getRowIndex());
        anchor.setRow2(cell.getRowIndex() + 3);
        Comment comment = sheet.createDrawingPatriarch().createCellComment(anchor);
        comment.setString(helper.createRichTextString(text));
        comment.setAuthor("JEVis");
        cell.setCellComment(comment);
    }

    private CellStyle markedStyle(CellStyle original) {
        return markedStyles.computeIfAbsent(original.getIndex(), index -> {
            Workbook workbook = getWorkbook();
            CellStyle style = workbook.createCellStyle();
            style.cloneStyleFrom(original);
            Font base = workbook.getFontAt(original.getFontIndex());
            Font font = workbook.createFont();
            font.setFontName(base.getFontName());
            font.setFontHeightInPoints(base.getFontHeightInPoints());
            font.setBold(base.getBold());
            font.setUnderline(base.getUnderline());
            font.setItalic(true);
            font.setColor(GREY);
            style.setFont(font);
            return style;
        });
    }
}
