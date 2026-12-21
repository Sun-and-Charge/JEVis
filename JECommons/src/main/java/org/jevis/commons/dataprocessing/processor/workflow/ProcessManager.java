/**
 * Copyright (C) JEVis contributors
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.dataprocessing.processor.workflow;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisObject;
import org.jevis.commons.database.ObjectHandler;
import org.jevis.commons.dataprocessing.CleanDataObject;
import org.jevis.commons.dataprocessing.ForecastDataObject;
import org.jevis.commons.dataprocessing.MathDataObject;
import org.jevis.commons.dataprocessing.processor.delta.DeltaStep;
import org.jevis.commons.dataprocessing.processor.limits.LimitsStep;
import org.jevis.commons.dataprocessing.processor.preparation.PrepareForecast;
import org.jevis.commons.dataprocessing.processor.preparation.PrepareMath;
import org.jevis.commons.dataprocessing.processor.preparation.PrepareStep;
import org.jevis.commons.dataprocessing.processor.steps.*;
import org.jevis.commons.utils.CommonMethods;
import org.joda.time.DateTime;

import java.util.ArrayList;
import java.util.List;

/**
 * Orchestrates a single data-processing run for one JEVis object.
 *
 * <p>A {@code ProcessManager} is instantiated per object, determines the
 * {@link ProcessingType} (CLEAN / FORECAST / MATH) from the object's JEVis
 * class, builds the appropriate {@link ProcessStep} pipeline, and calls
 * {@link #start()} to execute it.</p>
 *
 * <p>For CLEAN objects the pipeline loops (via {@code do…while (!isFinished)})
 * to process data in {@code processingSize}-bounded batches.  For FORECAST and
 * MATH objects the loop continues while the domain object reports
 * {@code isReady()}.</p>
 *
 * <p>Between batches all transient state is cleared via
 * {@link #clearResourceManagerState()} so the next iteration starts fresh.</p>
 */
public class ProcessManager {

    private static final Logger logger = LogManager.getLogger(ProcessManager.class);
    private static final int MAX_REPROCESS_ITERATIONS = 100_000;
    /**
     * A forecast that is far behind catches up one cycle per run; after this time the job ends and continues in the
     * next service cycle, so it never reaches the service's thread time limit (30 min), where it would be cancelled.
     */
    static final long DEFAULT_FORECAST_TIME_BUDGET = 10 * 60 * 1000L;
    private long forecastTimeBudgetMillis = DEFAULT_FORECAST_TIME_BUDGET;
    private final ResourceManager resourceManager;
    private final ObjectHandler objectHandler;
    private final int processingSize;
    private String name;
    private Long id;
    private List<ProcessStep> processSteps = new ArrayList<>();
    /**
     * Discriminates which pipeline this manager runs.
     */
    private ProcessingType processingType = ProcessingType.CLEAN;
    private boolean isFinished = false;

    /**
     * Creates a new manager for {@code cleanObject}.
     *
     * @param cleanObject    the JEVis object to process (CleanData, ForecastData, or MathData)
     * @param objectHandler  helper for loading related objects from the data source
     * @param processingSize maximum number of intervals to process per batch
     */
    public ProcessManager(JEVisObject cleanObject, ObjectHandler objectHandler, int processingSize) {
        this.resourceManager = new ResourceManager();

        this.name = cleanObject.getName();
        this.id = cleanObject.getID();
        this.objectHandler = objectHandler;
        this.processingSize = processingSize;

        JEVisClass cleanDataClass;
        JEVisClass forecastDataClass;
        JEVisClass mathDataClass;
        try {
            cleanDataClass = cleanObject.getDataSource().getJEVisClass(CleanDataObject.CLASS_NAME);
            forecastDataClass = cleanObject.getDataSource().getJEVisClass(ForecastDataObject.CLASS_NAME);
            mathDataClass = cleanObject.getDataSource().getJEVisClass(MathDataObject.CLASS_NAME);
            resourceManager.setTimeZone(CommonMethods.getTimeZone(cleanObject));

            if (cleanObject.getJEVisClass().equals(cleanDataClass)) {
                this.resourceManager.setCleanDataObject(new CleanDataObject(cleanObject, objectHandler));
                this.resourceManager.getCleanDataObject().setProcessingSize(processingSize);
                processSteps.clear();
                addDefaultSteps();
            } else if (cleanObject.getJEVisClass().equals(forecastDataClass)) {
                this.resourceManager.setForecastDataObject(new ForecastDataObject(cleanObject, objectHandler));
                this.resourceManager.getForecastDataObject().setProcessingSize(processingSize);
                this.name = resourceManager.getForecastDataObject().getForecastDataObject().getName();
                this.id = resourceManager.getForecastDataObject().getForecastDataObject().getID();
                processSteps.clear();
                addForecastSteps();
                processingType = ProcessingType.FORECAST;
                resourceManager.setProcessingType(ProcessingType.FORECAST);
            } else if (cleanObject.getJEVisClass().equals(mathDataClass)) {
                this.resourceManager.setMathDataObject(new MathDataObject(cleanObject, objectHandler));
                this.resourceManager.getMathDataObject().setProcessingSize(processingSize);
                this.name = this.resourceManager.getMathDataObject().getMathDataObject().getName();
                this.id = this.resourceManager.getMathDataObject().getMathDataObject().getID();
                processSteps.clear();
                addMathSteps();
                processingType = ProcessingType.MATH;
                resourceManager.setProcessingType(ProcessingType.MATH);
            } else {
                this.resourceManager.setCleanDataObject(new CleanDataObject(cleanObject, objectHandler));
                this.resourceManager.getCleanDataObject().setProcessingSize(processingSize);
                processSteps.clear();
                addDefaultSteps();
            }
        } catch (Exception e) {
            logger.error("Could not determine object", e);
        }
    }

    private void addDefaultSteps() {

        ProcessStep preparation = new PrepareStep(this);
        processSteps.add(preparation);

        /* counter readings of a day or longer, or irregular ones ("reading rows", R12): the reading split replaces
           period alignment, gap filling, differential and aggregation alignment; other rows are unchanged */
        ProcessStep readingSplitStep = new ReadingSplitStep();
        processSteps.add(readingSplitStep);

        ProcessStep alignmentStep = ReadingSplitStep.unlessReadingSplit(new PeriodAlignmentStep());
        processSteps.add(alignmentStep);

        ProcessStep gapStep = ReadingSplitStep.unlessReadingSplit(new FillGapStep());
        processSteps.add(gapStep);

        ProcessStep diffStep = ReadingSplitStep.unlessReadingSplit(new DifferentialStep());
        processSteps.add(diffStep);

        ProcessStep multiStep = new ScalingStep();
        processSteps.add(multiStep);

        ProcessStep aggregationAlignmentStep = ReadingSplitStep.unlessReadingSplit(new AggregationAlignmentStep());
        processSteps.add(aggregationAlignmentStep);

        ProcessStep limitsStep = new LimitsStep();
        processSteps.add(limitsStep);

        ProcessStep deltaStep = new DeltaStep();
        processSteps.add(deltaStep);

        ProcessStep importStep = new ImportStep();
        processSteps.add(importStep);
    }

    private void addForecastSteps() {

        ProcessStep preparation = new PrepareForecast();
        processSteps.add(preparation);

        ProcessStep forecast = new ForecastStep();
        processSteps.add(forecast);

        ProcessStep importStep = new ImportStep();
        processSteps.add(importStep);
    }

    private void addMathSteps() {

        ProcessStep preparation = new PrepareMath();
        processSteps.add(preparation);

        ProcessStep math = new MathStep();
        processSteps.add(math);

        ProcessStep importStep = new ImportStep();
        processSteps.add(importStep);
    }

    public void setProcessSteps(List<ProcessStep> processSteps) {
        this.processSteps = processSteps;
    }

    /**
     * Runs the full processing pipeline for the configured object.
     *
     * <p>CLEAN objects are processed in batches until {@link #isFinished} is
     * {@code true}.  FORECAST and MATH objects loop while the domain object
     * reports {@code isReady()}.</p>
     *
     * @throws Exception if any pipeline step throws an unrecoverable error
     */
    public void start() throws Exception {
        if (processingType == ProcessingType.CLEAN) {
            do {
                logger.info("[{}:{}] Starting Process", resourceManager.getCleanDataObject().getCleanObject().getName(), resourceManager.getID());

                if (resourceManager.getCleanDataObject().checkConfig()) {
                    reRun();
                } else setFinished(true);

                logger.info("[{}:{}] Finished", resourceManager.getCleanDataObject().getCleanObject().getName(), resourceManager.getID());

                reinitializeCleanData();
            } while (!isFinished);
        } else if (processingType == ProcessingType.FORECAST) {
            ForecastDataObject fdo = resourceManager.getForecastDataObject();
            JEVisObject fObj = fdo.getForecastDataObject();
            logger.info("[{}:{}] Starting Process", fObj.getName(), fObj.getID());

            Long cycleTime = fdo.getCycleTime(fObj);
            if (cycleTime == null || cycleTime <= 0) {
                logger.warn("[{}:{}] Forecast cycle time invalid ({}); skipping run to prevent infinite loop",
                        fObj.getName(), fObj.getID(), cycleTime);
            } else {
                if (!fdo.keepsValues() && fdo.jumpToLatestRun(fObj) != null) {
                    reinitializeForecastData();
                    fdo = resourceManager.getForecastDataObject();
                    fObj = fdo.getForecastDataObject();
                }
                int safety = 0;
                long loopStart = System.currentTimeMillis();
                while (fdo.isReady(fObj)) {
                    if (++safety > MAX_REPROCESS_ITERATIONS) {
                        logger.error("[{}:{}] Forecast loop hit safety cap of {} iterations; aborting",
                                fObj.getName(), fObj.getID(), MAX_REPROCESS_ITERATIONS);
                        break;
                    }
                    String stop = forecastStopReason(Thread.currentThread().isInterrupted(), loopStart,
                            System.currentTimeMillis(), forecastTimeBudgetMillis);
                    if (stop != null) {
                        logger.warn("[{}:{}] Forecast stopped after {} runs ({}); it continues from 'Last Run' {} in the next cycle",
                                fObj.getName(), fObj.getID(), safety - 1, stop, fdo.getLastRun(fObj));
                        break;
                    }
                    DateTime before = fdo.getLastRun(fObj);
                    reRun();
                    fdo.finishCurrentRun(fObj);
                    DateTime after = fdo.getLastRun(fObj);
                    if (after == null || !after.isAfter(before)) {
                        logger.error("[{}:{}] Forecast 'Last Run' did not advance ({} -> {}); aborting to prevent infinite loop",
                                fObj.getName(), fObj.getID(), before, after);
                        break;
                    }

                    reinitializeForecastData();
                    fdo = resourceManager.getForecastDataObject();
                    fObj = fdo.getForecastDataObject();
                }
            }

            logger.info("[{}:{}] Finished", fObj.getName(), fObj.getID());
        } else if (processingType == ProcessingType.MATH) {
            MathDataObject mdo = resourceManager.getMathDataObject();
            JEVisObject mObj = mdo.getMathDataObject();
            logger.info("[{}:{}] Starting Process", mObj.getName(), mObj.getID());

            DateTime initialLastRun = mdo.getLastRun(mObj);
            DateTime initialNextRun = mdo.getNextRun();
            if (initialNextRun == null || !initialNextRun.isAfter(initialLastRun)) {
                logger.warn("[{}:{}] Math next run ({}) does not advance past last run ({}); skipping run to prevent infinite loop",
                        mObj.getName(), mObj.getID(), initialNextRun, initialLastRun);
            } else {
                int safety = 0;
                long loopStart = System.currentTimeMillis();
                while (mdo.isReady()) {
                    if (++safety > MAX_REPROCESS_ITERATIONS) {
                        logger.error("[{}:{}] Math loop hit safety cap of {} iterations; aborting",
                                mObj.getName(), mObj.getID(), MAX_REPROCESS_ITERATIONS);
                        break;
                    }
                    String stop = forecastStopReason(Thread.currentThread().isInterrupted(), loopStart,
                            System.currentTimeMillis(), forecastTimeBudgetMillis);
                    if (stop != null) {
                        logger.warn("[{}:{}] Math data stopped after {} runs ({}); it continues in the next cycle",
                                mObj.getName(), mObj.getID(), safety - 1, stop);
                        break;
                    }
                    DateTime before = mdo.getLastRun(mObj);
                    reRun();
                    mdo.finishCurrentRun(mObj);
                    DateTime after = mdo.getLastRun(mObj);
                    if (after == null || !after.isAfter(before)) {
                        logger.error("[{}:{}] Math 'Last Run' did not advance ({} -> {}); aborting to prevent infinite loop",
                                mObj.getName(), mObj.getID(), before, after);
                        break;
                    }

                    reinitializeMathData();
                    mdo = resourceManager.getMathDataObject();
                    mObj = mdo.getMathDataObject();
                }
            }

            logger.info("[{}:{}] Finished", mObj.getName(), mObj.getID());
        }
    }

    /**
     * Clears all transient per-batch state from the {@link ResourceManager}.
     * Called before each new batch iteration so stale data from the previous
     * batch cannot bleed into the next one.
     */
    private void clearResourceManagerState() {
        resourceManager.setIntervals(null);
        resourceManager.setNotesMap(null);
        resourceManager.setUserDataMap(null);
        resourceManager.setRawSamplesDown(null);
        resourceManager.setSampleCache(null);
        resourceManager.setRawIntervals(null);
        resourceManager.setReadingSplit(false);
    }

    private void reinitializeCleanData() {
        processSteps.clear();

        JEVisObject cleanObject = resourceManager.getCleanDataObject().getCleanObject();

        clearResourceManagerState();
        resourceManager.setCleanDataObject(new CleanDataObject(cleanObject, objectHandler));
        resourceManager.getCleanDataObject().setProcessingSize(processingSize);

        addDefaultSteps();
    }

    /**
     * @return why the forecast catch-up should stop before its next run, null to go on
     */
    static String forecastStopReason(boolean interrupted, long loopStart, long now, long budgetMillis) {
        if (interrupted) return "cancelled";
        if (budgetMillis > 0 && now - loopStart >= budgetMillis) return "time budget of " + (budgetMillis / 1000) + " s used";
        return null;
    }

    public void setForecastTimeBudgetMillis(long forecastTimeBudgetMillis) {
        this.forecastTimeBudgetMillis = forecastTimeBudgetMillis;
    }

    private void reinitializeForecastData() {
        processSteps.clear();

        JEVisObject forecastObject = resourceManager.getForecastDataObject().getForecastDataObject();

        clearResourceManagerState();
        resourceManager.setForecastDataObject(new ForecastDataObject(forecastObject, objectHandler));
        resourceManager.getForecastDataObject().setProcessingSize(processingSize);

        addForecastSteps();
    }

    private void reinitializeMathData() {
        processSteps.clear();

        JEVisObject mathObject = resourceManager.getMathDataObject().getMathDataObject();

        clearResourceManagerState();
        resourceManager.setMathDataObject(new MathDataObject(mathObject, objectHandler));
        resourceManager.getMathDataObject().setProcessingSize(processingSize);

        addMathSteps();
    }

    private void reRun() throws Exception {

        if (processingType == ProcessingType.CLEAN) {
            resourceManager.getCleanDataObject().reloadAttributes();
        } else if (processingType == ProcessingType.FORECAST) {
            resourceManager.getForecastDataObject().reloadAttributes();
        } else if (processingType == ProcessingType.MATH) {
            resourceManager.getMathDataObject().reloadAttributes();
        }

        for (ProcessStep ps : processSteps) {
            try {
                ps.run(resourceManager);
            } catch (Exception e) {
                setFinished(true);
                if (ps instanceof PrepareStep || ps instanceof PrepareForecast || ps instanceof PrepareMath) {
                    logger.info("Error in step {} of object {}:{}", ps, this.getName(), this.getId(), e);
                } else {
                    logger.error("Error in step {} of object {}:{}", ps, this.getName(), this.getId(), e);
                }
                throw e;
            }
        }
    }

    public String getName() {
        return name;
    }

    public Long getId() {
        return id;
    }

    public boolean isFinished() {
        return isFinished;
    }

    public void setFinished(boolean finished) {
        isFinished = finished;
    }

}
