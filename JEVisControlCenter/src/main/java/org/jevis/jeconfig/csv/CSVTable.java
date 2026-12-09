/**
 * Copyright (C) 2014 Envidatec GmbH <info@envidatec.com>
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
package org.jevis.jeconfig.csv;

import javafx.application.Platform;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.util.Callback;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisSample;
import org.jevis.commons.i18n.I18n;
import org.joda.time.DateTime;

import java.text.ParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * @author Florian Simon <florian.simon@envidatec.com>
 */
public class CSVTable extends TableView<ImportLine> {

    private static final Logger logger = LogManager.getLogger(CSVTable.class);
    private final JEVisDataSource ds;
    private ImportParser parser;
    private List<CSVColumnHeader> header = new ArrayList<>();
    private String customNote = "";
    private JEVisAttribute preSelectedTarget = null;

    public CSVTable(JEVisDataSource ds, ImportParser parser, JEVisAttribute preSelectedTarget) {
        super();
        this.parser = parser;
        this.ds = ds;
        this.preSelectedTarget = preSelectedTarget;
        setItems(FXCollections.observableArrayList(parser.getLines()));
        setMaxHeight(1024);
        updateColumns();
    }

    public void setTarget(JEVisAttribute preSelectedTarget) {
        this.preSelectedTarget = preSelectedTarget;
    }

    private void updateColumns() {
        getColumns().clear();
        header = new ArrayList<>();

        TableColumn<ImportLine, String> lineColumn = new TableColumn("Nr.");
        lineColumn.setCellFactory(new Callback<TableColumn<ImportLine, String>, TableCell<ImportLine, String>>() {
            @Override
            public TableCell<ImportLine, String> call(TableColumn<ImportLine, String> param) {
                TableCell<ImportLine, String> cell = new TableCell<ImportLine, String>() {
                    @Override
                    protected void updateItem(String item, boolean empty) {
                        super.updateItem(item, empty);
                        setText("" + (getTableRow().getIndex() + 1 + parser.getHeaderLines()));
                    }
                };
                return cell;
            }
        });
        lineColumn.setMaxWidth(30);
        getColumns().add(lineColumn);

        for (int i = 0; i < parser.getColumnCount(); i++) {
            String columnName = "Column " + i;
            TableColumn<ImportLine, String> column = new TableColumn(columnName);
            final CSVColumnHeader header = new CSVColumnHeader(this, i, preSelectedTarget);
            this.header.add(header);
            column.setSortable(false);//layout problem
            column.setPrefWidth(310);
            column.setCellValueFactory(p -> {
                if (p != null) {
                    try {
                        return header.getValueProperty(p.getValue());
                    } catch (NullPointerException ex) {

                    }
                }

                return new SimpleObjectProperty<>("");
            });

            column.setGraphic(header.getGraphic());

            getColumns().add(column);
        }
    }

    public Task<Integer> doImport() {

        return new Task<Integer>() {
            @Override
            public Integer call() throws InterruptedException, JEVisException {
                boolean hadErrors = false;
                updateMessage(I18n.getInstance().getString("csv.progress.message"));
                CSVColumnHeader tsColumn = null;
                CSVColumnHeader dateColumn = null;
                CSVColumnHeader timeColumn = null;
                List<DateTime> combinedList = null;
                for (CSVColumnHeader header1 : header) {
                    if (header1.getMeaning() == CSVColumnHeader.Meaning.DateTime) {
                        tsColumn = header1;
                        break;
                    } else if (header1.getMeaning() == CSVColumnHeader.Meaning.Date) {
                        dateColumn = header1;
                        break;
                    } else if (header1.getMeaning() == CSVColumnHeader.Meaning.Time) {
                        timeColumn = header1;
                        break;
                    }
                }

                List<ImportLine> toImportList = new ArrayList<>();
                parser.getLines().forEach(line -> {
                    if (!line.isEmpty()) {
                        toImportList.add(line);
                    }
                });
                if (dateColumn != null || timeColumn != null) {
                    List<DateTime> listDate = new ArrayList<>();
                    List<DateTime> listTime = new ArrayList<>();
                    for (CSVColumnHeader header1 : header) {
                        if (header1.getMeaning() == CSVColumnHeader.Meaning.Date) {
                            for (ImportLine line : toImportList) {
                                try {
                                    listDate.add(header1.getValueAsDate(line.getColumn(header1.getColumn())));
                                } catch (ParseException e) {
                                    e.printStackTrace();
                                }
                            }
                        } else if (header1.getMeaning() == CSVColumnHeader.Meaning.Time) {
                            for (ImportLine line : toImportList) {
                                try {
                                    listTime.add(header1.getValueAsDate(line.getColumn(header1.getColumn())));
                                } catch (ParseException e) {
                                    e.printStackTrace();
                                }
                            }
                        }
                    }
                    if (listDate.size() == listTime.size()) {
                        combinedList = new ArrayList<>();
                        for (int i = 0; i < listDate.size(); i++) {
                            DateTime dt = listDate.get(i);
                            DateTime tt = listTime.get(i);
                            combinedList.add(new DateTime(dt.getYear(), dt.getMonthOfYear(), dt.getDayOfMonth(),
                                    tt.getHourOfDay(), tt.getMinuteOfHour(), tt.getSecondOfMinute()).withZoneRetainFields(dt.getZone()));
                        }
                    }
                }

                if (tsColumn == null) {
                    //TODO check for an Date and an Time Column and combine to DateTime
                }

                Integer importedSize = 0;
                /* R11: first build all samples, then ask once for a reason if existing raw values are overwritten */
                java.util.Map<CSVColumnHeader, List<JEVisSample>> toWrite = new java.util.LinkedHashMap<>();
                //find values and import them
                for (CSVColumnHeader header1 : header) {
                    if (header1.getMeaning() == CSVColumnHeader.Meaning.Value || header1.getMeaning() == CSVColumnHeader.Meaning.Text) {
                        if (header1.getTarget() == null) {
                            // the dialog checks this before the import, a column without target is skipped
                            continue;
                        }
                        List<JEVisSample> _newSamples = new ArrayList<>();

                        for (ImportLine line : toImportList) {
                            try {
                                DateTime ts = null;
                                int rowNumber = line.getRowNumber();
                                if (tsColumn != null) {
                                    ts = tsColumn.getValueAsDate(line.getColumn(tsColumn.getColumn()));
                                } else if (combinedList != null) {
                                    ts = combinedList.get(rowNumber);
                                } else {
                                    throw new JEVisException("Found no timestamp", 34253325);
                                }
                                if (header1.getMeaning() == CSVColumnHeader.Meaning.Value) {
                                    Double value = header1.getValueAsDouble(line.getColumn(header1.getColumn()));
                                    JEVisAttribute targetAtt = header1.getTarget();
                                    String note = "CSV Import by " + ds.getCurrentUser().getAccountName();
                                    if (!customNote.equals("")) {
                                        note += "; " + customNote;
                                    }
                                    JEVisSample newSample = targetAtt.buildSample(ts, value, note);
                                    _newSamples.add(newSample);
                                }

                            } catch (Exception ex) {
                                logger.error("error while building sample", ex);
                                hadErrors = true;
                                setException(ex);
                            }
                        }
                        toWrite.put(header1, _newSamples);
                    }
                }

                int overwritten = 0;
                for (java.util.Map.Entry<CSVColumnHeader, List<JEVisSample>> entry : toWrite.entrySet()) {
                    overwritten += countOverwrites(entry.getKey().getTarget(), entry.getValue());
                }
                String reason = "";
                if (overwritten > 0) {
                    java.util.Optional<String> answer = org.jevis.jeconfig.application.ui.ReasonDialog.ask(String.format(
                            org.jevis.jeconfig.application.navigation.PluginSidebar.text("correction.reason.import",
                                    "Der Import überschreibt %d vorhandene Werte. Die alten Werte bleiben im Änderungsverlauf erhalten.",
                                    "The import overwrites %d existing values. The old values are kept in the change history."), overwritten));
                    if (!answer.isPresent()) {
                        throw new JEVisException(org.jevis.jeconfig.application.navigation.PluginSidebar.text("correction.reason.import.cancelled",
                                "Import abgebrochen: ohne Grund werden keine vorhandenen Werte überschrieben.",
                                "Import cancelled: existing values are not overwritten without a reason."), 34253327);
                    }
                    reason = answer.get();
                }

                for (java.util.Map.Entry<CSVColumnHeader, List<JEVisSample>> entry : toWrite.entrySet()) {
                    CSVColumnHeader header1 = entry.getKey();
                    List<JEVisSample> _newSamples = entry.getValue();
                    try {
                        logger.debug("Import " + _newSamples.size() + " sample(s) into " + header1.getTarget().getObject().getID() + "." + header1.getTarget().getName());
                        org.jevis.jeconfig.application.correction.Corrections.run(reason, () -> header1.getTarget().addSamples(_newSamples));
                        importedSize += _newSamples.size();
                    } catch (Exception ex) {
                        hadErrors = true;
                        setException(ex);
                        logger.error("Error while importing sample(s) into " + header1.getTarget().getObject().getID() + "." + header1.getTarget().getName(), ex);
                    }
                }


                if (hadErrors) {
                    // failed()/succeeded() are only callbacks, an exception is what marks the task as failed
                    throw new JEVisException(importedSize + " " + I18n.getInstance().getString("csv.import.dialog.failed.message")
                            + (getException() != null ? " " + getException().getMessage() : ""), 34253326);
                }
                return importedSize;
            }
        };

    }

    /**
     * R11: number of samples that would overwrite an existing value of a raw row (same timestamp, other value or note)
     */
    static int countOverwrites(JEVisAttribute target, List<JEVisSample> samples) {
        if (target == null || samples == null || samples.isEmpty()
                || !org.jevis.jeconfig.application.correction.Corrections.needsReason(target)) return 0;
        try {
            DateTime from = null;
            DateTime until = null;
            for (JEVisSample sample : samples) {
                DateTime ts = sample.getTimestamp();
                if (from == null || ts.isBefore(from)) from = ts;
                if (until == null || ts.isAfter(until)) until = ts;
            }
            java.util.Map<Long, JEVisSample> existing = new java.util.HashMap<>();
            for (JEVisSample sample : target.getSamples(from, until)) {
                existing.put(sample.getTimestamp().getMillis(), sample);
            }
            int count = 0;
            for (JEVisSample sample : samples) {
                JEVisSample old = existing.get(sample.getTimestamp().getMillis());
                if (old != null && (!java.util.Objects.equals(old.getValueAsString(), sample.getValueAsString())
                        || !java.util.Objects.equals(old.getNote(), sample.getNote()))) {
                    count++;
                }
            }
            return count;
        } catch (Exception ex) {
            logger.warn("Could not check the import for existing values", ex);
            return 0;
        }
    }

    /**
     * Whether every column marked as value has a target attribute; the import needs one per value column.
     */
    public boolean hasTargetsForAllValueColumns() {
        for (CSVColumnHeader column : header) {
            if (column.getMeaning() == CSVColumnHeader.Meaning.Value && column.getTarget() == null) {
                return false;
            }
        }
        return true;
    }

    public JEVisDataSource getDataSource() {
        return ds;
    }

    public void setScrollTop() {
        final int size = getItems().size();
        if (size > 0) {
            scrollTo(1);
        }
    }

    public void refreshTable() {
        parser.refresh();
        ObservableList<ImportLine> observableList = FXCollections.observableArrayList(parser.getLines());
        Platform.runLater(() -> {
            setItems(observableList);
        });
    }

    public void setParser(ImportParser parser) {
        this.parser = parser;
    }

    public ImportParser getParser() {
        return parser;
    }

    public void setCustomNote(String customNote) {
        this.customNote = customNote;
    }
}
