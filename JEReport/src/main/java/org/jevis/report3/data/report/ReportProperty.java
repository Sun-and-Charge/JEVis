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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.report3.data.DataHelper;
import org.jevis.report3.data.notification.ReportNotification;
import org.jevis.report3.data.reportlink.ReportLinkProperty;
import org.joda.time.DateTimeZone;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;


/**
 *
 * @author broder
 */
public class ReportProperty {
    private static final Logger logger = LogManager.getLogger(ReportProperty.class);

    private Boolean enabled;
    private JEVisFile template;
    private JEVisFile templateDocx;
    private JEVisObject notificationObject;
    private List<ReportLinkProperty> linkProperties;
    private JEVisObject reportObject;
    private Boolean toPdf = false;
    private DateTimeZone timeZone;
    private Long nrOfPdfPages = 10L;

    public ReportProperty(JEVisObject obj) {
        this.reportObject = obj;
        if (obj != null) {
            this.initialize();
        }
    }

    public ReportProperty() {
    }

    boolean initialize() {
        linkProperties = new ArrayList<>();

        initializeAttributes(reportObject);

        initializeNotification(reportObject);

        return true;
    }

    public JEVisObject getReportObject() {
        return reportObject;
    }

    void initializeAttributes(JEVisObject reportObject) {
        try {
            JEVisSample enabledSample = reportObject.getAttribute(ReportAttributes.ENABLED).getLatestSample();
            JEVisSample templateSample = reportObject.getAttribute(ReportAttributes.TEMPLATE).getLatestSample();

            if (!DataHelper.checkAllObjectsNotNull(enabledSample, templateSample)) {
                String missing = "";
                if (Objects.isNull(enabledSample)) missing = ReportAttributes.ENABLED;
                if (Objects.isNull(templateSample)) missing += ReportAttributes.TEMPLATE;
                throw new RuntimeException("One Sample missing for report Object: id: " + reportObject.getID() + " and name: " + reportObject.getName() + " sample for: " + missing);
            }

            enabled = enabledSample.getValueAsBoolean();
            template = templateSample.getValueAsFile();
            templateDocx = null;
            JEVisAttribute docxAttribute = reportObject.getAttribute(ReportAttributes.TEMPLATE_DOCX);
            JEVisSample docxSample = docxAttribute != null ? docxAttribute.getLatestSample() : null;
            if (docxSample != null) templateDocx = docxSample.getValueAsFile();

            if (reportObject.getAttribute(ReportAttributes.PDF) != null && reportObject.getAttribute(ReportAttributes.PDF).getLatestSample() != null) {
                JEVisSample pdfSample = reportObject.getAttribute(ReportAttributes.PDF).getLatestSample();
                toPdf = pdfSample.getValueAsBoolean();
            }

            if (reportObject.getAttribute(ReportAttributes.PAGESPDF) != null && reportObject.getAttribute(ReportAttributes.PAGESPDF).getLatestSample() != null) {
                JEVisSample pdfSample = reportObject.getAttribute(ReportAttributes.PAGESPDF).getLatestSample();
                nrOfPdfPages = pdfSample.getValueAsLong();
            }

            if (reportObject.getAttribute(ReportAttributes.TIMEZONE) != null && reportObject.getAttribute(ReportAttributes.TIMEZONE).getLatestSample() != null) {
                JEVisSample timezoneSample = reportObject.getAttribute(ReportAttributes.TIMEZONE).getLatestSample();
                String timeZoneString = timezoneSample.getValueAsString();
                timeZone = DateTimeZone.forID(timeZoneString);
            } else {
                timeZone = DateTimeZone.forID("CET");
            }

            if (!DataHelper.checkAllObjectsNotNull(enabled, template)) {
                throw new RuntimeException("One Sample missing for report Object: id: " + reportObject.getID() + " and name: " + reportObject.getName());
            }

        } catch (JEVisException ex) {
            throw new RuntimeException("Error while parsing attributes for report Object: id: " + reportObject.getID() + " and name: " + reportObject.getName(), ex);
        }
    }

    void initializeNotification(JEVisObject reportObject) {
        try {
            JEVisClass notificationType = reportObject.getDataSource().getJEVisClass(ReportNotification.NAME);
            List<JEVisObject> notificationObjects = reportObject.getChildren(notificationType, false);
            if (notificationObjects.size() == 1) {
                notificationObject = notificationObjects.get(0);
            } else logger.info("No notification object found.");
//            else {
//                throw new IllegalStateException("Too many or no Notification Object for report Object: id: " + reportObject.getID() + " and name: " + reportObject.getName());
//            }
        } catch (JEVisException ex) {
            throw new RuntimeException("Error while parsing Notification Object for report Object: id: " + reportObject.getID() + " and name: " + reportObject.getName(), ex);
        }
    }

    public List<ReportLinkProperty> getLinkProperties() {
        return linkProperties;
    }

    public Boolean isEnabled() {
        return enabled;
    }

    public Boolean getToPdf() {
        return toPdf;
    }

    public DateTimeZone getTimeZone() {
        return timeZone;
    }

    public JEVisFile getTemplate() {
        return template;
    }

    /**
     * @return the Word template (R04), null if the report has none
     */
    public JEVisFile getTemplateDocx() {
        return templateDocx;
    }

    public Long getNrOfPdfPages() {
        return nrOfPdfPages;
    }

    public JEVisObject getNotificationObject() {
        return notificationObject;

    }

    public void setReportLinks(List<ReportLinkProperty> reportLinks) {
        linkProperties = reportLinks;
    }

    private List<JEVisObject> getChildirenFromDir(JEVisObject reportObject, List<JEVisObject> currentObjects, JEVisDataSource ds, JEVisClass reportLinkDirClass, JEVisClass reportLinkClass) {
        if (reportObject == null) {
            return currentObjects;
        }

        try {
            List<JEVisObject> children = reportObject.getChildren(reportLinkClass, true);
            currentObjects.addAll(children);
            for (JEVisObject obj : reportObject.getChildren(reportLinkDirClass, true)) {
                currentObjects.addAll(getChildirenFromDir(obj, currentObjects, ds, reportLinkDirClass, reportLinkClass));
            }
        } catch (JEVisException ex) {
            logger.error(ex);
        }
        return currentObjects;
    }
}
