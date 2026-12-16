/**
 * Copyright (C) 2013 - 2016 Envidatec GmbH <info@envidatec.com>
 * <p>
 * This file is part of JEAPI.
 * <p>
 * JEAPI is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEAPI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEAPI. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEAPI is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.emaildatasource;

import org.apache.logging.log4j.LogManager;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisObject;
import org.jevis.commons.driver.*;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class EMailDataSource implements DataSource {
    private static final org.apache.logging.log4j.Logger logger = LogManager.getLogger(EMailDataSource.class);

    private List<JEVisObject> _channels;
    private JEVisObject _dataSource;
    private Importer _importer;
    private Parser _parser;
    private List<Result> _result;
    private EMailServerParameters _eMailServerParameters;
    private EMailConnection _eMailConnection;
    private EMailChannelParameters _channelParameters;

    @Override
    public void run() {

        for (JEVisObject channel : _channels) {
            //mess
            final long timeStart = System.currentTimeMillis();
            //
            try {
                logger.info("Starting with IMAP Channel: [{}] {} ", channel.getID(), channel.getName());
                _result = new ArrayList<>();

                /* every parser of the channel reads the attachments (was only the first, as FTP does it for all) */
                JEVisClass parserJevisClass = channel.getDataSource().getJEVisClass(DataCollectorTypes.Parser.NAME);
                List<JEVisObject> parsers = channel.getChildren(parserJevisClass, true);
                if (parsers.isEmpty()) {
                    logger.warn("Channel {}:{} has no parser", channel.getID(), channel.getName());
                    continue;
                }

                Thread.currentThread().setContextClassLoader(this.getClass().getClassLoader());
                List<byte[]> attachments = readAll(this.sendSampleRequest(channel));
                logger.info("Answer list size: {}", attachments.size());

                boolean parserFailed = false;
                List<ParserReport> reports = new ArrayList<>();
                for (JEVisObject parser : parsers) {
                    try {
                        _parser = ParserFactory.getParser(parser);
                        _parser.initialize(parser);
                        _result = new ArrayList<>();
                        if (!attachments.isEmpty()) {
                            _parser.parse(streams(attachments), _eMailServerParameters.getTimezone());
                            _result = _parser.getResult();
                        }
                        if (_result != null && !_result.isEmpty()) {
                            JEVisImporterAdapter.importResults(_result, _importer, channel);
                        }
                        reports.add(_parser.getReport());
                    } catch (Exception e) {
                        parserFailed = true;
                        logger.error("Parser {}:{} of channel {}:{} failed", parser.getID(), parser.getName(), channel.getID(), channel.getName(), e);
                    }
                }
                /* mails are not deleted; attachments with parser errors are kept at the channel ("Failed Files") */
                FailedFiles.settle(channel, parserFailed, reports, () -> {
                    List<FailedFiles.Input> inputs = new ArrayList<>();
                    for (int i = 0; i < attachments.size(); i++) inputs.add(new FailedFiles.Input("Anhang-" + (i + 1), attachments.get(i)));
                    return inputs;
                }, new org.joda.time.DateTime());


            } catch (Exception ex) {
                logger.error("EMail Driver execution can not continue.", ex);
            }
            final long timeEnd = System.currentTimeMillis();
            logger.info("-----------{} execution time is: {} msec -----------", channel.getName(), (timeEnd - timeStart));
        }
    }

    /** the answers as bytes, so every parser of the channel can read them */
    static List<byte[]> readAll(List<InputStream> input) {
        List<byte[]> result = new ArrayList<>();
        if (input == null) return result;
        for (InputStream stream : input) {
            if (stream == null) continue;
            try (InputStream in = stream) {
                result.add(in.readAllBytes());
            } catch (java.io.IOException e) {
                logger.error("Could not read an answer", e);
            }
        }
        return result;
    }

    static List<InputStream> streams(List<byte[]> attachments) {
        List<InputStream> result = new ArrayList<>();
        for (byte[] bytes : attachments) result.add(new java.io.ByteArrayInputStream(bytes));
        return result;
    }

    @Override
    public void initialize(JEVisObject mailObject) {
        _dataSource = mailObject;
        initializeAttributes(mailObject);
        initializeChannelObjects(mailObject);

        _importer = ImporterFactory.getImporter(_dataSource);
        if (_importer != null) {
            _importer.initialize(_dataSource);
        }
    }

    @Override
    public List<InputStream> sendSampleRequest(JEVisObject channel) {
        logger.info("Starting sending Sample Request IMAP Channel: [{}] {} ", channel.getID(), channel.getName());
        List<InputStream> answerList = new ArrayList<>();
        final long start = System.currentTimeMillis();
        _eMailConnection = EMailManager.createConnection(_eMailServerParameters);
        final long connectDone = System.currentTimeMillis();
        logger.info("Send sample request. Connection parameters and connection: {}  msec.", (connectDone - start));
        _channelParameters = new EMailChannelParameters(channel, _eMailServerParameters.getProtocol(), _eMailServerParameters.getTimezone());
        final long channelDone = System.currentTimeMillis();
        logger.info("Send sample request. Channel parameters: {} msec.", (channelDone - start));
        answerList = EMailManager.getAnswerList(_channelParameters, _eMailConnection);
        logger.info("Mails in response: {}, closing server connection", answerList.size());

        EMailManager.terminate(_eMailConnection);
        logger.info("done closing server connection");
        final long timeTotalSendreq = System.currentTimeMillis();
        logger.info("Send sample request. Time Total: {} msec. for IMAP Channel: [{}] {}", (timeTotalSendreq - start), channel.getID(), channel.getName());
        return answerList;
    }

    @Override
    public void parse(List<InputStream> input) {
        throw new UnsupportedOperationException("Not supported yet."); //To change body of generated methods, choose Tools | Templates.
    }

    @Override
    public void importResult() {
        throw new UnsupportedOperationException("Not supported yet."); //To change body of generated methods, choose Tools | Templates.
    }

    private void initializeAttributes(JEVisObject mailObject) {
        try {
            _eMailServerParameters = new EMailServerParameters(mailObject);
        } catch (Exception ex) {
            logger.error("Server settings are incorrect or missing.", ex);
        }
    }

    private void initializeChannelObjects(JEVisObject mailObject) {
        try {
            JEVisClass channelDirClass = mailObject.getDataSource().getJEVisClass(EMailConstants.EMailChannelDirectory.NAME);
            JEVisClass channelClass = mailObject.getDataSource().getJEVisClass(EMailConstants.EMailChannel.NAME);
            /* all channel directories, not only the first */
            _channels = DriverObjects.channelsInDirectories(mailObject, channelDirClass, channelClass);
        } catch (Exception ex) {
            logger.error("Could not initialize channel {}:{}", mailObject.getID(), mailObject.getName(), ex);
        }
    }
}
