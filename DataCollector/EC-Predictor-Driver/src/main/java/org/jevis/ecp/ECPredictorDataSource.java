/**
 * Copyright (C) JEVis contributors
 * <p>
 * This file is part of EC-Predictor-Driver.
 * <p>
 * EC-Predictor-Driver is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * EC-Predictor-Driver is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * EC-Predictor-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * EC-Predictor-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.ecp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.driver.*;
import org.jevis.commons.object.plugin.TargetHelper;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Minutes;
import org.joda.time.Weeks;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.io.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.text.NumberFormat;
import java.time.Duration;
import java.util.*;

/**
 * Simple Driver for the EchoCharge Predictor
 */
public class ECPredictorDataSource implements DataSource {
    private static final Logger logger = LogManager.getLogger(ECPredictorDataSource.class);
    private static final String CHANNEL = "ECP Channel";
    private static final String CHANNEL_DIR = "ECP Channel Directory";
    private JEVisDataSource ds;
    private DateTimeZone timeZone;
    private String userName;
    private String password;
    private String serverURL;
    private int port;
    private boolean overwrite;
    private final List<ECChannel> channels = new ArrayList<>();
    private Importer importer;

    public static double[] convertStringToDoubleArray(String input) {
        input = input.replaceAll("[\\[\\]]", "");
        String[] parts = input.split(",");
        double[] result = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            result[i] = Double.parseDouble(parts[i].trim());
        }

        return result;
    }

    @Override
    public void run() {
        try {

            String AUTH_URL = serverURL + port + "/token";
            String PREDICT_URL = serverURL + port + "/predict/gru";

            /* TLS with the default certificate and host name checks; a server with its own certificate must be
               trusted through the Java trust store of the service (it was accepted blindly before) */
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            Map<String, String> authFields = new LinkedHashMap<>();
            authFields.put("username", userName);
            authFields.put("password", password);
            HttpRequest authRequest = HttpRequest.newBuilder(URI.create(AUTH_URL))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(HttpForms.urlEncoded(authFields)))
                    .build();

            {
                HttpResponse<String> authResponse = client.send(authRequest, HttpResponse.BodyHandlers.ofString());
                if (authResponse.statusCode() / 100 != 2) {
                    logger.error("Authentication failed. Code: {}", authResponse.statusCode());
                    return;
                }

                String authJson = authResponse.body();
                ObjectMapper mapper = new ObjectMapper();
                JsonNode json = mapper.readTree(authJson);
                String token = json.path("access_token").asText();

                if (token == null || token.isEmpty()) {
                    logger.debug("Token not found in response.");
                    return;
                }

                logger.debug("Token received ({} characters)", token.length());

                for (ECChannel ecChannel : channels) {
                    try {
                        logger.info("Start EC channel Readout: {} ", ecChannel);

                        JEVisAttribute targetAttribute = ecChannel.getTarget().getAttribute("Value");
                        JEVisAttribute sourceAttribute = ecChannel.getSource().getAttribute("Value");

                        ds.reloadAttribute(targetAttribute);
                        ds.reloadAttribute(sourceAttribute);

                        JEVisSample lastSampleTarget = targetAttribute.getLatestSample();
                        JEVisSample lastSampleSource = sourceAttribute.getLatestSample();
                        DateTime lastTS;

                        if (lastSampleSource == null) {
                            logger.debug("No Data in Source");
                            continue;
                        }

                        if (lastSampleTarget != null) {
                            lastTS = lastSampleTarget.getTimestamp().minus(Weeks.weeks(1));
                        } else {
                            lastTS = sourceAttribute.getTimestampOfFirstSample();
                        }

//                            if (lastSampleTarget != null && lastSampleSource.getTimestamp().isBefore(lastSampleTarget.getTimestamp())) {
//                                logger.debug("No new Data");
//                                return;
//                            }

                        if (lastTS == null) {
                            continue;
                        }

                        List<JEVisSample> sample = sourceAttribute.getSamples(
                                lastTS,
                                lastTS.plus(Weeks.weeks(1))
                        );
                        logger.debug("Input Samples: {}", sample.size());

                        if (sample.isEmpty()) {
                            logger.debug("No new Samples");
                        } else {
                            File file = exportToTempCsv(sample);
                            file.deleteOnExit();
                            if (!file.exists()) {
                                logger.error("TMP file not found, skip channel");
                                return;
                            }
                            logger.debug("tmp file: {} ", file);

                            String boundary = HttpForms.newBoundary();
                            byte[] fileBody = HttpForms.multipartFile(boundary, "file", file.getName(), "text/csv",
                                    Files.readAllBytes(file.toPath()));

                            HttpRequest predictRequest = HttpRequest.newBuilder(URI.create(PREDICT_URL))
                                    .timeout(Duration.ofSeconds(60))
                                    .header("Authorization", "Bearer " + token)
                                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                                    .POST(HttpForms.bytes(fileBody))
                                    .build();

                            {
                                HttpResponse<String> predictResponse = client.send(predictRequest,
                                        HttpResponse.BodyHandlers.ofString());
                                int status = predictResponse.statusCode();
                                logger.debug("Status Code: {}", status);
                                String response = predictResponse.body();
                                logger.debug("Response Content: {}", response);

                                DateTime lastTSinRequest = sample.get(sample.size() - 1).getTimestamp();
                                double[] array = convertStringToDoubleArray(response);

                                List<Result> results = new ArrayList<>();

                                DateTime nextDate = lastTSinRequest.plus(Minutes.minutes(15));
                                TargetHelper th = new TargetHelper(ds, ecChannel.getTarget(), targetAttribute);
                                for (double v : array) {
                                    Result result = new Result(th.getSourceString(), v, nextDate);
                                    results.add(result);
                                    nextDate = nextDate.plus(Minutes.minutes(15));
                                }

                                if (logger.isDebugEnabled()) {
                                    logger.debug("New Samples:");
                                    results.forEach(result -> logger.debug(result));
                                }

                                if (!results.isEmpty()) {
                                    JEVisImporterAdapter.importResults(results, importer, ecChannel.getChannelObject());
                                    file.delete();
                                }
                            }
                        }
                    } catch (Exception ex) {
                        logger.error(ex);
                    }
                }
            }

        } catch (Exception ex) {
            logger.error(ex);
        }
    }

    public File exportToTempCsv(List<JEVisSample> samples) throws IOException {
        File tempFile = Files.createTempFile("ECPredictorDataSource_" + UUID.randomUUID(), ".csv").toFile();

        DateTimeFormatter formatter = DateTimeFormat.forPattern("dd.MM.yyyy HH:mm");
        NumberFormat numberFormat = NumberFormat.getNumberInstance(Locale.GERMANY);

        try (BufferedWriter writer = new BufferedWriter(new FileWriter(tempFile))) {
            // CSV Header
            writer.write("Datum;Wert (kW)");
            writer.newLine();

            for (JEVisSample sample : samples) {
                try {
                    writer.write(formatter.print(sample.getTimestamp()) + ";" + numberFormat.format(sample.getValueAsDouble()));
                    writer.newLine();
                } catch (Exception ex) {
                    logger.error("Error while creating tmp file: {}", ex, ex);
                }
            }
        }

        return tempFile;
    }

    @Override
    public void initialize(JEVisObject dataSourceJEVis) {
        try {
            ds = dataSourceJEVis.getDataSource();
            initializeAttributes(dataSourceJEVis);
            initializeChannels(dataSourceJEVis);

            importer = ImporterFactory.getImporter(dataSourceJEVis);
            importer.initialize(dataSourceJEVis);

            logger.debug("Settings:\n" + this);
        } catch (Exception ex) {
            logger.error(ex, ex);
        }

    }

    private void initializeAttributes(JEVisObject httpObject) {
        try {
            JEVisSample userNameS = httpObject.getAttribute("User").getLatestSample();
            JEVisSample passwordS = httpObject.getAttribute("Password").getLatestSample();
            JEVisSample serverS = httpObject.getAttribute("Host").getLatestSample();
            JEVisSample portS = httpObject.getAttribute("Port").getLatestSample();
            JEVisSample timeZoneS = httpObject.getAttribute("Timezone").getLatestSample();
            JEVisSample overWriteS = httpObject.getAttribute("Overwrite").getLatestSample();


            timeZone = timeZoneS != null ? DateTimeZone.forID(timeZoneS.getValueAsString()) : DateTimeZone.UTC;
            userName = userNameS != null ? userNameS.getValueAsString() : "";
            password = passwordS != null ? passwordS.getValueAsString() : "";
            serverURL = serverS != null ? serverS.getValueAsString() : "";
            serverURL = serverS != null ? serverS.getValueAsString() : "";
            port = portS != null ? portS.getValueAsLong().intValue() : 443;
            overwrite = overWriteS != null ? overWriteS.getValueAsBoolean() : false;
        } catch (Exception ex) {
            logger.fatal(ex, ex);
        }
    }

    private void initializeChannels(JEVisObject httpObject) {
        try {
            JEVisClass channelDirClass = ds.getJEVisClass(CHANNEL_DIR);
            JEVisClass channelClass = ds.getJEVisClass(CHANNEL);
            List<JEVisObject> channelDirs = httpObject.getChildren(channelDirClass, false);

            channelDirs.forEach(channelDir -> {

                try {
                    channelDir.getChildren(channelClass, true).forEach(channelObject -> {
                        try {
                            JEVisAttribute sourceAtt = channelObject.getAttribute("Source");
                            JEVisAttribute targetAtt = channelObject.getAttribute("Target");

                            TargetHelper thSource = new TargetHelper(ds, sourceAtt);
                            TargetHelper thTarget = new TargetHelper(ds, targetAtt);
                            logger.debug("Source: {}", thSource.getObject());
                            logger.debug("Target: {}", thTarget.getObject());
                            if (thSource.targetObjectAccessible() && thTarget.targetObjectAccessible()) {
                                channels.add(new ECChannel(channelObject, thSource.getObject().get(0), thTarget.getObject().get(0)));
                            } else {
                                logger.error("target not accessible");
                            }
                        } catch (Exception ex) {
                            logger.error("Error while configuring Channel: {}", channelObject.getName(), ex);
                        }
                    });
                } catch (Exception ex) {
                    logger.error(ex, ex);
                }
            });


        } catch (Exception ex) {
            logger.fatal(ex, ex);
        }
    }

    @Override
    public List<InputStream> sendSampleRequest(JEVisObject channel) throws Exception {
        return Collections.emptyList();
    }

    @Override
    public void parse(List<InputStream> input) {

    }

    @Override
    public void importResult() {

    }

    @Override
    public String toString() {
        return "org.jevis.ecpdatasource.ECPredictorDataSource{" +
                "ds=" + ds +
                ", timeZone=" + timeZone +
                ", userName='" + userName + '\'' +
                ", password='" + password + '\'' +
                ", serverURL='" + serverURL + '\'' +
                ", port=" + port +
                ", overwrite=" + overwrite +
                ", channels=" + channels +
                '}';
    }
}
