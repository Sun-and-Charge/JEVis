/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MSCONSParser.
 * <p>
 * MSCONSParser is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * MSCONSParser is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MSCONSParser. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MSCONSParser is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mscons;

import org.joda.time.DateTimeZone;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** FTP, sFTP and the folder driver read the report after the import and delete the files only without errors. */
class MSCONSJEVisParserTest {

    @Test
    void hasAnEmptyReport() {
        MSCONSJEVisParser parser = new MSCONSJEVisParser();
        assertNotNull(parser.getReport(), "the drivers failed after every MSCONS import and never deleted the files");
        assertTrue(parser.getReport().errors().isEmpty());
    }

    private static InputStream text(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void unreadableFilesAreReportedSoTheSourceKeepsThem() {
        /* R08: was skipped silently with an empty report, so FTP/sFTP/folder deleted the file like a good one */
        MSCONSJEVisParser parser = new MSCONSJEVisParser();
        parser.parse(Arrays.asList(text("not an EDIFACT file"), text("UNA:+.? 'UNB+UNOC:3+1:500+2:500+261101:0800+R++TL'UNH+1+JSON:D:04B:UN:2.4c'UNZ+1+R'")),
                DateTimeZone.UTC);
        assertEquals(2, parser.getReport().errorCount());
        assertTrue(parser.getResult().isEmpty());
    }

    @Test
    void utilmdFilesInTheSameMailboxAreLeftToTheirOwnParser() {
        /* R08: a UTILMD message next to MSCONS files is no MSCONS error */
        MSCONSJEVisParser parser = new MSCONSJEVisParser();
        parser.parse(Arrays.asList(text("UNA:+.? 'UNB+UNOC:3+1:500+2:500+261101:0800+R++TL'UNH+1+UTILMD:D:11A:UN:S2.2'UNZ+1+R'")),
                DateTimeZone.UTC);
        assertEquals(0, parser.getReport().errorCount());
        assertTrue(parser.getResult().isEmpty());
    }
}
