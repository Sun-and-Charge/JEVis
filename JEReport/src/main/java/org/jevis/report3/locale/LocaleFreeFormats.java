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
package org.jevis.report3.locale;

import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Removes the fixed language ("[$-407]", "[$-409]", …) from the number formats of a workbook, so the PDF follows the
 * locale of the report's site. Currency prefixes with a symbol ("[$€-407]") stay, and so do formats with month or day
 * names (MMM, DDD), whose language belongs to the template's texts.
 * <p>
 * Offline use: {@code java -cp JEReport.jar org.jevis.report3.locale.LocaleFreeFormats in.xlsx out.xlsx}
 */
public final class LocaleFreeFormats {
    private static final Pattern LCID = Pattern.compile("\\[\\$-[0-9A-Fa-f]{1,8}]");
    /** month names (MMM, MMMM) or day names (DDD, DDDD) outside quoted text */
    private static final Pattern NAMES = Pattern.compile("(?i)mmm|ddd");

    private LocaleFreeFormats() {
    }

    /** the workbook with language-free number formats; the input bytes if nothing changes */
    public static byte[] strip(byte[] xlsx) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            StylesTable styles = workbook.getStylesSource();
            Map<Short, String> changed = new HashMap<>();
            for (Map.Entry<Short, String> format : styles.getNumberFormats().entrySet()) {
                String stripped = strip(format.getValue());
                if (!stripped.equals(format.getValue())) changed.put(format.getKey(), stripped);
            }
            if (changed.isEmpty()) return xlsx;
            changed.forEach(styles::putNumberFormat);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            return out.toByteArray();
        }
    }

    /** one format code without its language prefixes (unchanged if it has month or day names) */
    public static String strip(String format) {
        if (format == null || !LCID.matcher(format).find()) return format;
        if (NAMES.matcher(format.replaceAll("\"[^\"]*\"", "")).find()) return format;
        return LCID.matcher(format).replaceAll("");
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("usage: LocaleFreeFormats <in.xlsx> <out.xlsx>");
            System.exit(2);
        }
        Path in = Paths.get(args[0]);
        Files.write(Paths.get(args[1]), strip(Files.readAllBytes(in)));
    }
}
