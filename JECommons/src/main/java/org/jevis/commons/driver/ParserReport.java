/**
 * Copyright (C) 2015 - 2016 Envidatec GmbH <info@envidatec.com>
 *
 * This file is part of JEVis CSV-Driver.
 *
 * JEVis CSV-Driver is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 *
 * JEVis CSV-Driver is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 *
 * You should have received a copy of the GNU General Public License along with
 * JEVis CSV-Driver. If not, see <http://www.gnu.org/licenses/>.
 *
 * JEVis CSV-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.driver;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


/**
 * The CSVReport controls the logging for the CSVParser.
 *
 * @author Florian Simon
 */
public class ParserReport {

    private static final Logger logger = LogManager.getLogger(ParserReport.class);
    private final Map<Integer, List<LineError>> errorMap = new HashMap<>();
    private int total = 0;
    private int totalOK = 0;
    /** in input order: the summary lists the errors as they came */
    private final List<LineError> ordered = new ArrayList<>();
    /** the errors are temporary (e.g. server not reachable): the files stay on the source to be read again */
    private boolean retry = false;

    public ParserReport() {
    }

    public void addSuccess(int line, int column) {
        //TODO: implement an more detailed report per line and column
        totalOK++;
    }

    public void addError(LineError error) {
        List<LineError> lineErrors = null;
        if (errorMap.get(error.getLine()) != null) {
            lineErrors = errorMap.get(error.getLine());
        } else {
            lineErrors = new ArrayList<>();
        }

        total++;
        lineErrors.add(error);
        /* the list was never put into the map, so errors() was always empty and files with errors were deleted
           like good ones */
        errorMap.put(error.getLine(), lineErrors);
        ordered.add(error);

    }

    public Map<Integer, List<LineError>> errors() {
        return errorMap;
    }

    public int errorCount() {
        return total;
    }

    public boolean needsRetry() {
        return retry;
    }

    public void setRetry(boolean retry) {
        this.retry = retry;
    }

    /**
     * The errors as text for people, one per line ("Zeile 3, Spalte 2: Value parsing error (NumberFormatException:
     * For input string: "n/a")"), at most {@code max}, then "… and n more".
     */
    public String summary(int max) {
        StringBuilder text = new StringBuilder();
        int shown = 0;
        for (LineError error : ordered) {
            if (shown == max) break;
            if (text.length() > 0) text.append('\n');
            text.append(describe(error));
            shown++;
        }
        if (total > shown) text.append('\n').append("… ").append(total - shown).append(" weitere Fehler");
        return text.toString();
    }

    static String describe(LineError error) {
        StringBuilder text = new StringBuilder();
        if (error.getLine() >= 0) text.append("Zeile ").append(error.getLine());
        if (error.getColumn() >= 0) text.append(text.length() > 0 ? ", " : "").append("Spalte ").append(error.getColumn());
        if (text.length() > 0) text.append(": ");
        text.append(error.getMessage() != null && !error.getMessage().isEmpty() ? error.getMessage() : "Fehler");
        if (error.getError() != null) {
            text.append(" (").append(error.getError().getClass().getSimpleName());
            if (error.getError().getMessage() != null) text.append(": ").append(error.getError().getMessage());
            text.append(')');
        }
        return text.toString();
    }

    public void print() {
//        Level level = Logger.getLogger(this.getClass().getName()).getLevel();

        logger.info(total + " errors total in {} lines", errorMap.size());

        //all other
//        if (!level.equals(Level.INFO) && !level.equals(Level.OFF)) {
        //Print only the first error per line
        for (Map.Entry<Integer, List<LineError>> entrySet : errorMap.entrySet()) {

            Integer key = entrySet.getKey();
            List<LineError> lineErrors = entrySet.getValue();

            if (lineErrors != null && !lineErrors.isEmpty()) {
                logger.debug("[{}] Total errors:  {} First error: {} Detail:", key, lineErrors.size(),
                        describe(lineErrors.get(0)));
            }

        }
//        }

        //TODO debug level with all errors
        logger.info("{} Values are OK", totalOK);

    }

}
