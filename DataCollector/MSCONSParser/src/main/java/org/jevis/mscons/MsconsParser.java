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
import org.joda.time.DateTime;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MsconsParser {

    private static final Logger logger = LogManager.getLogger(MsconsParser.class);

    private MsconsSample msconsSample;

    private State state = State.None;

    private String currentObis = null;


    private MsconsPojo msconsPojo = new MsconsPojo();

    private InputStream inputStream;


    public MsconsParser(InputStream inputStream) {
        this.inputStream = inputStream;
    }

    public boolean parse() {
        try (BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(inputStream))) {
            int r;
            StringBuilder stringBuilder = new StringBuilder();
            boolean released = false;
            while ((r = bufferedReader.read()) != -1) {
                char c = (char) r;
                /* '?' is the release character: an escaped apostrophe does not end the segment */
                if (c == '\'' && !released) {
                    if (!parseSegment(stringBuilder.toString().trim())) return false;
                    stringBuilder.setLength(0);
                } else {
                    stringBuilder.append(c);
                }
                released = c == '?' && !released;
            }


        } catch (Exception e) {
            logger.error("Could not parse the MSCONS message", e);
            return false;
        }
        return true;
    }

    private boolean parseSegment(String segment) {
        logger.debug("Parse segment {}", segment);
        if (!parseUnb(segment)) return false;
        if (!parseUnh(segment)) return false;
        if (!parseBgm(segment)) return false;
        if (!parseDtm(segment)) return false;
        if (!parseNad(segment)) return false;
        if (!parseLoc(segment)) return false;
        if (!parsePia(segment)) return false;
        if (!parseQuantity(segment)) return false;
        parseSts(segment);

        return true;
    }


    private boolean parseUnb(String segment) {

        Pattern pattern = Pattern.compile("UNB\\+(.*?)\\+(.*?):.*?\\+(.*?):.*?\\+(.*?):(.*?)\\+(.*?)\\+.*?\\+(.*?)($|\\+.*)");
        Matcher matcher = pattern.matcher(segment);
        if (matcher.find()) {
            try {


                msconsPojo.getInterchangeHeader().setSyntaxIdentifier(matcher.group(1));

                msconsPojo.getInterchangeHeader().setSender(matcher.group(2));

                msconsPojo.getInterchangeHeader().setRecipient(matcher.group(3));

                msconsPojo.getInterchangeHeader().setDate(matcher.group(4));

                msconsPojo.getInterchangeHeader().setTime(matcher.group(5));
                msconsPojo.getInterchangeHeader().genearteDateTime();

                msconsPojo.getInterchangeHeader().setControlReference(matcher.group(6));

                msconsPojo.getInterchangeHeader().setApplicationReference(matcher.group(7));

                logger.debug("UNB Parsed {}", msconsPojo.getInterchangeHeader());


            } catch (Exception e) {
                e.printStackTrace();
            }

        }
        return true;
    }


    private boolean parseUnh(String segment) {

        Pattern pattern = Pattern.compile("UNH\\+(.*?)\\+(.*?):(.*?):(.*?):(.*?):(.*?)($|\\+|:).*");
        Matcher matcher = pattern.matcher(segment);
        if (matcher.find()) {
            try {
                msconsPojo.getMessageHeader().setMessageIdentifier(matcher.group(1));

                msconsPojo.getMessageHeader().setMessageType(matcher.group(2));

                msconsPojo.getMessageHeader().setMessageVersion(matcher.group(3));

                msconsPojo.getMessageHeader().setMessageRelease(matcher.group(4));


                msconsPojo.getMessageHeader().setControllingAgency(matcher.group(5));

                msconsPojo.getMessageHeader().setAssociationAssignedCode(matcher.group(6));

                if (!msconsPojo.getMessageHeader().getMessageType().equals("MSCONS")) {
                    logger.error("No MSCONS File Stop parsing");
                    return false;
                }else {
                    logger.debug("UNH Parsed {}",msconsPojo.getMessageHeader());
                }



            } catch (Exception e) {
                logger.error(e);
            }


        }
        return true;
//
    }

    private boolean parseQuantity(String segment) {
        Pattern pattern = Pattern.compile("QTY\\+(.*?):(.*?)(:(.*?)$|$)");
        Matcher matcher = pattern.matcher(segment);
        if (matcher.find()) {
            String qualifier = matcher.group(1);
            /* 220 true value, 67 substitute value, 201 proposed value; others (e.g. 20 not usable) are skipped */
            if (qualifier.equals("220") || qualifier.equals("67") || qualifier.equals("201")) {
                state = State.Sample;
                msconsSample = new MsconsSample();
                msconsSample.setQuantity(Double.parseDouble(matcher.group(2).replace(',', '.')));
                msconsSample.setQualifier(qualifier);
                msconsSample.setObis(currentObis);
            } else {
                logger.debug("QTY qualifier {} skipped", qualifier);
                state = State.Skip;
            }
        }
        return true;
    }

    private boolean parsePia(String segment) {
        /* PIA+5+1-1?:1.29.0:SRW: the register (OBIS code) of the following quantities */
        if (segment.startsWith("PIA+5+")) {
            String code = segment.substring("PIA+5+".length()).replace("?:", "\u0000");
            int colon = code.indexOf(':');
            if (colon >= 0) code = code.substring(0, colon);
            currentObis = code.replace("\u0000", ":");
            logger.debug("PIA register {}", currentObis);
        }
        return true;
    }

    private boolean parseBgm(String segment) {

        Pattern pattern = Pattern.compile("BGM\\+(.*?)\\+(.*?)\\+(.*?)($|\\+.*$)");
        Matcher matcher = pattern.matcher(segment);
        if (matcher.find()) {
            try {
                msconsPojo.getMessageHeader().setMessageName(matcher.group(1));

                msconsPojo.getMessageHeader().setMessageIdentification(matcher.group(2));

                msconsPojo.getMessageHeader().setMessageFunction(matcher.group(3));

                logger.debug("BGM Parsed {}",msconsPojo.getMessageHeader());

            } catch (Exception e) {
                logger.error(e);
            }


        }
        return true;

    }


    private boolean parseNad(String segment) {
        Pattern pattern = Pattern.compile("NAD\\+(.*?)\\+(.*?):(.*?):(.*?)$");
        Matcher matcher = pattern.matcher(segment);
        if (matcher.find()) {
            if (matcher.group(1).equals("MS")) {
                msconsPojo.getMessageHeader().setSender(matcher.group(2));

            } else if (matcher.group(1).equals("MR")) {
                msconsPojo.getMessageHeader().setRecipient(matcher.group(2));

            } else if (matcher.group(2).equals("DP")) {
                msconsPojo.getMessageHeader().setDeliveryParty(matcher.group(2));
            }

            logger.debug("NAD Parsed {}",msconsPojo.getMessageHeader());
        }

        return true;

    }

    private boolean parseLoc(String segment) {
        Pattern pattern1 = Pattern.compile("LOC\\+(.*?)\\+(.*?)$");
        Matcher matcher1 = pattern1.matcher(segment);
        Pattern pattern2 = Pattern.compile("LOC\\+(.*?)\\+(.*?):(.*?):(.*?)$");
        Matcher matcher2 = pattern2.matcher(segment);
        if (matcher2.find()) {
            state = State.Messlokation;
            try {
                currentObis = null;
                msconsPojo.getMesslokation().add(new Messlokation(matcher2.group(2)));
                logger.debug("LOC Parsed {}",msconsPojo.getLastMesslokation());
            } catch (Exception e) {
                logger.error(e);
            }

        } else if (matcher1.find()) {
            state = State.Messlokation;
            try {
                currentObis = null;
                msconsPojo.getMesslokation().add(new Messlokation(matcher1.group(2)));
                logger.debug("LOC PArsed {}",msconsPojo.getLastMesslokation());
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return true;
    }

    private boolean parseDtm(String segment) {
        Pattern pattern = Pattern.compile("DTM\\+(.*?):(.*?):(.*?)($|\\+.*|:.*)");
        Matcher matcher = pattern.matcher(segment);
        if (matcher.find()) {
            if (matcher.group(1).equals("137")) {
                /* R08: message date, the creation time of the values (corrections: a later file replaces) */
                try {
                    msconsPojo.setMessageDate(convertDateTime(matcher.group(2)));
                } catch (Exception e) {
                    logger.debug("DTM+137 not readable: {}", segment);
                }
            } else if (matcher.group(1).equals("163")) {
                if (state == State.Sample) {
                    msconsSample.setStart(convertDateTime(matcher.group(2)));
                } else if (state == State.Messlokation) {
                    msconsPojo.getLastMesslokation().setFromDateTime(convertDateTime(matcher.group(2)));
                }


            } else if (matcher.group(1).equals("164")) {
                if (state == State.Sample) {
                    msconsSample.setEnd(convertDateTime(matcher.group(2)));
                    msconsPojo.getLastMesslokation().getSampleList().add(msconsSample);
                    logger.debug("Sample Parsed {}",msconsSample);
                } else if (state == State.Messlokation) {
                    msconsPojo.getLastMesslokation().setUntilDateTime(convertDateTime(matcher.group(2)));
                }

            }


        }
        return true;
    }

    /** R08: STS segments after a quantity (status of the value), kept as their codes */
    private void parseSts(String segment) {
        if (!segment.startsWith("STS+") || state != State.Sample || msconsSample == null) return;
        String codes = segment.substring(4).replace("?:", ":").replace("?+", "+").replace("+", " ").trim().replaceAll("\\s+", " ");
        if (!codes.isEmpty()) msconsSample.addStatus(codes);
    }

    private DateTime convertDateTime(String string) {
        DateTimeFormatter dateTimeFormatter = DateTimeFormat.forPattern("yyyyMMddHHmmZ");

        String value = string.replace("?", "");
        /* format 303 ends with the UTC offset in hours, e.g. +02; Joda expects +0200 */
        if (value.matches(".*[+-]\\d{2}$")) value = value + "00";
        DateTime dateTime = dateTimeFormatter.parseDateTime(value);
        return dateTime;
    }

    public MsconsPojo getMsconsPojo() {
        return msconsPojo;
    }

    private enum State {
        None, Messlokation, Sample, Skip,
    }
}
