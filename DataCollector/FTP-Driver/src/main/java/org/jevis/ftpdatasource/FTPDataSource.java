/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of FTP-Driver.
 * <p>
 * FTP-Driver is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * FTP-Driver is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * FTP-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * FTP-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.ftpdatasource;

import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPClientConfig;
import org.apache.commons.net.ftp.FTPSClient;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.DatabaseHelper;
import org.jevis.commons.driver.*;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;

import java.io.*;
import java.net.ConnectException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * @author bf
 */
public class FTPDataSource implements DataSource {

    private static final Logger logger = LogManager.getLogger(FTPDataSource.class);
    private final List<JEVisObject> channels = new ArrayList<>();
    private final List<String> fileNames = new ArrayList<>();
    private String serverURL;
    private Integer port;
    private Integer connectionTimeout;
    private Integer readTimeout;
    private String userName;
    private String password;
    private Boolean ssl = false;
    private Boolean deleteOnSuccess = false;
    private DateTimeZone timezone;
    private Parser parser;
    private Importer importer;
    private List<Result> result;

    @Override
    public void parse(List<InputStream> input) {
        parser.parse(input, timezone);
        result = parser.getResult();
    }

    @Override
    public void run() {
        logger.debug("Run FTP DataSource");
        for (JEVisObject channel : channels) {
            logger.debug("Start Channel: [{}] {}", channel.getID(), channel.getName());
            try {
                JEVisClass parserJevisClass = channel.getDataSource().getJEVisClass(DataCollectorTypes.Parser.NAME);
                List<JEVisObject> parserList = channel.getChildren(parserJevisClass, true);
                if (parserList.isEmpty()) {
                    logger.warn("Channel {}:{} has no parser", channel.getID(), channel.getName());
                    continue;
                }

                /* the files are downloaded once per channel and parsed by every parser of the channel (before, each
                   parser downloaded them again: n parsers = n times the data volume) */
                List<byte[]> files;
                try {
                    files = downloadFiles(channel);
                } catch (Exception ex) {
                    logger.error("Download failed for channel {}:{}. {}", channel.getID(), channel.getName(), ex.getMessage());
                    logger.debug("Download failed for channel {}:{}", channel.getID(), channel.getName(), ex);
                    continue;
                }

                boolean parserFailed = false;
                List<ParserReport> reports = new ArrayList<>();
                for (JEVisObject parserObject : parserList) {
                    logger.debug("parser.object: {}", parserObject.getID());
                    try {
                        this.parser = ParserFactory.getParser(parserObject);
                        this.parser.initialize(parserObject);
                        result = new ArrayList<Result>();
                        if (!files.isEmpty()) {
                            this.parse(streams(files));
                        }
                        if (!result.isEmpty()) {
                            JEVisImporterAdapter.importResults(result, importer, channel);
                        }
                        reports.add(this.parser.getReport());
                    } catch (Exception ex) {
                        logger.error("Parsing failed for channel {}:{}, parser {}. {}", channel.getID(), channel.getName(),
                                parserObject.getID(), ex.getMessage());
                        logger.debug("Parsing failed for channel {}:{}", channel.getID(), channel.getName(), ex);
                        parserFailed = true;
                    }
                }

                /* files with parser errors are kept at the channel ("Failed Files") and then deleted like good ones;
                   temporary errors and failed parsers leave them on the server */
                List<byte[]> downloaded = files;
                List<String> names = new ArrayList<>(downloadedFileNames);
                boolean removable = FailedFiles.settle(channel, parserFailed, reports, () -> {
                    List<FailedFiles.Input> inputs = new ArrayList<>();
                    for (int i = 0; i < downloaded.size() && i < names.size(); i++) inputs.add(new FailedFiles.Input(names.get(i), downloaded.get(i)));
                    return inputs;
                }, new DateTime());
                if (removable && deleteOnSuccess && !downloadedFileNames.isEmpty()) {
                    FTPClient ftpClient = initFTPClient();
                    try {
                        for (String fileName : downloadedFileNames) {
                            logger.debug("Deleting file {} from ftp server", fileName);
                            ftpClient.deleteFile(fileName);
                        }
                    } catch (Exception e) {
                        logger.error("Error while deleting files from ftp server", e);
                    } finally {
                        ftpClient.disconnect();
                    }
                }
            } catch (Exception ex) {
                logger.error(ex);
                ex.printStackTrace();
            }
        }
    }

    /** a fresh stream per file for each parser */
    private static List<InputStream> streams(List<byte[]> files) {
        List<InputStream> streams = new ArrayList<>();
        for (byte[] file : files) streams.add(new BufferedInputStream(new ByteArrayInputStream(file)));
        return streams;
    }

    /** files of the last download that were retrieved completely (only these may be deleted) */
    private final List<String> downloadedFileNames = new ArrayList<>();

    /**
     * Downloads the matching files of the channel in one FTP session.
     *
     * @return the content of every completely retrieved file, oldest first
     */
    private List<byte[]> downloadFiles(JEVisObject channel) throws JEVisException, IOException {
        List<byte[]> files = new ArrayList<>();
        downloadedFileNames.clear();
        FTPClient _fc = initFTPClient();
        try {
            JEVisClass channelClass = channel.getJEVisClass();
            JEVisType pathType = channelClass.getType(DataCollectorTypes.Channel.FTPChannel.PATH);
            String filePath = DatabaseHelper.getObjectAsString(channel, pathType);
            JEVisType lastReadoutType = channelClass.getType(DataCollectorTypes.Channel.FTPChannel.LAST_READOUT);
            DateTime lastReadout = DatabaseHelper.getObjectAsDate(channel, lastReadoutType);

            JEVisType readoutOffsetType = channelClass.getType(DataCollectorTypes.Channel.FTPChannel.READOUT_OFFSET);
            Long readoutOffset = DatabaseHelper.getObjectAsLong(channel, readoutOffsetType);
            if (readoutOffset != null && lastReadout != null) {
                lastReadout = lastReadout.minus(readoutOffset);
            }

            JEVisType maxReadoutType = channelClass.getType(DataCollectorTypes.Channel.FTPChannel.MAX_READOUT);
            Long maxReadout = DatabaseHelper.getObjectAsLong(channel, maxReadoutType);

            fileNames.clear();
            fileNames.addAll(DataSourceHelper.getFTPMatchedFileNames(_fc, lastReadout, maxReadout, timezone, filePath, importer.getOverwrite()));
            logger.info("Nr of Matched Files {}", fileNames.size());
            for (String fileName : fileNames) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                boolean retrieveFile = false;
                int retries = 5;
                ConnectException connectException = null;
                for (int i = 0; i < retries; i++) {
                    try {
                        out.reset();
                        retrieveFile = _fc.retrieveFile(fileName, out);
                    } catch (ConnectException e) {
                        logger.error("ConnectionException. {} / {}", i, retries, e);
                        if (i == retries - 1) {
                            connectException = e;
                        }
                    }
                    if (retrieveFile) {
                        break;
                    }
                }
                if (connectException != null) {
                    throw connectException;
                }
                logger.info("FTP file {}: retrieved {}, {} bytes", fileName, retrieveFile, out.size());
                if (retrieveFile) {
                    files.add(out.toByteArray());
                    downloadedFileNames.add(fileName);
                } else {
                    logger.warn("FTP file {} could not be retrieved; it is not parsed and not deleted", fileName);
                }
            }
        } finally {
            try {
                _fc.disconnect();
            } catch (Exception e) {
                logger.debug("Could not disconnect", e);
            }
        }
        return files;
    }

    @Override
    public void importResult() {
//        _importer.importResult(_result);

    }

    @Override
    public void initialize(JEVisObject ftpObject) {
        initializeAttributes(ftpObject);
        initializeChannelObjects(ftpObject);

        importer = ImporterFactory.getImporter(ftpObject);
        importer.initialize(ftpObject);

    }

    @Override
    public List<InputStream> sendSampleRequest(JEVisObject channel) throws JEVisException, IOException {
        return streams(downloadFiles(channel));
    }

    private FTPClient initFTPClient() throws IOException {
        FTPClient ftpClient;
        if (ssl) {
            logger.info("ftps connection");
            ftpClient = new FTPSClient();
        } else {
            ftpClient = new FTPClient();
        }
//            ftpClient.addProtocolCommandListener(new PrintCommandListener(new PrintWriter(System.out), true));

        FTPClientConfig ftpClientConfig = new FTPClientConfig();
        ftpClientConfig.setServerTimeZoneId("UTC");

        ftpClient.configure(ftpClientConfig);

        if (connectionTimeout != null) {
            ftpClient.setConnectTimeout(connectionTimeout * 1000);
        }
        if (readTimeout != null) {
            ftpClient.setDataTimeout(Duration.ofSeconds(readTimeout));
        }

        ftpClient.connect(serverURL, port);
        ftpClient.enterLocalPassiveMode();
//            ftpClient.setFileType(FTP.BINARY_FILE_TYPE, FTP.BINARY_FILE_TYPE);

        if (!ftpClient.login(userName, password)) {
            logger.error("No Login possible");
//                throw new FetchingException(_id, FetchingExceptionType.CONNECTION_ERROR);
        }

//            ftpClient.setFileType(FTP.BINARY_FILE_TYPE);
//            ftpClient.setFileTransferMode(FTP.COMPRESSED_TRANSFER_MODE);
        ftpClient.setBufferSize(1024000);

        ftpClient.setUseEPSVwithIPv4(false);

        return ftpClient;
    }

    private void initializeAttributes(JEVisObject ftpObject) {
        try {
            JEVisClass ftpType = ftpObject.getDataSource().getJEVisClass(DataCollectorTypes.DataSource.DataServer.FTP.NAME);
            JEVisType sslType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.SSL);
            JEVisType serverType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.HOST);
            JEVisType portType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.PORT);
            JEVisType connectionTimeoutType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.CONNECTION_TIMEOUT);
            JEVisType readTimeoutType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.READ_TIMEOUT);
            JEVisType userType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.USER);
            JEVisType passwordType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.PASSWORD);
            JEVisType timezoneType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.TIMEZONE);
            JEVisType deleteFileOnSuccessType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.FTP.DELETE_ON_SUCCESS);
//            JEVisType enableType = ftpType.getType(DataCollectorTypes.DataSource.DataServer.ENABLE);

//            String _name = ftpObject.getName();
//            Long _id = ftpObject.getID();
            ssl = DatabaseHelper.getObjectAsBoolean(ftpObject, sslType);
            serverURL = DatabaseHelper.getObjectAsString(ftpObject, serverType);
            port = DatabaseHelper.getObjectAsInteger(ftpObject, portType);
            if (port == null) {
                port = 21;
            }
            connectionTimeout = DatabaseHelper.getObjectAsInteger(ftpObject, connectionTimeoutType);
            readTimeout = DatabaseHelper.getObjectAsInteger(ftpObject, readTimeoutType);

            JEVisAttribute userAttr = ftpObject.getAttribute(userType);
            if (userAttr == null || !userAttr.hasSample()) {
                userName = "";
            } else {
                userName = DatabaseHelper.getObjectAsString(ftpObject, userType);
            }

            JEVisAttribute passAttr = ftpObject.getAttribute(passwordType);
            if (passAttr == null || !passAttr.hasSample()) {
                password = "";
            } else {
                password = DatabaseHelper.getObjectAsString(ftpObject, passwordType);
            }
            String timezoneString = DatabaseHelper.getObjectAsString(ftpObject, timezoneType);
            if (timezoneString != null) {
                timezone = DateTimeZone.forID(timezoneString);
            } else {
                timezone = DateTimeZone.UTC;
            }

            JEVisAttribute deleteOnSuccessAttr = ftpObject.getAttribute(deleteFileOnSuccessType);
            if (deleteOnSuccessAttr == null || !deleteOnSuccessAttr.hasSample()) {
                deleteOnSuccess = false;
            } else {
                deleteOnSuccess = DatabaseHelper.getObjectAsBoolean(ftpObject, deleteFileOnSuccessType);
            }
//            Boolean _enabled = DatabaseHelper.getObjectAsBoolean(ftpObject, enableType);

        } catch (JEVisException ex) {
            logger.error(ex);
        }
    }

    private void initializeChannelObjects(JEVisObject ftpObject) {
        try {
            JEVisClass channelDirClass = ftpObject.getDataSource().getJEVisClass(DataCollectorTypes.ChannelDirectory.FTPChannelDirectory.NAME);
            JEVisClass channelClass = ftpObject.getDataSource().getJEVisClass(DataCollectorTypes.Channel.FTPChannel.NAME);

            List<Long> counterCheckForErrorInAPI = new ArrayList<>();
            /* all channel directories, not only the first */
            List<JEVisObject> channels = DriverObjects.channelsInDirectories(ftpObject, channelDirClass, channelClass);
            logger.info("Found " + channels.size() + " channel objects in " + ftpObject.getName() + ":" + ftpObject.getID());

            channels.forEach(channelObject -> {
                if (!counterCheckForErrorInAPI.contains(channelObject.getID())) {
                    this.channels.add(channelObject);
                    try {
                        ftpObject.getDataSource().reloadObject(channelObject);
                    } catch (Exception e) {
                        logger.error("Could not reload attributes for object {}:{}", channelObject.getName(), channelObject.getID(), e);
                    }
                    counterCheckForErrorInAPI.add(channelObject.getID());
                }
            });

            logger.info(ftpObject.getName() + ":" + ftpObject.getID() + " has " + this.channels.size() + " channels.");
        } catch (Exception ex) {
            logger.error(ex);
        }
    }
}