/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDataProcessor.
 * <p>
 * JEDataProcessor is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEDataProcessor is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDataProcessor. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDataProcessor is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedataprocessor;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisObject;
import org.jevis.commons.cli.AbstractCliApp;
import org.jevis.commons.database.ObjectHandler;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.dataprocessing.ForecastDataObject;
import org.jevis.commons.dataprocessing.MathDataObject;
import org.jevis.commons.dataprocessing.merge.SeriesMergeDefinition;
import org.jevis.commons.dataprocessing.merge.SeriesMergeJob;
import org.jevis.commons.dataprocessing.processor.workflow.ProcessManager;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.task.LogTaskManager;
import org.jevis.commons.task.Task;
import org.jevis.commons.task.TaskPrinter;
import org.jevis.commons.utils.CommonMethods;
import org.joda.time.DateTime;
import org.joda.time.Period;
import org.joda.time.format.PeriodFormat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;

/**
 * Entry point and service shell for the JEDataProcessor background service.
 *
 * <p>The service supports three execution modes (controlled by command-line
 * flags parsed by {@link AbstractCliApp}):</p>
 * <ul>
 *   <li><strong>SINGLE</strong> — processes one or more specific object IDs
 *       passed on the command line and then exits.</li>
 *   <li><strong>SERVICE</strong> — runs as a long-lived daemon; on each cycle
 *       it loads all enabled CleanData / ForecastData / MathData objects and
 *       submits them to a thread-pool executor, then sleeps until the next
 *       cycle.</li>
 *   <li><strong>COMPLETE</strong> — iterates over all enabled objects once in
 *       sequence (no thread pool) and exits.</li>
 * </ul>
 *
 * <p>Submitted jobs are tracked in the inherited {@code runnables} map ({@code putIfAbsent} keeps one task per
 * object); {@code runningJobs} holds the jobs that have started, with their start time for the time limit.</p>
 */
public class Launcher extends AbstractCliApp {

    private static final Logger logger = LogManager.getLogger(Launcher.class);
    private static final String APP_INFO = "JEDataProcessor";
    public static String KEY = "process-id";
    private final Command commands = new Command();
    private int processingSize = 50000;

    private Launcher(String[] args, String appname) {
        super(args, appname);
    }

    public static void main(String[] args) {

        logger.info("-------Start JEDataProcessor-------");
        System.setProperty("user.timezone", "UTC");
        Launcher app = new Launcher(args, APP_INFO);
        app.execute();
    }

    private void executeProcesses(List<JEVisObject> processes) {

        logger.info("{} cleaning task found starting", processes.size());
        setServiceStatus(APP_SERVICE_CLASS_NAME, 2L);

        processes.forEach(currentCleanDataObject -> {
            // one task per object; the time limit (checkForTimeout) counts from the actual start in the worker,
            // not from submission, so jobs waiting in the queue are not cancelled before they ran
            if (!runnables.containsKey(currentCleanDataObject.getID())) {
                Runnable runnable = () -> {
                    runningJobs.put(currentCleanDataObject.getID(), new DateTime());
                    try {
                        Thread.currentThread().setName(currentCleanDataObject.getName() + ":" + currentCleanDataObject.getID().toString());

                        ProcessManager currentProcess = null;
                        try {
                            LogTaskManager.getInstance().buildNewTask(currentCleanDataObject.getID(), currentCleanDataObject.getName());
                            LogTaskManager.getInstance().getTask(currentCleanDataObject.getID()).setStatus(Task.Status.STARTED);

                            ds.reloadAttribute(currentCleanDataObject);
                            if (SeriesMergeJob.isMerge(currentCleanDataObject)) {
                                /* R07: merged series of a meter, its output row's clean data follow as usual */
                                new SeriesMergeJob(currentCleanDataObject).run();
                            } else {
                                currentProcess = new ProcessManager(currentCleanDataObject, new ObjectHandler(ds), processingSize);
                                currentProcess.start();
                            }
                            LogTaskManager.getInstance().getTask(currentCleanDataObject.getID()).setStatus(Task.Status.FINISHED);
                        } catch (Exception ex) {
                            logger.debug("Error in job {}:{}", currentCleanDataObject.getName(), currentCleanDataObject.getID(), ex);
                            if (currentProcess != null) currentProcess.setFinished(true);
                            LogTaskManager.getInstance().getTask(currentCleanDataObject.getID()).setStatus(Task.Status.FAILED);
                        }
                    } catch (Exception e) {
                        LogTaskManager.getInstance().getTask(currentCleanDataObject.getID()).setStatus(Task.Status.FAILED);

                        logger.error("Failed Job: {}:{}", currentCleanDataObject.getName(), currentCleanDataObject.getID(), e);

                    } finally {
                        StringBuilder finished = new StringBuilder();
                        finished.append(currentCleanDataObject.getID()).append(" in ");
                        DateTime started = runningJobs.get(currentCleanDataObject.getID());
                        String length = started != null
                                ? new Period(started, new DateTime()).toString(PeriodFormat.wordBased(I18n.getInstance().getLocale()))
                                : "unknown duration";
                        removeJob(currentCleanDataObject);
                        finished.append(length);

                        StringBuilder running = new StringBuilder();
                        runningJobs.forEach((aLong, dateTime) -> running.append(aLong).append(" - started: ").append(dateTime).append(" "));

                        logger.debug("Queued Jobs: {} | Finished {} | running Jobs: {}", plannedJobs.size(), finished.toString(), running.toString());

                        checkLastJob();
                    }
                };

                FutureTask<?> ft = new FutureTask<Void>(runnable, null);

                if (runnables.putIfAbsent(currentCleanDataObject.getID(), ft) == null) {
                    executor.submit(ft);
                }
            } else {
                logger.info("Still processing Job {}:{}", currentCleanDataObject.getName(), currentCleanDataObject.getID());
            }
        });
    }

    @Override
    protected void addCommands() {
        comm.addObject(commands);
    }

    @Override
    protected void handleAdditionalCommands() {
        APP_SERVICE_CLASS_NAME = "JEDataProcessor";
        initializeThreadPool(APP_SERVICE_CLASS_NAME);
        setMaxThreadTime(1800000L);
    }

    @Override
    protected void runSingle(List<Long> ids) {
        if (checkConnection()) {
            for (Long l : ids) {
                try {
                    JEVisObject object = ds.getObject(l);
                    if (SeriesMergeJob.isMerge(object)) {
                        new SeriesMergeJob(object).run();
                        continue;
                    }
                    ProcessManager currentProcess = new ProcessManager(object, new ObjectHandler(ds), CommonMethods.getProcessingSizeFromService(ds, APP_SERVICE_CLASS_NAME));
                    currentProcess.start();
                } catch (Exception e) {
                    logger.error("Error in process of object {}", l, e);
                }
            }
        }
    }

    @Override
    protected void runServiceHelp() {

        if (checkConnection()) {

            checkForTimeout();

            if (plannedJobs.isEmpty() && runningJobs.isEmpty()) {
                TaskPrinter.printJobStatus(LogTaskManager.getInstance());

                getCycleTimeFromService(APP_SERVICE_CLASS_NAME);
                this.processingSize = CommonMethods.getProcessingSizeFromService(ds, APP_SERVICE_CLASS_NAME);

                if (checkServiceStatus(APP_SERVICE_CLASS_NAME)) {
                    try {
                        List<JEVisObject> enabledCleanDataObjects = getAllCleaningObjects();

                        executeProcesses(enabledCleanDataObjects);
                    } catch (Exception e) {
                        logger.error("Could not get cleaning objects. ", e);
                    }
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
        while (checkConnection()) {
            List<JEVisObject> enabledCleanDataObjects = new ArrayList<>();
            try {
                enabledCleanDataObjects = getAllCleaningObjects();
            } catch (Exception e) {
                logger.error("Could not get enabled clean data objects. ", e);
            }
            for (JEVisObject jeVisObject : enabledCleanDataObjects) {
                try {
                    if (SeriesMergeJob.isMerge(jeVisObject)) {
                        new SeriesMergeJob(jeVisObject).run();
                        continue;
                    }
                    ProcessManager currentProcess = new ProcessManager(jeVisObject, new ObjectHandler(ds), CommonMethods.getProcessingSizeFromService(ds, APP_SERVICE_CLASS_NAME));
                    currentProcess.start();
                } catch (Exception e) {
                    logger.error("Error in process of object {}", jeVisObject.getID(), e);
                }
            }
        }
    }

    private List<JEVisObject> getAllCleaningObjects() throws Exception {
        JEVisClass cleanDataClass;
        JEVisClass forecastDataClass;
        JEVisClass mathDataClass;
        List<JEVisObject> cleanDataObjects;
        List<JEVisObject> forecastDataObjects;
        List<JEVisObject> mathDataObjects;
        List<JEVisObject> filteredObjects = new ArrayList<>();

        try {
            DateTime start = new DateTime();
            ds.reloadObjects();
            logger.info("Reloaded objects in {}", new Period(new DateTime().getMillis() - start.getMillis()).toString(PeriodFormat.wordBased(I18n.getInstance().getLocale())));
            cleanDataClass = ds.getJEVisClass(CleanDataObject.CLASS_NAME);
            cleanDataObjects = ds.getObjects(cleanDataClass, false);
            logger.info("Total amount of Clean Data Objects: {}", cleanDataObjects.size());
            forecastDataClass = ds.getJEVisClass(ForecastDataObject.CLASS_NAME);
            forecastDataObjects = ds.getObjects(forecastDataClass, false);
            logger.info("Total amount of Forecast Data Objects: {}", forecastDataObjects.size());
            mathDataClass = ds.getJEVisClass(MathDataObject.CLASS_NAME);
            mathDataObjects = ds.getObjects(mathDataClass, false);
            logger.info("Total amount of Math Data Objects: {}", mathDataObjects.size());

            for (JEVisObject jeVisObject : cleanDataObjects) {
                if (isEnabled(jeVisObject)) {
                    if (!plannedJobs.containsKey(jeVisObject.getID())) {
                        filteredObjects.add(jeVisObject);
                        plannedJobs.put(jeVisObject.getID(), new DateTime());
                    }
                }
            }
            for (JEVisObject forecastDataObject : forecastDataObjects) {
                if (isEnabled(forecastDataObject)) {
                    if (!plannedJobs.containsKey(forecastDataObject.getID())) {
                        filteredObjects.add(forecastDataObject);
                        plannedJobs.put(forecastDataObject.getID(), new DateTime());
                    }
                }
            }
            for (JEVisObject object : mathDataObjects) {
                if (isEnabled(object)) {
                    if (!plannedJobs.containsKey(object.getID())) {
                        filteredObjects.add(object);
                        plannedJobs.put(object.getID(), new DateTime());
                    }
                }
            }

            /* R07 merged series (class missing on servers without the update) */
            List<JEVisObject> mergeObjects = new ArrayList<>();
            try {
                JEVisClass mergeClass = ds.getJEVisClass(SeriesMergeDefinition.CLASS_NAME);
                if (mergeClass != null) mergeObjects = ds.getObjects(mergeClass, false);
            } catch (Exception e) {
                logger.debug("No class {}", SeriesMergeDefinition.CLASS_NAME, e);
            }
            for (JEVisObject object : mergeObjects) {
                if (isEnabled(object) && !plannedJobs.containsKey(object.getID())) {
                    filteredObjects.add(object);
                    plannedJobs.put(object.getID(), new DateTime());
                }
            }

            logger.info("Amount of enabled Clean Data Objects: {}, enabled Forecast Data Objects: {}, enabled Math Data Objects: {}", cleanDataObjects.size(), forecastDataObjects.size(), mathDataObjects.size());
        } catch (Exception ex) {
            throw new Exception("Process classes missing", ex);
        }
        logger.info("{} objects found for cleaning", filteredObjects.size());

        return filteredObjects;
    }
}