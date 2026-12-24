/**
 * Copyright (C) JEVis contributors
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
package org.jevis.jeconfig.plugin.meters;

import org.jevis.jeconfig.application.navigation.Sites;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.AnchorPane;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.commons.classes.JC;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.plugin.meters.data.MeterData;
import org.jevis.jeconfig.plugin.meters.data.MeterList;
import org.jevis.jeconfig.application.application.I18nWS;
import org.jevis.jeconfig.application.ui.Notify;
import org.jevis.jeconfig.application.ui.SidePanel;
import org.jevis.jeconfig.plugin.meters.ui.MeterForm;
import org.jevis.jeconfig.plugin.meters.ui.MeterFormAttributeTab;
import org.jevis.jeconfig.plugin.meters.ui.MeterListTab;
import org.jevis.jeconfig.plugin.meters.ui.MeterRegistersSection;
import org.jevis.jeconfig.plugin.meters.ui.MeterTable;
import org.jevis.jeconfig.plugin.meters.ui.NewMeterDialog;

import java.util.List;

public class MeterController {
    private static final Logger logger = LogManager.getLogger(MeterController.class);

    private final MeterPlugin plugin;

    private final ScrollPane scrollPane = new ScrollPane();
    private final AnchorPane contentPane = new AnchorPane();
    private final ObservableList<MeterList> meterLists = FXCollections.observableArrayList();
    private final JEVisDataSource ds;
    private final IntegerProperty lastRawValuePrecision = new SimpleIntegerProperty(2);
    private TabPane tabPane;

    private final BooleanProperty canWrite = new SimpleBooleanProperty(false);

    private final BooleanProperty canDelete = new SimpleBooleanProperty(false);

    public MeterController(MeterPlugin plugin, JEVisDataSource ds) {
        this.ds = ds;
        this.plugin = plugin;
    }

    public void loadMeters() {
        tabPane = new TabPane();
        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        AnchorPane.setBottomAnchor(tabPane, 0.0);
        AnchorPane.setTopAnchor(tabPane, 0.0);
        AnchorPane.setRightAnchor(tabPane, 0.0);
        AnchorPane.setLeftAnchor(tabPane, 0.0);
        contentPane.getChildren().add(tabPane);
        try {
            JEVisClass measurementDirectory = plugin.getDataSource().getJEVisClass(JC.Directory.MeasurementDirectory.name);
            /* only the directories of the site chosen in the top bar */
            List<JEVisObject> measurementDirectories = Sites.filter(plugin.getDataSource().getObjects(measurementDirectory, false));

            measurementDirectories.forEach(jeVisObject -> {
                MeterList meterList = new MeterList(jeVisObject);
                meterList.loadMeterList();
                meterLists.add(meterList);
                MeterListTab meterListTab = new MeterListTab(meterList, this, ds);
                tabPane.getTabs().add(meterListTab);

            });

            tabPane.getSelectionModel().selectedItemProperty().addListener((observableValue, tab, t1) -> {
                try {
                    checkRights((MeterListTab) t1);

                } catch (Exception e) {
                    logger.error(e);
                }


            });
            checkRights(getActiveTab());


        } catch (Exception e) {
            logger.error(e);
        }
    }

    /** shows the meters of the newly chosen site */
    public void reloadMeters() {
        contentPane.getChildren().clear();
        meterLists.clear();
        loadMeters();
    }

    public MeterListTab getActiveTab() {
        MeterListTab tab = (MeterListTab) tabPane.getSelectionModel().getSelectedItem();
        return tab;
    }

    public Node getContent() {
        return contentPane;
    }

    public MeterData getSelectedData() {
        MeterListTab tab = getActiveTab();
        if (tab.getMeterPlanTable().getSelectionModel().getSelectedItem() != null) {
            return tab.getMeterPlanTable().getSelectionModel().getSelectedItem();
        } else {
            if (tab.getMeterPlanTable().getItems().isEmpty()) {
                {
                    return null;
                }
            }

            return tab.getMeterPlanTable().getItems().get(0);
        }
    }

    public void openDataForm(MeterData meterData, boolean switchMeter, boolean isNew) {
        if (!switchMeter) {
            openSidePanel(meterData, isNew);
            return;
        }

        MeterForm meterForm = new MeterForm(meterData, ds, switchMeter);

        ButtonType buttonTypeOne = new ButtonType(I18n.getInstance().getString("plugin.indexoflegalprovisions.form.save"), ButtonBar.ButtonData.OTHER);
        ButtonType buttonTypeTwo = new ButtonType(I18n.getInstance().getString("plugin.indexoflegalprovisions.form.cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        meterForm.getDialogPane().getButtonTypes().setAll(buttonTypeOne, buttonTypeTwo);
        /* J25.5: Sun-coloured, no default button (Enter in a field must not save) */
        meterForm.getDialogPane().lookupButton(buttonTypeOne).getStyleClass().add("primary");
        final Button btOk = (Button) meterForm.getDialogPane().lookupButton(buttonTypeOne);

        disableSaveIfUserCannotWrite(meterData, btOk);
        /* R05: a meter exchange needs the readings of all read registers and is written by the web service like the
         * web app (warnings, all or nothing, dependent rows reset); the dialog stays open otherwise */
        btOk.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            String message = meterForm.validate();
            if (message != null) {
                Notify.error(message);
                event.consume();
            } else if (!meterForm.exchange()) {
                /* exchange written by the web service; warnings declined or an error: stay open */
                event.consume();
            }
        });
        btOk.setOnAction(actionEvent -> {
            meterForm.commit();
            if (isNew) {
                getActiveTab().getMeterPlanTable().addItem(meterData);
                getActiveTab().getMeterPlanTable().sort();
            } else {
                getActiveTab().getMeterPlanTable().replaceItem(meterData);
                getActiveTab().getMeterPlanTable().sort();

            }
            getActiveTab().getMeterPlanTable().refresh();

        });
        meterForm.show();

    }

    /** J25.5: the meter form as side panel (docs/DESIGN-CC.md: editors with more than five fields) */
    private void openSidePanel(MeterData meterData, boolean isNew) {
        MeterFormAttributeTab form = new MeterFormAttributeTab(meterData, ds, meterData.getName());
        /* R05: registers of the meter, saved directly by their own dialogs */
        form.addRegisterSection(new MeterRegistersSection(ds, meterData.getJeVisObject()));
        /* R15: monthly load profile figures of electricity meters, read-only */
        if (!isNew && org.jevis.jeconfig.plugin.meters.ui.MeterLoadFiguresSection.applies(meterData.getJeVisObject())) {
            form.addLoadFiguresSection(new org.jevis.jeconfig.plugin.meters.ui.MeterLoadFiguresSection(ds, meterData.getJeVisObject()));
        }
        String subtitle = "";
        try {
            subtitle = I18nWS.getInstance().getClassName(meterData.getJeVisObject().getJEVisClass());
        } catch (Exception e) {
            logger.error(e);
        }
        SidePanel panel = SidePanel.get();
        boolean shown = panel.show(meterData.getName(), subtitle, form.getForm(), () -> {
            form.commit();
            if (isNew) {
                getActiveTab().getMeterPlanTable().addItem(meterData);
            } else {
                getActiveTab().getMeterPlanTable().replaceItem(meterData);
            }
            getActiveTab().getMeterPlanTable().sort();
            getActiveTab().getMeterPlanTable().refresh();
            Notify.success(org.jevis.jeconfig.application.navigation.PluginSidebar.text("plugin.meters.form.saved", "Messstelle gespeichert", "Meter saved"));
            return true;
        });
        if (!shown) return;
        panel.dirtyProperty().bind(form.changedProperty());
        panel.setOnClosed(() -> panel.dirtyProperty().unbind());
        try {
            panel.setReadOnly(!ds.getCurrentUser().canWrite(meterData.getJeVisObject().getID()));
        } catch (Exception e) {
            logger.error(e);
        }
    }

    private void disableSaveIfUserCannotWrite(MeterData meterData, Button btOk) {
        try {
            if (!ds.getCurrentUser().canWrite(meterData.getJeVisObject().getID())) btOk.setDisable(true);
        } catch (Exception e) {
            logger.error(e);
        }

    }

    public void addMeter() {
        NewMeterDialog newMeterDialog = new NewMeterDialog(ds, getActiveTab().getPlan(), getSelectedItem() != null ? getSelectedItem().getJeVisObject(): null);
        ButtonType buttonTypeOne = new ButtonType(I18n.getInstance().getString("plugin.indexoflegalprovisions.form.save"), ButtonBar.ButtonData.OTHER);
        ButtonType buttonTypeTwo = new ButtonType(I18n.getInstance().getString("plugin.indexoflegalprovisions.form.cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        newMeterDialog.getDialogPane().getButtonTypes().setAll(buttonTypeOne, buttonTypeTwo);
        /* J25.5: Sun-coloured, no default button (Enter in a field must not save) */
        newMeterDialog.getDialogPane().lookupButton(buttonTypeOne).getStyleClass().add("primary");
        final Button btOk = (Button) newMeterDialog.getDialogPane().lookupButton(buttonTypeOne);

        btOk.setOnAction(actionEvent -> {
            JEVisObject jeVisObject = newMeterDialog.commit();
            if (jeVisObject == null) {
                org.jevis.jeconfig.application.ui.Notify.error(I18n.getInstance().getString("plugin.object.permission.create.denied"));
            } else {
                MeterData meterData = new MeterData(jeVisObject);
                openDataForm(meterData, false, true);
            }
        });


        newMeterDialog.showAndWait();


    }

    public int getLastRawValuePrecision() {
        return lastRawValuePrecision.get();
    }

    public void setLastRawValuePrecision(int lastRawValuePrecision) {
        this.lastRawValuePrecision.set(lastRawValuePrecision);
    }

    public IntegerProperty lastRawValuePrecisionProperty() {
        return lastRawValuePrecision;
    }

    public MeterData getSelectedItem() {
        return getActiveTab().getMeterPlanTable().getSelectedItem();
    }

    public JEVisDataSource getDataSource() {
        return ds;
    }

    public MeterTable getActiveTable() {
        return getActiveTab().getMeterPlanTable();
    }

    public void checkRights(MeterListTab meterListTab) throws JEVisException {
        canWrite.set(ds.getCurrentUser().canCreate(meterListTab.getPlan().getJeVisObject().getID()));
        canDelete.set(ds.getCurrentUser().canDelete(meterListTab.getPlan().getJeVisObject().getID()));

    }


    public boolean isCanWrite() {
        return canWrite.get();
    }

    public void setCanWrite(boolean canWrite) {
        this.canWrite.set(canWrite);
    }

    public BooleanProperty canWriteProperty() {
        return canWrite;
    }

    public boolean isCanDelete() {
        return canDelete.get();
    }

    public void setCanDelete(boolean canDelete) {
        this.canDelete.set(canDelete);
    }

    public BooleanProperty canDeleteProperty() {
        return canDelete;
    }
}
