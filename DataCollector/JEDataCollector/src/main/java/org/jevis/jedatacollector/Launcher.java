/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDataCollector.
 * <p>
 * JEDataCollector is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEDataCollector is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDataCollector. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDataCollector is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedatacollector;

import org.jevis.commons.cli.ServiceObjects;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.cli.AbstractCliApp;
import org.jevis.commons.database.SampleHandler;
import org.jevis.commons.driver.DataCollectorTypes;
import org.jevis.commons.driver.DataSource;
import org.jevis.commons.driver.DataSourceFactory;
import org.jevis.commons.driver.ParserFactory;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.task.LogTaskManager;
import org.jevis.commons.task.Task;
import org.jevis.commons.task.TaskPrinter;
import org.jevis.jedatacollector.vpn.*;
import org.jevis.mqtt.MqttDataSource;
import org.joda.time.DateTime;
import org.joda.time.Period;
import org.joda.time.format.PeriodFormat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;

/**
 * @author broder
 * @author ai
 */
public class Launcher extends AbstractCliApp {

    private static final String APP_INFO = "JEDataCollector";
    public static String KEY = "process-id";
    private static final Logger logger = LogManager.getLogger(Launcher.class);
    private final Command commands = new Command();
    private boolean firstRun = true;
    private final SampleHandler sampleHandler = new SampleHandler();
    private final ConcurrentHashMap<Long, DateTime> lastRunTimes = new ConcurrentHashMap<>();
    private final Set<Long> missingDriverWarned = ConcurrentHashMap.newKeySet();
    private static final String MAX_VPN_SESSIONS = "Max VPN Sessions";
    private static final String VPN_ALERT_REMINDER_INTERVAL = "VPN Alert Reminder Interval";
    private VpnSessionManager vpnManager;

    /**
     * @param args the command line arguments
     */
    public static void main(String[] args) {

        logger.info("-------Start JEDataCollector-------");
        Launcher app = new Launcher(args, APP_INFO);
        app.execute();
    }

    public Launcher(String[] args, String appname) {
        super(args, appname);
    }

    /**
     * Run all datasources in Threads. The maximum number of threads is defined
     * in the JEVis System. There is only one thread per data source.
     * <p>
     *
     * @param dataSources
     */
    private void executeDataSources(List<JEVisObject> dataSources) {

        logger.info("Number of Requests: {}", dataSources.size());
        setServiceStatus(APP_SERVICE_CLASS_NAME, 2L);

        dataSources.forEach(object -> {
            if (!runningJobs.containsKey(object.getID())) {
                Runnable runnable = () -> {
                    try {
                        Thread.currentThread().setName(object.getID().toString());
                        Long id = object.getID();
                        DataSource dataSource = DataSourceFactory.getDataSource(object);

                        boolean dueForRun = !lastRunTimes.containsKey(id);
                        DateTime nextRun = null;
                        Long cycleTime = null;

                        if (!dueForRun) {
                            cycleTime = dataSource.getCycleTime(object);
                            nextRun = lastRunTimes.get(id).plusMillis(cycleTime.intValue());
                            dueForRun = !DateTime.now().isBefore(nextRun);
                        }

                        if (dueForRun) {
                            logger.info("DataSource {}:{} is ready.", object.getName(), id);
                            Boolean manualTrigger = sampleHandler.getLastSample(object, DataCollectorTypes.DataSource.MANUAL_TRIGGER, false);
                            runDataSource(object, dataSource, true, false);
                            /* a trigger set while the source was due anyway is used up by this run */
                            if (Boolean.TRUE.equals(manualTrigger)) resetManualTrigger(object);
                        } else {
                            logger.info("DataSource {}:{} is not ready. Next run at: {}", object.getName(), id, nextRun);
                            if (plannedJobs.containsKey(id)) {
                                Boolean manualTrigger = sampleHandler.getLastSample(object, DataCollectorTypes.DataSource.MANUAL_TRIGGER, false);
                                if (manualTrigger) {
                                    logger.info("DataSource {}:{} has active manual trigger.", object.getName(), id);
                                    /* an extra run: the regular cycle keeps its time (lastRunTimes stays) */
                                    runDataSource(object, dataSource, true, true);
                                    resetManualTrigger(object);
                                } else {
                                    removeJob(object);
                                }
                            } else {
                                removeJob(object);
                            }
                        }
                    } catch (Exception e) {
                        logger.error("Unexpected exception in {}:{}", object.getName(), object.getID(), e);
                        removeJob(object);
                    }
                };

                FutureTask<?> ft = new FutureTask<Void>(runnable, null);
                runnables.put(object.getID(), ft);
                executor.submit(ft);
            } else {
                logger.info("Still processing DataSource {}:{}", object.getName(), object.getID());
            }
        });

        logger.info("---------------------finish------------------------");

    }

    /**
     * Writes "Manual Trigger" = false after a run, so the trigger does not start the source again in the next cycle.
     */
    private void resetManualTrigger(JEVisObject object) {
        try {
            JEVisAttribute attribute = object.getAttribute(DataCollectorTypes.DataSource.MANUAL_TRIGGER);
            JEVisSample sample = attribute.buildSample(DateTime.now(), false);
            sample.commit();
        } catch (Exception e) {
            logger.error("Could not disable manual trigger for datasource {}:{}", object.getName(), object.getID());
            removeJob(object);
        }
    }

    /**
     * @param manual true for a run started by "Manual Trigger" before the source was due: it does not move the
     *               regular schedule, the next regular run stays last regular run + cycle time
     */
    private void runDataSource(JEVisObject object, DataSource dataSource, boolean finish, boolean manual) {
        boolean success = false;
        String errorMessage = "";
        VpnSessionManager.Lease vpnLease = VpnSessionManager.Lease.NONE;
        try {
            runningJobs.put(object.getID(), new DateTime());
            LogTaskManager.getInstance().buildNewTask(object.getID(), object.getName());

            logger.info("----------------Execute DataSource " + object.getName() + "-----------------");
            LogTaskManager.getInstance().getTask(object.getID()).setStatus(Task.Status.STARTED);

            vpnLease = vpnManager.acquire(object);
            dataSource.initialize(object);
            LogTaskManager.getInstance().getTask(object.getID()).setStatus(Task.Status.RUNNING);
            dataSource.run();
            success = true;
        } catch (Throwable e) {
            try {
                LogTaskManager.getInstance().getTask(object.getID()).setStatus(Task.Status.FAILED);
            } catch (Exception ignore) {}
            logger.error("Error in job {}:{}", object.getName(), object.getID(), e);
            String msg = e.getClass().getSimpleName();
            if (msg.isEmpty()) msg = e.getClass().getName();
            if (e.getMessage() != null && !e.getMessage().isEmpty()) {
                String firstLine = e.getMessage().split("\n")[0].trim();
                if (!firstLine.isEmpty()) msg += ": " + firstLine;
            }
            errorMessage = msg.length() > 200 ? msg.substring(0, 200) : msg;

        } finally {
            vpnLease.close();
            try {
                LogTaskManager.getInstance().getTask(object.getID()).setStatus(success ? Task.Status.FINISHED : Task.Status.FAILED);
            } catch (Exception e) {
                logger.warn("Could not update task status for data source {}:{}", object.getName(), object.getID(), e);
            }

            DateTime regularBase = manual ? lastRunTimes.get(object.getID()) : null;
            if (finish) {
                DateTime nextRun = null;
                if (regularBase != null) {
                    try {
                        nextRun = regularBase.plusMillis(dataSource.getCycleTime(object).intValue());
                    } catch (Exception e) {
                        logger.warn("Could not compute the next regular run of {}:{}", object.getName(), object.getID(), e);
                    }
                }
                dataSource.finishCurrentRun(object, success, errorMessage, nextRun);
            }
            if (regularBase == null) lastRunTimes.put(object.getID(), DateTime.now());

            StringBuilder finished = new StringBuilder();
            finished.append(object.getID()).append(" in ");
            String length = new Period(runningJobs.get(object.getID()), new DateTime()).toString(PeriodFormat.wordBased(I18n.getInstance().getLocale()));
            removeJob(object);
            finished.append(length);

            StringBuilder running = new StringBuilder();
            runningJobs.forEach((aLong, dateTime) -> running.append(aLong));

            logger.info("Queued Jobs: {} | Finished {} | running Jobs: {}", plannedJobs.size(), finished.length(), running.length());

            checkLastJob();
        }
    }

    @Override
    protected void addCommands() {
        comm.addObject(commands);
    }

    @Override
    protected void handleAdditionalCommands() {
        APP_SERVICE_CLASS_NAME = "JEDataCollector";
        initializeThreadPool(APP_SERVICE_CLASS_NAME);
        DataSourceFactory.setDataSourceClasses(BuiltInDrivers.dataSources());
        ParserFactory.setParserClasses(BuiltInDrivers.parsers());
        logger.info("Data source drivers: {}", BuiltInDrivers.dataSources().keySet());
        logger.info("Parser drivers: {}", BuiltInDrivers.parsers().keySet());
        initializeVpn();
    }

    private void initializeVpn() {
        JEVisObject serviceObject = null;
        try {
            serviceObject = ServiceObjects.resolve(ds, APP_SERVICE_CLASS_NAME);
        } catch (Exception e) {
            logger.error("Could not load service object for VPN settings", e);
        }

        long maxSessions = 0;
        long reminderInterval = 14400;
        if (serviceObject != null) {
            maxSessions = sampleHandler.getLastSample(serviceObject, MAX_VPN_SESSIONS, 0L);
            reminderInterval = sampleHandler.getLastSample(serviceObject, VPN_ALERT_REMINDER_INTERVAL, reminderInterval);
        }

        ThrottlingAlertNotifier notifier = new ThrottlingAlertNotifier(new EmailVpnAlertSender(ds, serviceObject), reminderInterval * 1000);
        vpnManager = new VpnSessionManager(new OpenVpnBackend(), notifier, new VpnStatusWriter(), (int) maxSessions);
        vpnManager.start();
        Runtime.getRuntime().addShutdownHook(new Thread(vpnManager::shutdown, "vpn-shutdown-hook"));
    }

    @Override
    protected void runSingle(List<Long> ids) {
        logger.info("Start Single Mode");

        if (!firstRun) {
            try {
                ds.clearCache();
                ds.preload();
            } catch (JEVisException e) {
                logger.error(e);
            }
        } else firstRun = false;

        for (Long id : ids) {
            try {
                logger.info("Try adding Single Mode for ID " + id);
                JEVisObject dataSourceObject = ds.getObject(id);
                DataSource dataSource = DataSourceFactory.getDataSource(dataSourceObject);
                try (VpnSessionManager.Lease ignored = vpnManager.acquire(dataSourceObject)) {
                    dataSource.initialize(dataSourceObject);
                    dataSource.run();
                }
            } catch (Exception ex) {
                logger.error("Error while loading DataSource", ex);
            }
        }
        /* a single run keeps no standing MQTT connection (the broker keeps the persistent session) */
        MqttDataSource.retainOnly(Collections.emptySet());
    }


    @Override
    protected void runServiceHelp() {

        if (checkConnection()) {

            checkForTimeout();

            if (plannedJobs.isEmpty() && runningJobs.isEmpty()) {
                TaskPrinter.printJobStatus(LogTaskManager.getInstance());
                getCycleTimeFromService(APP_SERVICE_CLASS_NAME);

                if (checkServiceStatus(APP_SERVICE_CLASS_NAME)) {
                    List<JEVisObject> dataSources = getEnabledDataSources(ds);
                    this.executeDataSources(dataSources);
                } else {
                    logger.info("Service is disabled.");
                }
            } else {
                logger.info("Still running queue. Going to sleep again.");
            }
        }

        sleep();
    }

    @Override
    protected void runComplete() {
        logger.info("Start Complete Mode");
        List<JEVisObject> dataSources = new ArrayList<JEVisObject>();
        dataSources = getEnabledDataSources(ds);
        executeDataSources(dataSources);
    }


    private List<JEVisObject> getEnabledDataSources(JEVisDataSource client) {
        List<JEVisObject> enabledDataSources = new ArrayList<JEVisObject>();
        try {
            SampleHandler sampleHandler = new SampleHandler();
            JEVisClass dataSourceClass = client.getJEVisClass(DataCollectorTypes.DataSource.NAME);
            DateTime start = new DateTime();
            ds.reloadObjects();
            logger.info("Reloaded objects in {}", new Period(new DateTime().getMillis() - start.getMillis()).toString(PeriodFormat.wordBased(I18n.getInstance().getLocale())));
            List<JEVisObject> allDataSources = ds.getObjects(dataSourceClass, true);
            Set<Long> enabledIds = new HashSet<>();
            boolean complete = true;
            for (JEVisObject dataSource : allDataSources) {
                try {
                    ds.reloadAttribute(dataSource);
                    Boolean enabled = sampleHandler.getLastSample(dataSource, DataCollectorTypes.DataSource.ENABLE, false);
                    Boolean manualTrigger = sampleHandler.getLastSample(dataSource, DataCollectorTypes.DataSource.MANUAL_TRIGGER, false);
                    if (!(enabled || manualTrigger)) {
                        continue;
                    }
                    enabledIds.add(dataSource.getID());
                    if (!DataSourceFactory.containDataSource(dataSource)) {
                        if (missingDriverWarned.add(dataSource.getID())) {
                            logger.warn("No driver for data source {} ({}) of class {}", dataSource.getName(), dataSource.getID(), dataSource.getJEVisClassName());
                        }
                    } else if (!plannedJobs.containsKey(dataSource.getID())) {
                        enabledDataSources.add(dataSource);
                        plannedJobs.put(dataSource.getID(), new DateTime());
                    }
                } catch (Exception ex) {
                    complete = false;
                    logger.error("DataSource failed while checking enabled status:", ex);
                }
            }
            /* standing MQTT connections of sources that are disabled or gone are closed */
            if (complete) MqttDataSource.retainOnly(enabledIds);
        } catch (JEVisException ex) {
            logger.error(ex);
        }

        Collections.shuffle(enabledDataSources);

        return VpnSessionManager.groupByVpn(enabledDataSources);
    }


}