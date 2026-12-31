/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of Notifier.
 * <p>
 * Notifier is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * Notifier is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * Notifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * Notifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier;

import org.jevis.commons.cli.ServiceObjects;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.appointment.ScheduledMailProcessor;
import org.jevis.commons.certificate.CertificateHttp;
import org.jevis.commons.certificate.CertificateProcessor;
import org.jevis.commons.cli.AbstractCliApp;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.mail.MailMessage;
import org.jevis.commons.mail.MailSender;
import org.jevis.commons.mail.MailSettings;
import org.jevis.commons.task.LogTaskManager;
import org.jevis.commons.task.Task;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jenotifier.command.CommandLoop;
import org.jevis.jenotifier.command.Heartbeat;
import org.jevis.jenotifier.command.WsCommandClient;
import org.jevis.jenotifier.exporter.CSVExport;
import org.jevis.jenotifier.exporter.Export;
import org.jevis.jenotifier.outbound.JEVisConnectionProvider;
import org.jevis.jenotifier.outbound.OutboundDriverRegistry;
import org.jevis.jenotifier.notifier.Email.EmailNotificationDriver;
import org.joda.time.DateTime;
import org.joda.time.LocalDateTime;
import org.joda.time.Period;
import org.joda.time.format.PeriodFormat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;


/**
 * Entry point of the JENotifier service ({@code -c jevis.xml -sm service}). Two loops:
 * <ul>
 *     <li>the cycle (Cycle Time): exports, appointment/maintenance mails, reading round mails and energy certificates,
 *     only on the default instance (attribute "Default" of the service object, missing or empty = default), so
 *     several instances do not send mails twice;</li>
 *     <li>the command loop (every instance): device commands of the control points ("Steuerung", docs/WRITE-BACK.md)
 *     through the outbound drivers OPC UA, MQTT and Modbus TCP.</li>
 * </ul>
 * Each instance uses its own service object ({@code <serviceid>} in its configuration, see {@link ServiceObjects}).
 *
 * @author broder
 */
public class JENotifierLauncher extends AbstractCliApp {

    private static final Logger logger = LogManager.getLogger(JENotifierLauncher.class);
    private static final String APP_INFO = "JENotifier";
    /**
     * Optional attribute of the service: address of the web app (e.g. {@code https://example.org/app}) for links in
     * the reading round mails.
     */
    static final String ATTRIBUTE_WEB_APP_URL = "Web App URL";
    /**
     * Boolean attribute of the service: this instance runs the mail and export jobs and serves the control points
     * without an own JENotifier. Missing or empty = true.
     */
    static final String ATTRIBUTE_DEFAULT = "Default";
    private final Command commands = new Command();
    private final NotifierContext context = new NotifierContext();
    private CommandLoop commandLoop;
    private OutboundDriverRegistry outboundDrivers;

    public JENotifierLauncher(String[] args, String appname) {
        super(args, appname);
    }

    /**
     * @param args the command line arguments
     */
    public static void main(String[] args) {

        logger.info("-------Start JENotifier-------");
        JENotifierLauncher app = new JENotifierLauncher(args, APP_INFO);
        app.execute();
    }


    private void executeReports(List<JEVisObject> exportObjects) {


        logger.info("Number of Exports: " + exportObjects.size());
        setServiceStatus(APP_SERVICE_CLASS_NAME, 2L);

        List<Export> exportJobs = new ArrayList<>();
        exportObjects.forEach(exporterObject -> {
            Export exporter = null;
            try {
                if (exporterObject.getJEVisClassName().equals(CSVExport.CLASS_NAME)) {
                    exporter = new CSVExport(context, exporterObject);
                    exportJobs.add(exporter);
                }
            } catch (Exception ex) {
                ex.printStackTrace();
            }
        });

        exportJobs.forEach(exporterObject -> {
            if (!runningJobs.containsKey(exporterObject.getObjectID())) {
                Runnable runnable = () -> {
                    try {
                        logger.error("exportJobs: {}", exporterObject.getObjectID());
                        Thread.currentThread().setName(exporterObject.toString());
                        runningJobs.put(exporterObject.getObjectID(), new DateTime());

                        LogTaskManager.getInstance().buildNewTask(exporterObject.getObjectID(), exporterObject.toString());
                        LogTaskManager.getInstance().getTask(exporterObject.getObjectID()).setStatus(Task.Status.STARTED);

                        exporterObject.executeExport();

                        if (exporterObject.hasNewData()) {
                            logger.error("Send Mail");
                            exporterObject.sendNotification();
                        } else {
                            logger.error("Has no new Data");
                        }

                        LogTaskManager.getInstance().getTask(exporterObject.getObjectID()).setStatus(Task.Status.FINISHED);

                    } catch (Exception e) {
                        LogTaskManager.getInstance().getTask(exporterObject.getObjectID()).setStatus(Task.Status.FAILED);
                        logger.error("Export job failed for object {}", exporterObject.getObjectID(), e);
                    } finally {
                        StringBuilder finished = new StringBuilder();
                        finished.append(exporterObject.getObjectID()).append(" in ");
                        DateTime started = runningJobs.get(exporterObject.getObjectID());
                        String length = started != null
                                ? new Period(started, new DateTime()).toString(PeriodFormat.wordBased(I18n.getInstance().getLocale()))
                                : "unknown duration";
                        removeJob(exporterObject.getExportObject());
                        finished.append(length);

                        StringBuilder running = new StringBuilder();
                        runningJobs.forEach((aLong, dateTime) -> running.append(aLong).append(" - started: ").append(dateTime).append(" "));

                        logger.info("Queued Jobs: {} | Finished {} | running Jobs: {}", plannedJobs.size(), finished.toString(), running.toString());

                        checkLastJob();
                    }
                };

                FutureTask<?> ft = new FutureTask<Void>(runnable, null);

                runnables.put(exporterObject.getObjectID(), ft);
                executor.submit(ft);
            } else {
                logger.info("Still processing Job {}:{}", exporterObject.getExportObject().getName(), exporterObject.getExportObject().getID());
            }
        });
    }

    @Override
    protected void addCommands() {
        comm.addObject(commands);
    }

    @Override
    protected void handleAdditionalCommands() {
        APP_SERVICE_CLASS_NAME = "JENotifier";
        initializeThreadPool(APP_SERVICE_CLASS_NAME);
    }

    @Override
    protected void runSingle(List<Long> ids) {
        logger.info("Start Single Mode");

        for (Long id : ids) {
            JEVisObject reportObject = null;

            try {
                logger.info("Try adding Single Mode for ID " + id);
                reportObject = ds.getObject(id);
            } catch (Exception ex) {
                logger.error("Could not find Object with id: " + id);
            }

            if (reportObject != null) {
                //TODO
            }
        }
    }

    @Override
    protected void runService() {
        startCommandLoop();
        super.runService();
    }

    /**
     * Starts the command loop of this instance (needs the web service data source).
     */
    private void startCommandLoop() {
        if (!(ds instanceof JEVisDataSourceWS)) {
            logger.warn("Device commands need the web service data source, the command loop is not started");
            return;
        }
        try {
            JEVisObject service = ServiceObjects.resolve(ds, APP_SERVICE_CLASS_NAME);
            outboundDrivers = OutboundDriverRegistry.withBuiltInDrivers(new JEVisConnectionProvider(ds));
            outboundDrivers.startIdleSweeper();
            String version = Heartbeat.version(JENotifierLauncher.class);
            String host = Heartbeat.localHost();
            OutboundDriverRegistry drivers = outboundDrivers;
            commandLoop = new CommandLoop(new WsCommandClient((JEVisDataSourceWS) ds, service.getID()), drivers,
                    getThreadCount(), () -> new Heartbeat(version, host, drivers.connectionClasses()));
            commandLoop.setEnabledCheck(new java.util.function.BooleanSupplier() {
                private long checked = 0;
                private boolean enabled = true;

                @Override
                public synchronized boolean getAsBoolean() {
                    if (System.currentTimeMillis() - checked > 60_000) {
                        checked = System.currentTimeMillis();
                        enabled = checkServiceStatus(service);
                    }
                    return enabled;
                }
            });
            commandLoop.start();
            logger.info("Command loop of service object {} ({}) started, default instance: {}", service.getID(),
                    service.getName(), isDefaultInstance(service));
            Runtime.getRuntime().addShutdownHook(new Thread(this::stopCommandLoop, "JENotifier command loop shutdown"));
        } catch (Exception e) {
            logger.error("Command loop not started", e);
        }
    }

    private void stopCommandLoop() {
        if (commandLoop != null) commandLoop.stop();
        if (outboundDrivers != null) outboundDrivers.close();
    }

    /**
     * @return true if the service object is the default instance: attribute "Default" missing, without value, empty
     * or true
     */
    static boolean isDefaultInstance(JEVisObject service) {
        try {
            JEVisAttribute attribute = service.getAttribute(ATTRIBUTE_DEFAULT);
            if (attribute == null) return true;
            JEVisSample sample = attribute.getLatestSample();
            return isDefaultValue(sample != null ? sample.getValueAsString() : null);
        } catch (Exception e) {
            logger.warn("Could not read the attribute '{}' of the service, treating it as default", ATTRIBUTE_DEFAULT, e);
            return true;
        }
    }

    /** missing or empty = true, else true/1 */
    static boolean isDefaultValue(String value) {
        if (value == null || value.trim().isEmpty()) return true;
        String v = value.trim();
        return v.equalsIgnoreCase("true") || v.equals("1") || v.equals("1.0");
    }

    /** reloads the service object's "Default" attribute and checks it */
    private boolean isDefaultInstance() {
        try {
            JEVisObject service = ServiceObjects.resolve(ds, APP_SERVICE_CLASS_NAME);
            JEVisAttribute attribute = service.getAttribute(ATTRIBUTE_DEFAULT);
            if (attribute != null) ds.reloadAttribute(attribute);
            return isDefaultInstance(service);
        } catch (Exception e) {
            logger.warn("Could not resolve the service object, treating this instance as default", e);
            return true;
        }
    }

    @Override
    protected void runServiceHelp() {
        boolean connected = checkConnection();
        if (connected && !isDefaultInstance()) {
            logger.info("Not the default JENotifier instance: exports and mails are left to the default instance, "
                    + "only device commands are processed here");
            getCycleTimeFromService(APP_SERVICE_CLASS_NAME);
            sleep();
            return;
        }
        if (connected) {

            checkForTimeout();

            if (plannedJobs.isEmpty() && runningJobs.isEmpty()) {

                if (checkServiceStatus(APP_SERVICE_CLASS_NAME)) {

                    getCycleTimeFromService(APP_SERVICE_CLASS_NAME);

                    /** reload drivers and set Config context drivers **/
                    try {
                        ds.reloadObjects();

                        JEVisClass emailDriver = ds.getJEVisClass(EmailNotificationDriver._type);
                        JEVisObject jenotifierObjct = ServiceObjects.resolve(ds, APP_SERVICE_CLASS_NAME);

                        for (JEVisObject eDriverObject : jenotifierObjct.getChildren(emailDriver, true)) {
                            JEVisAttribute defaultAttribute = eDriverObject.getAttribute("Default");
                            if (defaultAttribute != null && defaultAttribute.getLatestSample() != null) {
                                if (defaultAttribute.getLatestSample().getValueAsBoolean()) {

                                    EmailNotificationDriver emailNotificationDriver = new EmailNotificationDriver();
                                    emailNotificationDriver.setNotificationDriverObject(eDriverObject);
                                    logger.debug("---------------------- user: {}", emailNotificationDriver.getUser());
                                    this.context.setDefaultEmailNotificationDriver(emailNotificationDriver);
                                }
                            }
                        }
                    } catch (Exception ex) {
                        ex.printStackTrace();
                    }


                    List<JEVisObject> reports = getAllExports();
                    executeReports(reports);
                } else {
                    logger.info("Service was disabled.");
                }
            } else {
                logger.info("Still running queue. Going to sleep again.");
            }

            if (checkServiceStatus(APP_SERVICE_CLASS_NAME)) {
                sendScheduledMails();
            }
        }

        sleep();
    }

    @Override
    protected void runComplete() {
        if (checkConnection()) {
            if (!isDefaultInstance()) {
                logger.info("Not the default JENotifier instance, no mails sent");
                return;
            }
            sendScheduledMails();
        }
    }

    /**
     * Appointment reminders (OpenJEVis #1855) and maintenance messages (#2663): sends the mails that are due, once
     * per cycle, with the default "EMail Plugin" settings. Runs independently of the export queue.
     */
    private void sendScheduledMails() {
        try {
            MailSettings mailSettings = MailSettings.findDefault(ds);
            if (mailSettings == null || !mailSettings.isValid()) {
                logger.info("No default EMail Plugin configured, appointment and maintenance mails are not sent");
                return;
            }
            MailSender mailSender = new MailSender(mailSettings);
            ScheduledMailProcessor.Result result = new ScheduledMailProcessor(ds, mailSender::send).run(new LocalDateTime());
            logger.info("Appointment and maintenance mails: {}", result);
            sendReadingRoundMails(mailSender);
            processCertificates(mailSender);
        } catch (Throwable t) {
            logger.error("Appointment and maintenance mails failed", t);
        }
    }

    /**
     * Energy certificates (BA-07, docs/ENERGY-CERTIFICATES.md): reminders before expiry and transfers to third parties
     * by mail, SFTP or HTTP.
     */
    private void processCertificates(MailSender mailSender) {
        try {
            CertificateProcessor.Result result = new CertificateProcessor(ds, new CertificateProcessor.Channels() {
                @Override
                public void mail(MailMessage message) throws Exception {
                    mailSender.send(message);
                }

                @Override
                public String sftp(String host, int port, String user, String password, String directory,
                                   String knownHostKey, String fileName, byte[] content) throws Exception {
                    return CertificateSftp.upload(host, port, user, password, directory, knownHostKey, fileName, content);
                }

                @Override
                public void http(String url, String token, String fileName, byte[] content, String contentType) throws Exception {
                    CertificateHttp.post(url, token, fileName, content, contentType);
                }
            }, webAppUrl()).run(new DateTime());
            logger.info("Energy certificates: {}", result);
        } catch (Throwable t) {
            logger.error("Energy certificates failed", t);
        }
    }

    /**
     * Reading round mails (stage E8.3, docs/WEB-API.md): order, reminder and escalation, through the web service.
     */
    private void sendReadingRoundMails(MailSender mailSender) {
        try {
            if (!(ds instanceof JEVisDataSourceWS)) {
                logger.info("Reading round mails need the web service data source, not sent");
                return;
            }
            String url = webAppUrl();
            ReadingRoundMailProcessor.Result result = new ReadingRoundMailProcessor(
                    new ReadingRoundMailProcessor.WebRoundSource((JEVisDataSourceWS) ds, url), mailSender::send, url)
                    .run(new LocalDateTime());
            logger.info("Reading round mails: {}", result);
        } catch (Throwable t) {
            logger.error("Reading round mails failed", t);
        }
    }

    /**
     * @return the optional "Web App URL" of the JENotifier service object (links in mails), null if not set
     */
    private String webAppUrl() {
        try {
            JEVisAttribute attribute = ServiceObjects.resolve(ds, APP_SERVICE_CLASS_NAME).getAttribute(ATTRIBUTE_WEB_APP_URL);
            if (attribute == null) return null;
            ds.reloadAttribute(attribute);
            JEVisSample sample = attribute.getLatestSample();
            String value = sample != null ? sample.getValueAsString() : null;
            return value != null && !value.trim().isEmpty() ? value.trim() : null;
        } catch (Exception e) {
            logger.warn("Could not read the attribute '{}' of the service", ATTRIBUTE_WEB_APP_URL, e);
            return null;
        }
    }

    private List<JEVisObject> getAllExports() {
        List<JEVisObject> filteredObjects = new ArrayList<>();
        try {
            JEVisClass exportClass = ds.getJEVisClass(Export.CLASS_NAME);
            List<JEVisObject> reportObjects = ds.getObjects(exportClass, true);

            reportObjects.forEach(jeVisObject -> {
                if (isEnabled(jeVisObject)) {
                    filteredObjects.add(jeVisObject);
                    if (!plannedJobs.containsKey(jeVisObject.getID())) {
                        plannedJobs.put(jeVisObject.getID(), new DateTime());
                    }
                }
            });
        } catch (JEVisException e) {
            e.printStackTrace();
        }

        return filteredObjects;
    }
}