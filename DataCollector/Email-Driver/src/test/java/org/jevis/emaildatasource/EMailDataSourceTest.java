/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDataCollector.
 * <p>
 * JEDataCollector is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDataCollector is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDataCollector. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDataCollector is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.emaildatasource;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The attachments of a mail are read once and given to every parser of the channel. */
class EMailDataSourceTest {

    private static String text(InputStream in) throws Exception {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    @Test
    void everyParserGetsTheWholeAttachments() throws Exception {
        List<byte[]> attachments = EMailDataSource.readAll(Arrays.asList(
                new ByteArrayInputStream("a;1".getBytes(StandardCharsets.UTF_8)), null,
                new ByteArrayInputStream("b;2".getBytes(StandardCharsets.UTF_8))));
        assertEquals(2, attachments.size(), "missing answers are skipped");
        for (int parser = 0; parser < 2; parser++) {
            List<InputStream> streams = EMailDataSource.streams(attachments);
            assertEquals("a;1", text(streams.get(0)));
            assertEquals("b;2", text(streams.get(1)));
        }
        assertEquals(0, EMailDataSource.readAll(null).size());
    }
}
