/**
 * Copyright (C) 2009 - 2014 Envidatec GmbH <info@envidatec.com>
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.sample.tableview;

import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.util.Callback;
import org.apache.commons.validator.routines.DoubleValidator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.object.ValueFormat;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeapi.ws.SampleHistoryEntry;
import org.jevis.jeconfig.application.correction.Corrections;
import org.jevis.jeconfig.application.correction.SampleHistoryDialog;
import org.jevis.jeconfig.dialog.ImageViewerDialog;
import org.jevis.jeconfig.dialog.PDFViewerDialog;
import org.jevis.jeconfig.dialog.ProgressForm;
import org.jevis.jeconfig.plugin.unit.SamplingRateUI;
import org.jevis.jeconfig.tool.ToggleSwitchPlus;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.Period;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

import java.io.File;
import java.text.NumberFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * The CSVExportTableSampleTable can edit and delete all given sample for an attribute.
 * <p>
 * TODO:
 * - Filter for Value > x
 * - implement an good way to show input errors of new samples
 *
 * @author Florian Simon <florian.simon@envidatec.com>
 */
public class SampleTable extends TableView<TableSample> {
    private final static Logger logger = LogManager.getLogger(SampleTable.class);
    private final static Color COLOR_ERROR = Color.INDIANRED;
    private final DateTimeFormatter dateViewFormat;
    private final JEVisAttribute attribute;
    private final Set<TableSample> changedSamples = new HashSet<>();
    private final BooleanProperty deleteInBetween = new SimpleBooleanProperty(false);
    private final BooleanProperty deleteSelected = new SimpleBooleanProperty(false);
    private final BooleanProperty needSave = new SimpleBooleanProperty(false);
    private final ObservableList<TableSample> data = FXCollections.observableArrayList();
    private final DateTimeZone dateTimeZone;
    private final NumberFormat nf = NumberFormat.getInstance(I18n.getInstance().getLocale());
    /**
     * Format of the values while they are not edited, see {@link #valueDisplayFormat(JEVisAttribute)}
     */
    private final NumberFormat displayFormat;
    private final DoubleValidator validator = DoubleValidator.getInstance();
    /**
     * Text of the "Data Notes" objects of the attribute's object, by timestamp in millis (#2238)
     */
    private final Map<Long, String> dataNotes = new ConcurrentHashMap<>();
    /**
     * R11: whether overwriting or deleting values of this attribute needs a reason (raw rows), and the correction
     * history of the shown range by sample timestamp in millis
     */
    private final boolean correctionsTracked;
    private volatile Map<Long, List<SampleHistoryEntry>> corrections = new ConcurrentHashMap<>();
    boolean canDelete = false;
    private DateTime minDate = null;
    private DateTime maxDate = null;

    /**
     * Create an SampleEditor table for the given JEVisSamples.
     *
     * @param attribute
     * @param samples
     */
    public SampleTable(JEVisAttribute attribute, DateTimeZone dateTimeZone, List<JEVisSample> samples) {
        super();
        this.attribute = attribute;
        this.dateTimeZone = dateTimeZone;
        this.dateViewFormat = DateTimeFormat.forPattern("yyyy-MM-dd HH:mm:ssZ").withZone(dateTimeZone);
        this.displayFormat = valueDisplayFormat(attribute);
        this.correctionsTracked = Corrections.needsReason(attribute);

        try {
            if (attribute.getObject().getDataSource().getCurrentUser().canWrite(attribute.getObject().getID())) {
                canDelete = true;
            }
        } catch (Exception ex) {
            logger.error(ex);
        }

        setEditable(true);

        setPlaceholder(new Label(I18n.getInstance().getString("sampleeditor.confirmationdialog.nodata")));


        setMinWidth(555d);//TODo: replace Dirty workaround

        setPrefHeight(200d);//TODo: replace Dirty workaround
        //setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        getSelectionModel().setSelectionMode(SelectionMode.SINGLE);


        TableColumn<TableSample, Boolean> selectionColumn = createSelectionColumn(I18n.getInstance().getString("sampleeditor.confirmationdialog.column.select"));
        TableColumn<TableSample, DateTime> timeStampColumn = createTimeStampColumn(I18n.getInstance().getString("sampleeditor.confirmationdialog.column.time"));
        TableColumn<TableSample, Object> valueCol = createValueColumn(I18n.getInstance().getString("sampleeditor.confirmationdialog.column.value"));
        TableColumn<TableSample, String> noteColumn = createNoteColumn(I18n.getInstance().getString("sampleeditor.confirmationdialog.column.note"));
        TableColumn<TableSample, String> dataNotesColumn = null;
        if (hasDataNotes(attribute)) {
            dataNotesColumn = createDataNotesColumn(I18n.getInstance().getString("plugin.notes.title"));
        }

        try {
            if (attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.DOUBLE || attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.LONG) {
                valueCol.comparatorProperty().setValue(new Comparator<Object>() {
                    @Override
                    public int compare(Object o1, Object o2) {
                        try {
                            Double d1 = Double.parseDouble((String) o1);
                            Double d2 = Double.parseDouble((String) o2);

                            return d1.compareTo(d2);
                        } catch (Exception ex) {
                            logger.error(ex);
                        }
                        return 0;
                    }
                });
            }
        } catch (Exception ex) {
            logger.error(ex);
        }


        /**
         * TODO: implement an nice resize policy where all take the minimum amount of space and the rest goes to value
         */
        setColumnResizePolicy(UNCONSTRAINED_RESIZE_POLICY);
//        setColumnResizePolicy(CONSTRAINED_RESIZE_POLICY);

        selectionColumn.setPrefWidth(70);
        timeStampColumn.setPrefWidth(155);
        noteColumn.setPrefWidth(400);
        valueCol.setPrefWidth(310);

        getColumns().addAll(selectionColumn, timeStampColumn, valueCol, noteColumn);
        if (isOfDataClass(attribute, Collections.singletonList("Clean Data"))) {
            /* R12: readable marks (estimated, gap filled, limit, ...) of clean values instead of raw note tokens */
            TableColumn<TableSample, String> markColumn = createMarkColumn(
                    org.jevis.jeconfig.application.navigation.PluginSidebar.text("sampleeditor.column.mark", "Kennzeichnung", "Mark"));
            markColumn.setPrefWidth(260);
            getColumns().add(markColumn);
        }
        if (dataNotesColumn != null) {
            dataNotesColumn.setPrefWidth(300);
            getColumns().add(dataNotesColumn);
            loadDataNotes();
        }
        if (correctionsTracked) {
            TableColumn<TableSample, Integer> correctionColumn = createCorrectionColumn(
                    org.jevis.jeconfig.application.navigation.PluginSidebar.text("correction.column", "Korrektur", "Correction"));
            correctionColumn.setPrefWidth(90);
            getColumns().add(2, correctionColumn);
            setRowFactory(tableView -> {
                TableRow<TableSample> row = new TableRow<>();
                MenuItem history = new MenuItem(org.jevis.jeconfig.application.navigation.PluginSidebar.text("correction.history.title", "Änderungsverlauf", "Change history"));
                history.setOnAction(event -> showCorrections(row.getItem()));
                ContextMenu rowMenu = new ContextMenu(history);
                row.contextMenuProperty().bind(javafx.beans.binding.Bindings.when(row.emptyProperty()).then((ContextMenu) null).otherwise(rowMenu));
                return row;
            });
        }

//        setEditable(true);

        loadSamples(samples);
        setItems(data);
        editableProperty().addListener((observable, oldValue, newValue) -> {
//            System.out.println("Table.editable: " + newValue);
        });


        nf.setMaximumFractionDigits(200);
        nf.setGroupingUsed(true);
    }

    /**
     * Load the sample into the data model and find the min and max value
     *
     * @param samples
     */
    private void loadSamples(List<JEVisSample> samples) {
        /** TODO: prompt user waring if changedSamples is not empty **/
        changedSamples.clear();
        data.clear();
        samples.forEach(jeVisSample -> {
            try {
                TableSample tableSample = new TableSample(jeVisSample);
                addSampleListener(tableSample);

                data.add(tableSample);
            } catch (Exception ex) {
                logger.error("Error while loading samples in table", ex);
            }
        });

        findMinMaxDate();
        loadCorrections();
    }

    /**
     * R11: loads the correction history of the shown range once (in the background) for the column "Korrektur"
     */
    private void loadCorrections() {
        if (!correctionsTracked || minDate == null || maxDate == null) return;
        DateTime from = minDate;
        DateTime until = maxDate;
        Thread loader = new Thread(() -> {
            Map<Long, List<SampleHistoryEntry>> loaded = Corrections.byTimestamp(Corrections.loadHistory(attribute, from, until));
            corrections = new ConcurrentHashMap<>(loaded);
            Platform.runLater(this::refresh);
        }, "SampleTable corrections");
        loader.setDaemon(true);
        loader.start();
    }

    /** number of corrections at the timestamp of the row */
    private int correctionCount(TableSample tableSample) {
        if (tableSample == null || tableSample.getTimeStamp() == null) return 0;
        List<SampleHistoryEntry> entries = corrections.get(tableSample.getTimeStamp().getMillis());
        return entries == null ? 0 : entries.size();
    }

    /** "Änderungsverlauf" of the timestamp of the row */
    private void showCorrections(TableSample tableSample) {
        if (tableSample == null || tableSample.getTimeStamp() == null) return;
        String rowName = null;
        try {
            rowName = attribute.getObject().getName();
        } catch (Exception ignored) {
        }
        List<SampleHistoryEntry> entries = corrections.getOrDefault(tableSample.getTimeStamp().getMillis(), new ArrayList<>());
        SampleHistoryDialog.show(rowName, tableSample.getTimeStamp(), entries);
    }

    /**
     * R11: read-only column with a marker for timestamps that were corrected; double click shows the history
     */
    private TableColumn<TableSample, Integer> createCorrectionColumn(String columnName) {
        TableColumn<TableSample, Integer> column = new TableColumn<>(columnName);
        column.setEditable(false);
        column.setSortable(false);
        column.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(correctionCount(param.getValue())));
        column.setCellFactory(param -> new TableCell<TableSample, Integer>() {
            {
                setOnMouseClicked(event -> {
                    if (event.getClickCount() == 2 && !isEmpty() && getItem() != null && getItem() > 0) {
                        showCorrections(getTableRow() == null ? null : getTableRow().getItem());
                    }
                });
            }

            @Override
            protected void updateItem(Integer count, boolean empty) {
                super.updateItem(count, empty);
                if (empty || count == null || count == 0) {
                    setText(null);
                    setTooltip(null);
                } else {
                    setText("\u25CF " + count);
                    setTooltip(new Tooltip(SampleHistoryDialog.markerText(count)));
                }
            }
        });
        return column;
    }

    /**
     * Find the min and max timestamp. Used for reloading.
     */
    private void findMinMaxDate() {
        minDate = null;
        maxDate = null;
        getItems().forEach(tableSample -> {
            if (minDate == null || minDate.isAfter(tableSample.getTimeStamp())) {
                minDate = tableSample.getTimeStamp();
            }
            if (maxDate == null || maxDate.isBefore(tableSample.getTimeStamp())) {
                maxDate = tableSample.getTimeStamp();
            }
        });
    }

    /**
     * Return the the oldest date loaded after change
     *
     * @return
     */
    public DateTime getMinDate() {
        findMinMaxDate();
        return minDate;
    }


    /**
     * Return the newest date loaded after change
     *
     * @return
     */
    public DateTime getMaxDate() {
        findMinMaxDate();
        return maxDate;
    }

    /**
     * will be true if the selected data allow an delete in between action
     *
     * @return
     */
    public BooleanProperty deleteInBetweenProperty() {
        return deleteInBetween;
    }

    /**
     * Will be true if the selected data allow an deleting of selected data.
     *
     * @return
     */
    public BooleanProperty deleteSelectedProperty() {
        return deleteSelected;
    }

    public BooleanProperty needSaveProperty() {
        return needSave;
    }

    /**
     * Delete all selected samples
     */
    public void deleteSelectedData() {
        deleteSelectedData(null);
    }

    /**
     * R11: whether overwriting or deleting values of this table needs a reason ("Grund der Korrektur")
     */
    public boolean needsCorrectionReason() {
        return correctionsTracked;
    }

    /**
     * R11: whether saving the changes overwrites existing values (an existing sample with a changed value, note or
     * timestamp), so that a reason is needed
     */
    public boolean changesOverwriteValues() {
        if (!correctionsTracked) return false;
        for (TableSample tableSample : changedSamples) {
            if (!tableSample.isNew() && tableSample.hasChanged()) return true;
        }
        return false;
    }

    /**
     * Delete all selected samples, with the reason of the correction (R11, null for none)
     */
    public void deleteSelectedData(String reason) {
        Corrections.runLogged(reason, this::deleteSelectedDataNow);
    }

    private void deleteSelectedDataNow() {
        if (deleteSelected.getValue()) {
            getItems().forEach(tableSample -> {
                if (tableSample.isSelected()) {
                    try {
                        attribute.deleteSamplesBetween(tableSample.getJEVisSample().getTimestamp(), tableSample.getJEVisSample().getTimestamp());
                    } catch (Exception ex) {
                        logger.error("Error while deleting samples", ex);
                    }
                }
            });
            reloadSamples();
        }
    }

    public DateTime[] findSelectedMinMaxDate() {
        DateTime[] minMax = new DateTime[2];
        DateTime firstDate = null;
        DateTime secondDate = null;
        for (TableSample tableSample : changedSamples) {
            if (firstDate == null) {
                firstDate = tableSample.getTimeStamp();
            } else if (firstDate.isBefore(tableSample.getTimeStamp())) {
                secondDate = tableSample.getTimeStamp();
            } else {
                secondDate = firstDate;
                firstDate = tableSample.getTimeStamp();
            }
        }
        minMax[0] = firstDate;
        minMax[1] = secondDate;
        return minMax;
    }

    /**
     * Delete all samples in between the two selected including the two selected
     */
    public void deleteInBetween() {
        deleteInBetween(null);
    }

    /**
     * Delete all samples in between the two selected, with the reason of the correction (R11, null for none)
     */
    public void deleteInBetween(String reason) {
        Corrections.runLogged(reason, this::deleteInBetweenNow);
    }

    private void deleteInBetweenNow() {
        if (deleteInBetween.getValue()) {
            /**
             DateTime firstDate = null;
             DateTime secondDate = null;
             for (TableSample tableSample : changedSamples) {
             if (firstDate == null) {
             firstDate = tableSample.getTimeStamp();
             } else if (firstDate.isBefore(tableSample.getTimeStamp())) {
             secondDate = tableSample.getTimeStamp();
             } else {
             secondDate = firstDate;
             firstDate = tableSample.getTimeStamp();
             }
             }
             **/
            DateTime[] minMax = findSelectedMinMaxDate();
            DateTime firstDate = minMax[0];
            DateTime secondDate = minMax[1];

            try {
                if (firstDate != null && secondDate != null) {
                    attribute.deleteSamplesBetween(firstDate, secondDate);
                    reloadSamples();
                } else {
                    logger.warn("second timestamp is before first");
                }

            } catch (Exception ex) {
                logger.error("Error while deleting sample", ex);
            }

        }
    }

    public void reloadSamples() {
        findMinMaxDate();
        if (minDate != null && maxDate != null) {
            List<JEVisSample> samples = attribute.getSamples(minDate, maxDate);
            loadSamples(samples);
        }
    }

    private void selectionChanged() {
        logger.debug("selectionChanged: {}", changedSamples.size());

        if (canDelete) {
            deleteInBetween.setValue(changedSamples.size() == 2);
            deleteSelected.setValue(!changedSamples.isEmpty());
        }


    }


    /**
     * Try to commit all changed to the JEVisDataSource
     */
    public void commitChanges() {
        /* R11: overwriting existing raw values needs a reason; "Abbrechen" saves nothing */
        Optional<String> reason = Corrections.askIfNeeded(changesOverwriteValues(), correctionWhat());
        if (!reason.isPresent()) return;
        final String correctionReason = reason.get();

        final ProgressForm pForm = new ProgressForm(I18n.getInstance().getString("plugin.object.waitsave"));

        Task<Void> upload = new Task<Void>() {
            @Override
            protected Void call() throws Exception {

                Corrections.run(correctionReason, () -> new ArrayList<>(changedSamples).forEach(tableSample -> {
                    try {
                        commit(tableSample);
                    } catch (Exception ex) {
                        logger.error("Error while committing sample", ex);
                    }
                }));

                Thread.sleep(60);
                reloadSamples();
                return null;
            }
        };
        upload.setOnSucceeded(event -> pForm.getDialogStage().close());

        upload.setOnCancelled(event -> {
            logger.error(I18n.getInstance().getString("plugin.object.waitsave.canceled"));
            pForm.getDialogStage().hide();
        });

        upload.setOnFailed(event -> {
            logger.error(I18n.getInstance().getString("plugin.object.waitsave.failed"));
            pForm.getDialogStage().hide();
        });

        pForm.activateProgressBar(upload);
        pForm.getDialogStage().show();

        new Thread(upload).start();

    }


    /** description line of the reason dialog: which row is corrected */
    public String correctionWhat() {
        try {
            return String.format(org.jevis.jeconfig.application.navigation.PluginSidebar.text("correction.reason.row",
                    "Werte von „%s“ werden überschrieben oder gelöscht. Der alte Wert bleibt im Änderungsverlauf erhalten.",
                    "Values of \"%s\" are overwritten or deleted. The old value is kept in the change history."), attribute.getObject().getName());
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * Add an new sample to the table
     *
     * @param timestamp
     * @param value
     * @param note
     * @return
     * @throws Exception
     */
    public void addNewSample(DateTime timestamp, Object value, String note) throws Exception {

        TableSample tableSample = new TableSample(attribute.buildSample(timestamp, value, note));

        addSampleListener(tableSample);

        setNew(tableSample, true);
        data.add(tableSample);
        this.getSelectionModel().getTableView().scrollTo(tableSample);
        this.getSelectionModel().select(tableSample);

        findMinMaxDate();
    }

    private void addSampleListener(TableSample tableSample) {
        tableSample.selectedProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue) {
                changedSamples.add(tableSample);
            } else {
                changedSamples.remove(tableSample);
            }
            selectionChanged();
        });

        tableSample.timeStampProperty().addListener((observable, oldValue, newValue) -> {
            checkChanged(tableSample);
        });
        tableSample.valueProperty().addListener((observable, oldValue, newValue) -> {
            checkChanged(tableSample);
        });
        tableSample.noteProperty().addListener((observable, oldValue, newValue) -> {
            checkChanged(tableSample);
        });
    }

    private void checkChanged(TableSample tableSample) {
        if (tableSample.isNew()) {
            needSave.setValue(true);
            changedSamples.add(tableSample);
        } else if (tableSample.hasChanged()) {
            needSave.setValue(true);
            changedSamples.add(tableSample);
        } else {
            changedSamples.remove(tableSample);
            if (changedSamples.isEmpty()) {
                needSave.setValue(false);
            }
        }
    }

    /**
     * Commits this sample to the JEVisDataSource.
     * If the timestamp change it will be deleted and recreated with a new one with it.
     *
     * @throws Exception
     */
    private void commit(TableSample tableSample) throws Exception {
        tableSample.getJEVisSample().setValue(tableSample.getValue());
        tableSample.getJEVisSample().setNote(tableSample.getNote());

        logger.info("Commit sample {}", tableSample);
        if (tableSample.getJEVisSample().getTimestamp().equals(tableSample.getTimeStamp())) {
            tableSample.getJEVisSample().commit();
            setNew(tableSample, false);
            changedSamples.remove(tableSample);
        } else {
            JEVisSample newSample = attribute.buildSample(tableSample.getTimeStamp(), tableSample.getValue(), tableSample.getNote());
            attribute.deleteSamplesBetween(tableSample.getJEVisSample().getTimestamp(), tableSample.getJEVisSample().getTimestamp());
            newSample.commit();
            setNew(tableSample, false);
            changedSamples.remove(tableSample);
            tableSample.setJEVisSample(newSample);
            tableSample.loadSampleData();
        }


    }

    /**
     * Set that this is a new created sample request a commit
     */
    private void setNew(TableSample tableSample, boolean b) {
        tableSample.setNew(b);
        checkChanged(tableSample);
    }

    /**
     * Create a column for the timestamps
     *
     * @param columnName
     * @return
     */
    private TableColumn<TableSample, DateTime> createTimeStampColumn(String columnName) {

        /**
         * We want the used timezone and im not sure if the default is the same as the API is using so we ask one sample
         * for it to be sure
         */
        try {
            JEVisSample lastSample = attribute.getLatestSample();
            if (lastSample != null) {
                columnName += " (" + DateTimeZone.getNameProvider().getShortName(I18n.getInstance().getLocale(), dateTimeZone.getID(), dateTimeZone.getNameKey(0)) + ")";
            }
        } catch (Exception ex) {
        }

        TableColumn<TableSample, DateTime> column = new TableColumn<>(columnName);
        column.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(param.getValue().getTimeStamp()));

        column.setCellFactory(new Callback<TableColumn<TableSample, DateTime>, TableCell<TableSample, DateTime>>() {
            @Override
            public TableCell<TableSample, DateTime> call(TableColumn<TableSample, DateTime> param) {
                return new TableCell<TableSample, DateTime>() {


                    @Override
                    protected void updateItem(DateTime item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            TableSample tableSample = (TableSample) getTableRow().getItem();
                            TextField textField = new TextField(dateViewFormat.print(tableSample.getTimeStamp()));
                            setDefaultFieldStyle(this, textField);

                            textField.textProperty().addListener((observable, oldValue, newValue) -> {
                                try {
                                    DateTime newDate = dateViewFormat.parseDateTime(textField.getText());
                                    List<JEVisSample> exitingSample = attribute.getSamples(newDate, newDate);
                                    if (!exitingSample.isEmpty()) {
                                        setErrorCellStyle(this, new Exception(I18n.getInstance().getString("sampleeditor.confirmationdialog.error.exists")));
                                    }

                                    tableSample.setTimeStamp(newDate);
                                    setDefaultCellStyle(this);
                                } catch (Exception ex) {
                                    setErrorCellStyle(this, ex);
                                    logger.error("Error in timestamp value", ex);
                                }
                            });

                            HBox box = new HBox(textField);
                            HBox.setHgrow(textField, Priority.ALWAYS);
                            box.setFillHeight(true);
                            box.setAlignment(Pos.CENTER_LEFT);
                            setGraphic(box);
                        }
                    }
                };
            }
        });

        return column;
    }

    /**
     * Create a selection column. This column is used the make changes like deleting to multiple rows. We are not using the
     * original table.getselectedrows.
     *
     * @param columnName
     * @return
     */
    private TableColumn<TableSample, Boolean> createSelectionColumn(String columnName) {
        TableColumn<TableSample, Boolean> column = new TableColumn<>(columnName);
        column.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(param.getValue().isSelected()));

        column.setCellFactory(new Callback<TableColumn<TableSample, Boolean>, TableCell<TableSample, Boolean>>() {
            @Override
            public TableCell<TableSample, Boolean> call(TableColumn<TableSample, Boolean> param) {
                return new TableCell<TableSample, Boolean>() {


                    @Override
                    protected void updateItem(Boolean item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            try {
                                TableSample tableSample = (TableSample) getTableRow().getItem();
                                CheckBox checkBox = new CheckBox();
                                checkBox.setSelected(tableSample.isSelected());
                                checkBox.selectedProperty().addListener((observable, oldValue, newValue) -> {
                                    tableSample.setSelected(newValue);
                                });
                                setDefaultCellStyle(this);

                                HBox box = new HBox(checkBox);
                                HBox.setHgrow(checkBox, Priority.ALWAYS);
                                box.setAlignment(Pos.CENTER);
                                setGraphic(box);
                            } catch (Exception ex) {
                                logger.error(ex);
                            }
                        }

                    }
                };
            }

        });

        ContextMenu menu = new ContextMenu();
        MenuItem selectAll = new MenuItem(I18n.getInstance().getString("sampleeditor.confirmationdialog.selectall"));
        MenuItem deselectAll = new MenuItem(I18n.getInstance().getString("sampleeditor.confirmationdialog.deselect"));

        selectAll.setOnAction(event -> {
            getItems().forEach(tableSample -> {
                tableSample.setSelected(true);
            });
        });
        deselectAll.setOnAction(event -> {
            getItems().forEach(tableSample -> {
                tableSample.setSelected(false);
            });
        });

        menu.getItems().addAll(selectAll, deselectAll);
        column.setContextMenu(menu);
        return column;
    }


    /**
     * Set the default style fpr control elements in cells
     *
     * @param field
     */
    private void setDefaultFieldStyle(TableCell cell, Control... field) {
        for (Control control : field) {
            control.setStyle("-fx-background-color: transparent;" +
                    "    -fx-background-insets: 0;" +
                    "    -fx-padding: 0 0 0 0;");
            control.focusedProperty().addListener((observable, oldValue, newValue) -> {
                if (newValue) {
                    getSelectionModel().clearAndSelect(cell.getTableRow().getIndex());
                }
            });
        }

    }

    /**
     * Set the default style for an cell
     *
     * @param cell
     */
    private void setDefaultCellStyle(TableCell cell) {
        cell.setBackground(Background.EMPTY);
        cell.setTooltip(null);
    }

    /**
     * Marks an cell as faulty by changing style and adding an tooltip
     *
     * @param cell
     * @param ex
     */
    private void setErrorCellStyle(TableCell cell, Exception ex) {
        cell.setBackground(new Background(new BackgroundFill(COLOR_ERROR, CornerRadii.EMPTY, Insets.EMPTY)));
        Tooltip tt = new Tooltip(ex.getMessage());
        cell.setTooltip(tt);
    }

    /**
     * Marks cell and control elements as fault.
     *
     * @param cell
     * @param ex
     * @param field
     */
    private void setErrorCellStyle(TableCell cell, Exception ex, Control... field) {
        cell.setBackground(new Background(new BackgroundFill(COLOR_ERROR, CornerRadii.EMPTY, Insets.EMPTY)));
        Tooltip tt = new Tooltip(ex.getMessage());
        cell.setTooltip(tt);
        for (Control control : field) {
            control.setTooltip(tt);
        }
    }


    /**
     * Values of data rows are shown with the decimal places of the data row (upstream issue #1194), other numbers with
     * full precision. While a value is edited it is always shown with full precision.
     */
    private NumberFormat valueDisplayFormat(JEVisAttribute attribute) {
        try {
            if (attribute != null && "Value".equals(attribute.getName()) && attribute.getObject() != null) {
                return ValueFormat.numberFormat(attribute.getObject());
            }
        } catch (Exception ex) {
            logger.warn("Could not determine decimal places of attribute {}", attribute, ex);
        }
        return nf;
    }

    /**
     * Create an callback for an Double based sample
     *
     * @return
     */
    private Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>> valueCellDouble() {
        return new Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>>() {
            @Override
            public TableCell<TableSample, Object> call(TableColumn<TableSample, Object> param) {
                return new TableCell<TableSample, Object>() {

                    @Override
                    protected void updateItem(Object item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            TableSample tableSample = (TableSample) getTableRow().getItem();
                            TextField textField = new TextField();
                            setDefaultFieldStyle(this, textField);
                            /* true while the text is replaced by the display or edit format, not by the user */
                            boolean[] formatting = {false};

                            try {
                                formatting[0] = true;
                                Object value = tableSample.getValue();
                                textField.setText(displayFormat.format(value instanceof Number ? value : tableSample.getJEVisSample().getValueAsDouble()));
                            } catch (JEVisException e) {
                                e.printStackTrace();
                            } finally {
                                formatting[0] = false;
                            }

                            textField.textProperty().addListener((observable, oldValue, newValue) -> {
                                if (formatting[0]) {
                                    return;
                                }
                                try {
                                    if (!oldValue.equals(newValue)) {
                                        tableSample.setValue(nf.parse(newValue).doubleValue());
                                        setDefaultCellStyle(this);
                                    }

                                    if (validator.isValid(newValue, I18n.getInstance().getLocale())) {
                                        setDefaultCellStyle(this);
                                    } else {
                                        setErrorCellStyle(this, new NumberFormatException());
                                    }

                                } catch (Exception ex) {
                                    setErrorCellStyle(this, ex);
                                    logger.error("Error in double text", ex);
                                }
                            });
                            textField.focusedProperty().addListener((observable, oldValue, newValue) -> {
                                /* full precision while editing, the decimal places of the data row otherwise */
                                try {
                                    formatting[0] = true;
                                    textField.setText((newValue ? nf : displayFormat).format(tableSample.getValue()));
                                } catch (Exception e) {
                                    e.printStackTrace();
                                } finally {
                                    formatting[0] = false;
                                }
                            });

                            setGraphic(textField);
                            /**

                             //DecimalFormatSymbols decimal = new DecimalFormatSymbols(Locale.getDefault());
                             //String sep = String.valueOf(decimal.getDecimalSeparator());


                             UnaryOperator<TextFormatter.Change> filter2 = new UnaryOperator<TextFormatter.Change>() {

                            @Override public TextFormatter.Change apply(TextFormatter.Change t) {

                            if (t.isReplaced())
                            if (t.getText().matches("[^0-9]"))
                            t.setText(t.getControlText().substring(t.getRangeStart(), t.getRangeEnd()));


                            if (t.isAdded()) {
                            if (t.getControlText().contains(".")) {
                            if (t.getText().matches("[^0-9]")) {
                            t.setText("");
                            }
                            } else if (t.getText().matches("[^0-9" + sep + "]")) {
                            t.setText("");
                            }
                            }
                            return t;
                            }
                            };textField.setTextFormatter(new TextFormatter<>(filter2));
                             **/


                        }

                    }
                };
            }

        };
    }

    /**
     * Create an Callback cell for file samples
     *
     * @return
     */
    private Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>> valueCellFile() {
        return new Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>>() {
            @Override
            public TableCell<TableSample, Object> call(TableColumn<TableSample, Object> param) {
                return new TableCell<TableSample, Object>() {

                    @Override
                    protected void updateItem(Object item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            String fileName = "";
                            TableSample tableSample = (TableSample) getTableRow().getItem();
                            JEVisSample sample = tableSample.getJEVisSample();
                            boolean isPDF = false;
                            boolean isImage = false;
                            try {
                                fileName = sample.getValueAsString();
                                String s = fileName.substring(fileName.length() - 3).toLowerCase();
                                switch (s) {
                                    case "pdf":
                                        isPDF = true;
                                        break;
                                    case "png":
                                    case "jpg":
                                    case "jpeg":
                                    case "gif":
                                        isImage = true;
                                        break;
                                }

                            } catch (JEVisException e) {
                                e.printStackTrace();
                            }
                            Button downloadButton = new Button(fileName, JEConfig.getSVGImage(Icon.SAVE, 14, 14));

                            downloadButton.setOnAction(event -> {

                                try {
                                    JEVisFile file = sample.getValueAsFile();
                                    FileChooser fileChooser = new FileChooser();
                                    fileChooser.setInitialFileName(file.getFilename());
                                    fileChooser.setTitle(I18n.getInstance().getString("plugin.object.attribute.file.download.title"));
                                    fileChooser.getExtensionFilters().addAll(
                                            new FileChooser.ExtensionFilter("All Files", "*.*"));
                                    File selectedFile = fileChooser.showSaveDialog(null);
                                    if (selectedFile != null) {
                                        JEConfig.setLastPath(selectedFile);
                                        file.saveToFile(selectedFile);
                                    }
                                    setDefaultCellStyle(this);
                                } catch (Exception ex) {
                                    logger.fatal(ex);
                                    setErrorCellStyle(this, ex);
                                }

                            });

                            HBox hBox = new HBox(downloadButton);
                            if (isPDF) {
                                Button pdfButton = new Button("", JEConfig.getSVGImage(Icon.PDF, 14, 14));
                                hBox.getChildren().add(pdfButton);
                                pdfButton.setOnAction(event -> {
                                    PDFViewerDialog pdfViewerDialog = new PDFViewerDialog();
                                    try {
                                        pdfViewerDialog.show(sample.getAttribute(), sample.getValueAsFile(), this.getScene().getWindow());
                                    } catch (JEVisException e) {
                                        logger.error("Could not open pdf viewer", e);
                                    }
                                });
                            }

                            if (isImage) {
                                Button imageButton = new Button("", JEConfig.getSVGImage(Icon.IMAGE, 18, 18));
                                hBox.getChildren().add(imageButton);
                                imageButton.setOnAction(event -> {
                                    ImageViewerDialog imageViewerDialog = new ImageViewerDialog();
                                    try {
                                        imageViewerDialog.show(sample.getAttribute(), sample.getValueAsFile(), JEConfig.getStage());
                                    } catch (JEVisException e) {
                                        logger.error("Could not open pdf viewer", e);
                                    }
                                });
                            }

                            hBox.setSpacing(4);
                            setGraphic(hBox);

                        }

                    }
                };
            }

        };
    }

    private Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>> valueCellBoolean() {
        return new Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>>() {
            @Override
            public TableCell<TableSample, Object> call(TableColumn<TableSample, Object> param) {
                return new TableCell<TableSample, Object>() {

                    @Override
                    protected void updateItem(Object item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            TableSample tableSample = (TableSample) getTableRow().getItem();
                            JEVisSample sample = tableSample.getJEVisSample();

                            ToggleSwitchPlus toggleSwitchPlus = new ToggleSwitchPlus();
                            try {
                                toggleSwitchPlus.setSelected(sample.getValueAsBoolean());
                            } catch (JEVisException e) {
                                e.printStackTrace();
                            }
                            toggleSwitchPlus.selectedProperty().addListener((ov, t, t1) -> {
                                try {
                                    sample.setValue(t1);
                                    sample.commit();
                                } catch (Exception ex) {
                                    logger.fatal(ex);
                                }
                            });

                            setGraphic(toggleSwitchPlus);

                        }

                    }
                };
            }

        };
    }

    /**
     * Create an Callback cell for String based values
     *
     * @return
     */
    private Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>> valueCellString() {
        return new Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>>() {
            @Override
            public TableCell<TableSample, Object> call(TableColumn<TableSample, Object> param) {
                return new TableCell<TableSample, Object>() {

                    @Override
                    protected void updateItem(Object item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            TableSample tableSample = (TableSample) getTableRow().getItem();

                            TextArea textField = new TextArea(tableSample.getValue().toString());

                            Button expand = new Button(null);
                            expand.setBackground(new Background(new BackgroundImage(
                                    JEConfig.getImage(Icon.PNG_EXPAND_MORE),
                                    BackgroundRepeat.NO_REPEAT, BackgroundRepeat.NO_REPEAT, BackgroundPosition.CENTER,
                                    new BackgroundSize(expand.getWidth(), expand.getHeight(),
                                            true, true, true, false))));

                            expand.setOnAction(event -> {
                                Platform.runLater(() -> {
                                    if (textField.getPrefRowCount() == 20) {
                                        textField.setPrefRowCount(1);
                                        textField.setWrapText(false);
                                    } else {
                                        textField.setPrefRowCount(20);
                                        textField.setWrapText(true);
                                    }

                                });

                            });

                            setDefaultFieldStyle(this, textField);
                            textField.setWrapText(false);
                            textField.setPrefRowCount(1);
                            textField.autosize();

                            textField.textProperty().addListener((observable, oldValue, newValue) -> {
                                try {
                                    setDefaultCellStyle(this);


                                    tableSample.setValue(newValue);

                                } catch (Exception ex) {
                                    setErrorCellStyle(this, ex);
                                    logger.error("Error in string text", ex);
                                }
                            });

                            HBox box = new HBox(5, textField, expand);

                            setGraphic(box);

                        }

                    }
                };
            }

        };
    }

    /**
     * Create an Callback cell for String based values
     *
     * @return
     */
    private Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>> valueCellPeriod() {
        return new Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>>() {
            @Override
            public TableCell<TableSample, Object> call(TableColumn<TableSample, Object> param) {
                return new TableCell<TableSample, Object>() {

                    @Override
                    protected void updateItem(Object item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            TableSample tableSample = (TableSample) getTableRow().getItem();
                            Period p = Period.ZERO;
                            try {
                                p = new Period(tableSample.getValue().toString());
                            } catch (Exception e) {
                                logger.error(e);
                            }
                            SamplingRateUI samplingRateUI = new SamplingRateUI(p);

                            setDefaultFieldStyle(this, samplingRateUI);
                            samplingRateUI.autosize();

                            samplingRateUI.samplingRateProperty().addListener((observable, oldValue, newValue) -> {
                                try {
                                    setDefaultCellStyle(this);
                                    tableSample.setValue(newValue + "");
                                } catch (Exception ex) {
                                    setErrorCellStyle(this, ex);
                                    logger.error("Error in string text", ex);
                                }
                            });

                            setGraphic(samplingRateUI);
                        }

                    }
                };
            }

        };
    }

    /**
     * Create an Callback cell for String based passwords. Text will be shown as ****
     *
     * @return
     */
    private Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>> valueCellStringPassword() {
        return new Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>>() {
            @Override
            public TableCell<TableSample, Object> call(TableColumn<TableSample, Object> param) {
                return new TableCell<TableSample, Object>() {

                    @Override
                    protected void updateItem(Object item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            TableSample tableSample = (TableSample) getTableRow().getItem();

                            PasswordField textField = new PasswordField();
                            textField.setText(tableSample.getValue().toString());
                            textField.textProperty().addListener((observable, oldValue, newValue) -> {
                                try {
                                    setDefaultCellStyle(this);
                                    tableSample.setValue(newValue);

                                } catch (Exception ex) {
                                    setErrorCellStyle(this, ex);
                                    logger.error("Error in string text", ex);
                                }
                            });

                            HBox box = new HBox(5, textField);
                            HBox.setHgrow(textField, Priority.ALWAYS);
                            setGraphic(box);

                        }

                    }
                };
            }

        };
    }

    /**
     * Create an callback cell for integer values
     *
     * @return
     */
    private Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>> valueCellInteger() {
        return new Callback<TableColumn<TableSample, Object>, TableCell<TableSample, Object>>() {
            @Override
            public TableCell<TableSample, Object> call(TableColumn<TableSample, Object> param) {
                return new TableCell<TableSample, Object>() {

                    @Override
                    protected void updateItem(Object item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            TableSample tableSample = (TableSample) getTableRow().getItem();
                            TextField textField = new TextField(tableSample.getValue().toString());
                            setDefaultFieldStyle(this, textField);
//                            textField.setDisable(!SampleTable.this.isEditable());
//                            this.disableProperty().bind(textField.disableProperty());

                            UnaryOperator<TextFormatter.Change> filter = t -> {

                                if (t.getControlNewText().isEmpty()) {
                                    t.setText("0");
                                } else {
                                    try {
                                        Long bewValue = Long.parseLong(t.getControlNewText());
                                    } catch (Exception ex) {
                                        t.setText("");
                                    }
                                }

                                return t;
                            };

                            textField.setTextFormatter(new TextFormatter<>(filter));

                            textField.textProperty().addListener((observable, oldValue, newValue) -> {
                                try {
                                    setDefaultCellStyle(this);

                                    tableSample.setValue(Long.parseLong(newValue));
                                } catch (Exception ex) {
                                    setErrorCellStyle(this, ex);
                                    logger.error("Error in double text", ex);
                                }
                            });


                            setGraphic(textField);

                        }

                    }
                };
            }

        };
    }

    /**
     * Create an value column based on the getPrimitiveType() and getGUI type.
     *
     * @param columnName
     * @return
     */
    private TableColumn<TableSample, Object> createValueColumn(String columnName) {

        TableColumn<TableSample, Object> column = new TableColumn<>(columnName);
        column.setCellValueFactory(param -> new ReadOnlyObjectWrapper(param.getValue().getValue()));

        try {
            switch (attribute.getPrimitiveType()) {
                case JEVisConstants.PrimitiveType.LONG:
                    column.setCellFactory(valueCellInteger());
                    break;
                case JEVisConstants.PrimitiveType.DOUBLE:
                    column.setCellFactory(valueCellDouble());
                    break;
                case JEVisConstants.PrimitiveType.FILE:
                    column.setCellFactory(valueCellFile());
                    break;
                case JEVisConstants.PrimitiveType.BOOLEAN:
                    column.setCellFactory(valueCellBoolean());
                    break;
                default:
                    if (attribute.getName().equalsIgnoreCase("Password") || attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.PASSWORD_PBKDF2) {
                        column.setCellFactory(valueCellStringPassword());
                    } else if (attribute.getType().getGUIDisplayType().equalsIgnoreCase("Period")) {
                        column.setCellFactory(valueCellPeriod());
                    } else {
                        column.setCellFactory(valueCellString());
                    }

                    break;

            }
        } catch (Exception ex) {
            ex.printStackTrace();
        }

//        column.remainingWidth();
//        column.setEditable(true);
//        this.disableProperty().bind(column.editableProperty().not());
        return column;
    }


    /**
     * Create an note column
     *
     * @param columnName
     * @return
     */
    private TableColumn<TableSample, String> createNoteColumn(String columnName) {

        TableColumn<TableSample, String> column = new TableColumn<>(columnName);
        column.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(param.getValue().getNote()));

        column.setCellFactory(new Callback<TableColumn<TableSample, String>, TableCell<TableSample, String>>() {
            @Override
            public TableCell<TableSample, String> call(TableColumn<TableSample, String> param) {
                return new TableCell<TableSample, String>() {


                    @Override
                    protected void updateItem(String item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item == null || empty || getTableRow() == null || getTableRow().getItem() == null) {
                            setText(null);
                            setGraphic(null);
                        } else {
                            setDefaultCellStyle(this);
                            TableSample tableSample = (TableSample) getTableRow().getItem();

                            TextField textField = new TextField(tableSample.getNote());
//                            textField.setDisable(!SampleTable.this.isEditable());
//                            this.disableProperty().bind(textField.disableProperty());

                            setDefaultFieldStyle(this, textField);
                            textField.textProperty().addListener((observable, oldValue, newValue) -> {
                                try {
                                    setDefaultCellStyle(this);
                                    tableSample.setNote(newValue);

                                } catch (Exception ex) {
                                    setErrorCellStyle(this, ex);
                                }
                            });

                            HBox box = new HBox(textField);
                            HBox.setHgrow(textField, Priority.ALWAYS);
                            box.setFillHeight(true);
                            box.setAlignment(Pos.CENTER_LEFT);
                            setGraphic(box);
                        }
                    }
                };
            }
        });

        return column;
    }

    /**
     * Data Notes belong to the value attribute of data rows ("Data", "Clean Data", "String Data" and their heirs).
     */
    private static boolean hasDataNotes(JEVisAttribute attribute) {
        return isOfDataClass(attribute, Arrays.asList("Data", "Clean Data", "String Data"));
    }

    /** whether the attribute is the "Value" of an object of one of the classes or their heirs */
    private static boolean isOfDataClass(JEVisAttribute attribute, List<String> classNames) {
        try {
            if (attribute == null || !"Value".equals(attribute.getName())) {
                return false;
            }
            JEVisObject object = attribute.getObject();
            JEVisDataSource ds = object.getDataSource();
            JEVisClass objectClass = object.getJEVisClass();
            for (String className : classNames) {
                JEVisClass dataClass = ds.getJEVisClass(className);
                if (dataClass != null && (dataClass.equals(objectClass) || dataClass.getHeirs().contains(objectClass))) {
                    return true;
                }
            }
        } catch (Exception ex) {
            logger.error("Could not check the class of the attribute's object", ex);
        }
        return false;
    }

    /**
     * Loads the "Data Notes" of the attribute's object once in the background. Like in the charts the notes
     * object is a sibling named after the data object, notes objects below the data object are used too.
     */
    private void loadDataNotes() {
        Thread thread = new Thread(() -> {
            try {
                JEVisObject object = attribute.getObject();
                JEVisClass noteClass = object.getDataSource().getJEVisClass("Data Notes");
                if (noteClass == null) {
                    return;
                }
                Set<JEVisObject> noteObjects = new LinkedHashSet<>(object.getChildren(noteClass, true));
                for (JEVisObject parent : object.getParents()) {
                    for (JEVisObject sibling : parent.getChildren(noteClass, true)) {
                        if (sibling.getName().contains(object.getName())) {
                            noteObjects.add(sibling);
                        }
                    }
                }

                Map<Long, String> notes = new HashMap<>();
                for (JEVisObject noteObject : noteObjects) {
                    JEVisAttribute noteAttribute = noteObject.getAttribute("Value");
                    if (noteAttribute == null || !noteAttribute.hasSample()) {
                        continue;
                    }
                    for (JEVisSample sample : noteAttribute.getAllSamples()) {
                        String text = sample.getValueAsString();
                        if (text == null || text.trim().isEmpty()) {
                            continue;
                        }
                        notes.merge(sample.getTimestamp().getMillis(), text, (a, b) -> a + "; " + b);
                    }
                }

                if (!notes.isEmpty()) {
                    dataNotes.putAll(notes);
                    Platform.runLater(this::refresh);
                }
            } catch (Exception ex) {
                logger.error("Could not load data notes", ex);
            }
        }, "SampleTable-DataNotes");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Create the read-only column with the text of the data notes for the sample's timestamp
     */
    /** R12: read-only column with the readable marks of the note ("38 % aus Ablesungen verteilt") */
    private TableColumn<TableSample, String> createMarkColumn(String columnName) {
        TableColumn<TableSample, String> column = new TableColumn<>(columnName);
        column.setEditable(false);
        column.setSortable(false);
        column.setCellValueFactory(param -> javafx.beans.binding.Bindings.createStringBinding(() -> {
            org.jevis.commons.dataprocessing.ValueMarks marks = org.jevis.commons.dataprocessing.ValueMarks.of(param.getValue().getNote());
            if (marks.isEmpty()) return null;
            org.jevis.api.JEVisObject owner = null;
            try {
                owner = attribute != null ? attribute.getObject() : null;
            } catch (Exception ignored) {
                /* keys only */
            }
            return org.jevis.jeconfig.application.Chart.data.MarkStyle.text(marks, owner);
        }, param.getValue().noteProperty()));
        column.setCellFactory(param -> new TableCell<TableSample, String>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                TableSample sample = empty || getTableRow() == null ? null : getTableRow().getItem();
                boolean estimated = sample != null && org.jevis.commons.dataprocessing.ValueMarks.of(sample.getNote()).isEstimated();
                setText(empty ? null : item);
                setStyle(estimated ? org.jevis.jeconfig.application.Chart.data.MarkStyle.ESTIMATED_CELL_STYLE : null);
                setTooltip(empty || item == null ? null : new Tooltip(item));
            }
        });
        return column;
    }

    private TableColumn<TableSample, String> createDataNotesColumn(String columnName) {
        TableColumn<TableSample, String> column = new TableColumn<>(columnName);
        column.setEditable(false);
        column.setCellValueFactory(param -> {
            DateTime timeStamp = param.getValue().getTimeStamp();
            String text = timeStamp != null ? dataNotes.get(timeStamp.getMillis()) : null;
            return new ReadOnlyObjectWrapper<>(text);
        });
        return column;
    }
}
