/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.dialog;

/**
 * @author Gerrit Schutz <gerrit.schutz@sunandcharge.com>
 */

import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import com.google.common.collect.Lists;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Callback;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.*;
import org.jetbrains.annotations.NotNull;
import org.jevis.api.*;
import org.jevis.commons.JEVisFileImp;
import org.jevis.commons.classes.JC;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.FixedPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.report.*;
import org.jevis.commons.report.template.StandardReportTemplate;
import org.jevis.commons.report.template.TemplateCheck;
import org.jevis.commons.utils.CommonMethods;
import org.jevis.commons.utils.NameFormatter;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.TopMenu;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.TreeSelectionDialog;
import org.jevis.jeconfig.application.application.I18nWS;
import org.jevis.jeconfig.application.control.ReportSheet;
import org.jevis.jeconfig.application.jevistree.UserSelection;
import org.joda.time.DateTime;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

public class ReportWizardDialog {
    private static final Logger logger = LogManager.getLogger(ReportWizardDialog.class);

    public static final Image taskImage = JEConfig.getImage(Icon.PNG_REPORT);

    //public static String ICON = "Startup Wizard_18228.png";
    private JEVisDataSource ds;
    private JEVisObject reportLinkDirectory;
    //private int row = 0;
    private XSSFWorkbook workbook;
    private final List<String> sheetList = new ArrayList<>();
    private ReportType reportType = ReportType.STANDARD;
    private final TabPane tabPane = new TabPane();
    private Dialog reportWizardDialog;
    private Map<String, Map<CellAddress, JEVisObject>> cellJevisMap;
    private JEVisObject allAttributesRootObject;
    public static final String NEW = "NEW";
    public static final String UPDATE = "UPDATE";
    private final String wizardType;
    private Integer columnIndex = 0;
    private Integer rowIndex = 0;
    private Integer maxColumnIndex = 0;
    private Integer maxRowIndex = 0;
    private Result result;
    /** tender point 07: the report has no template yet or the generated standard template, so it is regenerated */
    private boolean standardTemplate = false;
    /** standard template: the report's links in template order, shown as rows */
    private final List<JEVisObject> standardLinkObjects = new ArrayList<>();

    public ReportWizardDialog(JEVisObject newObject, String wizardType) {
        this.wizardType = wizardType;
        try {
            ds = newObject.getDataSource();
            JEVisClass reportLinkDirectoryClass = ds.getJEVisClass("Report Link Directory");
            JEVisClass reportLinkClass = ds.getJEVisClass("Report Link");

            List<JEVisObject> listDirectory = CommonMethods.getChildrenRecursive(newObject, reportLinkDirectoryClass);
            List<JEVisObject> listReportLinkObjects = new ArrayList<>();
            for (JEVisObject object : listDirectory) {
                listReportLinkObjects.addAll(object.getChildren(reportLinkClass, false));
            }
            JEVisAttribute templateAttribute = newObject.getAttribute("Template");
            JEVisSample latestTemplate = templateAttribute != null ? templateAttribute.getLatestSample() : null;
            standardTemplate = ReportTemplateRows.isStandard(latestTemplate != null, latestTemplate != null ? latestTemplate.getNote() : null);
            if (standardTemplate) {
                loadStandardLinks(latestTemplate, listReportLinkObjects);
            } else if (latestTemplate != null) {
                JEVisFile templateFile = latestTemplate.getValueAsFile();
                loadTemplate(templateFile, listReportLinkObjects);
            }
        } catch (Exception ex) {
            logger.error(ex);
            org.jevis.jeconfig.application.ui.Notify.error(I18n.getInstance().getString("plugin.object.report.dialog.wizard.error.template.header") + " (" + ex.getMessage() + ")");
            return;
        }

        JEVisClass reportLinkClass = null;
        JEVisClass reportAttributeClass = null;
        JEVisClass reportPeriodConfigurationClass = null;
        try {
            JEVisClass reportLinksDirectoryClass = ds.getJEVisClass("Report Link Directory");
            JEVisClass emailNotificationClass = ds.getJEVisClass("E-Mail Notification");
            reportLinkClass = newObject.getDataSource().getJEVisClass("Report Link");
            reportAttributeClass = newObject.getDataSource().getJEVisClass("Report Attribute");
            reportPeriodConfigurationClass = newObject.getDataSource().getJEVisClass("Report Period Configuration");
            if (newObject.getChildren().size() > 0) {
                reportLinkDirectory = newObject.getChildren(reportLinksDirectoryClass, true).stream().findFirst().orElse(null);

                if (reportLinkDirectory == null) {
                    reportLinkDirectory = newObject.buildObject(I18n.getInstance().getString("tree.treehelper.reportlinkdirectory.name"), reportLinksDirectoryClass);
                    reportLinkDirectory.setLocalNames(I18n.getInstance().getTranslationMap("tree.treehelper.reportlinkdirectory.name"));
                    reportLinkDirectory.commit();
                }

                JEVisObject emailNotificationObject = newObject.getChildren(emailNotificationClass, true).stream().findFirst().orElse(null);

                if (emailNotificationObject == null) {
                    JEVisObject emailNotification = newObject.buildObject(I18n.getInstance().getString("tree.treehelper.emailnotification.name"), emailNotificationClass);
                    emailNotification.setLocalNames(I18n.getInstance().getTranslationMap("tree.treehelper.emailnotification.name"));
                    emailNotification.commit();
                }
            } else {
                reportLinkDirectory = newObject.buildObject(I18n.getInstance().getString("tree.treehelper.reportlinkdirectory.name"), reportLinksDirectoryClass);
                reportLinkDirectory.setLocalNames(I18n.getInstance().getTranslationMap("tree.treehelper.reportlinkdirectory.name"));
                reportLinkDirectory.commit();
                JEVisObject emailNotification = newObject.buildObject(I18n.getInstance().getString("tree.treehelper.emailnotification.name"), emailNotificationClass);
                emailNotification.setLocalNames(I18n.getInstance().getTranslationMap("tree.treehelper.emailnotification.name"));
                emailNotification.commit();
            }
        } catch (Exception e) {
            logger.error("Could not create basic folder structure", e);
        }

        init();

        JEVisClass finalReportLinkClass = reportLinkClass;
        JEVisClass finalReportAttributeClass = reportAttributeClass;
        JEVisClass finalReportPeriodConfigurationClass = reportPeriodConfigurationClass;
        reportWizardDialog.setOnCloseRequest(event -> {
            logger.debug("wizard");
            logger.debug(event.toString());
            if (getResult() == Result.OK) {
                onWizardClose(newObject, wizardType, finalReportLinkClass, finalReportAttributeClass, finalReportPeriodConfigurationClass);
            }
        });

        reportWizardDialog.show();
    }

    @NotNull
    private static Task getUpdateTask(List<ReportLink> updateList) {
        return new Task() {
            @Override
            protected Object call() throws Exception {

                updateList.forEach(reportLink -> {
                    try {
                        reportLink.update();
                    } catch (Exception e) {
                        logger.error(e);
                        org.jevis.jeconfig.application.ui.Notify.error(reportLink.getName() + ": " + I18n.getInstance().getString("plugin.object.report.dialog.wizard.error.update.header") + " (" + e.getMessage() + ")");
                    } finally {
                        JEConfig.getStatusBar().progressProgressJob("reportlinks", 1, I18n.getInstance().getString("plugin.object.report.message.finishedlink") + " " + reportLink.getName());
                        succeeded();
                    }
                });
                return null;

            }

        };
    }

    private void onWizardClose(JEVisObject newObject, String wizardTyp, JEVisClass finalReportLinkClass, JEVisClass finalReportAttributeClass, JEVisClass finalReportPeriodConfigurationClass) {
        /* tender point 07: rows of the standard template, built before the links are written in the background */
        List<StandardReportTemplate.Row> templateRows = null;
        try {
            List<ReportLink> allLinks = new ArrayList<>();
            for (Tab tab : tabPane.getTabs()) {
                ReportSheet reportSheet = (ReportSheet) tab;
                for (ReportLink link : reportSheet.getReportLinks()) {
                    allLinks.add(link);
                }
            }

            List<ReportLink> deleteList = allLinks.stream().filter(reportLink -> reportLink.getLinkStatus().equals(ReportLink.Status.DELETE)).collect(Collectors.toList());
            List<ReportLink> newList = allLinks.stream().filter(reportLink -> reportLink.getLinkStatus().equals(ReportLink.Status.NEW)).collect(Collectors.toList());
            List<ReportLink> updateList = allLinks.stream().filter(reportLink -> reportLink.getLinkStatus().equals(ReportLink.Status.UPDATE)).collect(Collectors.toList());
            Map<ReportLink, String> linkNames = new HashMap<>();
            if (standardTemplate) {
                templateRows = prepareStandardLinks(allLinks, linkNames);
            }
            Task updateTask = getUpdateTask(updateList);
            JEConfig.getStatusBar().addTask(ReportWizardDialog.class.getName(), updateTask, taskImage, true);
            if (standardTemplate) {
                deleteLinkObjects(deleteList);
            } else {
                delete(deleteList);
            }
            for (ReportLink reportLink : newList) {
                if (newObject.getChildren().size() > 1) {
                    if (reportLinkDirectory != null) {
                        if (reportLink.getJeVisObject() == null) {
                            Task task = new Task() {
                                @Override
                                protected Object call() throws Exception {
                                    try {
                                        String variableName = reportLink.getTemplateVariableName();

                                        JEVisObject object = reportLinkDirectory.buildObject(linkNames.getOrDefault(reportLink, variableName), finalReportLinkClass);
                                        object.commit();

                                        JEVisAttribute jeVis_id = object.getAttribute("JEVis ID");
                                        JEVisSample jevisIdSample = jeVis_id.buildSample(new DateTime(), reportLink.getJEVisId());
                                        jevisIdSample.commit();

                                        JEVisAttribute optionalAttribute = object.getAttribute("Optional");
                                        JEVisSample sampleOptional = optionalAttribute.buildSample(new DateTime(), reportLink.isOptional());
                                        sampleOptional.commit();

                                        JEVisAttribute templateVariableName = object.getAttribute("Template Variable Name");
                                        JEVisSample templateVariableSample = templateVariableName.buildSample(new DateTime(), variableName);
                                        templateVariableSample.commit();

                                        if (reportType == ReportType.STANDARD &&
                                                (ds.getObject(jevisIdSample.getValueAsLong()).getJEVisClass().getName().equals(JC.Data.name)
                                                        || ds.getObject(jevisIdSample.getValueAsLong()).getJEVisClass().getName().equals(JC.Data.CleanData.name)
                                                        || ds.getObject(jevisIdSample.getValueAsLong()).getJEVisClass().getName().equals(JC.Data.ForecastData.name)
                                                        || ds.getObject(jevisIdSample.getValueAsLong()).getJEVisClass().getName().equals(JC.Data.MathData.name)
                                                        || ds.getObject(jevisIdSample.getValueAsLong()).getJEVisClass().getName().equals(JC.Data.BaseData.name))) {
                                            JEVisObject reportAttribute = object.buildObject(I18n.getInstance().getString("tree.treehelper.reportattribute.name"), finalReportAttributeClass);
                                            reportAttribute.setLocalNames(I18n.getInstance().getTranslationMap("tree.treehelper.reportattribute.name"));
                                            reportAttribute.commit();
                                            JEVisAttribute attribute_name = reportAttribute.getAttribute("Attribute Name");

                                            JEVisSample attributeNameSample = attribute_name.buildSample(new DateTime(), reportLink.getReportAttribute().getAttributeName());
                                            attributeNameSample.commit();

                                            JEVisObject reportPeriodConfiguration = reportAttribute.buildObject(I18n.getInstance().getString("tree.treehelper.reportperiodconfiguration.name"), finalReportPeriodConfigurationClass);
                                            reportPeriodConfiguration.setLocalNames(I18n.getInstance().getTranslationMap("tree.treehelper.reportperiodconfiguration.name"));
                                            reportPeriodConfiguration.commit();

                                            JEVisAttribute aggregationAttribute = reportPeriodConfiguration.getAttribute("Aggregation");
                                            JEVisSample aggregationSample = aggregationAttribute.buildSample(new DateTime(), reportLink.getReportAttribute().getReportPeriodConfiguration().getAggregationText());
                                            aggregationSample.commit();

                                            JEVisAttribute manipulationAttribute = reportPeriodConfiguration.getAttribute("Manipulation");
                                            JEVisSample manipulationSample = manipulationAttribute.buildSample(new DateTime(), reportLink.getReportAttribute().getReportPeriodConfiguration().getReportManipulation());
                                            manipulationSample.commit();

                                            JEVisAttribute periodAttribute = reportPeriodConfiguration.getAttribute("Period");
                                            JEVisSample periodSample = periodAttribute.buildSample(new DateTime(), reportLink.getReportAttribute().getReportPeriodConfiguration().getPeriodMode().toString());
                                            periodSample.commit();

                                            JEVisAttribute fixedPeriodAttribute = reportPeriodConfiguration.getAttribute("Fixed Period");
                                            JEVisSample fixedPeriodSample = fixedPeriodAttribute.buildSample(new DateTime(), reportLink.getReportAttribute().getReportPeriodConfiguration().getFixedPeriod().toString());
                                            fixedPeriodSample.commit();

                                            /* as the web report editor: JEReport reads "Override Schedule" for RELATIVE periods and fails without a value */
                                            JEVisAttribute overrideAttribute = reportPeriodConfiguration.getAttribute("Override Schedule");
                                            if (overrideAttribute != null) {
                                                overrideAttribute.buildSample(new DateTime(), "NONE").commit();
                                            }
                                        }
                                    } catch (Exception e) {
                                        e.printStackTrace();
                                        failed();
                                    } finally {
                                        JEConfig.getStatusBar().progressProgressJob("reportlinks", 1, I18n.getInstance().getString("plugin.object.report.message.finishedlink") + " " + reportLink.getName());
                                        succeeded();
                                    }
                                    return null;
                                }
                            };

                            JEConfig.getStatusBar().addTask(ReportWizardDialog.class.getName(), task, taskImage, true);
                        }
                    }
                }
            }
            if (!standardTemplate) {
                addData(newList);
            }

        } catch (Exception e) {
            logger.error(e);
        }

        if (standardTemplate) {
            if (templateRows != null) {
                writeStandardTemplate(newObject, templateRows);
            }
        } else if (workbook != null) {
            try {
                JEVisFile template = writeTemplate(newObject.getName());
                JEVisAttribute jeVisAttribute = newObject.getAttribute("Template");
                JEVisSample templateSample = jeVisAttribute.buildSample(new DateTime(), template);
                templateSample.commit();
            } catch (Exception e) {
                logger.error(e);
            }
        }
    }

    /**
     * Tender point 07: shows the links of a report with the standard template as rows, in the order of the template
     * (companion {@code _vj} links are normal rows).
     */
    private void loadStandardLinks(JEVisSample latestTemplate, List<JEVisObject> linkObjects) {
        List<String> variables = new ArrayList<>();
        for (JEVisObject linkObject : linkObjects) {
            variables.add(storedVariable(linkObject));
        }
        List<String> order = new ArrayList<>();
        if (latestTemplate != null) {
            try {
                order = TemplateCheck.variablesInOrder(latestTemplate.getValueAsFile().getBytes());
            } catch (Exception e) {
                logger.debug("Standard template not readable", e);
            }
        }
        standardLinkObjects.addAll(ReportTemplateRows.inTemplateOrder(linkObjects, variables, order));
    }

    /** the "Template Variable Name" as stored (the wizard changes the variable of a row in memory) */
    private static String storedVariable(JEVisObject linkObject) {
        try {
            JEVisAttribute attribute = linkObject.getAttribute(JC.ReportLink.a_TemplateVariableName);
            JEVisSample sample = attribute != null ? attribute.getLatestSample() : null;
            return sample != null ? sample.getValueAsString() : null;
        } catch (Exception e) {
            logger.error("Could not read the variable of report link {}", linkObject.getID(), e);
            return null;
        }
    }

    /**
     * Tender point 07: gives the new rows the next free variables {@code r<n>} and their titles as object names (as
     * the web report editor) and returns the rows of the standard template from all rows that stay.
     */
    private List<StandardReportTemplate.Row> prepareStandardLinks(List<ReportLink> allLinks, Map<ReportLink, String> linkNames) {
        Set<String> used = new HashSet<>();
        Map<ReportLink, String> stored = new HashMap<>();
        for (ReportLink link : allLinks) {
            if (link.getLinkStatus() == ReportLink.Status.NEW || link.getJeVisObject() == null) continue;
            String variable = storedVariable(link.getJeVisObject());
            stored.put(link, variable);
            if (variable != null) used.add(variable.trim());
        }
        List<ReportTemplateRows.Link> rows = new ArrayList<>();
        for (ReportLink link : allLinks) {
            if (link.getLinkStatus() == ReportLink.Status.DELETE) continue;
            if (link.getLinkStatus() == ReportLink.Status.NEW) {
                if (link.getJeVisObject() != null) continue;
                String variable = ReportTemplateRows.nextVariable(used);
                link.setTemplateVariableName(variable);
                String title = link.getName() != null && !link.getName().trim().isEmpty() ? link.getName().trim() : variable;
                linkNames.put(link, title);
                rows.add(new ReportTemplateRows.Link(variable, title));
            } else if (link.getJeVisObject() != null) {
                rows.add(new ReportTemplateRows.Link(stored.get(link), link.getJeVisObject().getName()));
            }
        }
        return ReportTemplateRows.rows(rows);
    }

    private void deleteLinkObjects(List<ReportLink> deleteList) {
        for (ReportLink reportLink : deleteList) {
            try {
                if (reportLink.getJeVisObject() != null) {
                    reportLink.getJeVisObject().delete();
                }
            } catch (Exception e) {
                logger.error(e);
            }
        }
    }

    /** Tender point 07: writes the standard template with the note the web report editor uses */
    private void writeStandardTemplate(JEVisObject report, List<StandardReportTemplate.Row> rows) {
        try {
            Locale locale = I18n.getInstance().getLocale();
            byte[] xlsx = StandardReportTemplate.build(report.getName(), rows,
                    locale != null && "de".equals(locale.getLanguage()) ? Locale.GERMAN : Locale.ENGLISH);
            JEVisFile template = new JEVisFileImp(ReportTemplateRows.fileName(report.getName()), xlsx);
            JEVisSample templateSample = report.getAttribute("Template").buildSample(new DateTime(), template, StandardReportTemplate.NOTE);
            templateSample.commit();
        } catch (Exception e) {
            logger.error("Could not write the standard template of report {}", report.getID(), e);
            org.jevis.jeconfig.application.ui.Notify.error(I18n.getInstance().getString("plugin.object.report.dialog.wizard.error.template.header") + " (" + e.getMessage() + ")");
        }
    }

    private void addData(List<ReportLink> newList) {
        Optional<Integer> optional_maxDataSheetNumber = sheetList.stream().filter(s -> s.contains("Data")).map(s -> {
            s = s.replaceAll("\\D+", "");
            if (!s.isEmpty()) {
                return Integer.valueOf(s);
            } else {
                return 0;
            }
        }).max(Integer::compareTo);
        int maxDataSheetnumber = 0;
        if (optional_maxDataSheetNumber.isPresent()) {
            maxDataSheetnumber = optional_maxDataSheetNumber.get();
        }
        Optional<Integer> optional_maxTextSheetNumber = sheetList.stream().filter(s -> s.contains("Text")).map(s -> {
            s = s.replaceAll("\\D+", "");
            if (!s.isEmpty()) {
                return Integer.valueOf(s);
            } else {
                return 0;
            }
        }).max(Integer::compareTo);
        int maxTextSheetnumber = 0;
        if (optional_maxTextSheetNumber.isPresent()) {
            maxTextSheetnumber = optional_maxTextSheetNumber.get();
        }


        List<ReportLink> newDataLinks = filterReportDataLinks(newList);
        List<ReportLink> newTextLinks = filterReportTextLinks(newList);
        logger.debug("textlinks");
        logger.debug(newTextLinks);

        if (newDataLinks != null) {
            if (newDataLinks.size() > 0) {
                for (List<ReportLink> partition : Lists.partition(newDataLinks, 17)) {
                    maxDataSheetnumber++;
                    addDataContent(partition, maxDataSheetnumber);

                }
            }
        }
        if (newTextLinks != null) {
            if (newTextLinks.size() > 0) {
                for (List<ReportLink> partition : Lists.partition(newTextLinks, 17)) {
                    maxTextSheetnumber++;
                    addTextContent(partition, maxTextSheetnumber);

                }
            }
        }
    }

    private JEVisFile writeTemplate(String templateName) throws IOException {
        DateTime now = new DateTime();
        templateName += "_template_" + now.toString("YYYYMMdd");
        Path templatePath = Files.createTempFile("template", "xlsx");
        File templateFile = new File(templatePath.toString());
        templateFile.deleteOnExit();
        workbook.write(Files.newOutputStream(templateFile.toPath()));
        workbook.close();
        return new JEVisFileImp(templateName + ".xlsx", templateFile);
    }

    private void delete(List<ReportLink> deleteReportLinks) {

        List<ReportLink> deleteDataLinks = filterReportDataLinks(deleteReportLinks);
        List<ReportLink> deleteTextLinks = filterReportTextLinks(deleteReportLinks);

        for (ReportLink rl : deleteDataLinks) {
            removeDataCell(rl);
        }
        for (ReportLink rl : deleteTextLinks) {
            removeTextCell(rl);
        }
    }

    private void removeDataCell(ReportLink reportLink) {
        logger.debug("Delete: {}", reportLink);
        Sheet sheet = workbook.getSheet(reportLink.getSheet());
        Cell cell = sheet.getRow(reportLink.getCellAddress().getRow()).getCell(reportLink.getCellAddress().getColumn());
        cell.removeCellComment();
        removeDataCellContent(sheet, reportLink.getCellAddress());
        try {
            reportLink.getJeVisObject().delete();
        } catch (Exception e) {
            logger.error(e);
        }
    }

    private void removeTextCell(ReportLink reportLink) {
        logger.debug("Delete: {}", reportLink);
        Sheet sheet = workbook.getSheet(reportLink.getSheet());
        Cell cell = sheet.getRow(reportLink.getCellAddress().getRow()).getCell(reportLink.getCellAddress().getColumn());
        cell.removeCellComment();
        removeTextCellContent(sheet, reportLink.getCellAddress());
        try {
            reportLink.getJeVisObject().delete();
        } catch (Exception e) {
            logger.error(e);
        }
    }

    private void removeDataCellContent(Sheet sheet, CellAddress cellAddress) {
        getOrCreateCell(sheet, cellAddress.getRow(), cellAddress.getColumn()).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow() - 1, cellAddress.getColumn()).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow() - 2, cellAddress.getColumn()).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow(), cellAddress.getColumn() + 1).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow() - 1, cellAddress.getColumn() + 1).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow() - 2, cellAddress.getColumn() + 1).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow(), cellAddress.getColumn() + 2).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow() - 1, cellAddress.getColumn() + 2).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow() - 2, cellAddress.getColumn() + 2).setBlank();
    }

    private void removeTextCellContent(Sheet sheet, CellAddress cellAddress) {
        getOrCreateCell(sheet, cellAddress.getRow(), cellAddress.getColumn()).setBlank();
        getOrCreateCell(sheet, cellAddress.getRow() + 1, cellAddress.getColumn()).setBlank();

    }

    private void init() {
        reportWizardDialog = new org.jevis.jeconfig.application.ui.SucDialog<>(I18n.getInstance().getString("plugin.configuration.reportwizard.title"), I18n.getInstance().getString("plugin.configuration.reportwizard.header"), org.jevis.jeconfig.application.ui.SucDialog.Size.L);
        Stage stage = (Stage) reportWizardDialog.getDialogPane().getScene().getWindow();
        /* the row table has nine columns: the standard width of a large dialog cuts the names and choices */
        reportWizardDialog.getDialogPane().setPrefWidth(Math.min(1440, javafx.stage.Screen.getPrimary().getVisualBounds().getWidth() - 80));

        Node header = DialogHeader.getDialogHeader(JEConfig.getSVGImage(Icon.WIZARD_HAT, 32, 32), I18n.getInstance().getString("plugin.object.report.dialog.header"));

        VBox vBox = new VBox(6);
        vBox.setFillWidth(true);

        Button addMultiple = new Button("", JEConfig.getSVGImage(Icon.PLUS, 16, 16));

        ComboBox<ReportType> reportTypeComboBox = getReportTypeComboBox();
        reportTypeComboBox.getSelectionModel().selectedItemProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue != oldValue) {
                reportType = newValue;
            }
        });

        updateTabPane();

        addMultiple.setOnAction(event -> {
            if (reportType == ReportType.STANDARD) {
                openMultiSelect();
            } else {
                openSingleSelect();
            }
        });


        ButtonType okType = new ButtonType(I18n.getInstance().getString("graph.dialog.ok"), ButtonBar.ButtonData.OK_DONE);
        ButtonType cancelType = new ButtonType(I18n.getInstance().getString("graph.dialog.cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);

        reportWizardDialog.getDialogPane().getButtonTypes().addAll(cancelType, okType);

        Button okButton = (Button) reportWizardDialog.getDialogPane().lookupButton(okType);
        okButton.setDefaultButton(true);

        Button cancelButton = (Button) reportWizardDialog.getDialogPane().lookupButton(cancelType);
        cancelButton.setCancelButton(true);

        okButton.setOnAction(event -> {
            this.result = Result.OK;
            reportWizardDialog.close();
        });

        cancelButton.setOnAction(event -> {
            result = Result.CANCEL;
            reportWizardDialog.close();
        });

        Separator separator = new Separator(Orientation.HORIZONTAL);
        separator.setPadding(new Insets(8, 0, 8, 0));

        vBox.getChildren().add(header);
        vBox.getChildren().add(tabPane);
        vBox.getChildren().add(reportTypeComboBox);
        vBox.getChildren().add(addMultiple);
        vBox.getChildren().add(separator);

        /* the dialog takes its height from the content: without a height only the header row of the rows is visible */
        tabPane.setMinHeight(240);
        tabPane.setPrefHeight(460);
        VBox.setVgrow(tabPane, Priority.ALWAYS);

        reportWizardDialog.getDialogPane().setContent(vBox);
    }

    private void updateTabPane() {
        if (standardTemplate) {
            /* tender point 07: the rows of the standard template, 15 per tab as the wizard fills them */
            int number = 0;
            for (List<JEVisObject> part : Lists.partition(standardLinkObjects, 15)) {
                ReportSheet reportSheet = new ReportSheet(ds, this);
                reportSheet.setText("Data " + number++);
                reportSheet.loadReportLinks(part);
                tabPane.getTabs().add(reportSheet);
            }
            if (tabPane.getTabs().isEmpty()) {
                ReportSheet firstSheet = new ReportSheet(ds, this);
                firstSheet.setText("Data 0");
                tabPane.getTabs().add(firstSheet);
            }
        } else if (cellJevisMap != null && !cellJevisMap.isEmpty()) {
            for (Map.Entry<String, Map<CellAddress, JEVisObject>> entry : cellJevisMap.entrySet()) {
                String s = entry.getKey();
                Map<CellAddress, JEVisObject> cellAddressJEVisObjectMap = entry.getValue();

                ReportSheet reportSheet = new ReportSheet(ds, this);
                reportSheet.setText(s);

                reportSheet.updateGridPane(cellAddressJEVisObjectMap);

                tabPane.getTabs().add(reportSheet);
            }
        } else {
            ReportSheet firstSheet = new ReportSheet(ds, this);
            firstSheet.setText("Data 0");

            tabPane.getTabs().add(firstSheet);
        }
    }

    private ComboBox<ReportType> getReportTypeComboBox() {
        ComboBox<ReportType> box = new ComboBox<>();

        box.setItems(FXCollections.observableArrayList(ReportType.values()));

        box.getSelectionModel().select(ReportType.STANDARD);

        final String keyStandard = I18n.getInstance().getString("plugin.object.report.dialog.typ.standard");
        final String keyAllAttributes = I18n.getInstance().getString("plugin.object.report.dialog.typ.allattributes");

        Callback<ListView<ReportType>, ListCell<ReportType>> cellFactory = new Callback<javafx.scene.control.ListView<ReportType>, ListCell<ReportType>>() {
            @Override
            public ListCell<ReportType> call(javafx.scene.control.ListView<ReportType> param) {
                return new ListCell<ReportType>() {
                    @Override
                    protected void updateItem(ReportType reportType, boolean empty) {
                        super.updateItem(reportType, empty);
                        if (empty || reportType == null) {
                            setText("");
                        } else {
                            String text = "";
                            switch (reportType) {
                                case STANDARD:
                                    text = keyStandard;
                                    break;
                                case ALL_ATTRIBUTES:
                                    text = keyAllAttributes;
                                    break;
                            }
                            setText(text);
                        }
                    }
                };
            }
        };
        box.setCellFactory(cellFactory);
        box.setButtonCell(cellFactory.call(null));

        return box;
    }

    private void openMultiSelect() {

        TreeSelectionDialog selectionDialog = new TreeSelectionDialog(ds, new ArrayList<>(), SelectionMode.MULTIPLE, new ArrayList<>(), true);

        selectionDialog.setOnCloseRequest(event -> {
            if (selectionDialog.getResponse() == Response.OK) {
                logger.trace("Selection Done");

                List<UserSelection> userSelection = selectionDialog.getUserSelection();
                ReportSheet currentSheet = (ReportSheet) tabPane.getSelectionModel().getSelectedItem();

                for (UserSelection us : userSelection) {
                    currentSheet = getFirstSheetWithEmptySlots(currentSheet);

                    ReportSheet finalCurrentSheet = currentSheet;
                    Platform.runLater(() -> tabPane.getSelectionModel().select(finalCurrentSheet));

                    ReportLink newLink = new ReportLink("", us.getSelectedObject().getID(), false, "",
                            new ReportAttribute("Value",
                                    new ReportPeriodConfiguration(AggregationPeriod.NONE, ManipulationMode.NONE, PeriodMode.CURRENT, FixedPeriod.NONE)));
                    if (us.getSelectedAttribute() != null) {
                        newLink.getReportAttribute().setAttributeName(us.getSelectedAttribute().getName());
                    } else {
                        newLink.getReportAttribute().setAttributeName("Value");
                    }

                    currentSheet.updateName(newLink);

                    currentSheet.createNewReportLink(false, newLink);
                }
            }
        });
        selectionDialog.show();
    }

    public ReportSheet getFirstSheetWithEmptySlots(ReportSheet currentSheet) {
        if (currentSheet.getRow() < 50 / 3) {
            return currentSheet;
        } else if (tabPane.getTabs().size() > tabPane.getTabs().indexOf(currentSheet) + 1) {
            ReportSheet nextSheet = (ReportSheet) tabPane.getTabs().get(tabPane.getTabs().indexOf(currentSheet) + 1);
            return getFirstSheetWithEmptySlots(nextSheet);
        } else {
            ReportSheet newSheet = new ReportSheet(ds, this);
            newSheet.setText("Data " + tabPane.getTabs().size());
            tabPane.getTabs().add(newSheet);
            return getFirstSheetWithEmptySlots(newSheet);
        }
    }

    private void openSingleSelect() {
        List<JEVisClass> classes = new ArrayList<>();

        for (String className : TreeSelectionDialog.allData) {
            try {
                classes.add(ds.getJEVisClass(className));
            } catch (Exception e) {
                logger.error("Could not get JEVisClass for {}", className, e);
            }
        }

        TreeSelectionDialog selectionDialog = new TreeSelectionDialog(ds, classes, SelectionMode.SINGLE, new ArrayList<>(), true);

        selectionDialog.setOnCloseRequest(event -> {
            if (selectionDialog.getResponse() == Response.OK) {
                logger.trace("Selection Done");

                List<UserSelection> userSelection = selectionDialog.getUserSelection();

                for (UserSelection us : userSelection) {

                    allAttributesRootObject = us.getSelectedObject();

                    JEVisClass directoryClass = null;
                    try {
                        directoryClass = ds.getJEVisClass("Directory");
                        createAllAttributeLinks(directoryClass, us.getSelectedObject());
                    } catch (Exception e) {
                        logger.error(e);
                    }

                }
            }
        });
        selectionDialog.show();
    }

    private void createAllAttributeLinks(JEVisClass directoryClass, JEVisObject selectedObject) throws JEVisException {

        if (!directoryClass.getHeirs().contains(selectedObject.getJEVisClass())) {
            ReportLink newLink = new ReportLink("", selectedObject.getID(), false, "", null);
            //TODO enable again
//            updateName(newLink);
//            createNewReportLink(false, newLink);
        }

        try {
            for (JEVisObject jeVisObject : selectedObject.getChildren()) {
                createAllAttributeLinks(directoryClass, jeVisObject);
            }
        } catch (Exception e) {
            logger.error("Could not create attribute link for object {}:{}", selectedObject.getName(), selectedObject.getID());
        }
    }

    public void loadTemplate(JEVisFile jeVisFile, List<JEVisObject> listReportLinkObjects) throws IOException, NullPointerException {
        ByteArrayInputStream byteArrayInputStream = new ByteArrayInputStream(jeVisFile.getBytes());
        workbook = new XSSFWorkbook(byteArrayInputStream);
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            sheetList.add(workbook.getSheetAt(i).getSheetName());
        }
        cellJevisMap = new TreeMap<>();
        for (String sheetName : sheetList) {
            if (sheetName.contains("Data")) {
                logger.debug("load Excel sheet: {}", sheetName);
                XSSFSheet sheet = workbook.getSheet(sheetName);
                cellJevisMap.put(sheet.getSheetName(), new TreeMap<>());
                for (Map.Entry<CellAddress, XSSFComment> entry : sheet.getCellComments().entrySet()) {
                    String variable = getVariableFromComment(entry.getValue());
                    Optional<JEVisObject> jevisobject = listReportLinkObjects.stream().filter(jeVisObject -> jeVisObject.getName().equals(variable)).findFirst();
                    if (jevisobject.isPresent()) {
                        cellJevisMap.get(sheet.getSheetName()).put(entry.getKey(), jevisobject.get());
                        logger.debug("load DP key {} with object name {}", entry.getKey(), jevisobject.get().getName());
                    }
                }
            } else if (sheetName.contains("Text")) {
                XSSFSheet sheet = workbook.getSheet(sheetName);
                cellJevisMap.put(sheet.getSheetName(), new TreeMap<>());
                Iterator<Cell> cellIterator = sheet.getRow(0).cellIterator();
                while (cellIterator.hasNext()) {
                    Cell cell = cellIterator.next();
                    logger.debug(cell.getStringCellValue());
                    if (!cell.getStringCellValue().isEmpty()) {
                        Optional<JEVisObject> jevisobject = listReportLinkObjects.stream().filter(jeVisObject -> jeVisObject.getName().equals(cell.getStringCellValue())).findFirst();
                        if (jevisobject.isPresent()) {
                            cellJevisMap.get(sheet.getSheetName()).put(cell.getAddress(), jevisobject.get());
                            logger.debug(cellJevisMap.get(sheet.getSheetName()));
                            logger.debug("load DP with cell address {} and object name {}", cell.getAddress(), jevisobject.get().getName());
                        }
                    }
                }
            }
        }
        logger.debug(cellJevisMap);
    }

    private String getVariableFromComment(XSSFComment xssfComment) {
        String first = "items=";
        String commentString = xssfComment.getString().getString();
        if (commentString.contains("jx:each")) {
            return commentString.substring(commentString.indexOf(first) + first.length(), commentString.indexOf("var=")).replace("\"", "").trim().replace(".value", "");
        } else {
            return null;
        }
    }

    private JEVisFile createAllAttributesTemplate(String templateName) throws IOException, JEVisException {
        if (templateName == null || templateName.equals("")) {
            templateName = "template";
        }
        DateTime now = new DateTime();
        templateName += "_template_" + now.toString("YYYYMMdd");
        XSSFWorkbook workbook = new XSSFWorkbook(); //create workbook

        XSSFFont defaultFont = workbook.createFont();
        defaultFont.setFontHeightInPoints((short) 10);
        defaultFont.setFontName("Arial");
        defaultFont.setColor(IndexedColors.BLACK.getIndex());
        defaultFont.setBold(false);
        defaultFont.setItalic(false);

        XSSFFont boldFont = workbook.createFont();
        boldFont.setFontHeightInPoints((short) 10);
        boldFont.setFontName("Arial");
        boldFont.setColor(IndexedColors.BLACK.getIndex());
        boldFont.setBold(true);
        boldFont.setItalic(false);

        XSSFFont boldHeaderFont = workbook.createFont();
        boldHeaderFont.setFontHeightInPoints((short) 12);
        boldHeaderFont.setFontName("Arial");
        boldHeaderFont.setColor(IndexedColors.BLACK.getIndex());
        boldHeaderFont.setBold(true);
        boldHeaderFont.setItalic(false);

        CellStyle defaultStyle = workbook.createCellStyle();
        defaultStyle.setFont(defaultFont);

        CellStyle boldStyle = workbook.createCellStyle();
        boldStyle.setFont(boldFont);

        CellStyle boldHeaderStyle = workbook.createCellStyle();
        boldHeaderStyle.setFont(boldHeaderFont);

        XSSFDataFormat dataFormatDates = workbook.createDataFormat();
        dataFormatDates.putFormat((short) 165, "YYYY-MM-dd HH:MM:ss");
        CellStyle cellStyleDates = workbook.createCellStyle();
        cellStyleDates.setDataFormat((short) 165);
        cellStyleDates.setFont(defaultFont);

        CellStyle cellStyleValues = workbook.createCellStyle();
        cellStyleValues.setDataFormat((short) 4);
        cellStyleValues.setFont(defaultFont);

        JEVisClass directoryClass = ds.getJEVisClass(JC.Directory.name);

        if (directoryClass.getHeirs().contains(allAttributesRootObject.getJEVisClass())) {
            for (JEVisObject sheetObject : allAttributesRootObject.getChildren()) {

                Sheet sheet = workbook.createSheet(sheetObject.getName()); //create sheet
                Cell firstCell = getOrCreateCell(sheet, 0, 0);

                columnIndex = 0;
                maxColumnIndex = 0;
                rowIndex = 0;
                maxRowIndex = 0;

                createCellsForChildren(directoryClass, sheet, boldHeaderStyle, defaultStyle, boldStyle, sheetObject);

                String lastCellColumnName = CellReference.convertNumToColString(maxColumnIndex + 2);
                String lastCellCommentText = "jx:area(lastCell=\"" + lastCellColumnName + (maxRowIndex + 1) + "\")";
                addComment(workbook, sheet, 0, 0, "JEVis", lastCellCommentText);
            }

        }

        Path templatePath = Files.createTempFile("template", "xlsx");
        File templateFile = new File(templatePath.toString());
        templateFile.deleteOnExit();
        workbook.write(new FileOutputStream(templateFile));
        workbook.close();
        return new JEVisFileImp(templateName + ".xlsx", templateFile);
    }

    private void addDataContent(List<ReportLink> links, int number) {
        logger.debug("Create Sheet Data{} with {} links", number, links);

        XSSFDataFormat dataFormatDates = workbook.createDataFormat();
        dataFormatDates.putFormat((short) 165, "YYYY-MM-dd HH:MM:ss");
        CellStyle cellStyleDates = workbook.createCellStyle();
        cellStyleDates.setDataFormat((short) 165);

        CellStyle cellStyleValues = workbook.createCellStyle();
        cellStyleValues.setDataFormat((short) 4);


        setExcelDataContent(links, workbook, number, cellStyleDates, cellStyleValues);
    }

    private void addTextContent(List<ReportLink> links, int number) {
        logger.debug("Create Sheet Data{} with {} links", number, links);

        XSSFDataFormat dataFormatDates = workbook.createDataFormat();
        dataFormatDates.putFormat((short) 165, "YYYY-MM-dd HH:MM:ss");
        CellStyle cellStyleDates = workbook.createCellStyle();
        cellStyleDates.setDataFormat((short) 165);

        CellStyle cellStyleValues = workbook.createCellStyle();
        cellStyleValues.setDataFormat((short) 4);


        setExcelTextContent(links, workbook, number, cellStyleDates, cellStyleValues);
    }

    private void setExcelTextContent(List<ReportLink> links, XSSFWorkbook workbook, int number, CellStyle cellStyleDates, CellStyle cellStyleValues) {


        int sheetWidth = links.size();
        Sheet sheet = workbook.createSheet("Text" + number); //create sheet
        Cell firstCell = getOrCreateCell(sheet, 0, 0);
        String lastCellColumnName = CellReference.convertNumToColString(sheetWidth);
        String lastCellCommentText = "jx:area(lastCell=\"" + lastCellColumnName + 3 + "\")";
        addComment(workbook, sheet, 0, 0, "JEVis", lastCellCommentText);


        for (int i = 0; i < links.size(); i++) {
            ReportLink rl = links.get(i);
            Cell cell = getOrCreateCell(sheet, 0, (i + 1));

            cell.setCellValue(rl.getTemplateVariableName());

            Cell cell2 = getOrCreateCell(sheet, 1, (i + 1));
            String string = "${" +
                    rl.getTemplateVariableName() +
                    ".Value.value" +
                    "}";
            cell2.setCellValue(string);

        }

    }


    private void setExcelDataContent(List<ReportLink> links, XSSFWorkbook workbook, int number, CellStyle cellStyleDates, CellStyle cellStyleValues) {

        List<ReportLink> dataLinks = links.stream().filter(reportLink -> {
            try {
                return ds.getObject(reportLink.getJEVisId()).getJEVisClass().getName().equals(JC.Data.name) || ds.getObject(reportLink.getJEVisId()).getJEVisClass().getName().equals(JC.Data.CleanData.name);
            } catch (JEVisException e) {
                throw new RuntimeException(e);
            }
        }).collect(Collectors.toList());

        logger.debug(dataLinks);

        int sheetWidth = links.size() * 3;
        XSSFSheet sheet = workbook.createSheet("Data" + number); //create sheet
        Cell firstCell = getOrCreateCell(sheet, 0, 0);
        String lastCellColumnName = CellReference.convertNumToColString(sheetWidth);
        String lastCellCommentText = "jx:area(lastCell=\"" + lastCellColumnName + 3 + "\")";
        addComment(workbook, sheet, 0, 0, "JEVis", lastCellCommentText);

        int counter = 2;

        for (int i = 0; i < links.size(); i++) {
            ReportLink rl = links.get(i);
            Cell cell = getOrCreateCell(sheet, 0, ((i + 1) + (counter - 2)));
            cell.setCellValue(rl.getName());
            Cell cell2 = getOrCreateCell(sheet, 0, ((i + 1) + counter - 1));
            cell2.setCellValue(rl.getReportAttribute().getReportPeriodConfiguration().getAggregationText() + "_" +
                    rl.getReportAttribute().getReportPeriodConfiguration().getReportManipulation());
            Cell cell3 = getOrCreateCell(sheet, 0, ((i + 1) + counter));
            cell3.setCellValue(rl.getReportAttribute().getReportPeriodConfiguration().getPeriodMode().toString());

            counter = counter + 2;
        }

        counter = 2;
        for (int i = 0; i < links.size(); i++) {
            ReportLink rl = links.get(i);
            Cell cell = getOrCreateCell(sheet, 1, ((i + 1) + (counter - 2)));
            cell.setCellValue("Date");
            Cell cell2 = getOrCreateCell(sheet, 1, ((i + 1) + counter - 1));
            cell2.setCellValue("Value");
            Cell cell3 = getOrCreateCell(sheet, 1, ((i + 1) + counter));
            cell3.setCellValue("Unit");

            counter = counter + 2;
        }

        counter = 2;
        for (int i = 0; i < links.size(); i++) {
            ReportLink rl = links.get(i);
            Cell cell = getOrCreateCell(sheet, 2, ((i + 1) + (counter - 2)));
            cell.setCellValue("${data.timestamp}");
            cell.setCellStyle(cellStyleDates);
            sheet.getColumnHelper().setColDefaultStyle(((i + 1) + (counter - 2)), cellStyleDates);
            Cell cell2 = getOrCreateCell(sheet, 2, ((i + 1) + counter - 1));
            cell2.setCellValue("${data.value}");
            cell2.setCellStyle(cellStyleValues);
            sheet.getColumnHelper().setColDefaultStyle(((i + 1) + (counter - 1)), cellStyleValues);
            Cell cell3 = getOrCreateCell(sheet, 2, ((i + 1) + counter));
            cell3.setCellValue("${data.unit}");
            String columnName = CellReference.convertNumToColString((i + 1) + counter);
            String commentText = "jx:each(items=\"" + rl.getTemplateVariableName() + ".value\" var=\"data\" lastCell=\"" + columnName + 3 + "\")";
            addComment(workbook, sheet, 2, ((i + 1) + (counter - 2)), "JEVis", commentText);

            counter = counter + 2;
        }
    }

    private void createCellsForChildren(JEVisClass directoryClass, Sheet sheet, CellStyle boldHeader, CellStyle defaultStyle, CellStyle boldStyle, JEVisObject sheetObject) throws JEVisException {

        for (JEVisObject jeVisObject : sheetObject.getChildren()) {
            if (directoryClass.getHeirs().contains(jeVisObject.getJEVisClass())) {
                Cell cell = getOrCreateCell(sheet, rowIndex, columnIndex);
                cell.setCellValue(jeVisObject.getName());
                cell.setCellStyle(boldHeader);

                columnIndex++;
                rowIndex++;
                maxColumnIndex = Math.max(maxColumnIndex, columnIndex);
                maxRowIndex = Math.max(maxRowIndex, rowIndex);

                createCellsForChildren(directoryClass, sheet, boldHeader, defaultStyle, boldStyle, jeVisObject);

                rowIndex++;
                maxColumnIndex = Math.max(maxColumnIndex, columnIndex);
                maxRowIndex = Math.max(maxRowIndex, rowIndex);
                columnIndex--;
            } else {
                Cell cell = getOrCreateCell(sheet, rowIndex, columnIndex);
                cell.setCellValue(jeVisObject.getName());
                cell.setCellStyle(boldStyle);

                rowIndex++;

                for (JEVisAttribute jeVisAttribute : jeVisObject.getAttributes()) {

                    String attributeName = I18nWS.getInstance().getAttributeName(jeVisAttribute);
                    Cell attributeCell = getOrCreateCell(sheet, rowIndex, columnIndex + 1);
                    attributeCell.setCellValue(attributeName);
                    attributeCell.setCellStyle(boldStyle);

                    Cell attributeCommand = getOrCreateCell(sheet, rowIndex, columnIndex + 2);
                    String templateVariableName = NameFormatter.createVariableName(jeVisObject);
                    attributeCommand.setCellValue("${" + templateVariableName + "." + jeVisAttribute.getName() + ".value}");
                    attributeCommand.setCellStyle(defaultStyle);

                    rowIndex++;
                }

                maxColumnIndex = Math.max(maxColumnIndex, columnIndex);
                maxRowIndex = Math.max(maxRowIndex, rowIndex);

                createCellsForChildren(directoryClass, sheet, boldHeader, defaultStyle, boldStyle, jeVisObject);

                rowIndex++;

                maxColumnIndex = Math.max(maxColumnIndex, columnIndex);
                maxRowIndex = Math.max(maxRowIndex, rowIndex);
            }
        }
    }

    private Cell getOrCreateCell(Sheet sheet, int rowIdx, int colIdx) {
        Row row = sheet.getRow(rowIdx);
        if (row == null) {
            row = sheet.createRow(rowIdx);
        }

        Cell cell = row.getCell(colIdx);
        if (cell == null) {
            cell = row.createCell(colIdx);
        }

        return cell;
    }

    private void addComment(Workbook workbook, Sheet sheet, int rowIdx, int colIdx, String author, String commentText) {
        CreationHelper factory = workbook.getCreationHelper();
        //get an existing cell or create it otherwise:
        Cell cell = getOrCreateCell(sheet, rowIdx, colIdx);

        ClientAnchor anchor = factory.createClientAnchor();
        //i found it useful to show the comment box at the bottom right corner
        anchor.setCol1(cell.getColumnIndex() + 1); //the box of the comment starts at this given column...
        anchor.setCol2(cell.getColumnIndex() + 3); //...and ends at that given column
        anchor.setRow1(rowIdx + 1); //one row below the cell...
        anchor.setRow2(rowIdx + 5); //...and 4 rows high

        Drawing<?> drawing = sheet.createDrawingPatriarch();
        Comment comment = drawing.createCellComment(anchor);
        //set the comment text and author
        comment.setString(factory.createRichTextString(commentText));
        comment.setAuthor(author);

        cell.setCellComment(comment);
    }

    private List<ReportLink> filterReportDataLinks(List<ReportLink> reportLinkList) {
        return reportLinkList.stream().filter(reportLink -> {
            try {
                return ds.getObject(reportLink.getJEVisId()).getJEVisClass().getName().equals(JC.Data.name) || ds.getObject(reportLink.getJEVisId()).getJEVisClass().getName().equals(JC.Data.CleanData.name);
            } catch (Exception e) {
                logger.error(e);
            }
            return false;
        }).collect(Collectors.toList());
    }


    private List<ReportLink> filterReportTextLinks(List<ReportLink> reportLinkList) {
        return reportLinkList.stream().filter(reportLink -> {
            try {
                return ds.getObject(reportLink.getJEVisId()).getJEVisClass().getName().equals(JC.StringData.name);
            } catch (Exception e) {
                logger.error(e);
            }
            return false;
        }).collect(Collectors.toList());
    }

    public String getWizardType() {
        return wizardType;
    }

    /** tender point 07: the report's template is the generated standard template */
    public boolean isStandardTemplate() {
        return standardTemplate;
    }

    public ReportType getReportType() {
        return reportType;
    }

    public Result getResult() {
        return result;
    }

    public TabPane getTabPane() {
        return tabPane;
    }

    private enum Result {
        OK, CANCEL
    }
}
