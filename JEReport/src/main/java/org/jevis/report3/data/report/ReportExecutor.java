/**
 * Copyright (C) JEVis contributors
 * <p>
 * This file is part of JEReport.
 * <p>
 * JEReport is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEReport is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEReport. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEReport is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.report3.data.report;

import org.jevis.commons.cli.ServiceObjects;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.JEVisFileImp;
import org.jevis.commons.classes.JC;
import org.jevis.commons.database.SampleHandler;
import org.jevis.commons.datetime.Period;
import org.jevis.commons.datetime.PeriodHelper;
import org.jevis.commons.datetime.WorkDays;
import org.jevis.commons.report.PeriodMode;
import org.jevis.commons.report.ReportName;
import org.jevis.commons.utils.NameFormatter;
import org.jevis.jenotifier.mode.SendNotification;
import org.jevis.jenotifier.notifier.Email.EmailNotification;
import org.jevis.jenotifier.notifier.Email.EmailNotificationDriver;
import org.jevis.jenotifier.notifier.Email.EmailServiceProperty;
import org.jevis.jenotifier.notifier.Notification;
import org.jevis.jenotifier.notifier.NotificationDriver;
import org.jevis.report3.PdfConverter;
import org.jevis.report3.PdfFileSplitter;
import org.jevis.report3.context.ContextBuilder;
import org.jevis.report3.data.notification.ReportNotification;
import org.jevis.report3.data.report.intervals.Finisher;
import org.jevis.report3.data.report.intervals.IntervalCalculator;
import org.jevis.report3.data.report.intervals.Precondition;
import org.jevis.report3.data.reportlink.ReportData;
import org.jevis.report3.data.reportlink.ReportLinkFactory;
import org.jevis.report3.docx.DocxFiller;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.DateTimeFormat;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;


/**
 * @author broder
 */
public class ReportExecutor {

    private static final Logger logger = LogManager.getLogger(ReportExecutor.class);
    private final JEVisObject reportObject;
    private final Precondition precondition;
    private final ContextBuilder contextBuilder;
    private final ReportLinkFactory reportLinkFactory;
    private final IntervalCalculator intervalCalculator;
    private final Finisher finisher;

    public ReportExecutor(Precondition precondition, IntervalCalculator intervalCalc, ContextBuilder contextBuilder, Finisher finisher, ReportLinkFactory reportLinkFactory, JEVisObject reportObject) {
        this.reportObject = reportObject;
        this.intervalCalculator = intervalCalc;
        this.precondition = precondition;
        this.contextBuilder = contextBuilder;
        this.finisher = finisher;
        this.reportLinkFactory = reportLinkFactory;
    }

    public void executeReport() {

        intervalCalculator.buildIntervals(reportObject);

        DateTime end = intervalCalculator.getInterval(PeriodMode.CURRENT.toString().toUpperCase()).getEnd();

        if (!precondition.isPreconditionReached(reportObject)) {

            logger.info("Precondition not reached.");
            finisher.continueWithNextReport();
            return;
        }

        if (end.isAfter(DateTime.now().withZone(end.getZone()))) {
            logger.info("Time has not reached report period end.");
            return;
        }

        List<ReportData> reportLinks = reportLinkFactory.getReportLinks(reportObject);

        AtomicBoolean isDataAvailable = new AtomicBoolean(true);
        logger.info("Creating report link stati.");
        for (ReportData curData : reportLinks) {
            ReportData.LinkStatus reportLinkStatus = curData.getReportLinkStatus(end);
            if (!reportLinkStatus.isSanityCheck()) {
                logger.error("Report {}:{} - {}", this.reportObject.getName(), this.reportObject.getID(), reportLinkStatus.getMessage());
                isDataAvailable.set(false);
            }
        }
        logger.info("Created report link stati.");

        if (!isDataAvailable.get()) {
            logger.error("One or more Data Objects are missing new Data");
            return;
        }

        contextBuilder.setIntervalCalculator(intervalCalculator);
        logger.info("Initializing report properties.");
        ReportProperty property = new ReportProperty(reportObject);
        logger.info("Initialized report properties. Building Context.");
        Map<String, Object> contextMap = contextBuilder.buildContext(reportLinks, property, intervalCalculator);

        Report report = new Report(property, contextMap);

        logger.info("Built context. {}", contextMap.size());

        if (isPeriodicReport(reportObject) && !isPeriodicConditionReached(reportObject, new SampleHandler())) {
            logger.info("condition not reached");
            finisher.finishReport();
            return;
        }

        try {
            logger.info("Creating reportFile.");
            byte[] outputBytes = report.getReportFile();

            DateTime start = new DateTime(reportObject.getAttribute(ReportAttributes.START_RECORD).getLatestSample().getValueAsString());
            WorkDays wd = new WorkDays(reportObject);

            String prefix = ReportName.getPrefix(reportObject, start);
            String creationDate = new DateTime().toString(DateTimeFormat.forPattern("yyyyMMdd").withZone(wd.getDateTimeZone()));

            String reportName = reportObject.getName().replaceAll("\\s", "_") + "_" + creationDate;
            reportName = NameFormatter.formatNames(reportName);
            reportName = prefix + reportName;

            if (outputBytes != null && outputBytes.length > 0) {
                JEVisFile jeVisFileImp = new JEVisFileImp(reportName + ".xlsx", outputBytes);
                JEVisAttribute lastReportAttribute = reportObject.getAttribute(ReportAttributes.LAST_REPORT);
                JEVisAttribute lastReportPDFAttribute = reportObject.getAttribute(ReportAttributes.LAST_REPORT_PDF);
                lastReportAttribute.buildSample(new DateTime(), jeVisFileImp).commit();
                logger.info("Uploaded report file to JEVis System");

                JEVisFile fileForNotification = jeVisFileImp;
                byte[] wordBytes = wordReport(property, outputBytes);
                if (wordBytes != null) {
                    JEVisFile wordFile = new JEVisFileImp(reportName + ".docx", wordBytes);
                    JEVisAttribute lastReportDocx = reportObject.getAttribute(ReportAttributes.LAST_REPORT_DOCX);
                    if (lastReportDocx != null) lastReportDocx.buildSample(new DateTime(), wordFile).commit();
                    fileForNotification = wordFile;
                    logger.info("Uploaded Word report to JEVis System");
                }
                if (property.getToPdf()) {
                    File pdfFile = null;
                    try {
                        logger.info("Creating pdf file.");
                        pdfFile = pdf(reportName, outputBytes, wordBytes, property);
                        JEVisFile jeVisFilePDFImp = new JEVisFileImp(reportName + ".pdf", pdfFile);
                        lastReportPDFAttribute.buildSample(new DateTime(), jeVisFilePDFImp).commit();

                        if (pdfFile != null) {
                            fileForNotification = new JEVisFileImp(reportName + ".pdf", pdfFile);
                        }

                    } catch (Exception e) {
                        logger.error("Could not initialize pdf converter. ", e);
                    }
                }

                JEVisObject notificationObject = property.getNotificationObject();
                if (notificationObject != null && isEnabled(notificationObject)) {
                    JEVisAttribute attachmentAttribute = notificationObject.getAttribute(ReportNotification.ATTACHMENTS);
                    attachmentAttribute.buildSample(new DateTime(), fileForNotification).commit();
                    logger.info("Uploaded pdf file to notification in JEVis System");

                    sendNotification(notificationObject, fileForNotification);
                }

                finisher.finishReport();
            }
        } catch (JEVisException ex) {
            logger.error(ex);
        } catch (IOException ex) {
            logger.error(ex);
        }
    }

    /** files of an on-demand run (R04) */
    public static final class OnDemandFiles {
        public JEVisFile xlsx;
        public JEVisFile pdf;
        /** R04: the Word report, null without Word template */
        public JEVisFile docx;
    }

    /**
     * R04: the Word report filled from the computed workbook, null if the report has no Word template or it fails
     * (the workbook and its PDF are made anyway).
     */
    static byte[] wordReport(ReportProperty property, byte[] workbook) {
        JEVisFile template = property.getTemplateDocx();
        if (template == null) return null;
        try {
            return DocxFiller.fill(template.getBytes(), workbook);
        } catch (Exception e) {
            logger.error("Could not fill the Word template of report {}", property.getReportObject().getID(), e);
            return null;
        }
    }

    /**
     * The PDF: from the Word report if there is one, else from the workbook (cut to "PDF Pages" as before).
     */
    private static File pdf(String reportName, byte[] workbook, byte[] word, ReportProperty property) throws Exception {
        if (word != null) {
            File pdf = new PdfConverter(reportName, word, ".docx").runPdfConverter();
            pdf.deleteOnExit();
            return pdf;
        }
        File wholePdf = new PdfConverter(reportName, workbook).runPdfConverter();
        wholePdf.deleteOnExit();
        PdfFileSplitter splitter = new PdfFileSplitter(property.getNrOfPdfPages(), wholePdf);
        splitter.splitPDF();
        File pdf = splitter.getOutputFile();
        pdf.deleteOnExit();
        return pdf;
    }

    /**
     * R04 report on demand: renders the report for the period that starts at {@code start} (the report's own schedule
     * and links) and stores the files in "On Demand Report" / "On Demand Report PDF" with the request id as note.
     * Unlike a scheduled run it does not wait for the end of the period or for new data, ignores preconditions and
     * periodic conditions, sends no notification and leaves "Start Record" as it is.
     *
     * @throws Exception when the template gives no file
     */
    public OnDemandFiles executeOnDemand(DateTime start, String requestId) throws Exception {
        intervalCalculator.setStartOverride(start);
        intervalCalculator.buildIntervals(reportObject);
        List<ReportData> reportLinks = reportLinkFactory.getReportLinks(reportObject);
        contextBuilder.setIntervalCalculator(intervalCalculator);
        ReportProperty property = new ReportProperty(reportObject);
        Map<String, Object> contextMap = contextBuilder.buildContext(reportLinks, property, intervalCalculator);
        byte[] outputBytes = new Report(property, contextMap).getReportFile();
        if (outputBytes == null || outputBytes.length == 0) throw new IllegalStateException("The report template produced no file");

        WorkDays wd = new WorkDays(reportObject);
        String reportName = NameFormatter.formatNames(reportObject.getName().replaceAll("\\s", "_") + "_"
                + start.toString(DateTimeFormat.forPattern("yyyyMMdd").withZone(wd.getDateTimeZone())));
        reportName = ReportName.getPrefix(reportObject, start) + reportName;
        DateTime now = new DateTime();
        OnDemandFiles files = new OnDemandFiles();
        files.xlsx = new JEVisFileImp(reportName + ".xlsx", outputBytes);
        reportObject.getAttribute(ON_DEMAND_REPORT).buildSample(now, files.xlsx, requestId).commit();
        byte[] wordBytes = wordReport(property, outputBytes);
        if (wordBytes != null) {
            files.docx = new JEVisFileImp(reportName + ".docx", wordBytes);
            JEVisAttribute docx = reportObject.getAttribute(ON_DEMAND_REPORT_DOCX);
            if (docx != null) docx.buildSample(now, files.docx, requestId).commit();
        }
        try {
            File pdf = pdf(reportName, outputBytes, wordBytes, property);
            files.pdf = new JEVisFileImp(reportName + ".pdf", pdf);
            reportObject.getAttribute(ON_DEMAND_REPORT_PDF).buildSample(now, files.pdf, requestId).commit();
        } catch (Exception e) {
            /* the XLSX is there; the PDF needs LibreOffice */
            logger.error("Could not create the PDF of the on-demand report {}", reportObject.getID(), e);
        }
        return files;
    }

    public static final String ON_DEMAND_REPORT = "On Demand Report";
    public static final String ON_DEMAND_REPORT_PDF = "On Demand Report PDF";
    public static final String ON_DEMAND_REPORT_DOCX = "On Demand Report DOCX";

    private boolean isEnabled(JEVisObject jeVisObject) {
        JEVisAttribute enabledAtt = null;
        try {
            enabledAtt = jeVisObject.getAttribute("Enabled");
            if (enabledAtt != null && enabledAtt.hasSample()) {
                return enabledAtt.getLatestSample().getValueAsBoolean();
            }
        } catch (Exception e) {
            logger.error("Could not get enabled status of {} with id {}", jeVisObject.getName(), jeVisObject.getID(), e);
        }
        return false;
    }


    public boolean isPeriodicConditionReached(JEVisObject reportObject, SampleHandler samplesHandler) {

        try {
            String startRecordString = samplesHandler.getLastSample(reportObject, "Start Record", "");
            DateTime startRecord = DateTimeFormat.forPattern(ReportConfiguration.DATE_FORMAT).parseDateTime(startRecordString);

            Boolean conditionEnabled = samplesHandler.getLastSample(reportObject, "Condition Enabled", false);
            if (!conditionEnabled) {
                return true;
            }

            String operator = samplesHandler.getLastSample(reportObject, "Operator", "");
            String limit = samplesHandler.getLastSample(reportObject, "Limit", "");
            Long jevisId = samplesHandler.getLastSample(reportObject, "JEVis ID", -1L);
            String attributeName = samplesHandler.getLastSample(reportObject, "Attribute Name", "");

            String scheduleString = samplesHandler.getLastSample(reportObject, "Schedule", Period.DAILY.toString());
            Period schedule = Period.valueOf(scheduleString.toUpperCase());
            org.jevis.commons.datetime.DateHelper dateHelper = null;
            dateHelper = PeriodHelper.getDateHelper(reportObject, schedule, dateHelper, startRecord);
            DateTimeZone dateTimeZone = samplesHandler.getLastSample(reportObject, JC.Report.a_TimeZone, DateTimeZone.UTC);
            DateTime endRecord = PeriodHelper.calcEndRecord(startRecord, schedule, dateTimeZone, dateHelper);
            List<JEVisSample> samplesInPeriod = samplesHandler.getSamplesInPeriod(reportObject.getDataSource().getObject(jevisId), attributeName, startRecord, endRecord);

            if (!operator.isEmpty()) {
                Precondition.EventOperator eventOperator = Precondition.EventOperator.getEventOperator(operator);
                for (JEVisSample sample : samplesInPeriod) {
                    String value = sample.getValueAsString();
                    boolean isFulfilled = Objects.requireNonNull(eventOperator).isFulfilled(value, limit);
                    if (isFulfilled) {
                        return true;
                    }
                }
            }

        } catch (JEVisException ex) {
            logger.error(ex);
        }
        return false;
    }

    private void sendNotification(JEVisObject notificationObject, JEVisFile jeVisFileImp) {
        try {

            EmailServiceProperty service = getReportService();

            if (service != null) {
                Notification notification = new EmailNotification();
                notification.setNotificationObject(notificationObject, jeVisFileImp);

                JEVisObject notificationDriverObject = notificationObject.getDataSource().getObject(service.getMailID());

                NotificationDriver notificationDriver = new EmailNotificationDriver();
                notificationDriver.setNotificationDriverObject(notificationDriverObject);

                SendNotification sn = new SendNotification(notification, notificationDriver);
                sn.run();
            }
        } catch (Exception ex) {
            logger.error(ex);
        }
    }

    private EmailServiceProperty getReportService() {
        JEVisDataSource dataSource = null;
        try {
            dataSource = reportObject.getDataSource();

            EmailServiceProperty service = new EmailServiceProperty();

            service.initialize(ServiceObjects.resolve(dataSource, "JEReport"));

            return service;
        } catch (JEVisException e) {
            logger.error(e);
        }

        return null;
    }

    private boolean isPeriodicReport(JEVisObject reportObject) {
        try {
            String jevisClassName = reportObject.getJEVisClass().getName();
            if (jevisClassName.equals(ReportTypes.PERIODIC_REPORT)) {
                return true;
            }
        } catch (JEVisException ex) {
            logger.error(ex);
        }
        return false;
    }
}
