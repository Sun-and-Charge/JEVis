/**
 * Copyright (C) JEVis contributors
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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;

import org.jevis.api.JEVisType;
import org.jevis.commons.DatabaseHelper;
import org.jevis.commons.driver.DataCollectorTypes;
import org.jevis.commons.driver.Parser;
import org.jevis.commons.driver.ParserReport;
import org.jevis.commons.driver.Result;
import org.jevis.commons.driver.LineError;
import org.jevis.commons.object.plugin.TargetHelper;
import org.jevis.api.JEVisAttribute;
import java.util.HashMap;
import java.util.Map;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

public class MSCONSJEVisParser implements Parser {

    private static final Logger logger = LogManager.getLogger(MSCONSJEVisParser.class);

    private List<JEVisObject> msconsChannels = new ArrayList<>();

    List<Result> results = new ArrayList<>();

    JEVisObject parserObject;

    /** the callers (FTP, sFTP, folder, e-mail) delete the files only when the report has no errors */
    private final ParserReport report = new ParserReport();

    @Override
    public void initialize(JEVisObject parserObject) {

        this.parserObject = parserObject;
        try {
            msconsChannels.addAll(getChannels(parserObject));
        } catch (Exception e) {
          logger.error(e);
        }

    }

    @Override
    public void parse(List<InputStream> input, DateTimeZone timezone) {
        int file = 0;
        for (InputStream inputStream : input) {
            file++;
            byte[] bytes;
            try {
                bytes = org.apache.commons.io.IOUtils.toByteArray(inputStream);
            } catch (Exception e) {
                report.addError(new LineError(-1, -1, null, "Datei " + file + ": nicht lesbar"));
                continue;
            }
            String type = org.jevis.utilmd.Edifact.messageType(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1));
            if ("UTILMD".equals(type)) {
                /* R08: e.g. UTILMD in the same mailbox, read by its own parser: not an error here */
                logger.info("MSCONS parser: file {} is {}, skipped", file, type);
                continue;
            }
            MsconsParser msconsParser = new MsconsParser(new java.io.ByteArrayInputStream(bytes));
            /* R08: a file that cannot be read is reported, so the source keeps it ("Fehlerhafte Dateien") instead of
               deleting it like a good file (was: skipped silently with an empty report) */
            if (!msconsParser.parse()) {
                report.addError(new LineError(-1, -1, null, "Datei " + file + ": keine lesbare MSCONS-Nachricht"));
                continue;
            }
            MsconsPojo msconsPojo = msconsParser.getMsconsPojo();
            if (msconsPojo.getMessageHeader().getMessageType() == null) {
                report.addError(new LineError(-1, -1, null, "Datei " + file + ": keine MSCONS-Nachricht (UNH fehlt)"));
                continue;
            }
            DateTime created = msconsPojo.createdAt();

            for (JEVisObject channel : msconsChannels) {
                try {
                    if (!channel.getAttribute(DataCollectorTypes.Channel.MSCONSChannel.MESSLIKATION).hasSample()) continue;
                    String messlukationnumber = channel.getAttribute(DataCollectorTypes.Channel.MSCONSChannel.MESSLIKATION).getLatestSample().getValueAsString().trim();
                    /* "<location>|<OBIS>" selects one register of a location with several registers, e.g. DE0001…|1-1:1.29.0 */
                    String location = messlukationnumber;
                    String obis = null;
                    int bar = messlukationnumber.indexOf('|');
                    if (bar >= 0) {
                        location = messlukationnumber.substring(0, bar).trim();
                        obis = messlukationnumber.substring(bar + 1).trim();
                    }
                    final String locationNumber = location;
                    final String register = obis;
                    /* R08: all messages of the file with this location (was: only the first) */
                    List<MsconsSample> samples = msconsPojo.getMesslokation().stream()
                            .filter(nr -> nr.getMesslokationNumber().equals(locationNumber))
                            .flatMap(nr -> nr.getSampleList().stream())
                            .filter(sample -> register == null || register.equals(sample.getObis()))
                            .collect(Collectors.toList());
                    if (samples.isEmpty()) continue;
                    String startEnd = getStartEnd(channel);
                    if (!"START".equals(startEnd) && !"END".equals(startEnd)) {
                        report.addError(new LineError(-1, -1, null, "Datenpunkt " + channel.getName() + " (" + channel.getID()
                                + "): \"Date Time\" ist nicht gesetzt (START oder END)"));
                        continue;
                    }
                    String target = getTargetValueAtribute(channel);
                    if (target == null || target.isEmpty()) continue;
                    boolean useEnd = "END".equals(startEnd);
                    MsconsCorrections.Decision decision = MsconsCorrections.decide(samples, created, useEnd, stored(target, samples, useEnd));
                    for (MsconsCorrections.Write w : decision.writes) {
                        Result r = new Result(target, w.value, w.ts).withNote(w.note);
                        results.add(w.replace ? r.asReplacement() : r);
                    }
                    logger.info("MSCONS {} ({}): {} values, {} new or updated, {} replaced, {} repeated, {} kept (newer file imported)",
                            channel.getName(), created, samples.size(), decision.writes.size(), decision.replaced, decision.repeated, decision.older);
                } catch (Exception e) {
                    logger.error("MSCONS data point {}", channel.getID(), e);
                }
            }

            /* only shown on the parser; files are no longer skipped by these (R08: per value, see MsconsCorrections) */
            try {
                parserObject.getAttribute("Sender").buildSample(DateTime.now(), msconsPojo.getMessageHeader().getSender()).commit();
                parserObject.getAttribute("Recipient").buildSample(DateTime.now(), msconsPojo.getMessageHeader().getRecipient()).commit();
                if (created != null) parserObject.getAttribute("File Created Date").buildSample(DateTime.now(), created).commit();
            } catch (Exception e) {
                logger.error(e);
            }
        }
    }

    /** Stored samples of the target in the period of the values, by time stamp. */
    private Map<Long, MsconsCorrections.Stored> stored(String target, List<MsconsSample> samples, boolean useEnd) {
        Map<Long, MsconsCorrections.Stored> map = new HashMap<>();
        DateTime from = null, until = null;
        for (MsconsSample s : samples) {
            DateTime ts = useEnd ? s.getEnd() : s.getStart();
            if (ts == null) continue;
            if (from == null || ts.isBefore(from)) from = ts;
            if (until == null || ts.isAfter(until)) until = ts;
        }
        if (from == null) return map;
        try {
            TargetHelper helper = new TargetHelper(parserObject.getDataSource(), target);
            for (JEVisObject object : helper.getObject()) {
                int index = helper.getObject().indexOf(object);
                JEVisAttribute attribute = helper.getAttribute().isEmpty() ? object.getAttribute("Value") : helper.getAttribute().get(index);
                if (attribute == null) continue;
                for (JEVisSample sample : attribute.getSamples(from, until)) {
                    try {
                        map.put(sample.getTimestamp().getMillis(), new MsconsCorrections.Stored(sample.getValueAsDouble(), sample.getNote()));
                    } catch (Exception e) {
                        logger.debug("stored sample not readable", e);
                    }
                }
            }
        } catch (Exception e) {
            /* without the stored values every value is written (upsert), as before */
            logger.error("Stored values of {} not readable", target, e);
        }
        return map;
    }

    @Override
    public List<Result> getResult() {
        return results;
    }

    @Override
    public ParserReport getReport() {
        return report;
    }

    public List<JEVisObject> getChannels(JEVisObject jeVisObject) {
        List<JEVisObject> channels = new ArrayList<>();
        try {
            JEVisClass channelDirClass = jeVisObject.getDataSource().getJEVisClass(DataCollectorTypes.ChannelDirectory.MSCONShannelDirectory.NAME);
            JEVisClass channelClass = jeVisObject.getDataSource().getJEVisClass(DataCollectorTypes.Channel.MSCONSChannel.NAME);
            jeVisObject.getChildren(channelDirClass, false).forEach(dir -> {
                channels.addAll(getChannels(dir));
            });
            List<JEVisObject> channelsToBeAdded = jeVisObject.getChildren(channelClass, false);
            logger.debug("Added Channels to List {}", channelsToBeAdded);
            channels.addAll(channelsToBeAdded);
        } catch (Exception e) {
            logger.error(e);
        }
        return channels;

    }

    public List<Result> convertMSCONSSampletoResult(List<MsconsSample> sampleList, String startEnd, String targetString) {
        List<Result> resultList = null;

        if (startEnd.equals("START")) {
            resultList = sampleList.stream().map(msconsSample -> new Result(targetString, msconsSample.getQuantity(), msconsSample.getStart())).collect(Collectors.toList());

        } else if (startEnd.equals("END")) {
            resultList = sampleList.stream().map(msconsSample -> new Result(targetString, msconsSample.getQuantity(), msconsSample.getEnd())).collect(Collectors.toList());
        }

        return resultList;
    }

    private String getTargetValueAtribute(JEVisObject jsonChannel) throws JEVisException {
        JEVisClass channelClass = jsonChannel.getDataSource().getJEVisClass(DataCollectorTypes.Channel.MSCONSChannel.NAME);
        JEVisType targetIdType = channelClass.getType(DataCollectorTypes.Channel.MSCONSChannel.TARGETID);
        String targetString = DatabaseHelper.getObjectAsString(jsonChannel, targetIdType);
        return targetString;
    }

    private String getStartEnd(JEVisObject jeVisObject) {
        String StartEnd = null;
        try {
            StartEnd = jeVisObject.getAttribute("Date Time").getLatestSample().getValueAsString();
        } catch (Exception e) {
            e.printStackTrace();
        }
        return StartEnd;


    }

}
