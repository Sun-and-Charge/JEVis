/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVis.
 * <p>
 * JEVis is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation in version 3.
 * <p>
 * JEVis is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JEVis. If not, see
 * <http://www.gnu.org/licenses/>.
 */
package org.jevis.utilmd;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.driver.Parser;
import org.jevis.commons.driver.ParserReport;
import org.jevis.commons.driver.Result;
import org.jevis.commons.driver.LineError;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * R08: "UTILMD Parser" below a data source channel. It writes no time series: every transaction of a UTILMD message
 * is stored as JSON sample of the attribute "Master Data" on the parser (time = creation of the message, one
 * millisecond apart per transaction; note "open"). The web service compares them with the meters of the site and
 * offers the differences for confirmation. A repeated file adds nothing (same time and transaction).
 */
public class UTILMDJEVisParser implements Parser {

    public static final String ATTRIBUTE = "Master Data";
    public static final String OPEN = "open";
    private static final Logger logger = LogManager.getLogger(UTILMDJEVisParser.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private JEVisObject parserObject;
    private final ParserReport report = new ParserReport();

    @Override
    public void initialize(JEVisObject parserObject) {
        this.parserObject = parserObject;
    }

    @Override
    public void parse(List<InputStream> input, DateTimeZone timezone) {
        int file = 0;
        for (InputStream in : input) {
            file++;
            List<UtilmdRecord> records;
            try {
                String text = text(in);
                String type = Edifact.messageType(text);
                if ("MSCONS".equals(type)) {
                    /* e.g. MSCONS in the same mailbox: read by its own parser, not an error here */
                    logger.info("UTILMD parser: file {} is {}, skipped", file, type);
                    continue;
                }
                records = UtilmdReader.read(text);
            } catch (Exception e) {
                report.addError(new LineError(-1, -1, null, "Datei " + file + ": " + (e instanceof IllegalArgumentException
                        ? e.getMessage() : "keine lesbare UTILMD-Nachricht")));
                continue;
            }
            try {
                int stored = store(records);
                logger.info("UTILMD parser {}: file {} with {} transactions, {} new", parserObject.getID(), file, records.size(), stored);
            } catch (Exception e) {
                /* a temporary error (web service): the file stays in the source */
                logger.error("UTILMD parser {}: could not store the master data", parserObject.getID(), e);
                throw new IllegalStateException("UTILMD master data not stored", e);
            }
        }
    }

    private int store(List<UtilmdRecord> records) throws Exception {
        JEVisAttribute attribute = parserObject.getAttribute(ATTRIBUTE);
        if (attribute == null) throw new IllegalStateException("parser " + parserObject.getID() + " has no attribute " + ATTRIBUTE);
        List<JEVisSample> samples = new ArrayList<>();
        int index = 0;
        for (UtilmdRecord record : records) {
            DateTime ts = (record.created != null ? new DateTime(record.created) : DateTime.now()).plusMillis(index++);
            if (known(attribute, ts, record)) continue;
            samples.add(attribute.buildSample(ts, JSON.writeValueAsString(record), OPEN));
        }
        if (!samples.isEmpty()) attribute.addSamples(samples);
        return samples.size();
    }

    /** a sample at this time with the same transaction already exists (repeated file) */
    static boolean known(JEVisAttribute attribute, DateTime ts, UtilmdRecord record) throws Exception {
        Set<String> transactions = new HashSet<>();
        for (JEVisSample s : attribute.getSamples(ts, ts)) {
            try {
                transactions.add(JSON.readValue(s.getValueAsString(), UtilmdRecord.class).transaction);
            } catch (Exception e) {
                /* not a record */
            }
        }
        return transactions.contains(record.transaction);
    }

    static String text(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        byte[] bytes = out.toByteArray();
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        /* UNOC is ISO 8859-1; UTF-8 when it decodes cleanly */
        return utf8.contains("\uFFFD") ? new String(bytes, StandardCharsets.ISO_8859_1) : utf8;
    }

    @Override
    public List<Result> getResult() {
        return new ArrayList<>();
    }

    @Override
    public ParserReport getReport() {
        return report;
    }
}
