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
package org.jevis.jeconfig.plugin.meters.ui;

import javafx.scene.control.*;
import javafx.stage.Stage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.TopMenu;
import org.jevis.jeconfig.plugin.meters.data.MeterData;

import java.util.ArrayList;
import java.util.List;

public class MeterForm extends org.jevis.jeconfig.application.ui.SucDialog<ButtonType> {

    private static final Logger logger = LogManager.getLogger(MeterForm.class);

    private final MeterData meterData;
    private final JEVisDataSource ds;
    private final TabPane tabPane = new TabPane();
    private final ScrollPane scrollPane = new ScrollPane(tabPane);
    List<Tab> tabs;

    public MeterForm(MeterData meterData, JEVisDataSource ds, boolean switchMeter) {
        super(meterData.getName(), null, Size.L);
        this.meterData = meterData;
        this.ds = ds;
        /* J25.5: the attribute tab has four label/field columns (about 1500 px), wider than Size.L, capped to the screen */
        double screen = javafx.stage.Screen.getPrimary().getVisualBounds().getWidth();
        this.getDialogPane().setPrefWidth(Math.min(1520, screen - 80));
        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        scrollPane.setFitToHeight(true);
        scrollPane.setFitToWidth(true);

        Stage stage = (Stage) this.getDialogPane().getScene().getWindow();
        stage.getIcons().add(JEConfig.getImage(Icon.PNG_CONFIG_TOOLS));

        tabs = new ArrayList<>();
        try {
            tabs.add(new MeterFormAttributeTab(meterData, ds, I18n.getInstance().getString("plugin.meters.dialog.tab.properties")));
            tabs.add(new MeterFormQrTab(meterData, ds, I18n.getInstance().getString("plugin.meters.qr.title")));

            if (switchMeter) {
                tabs.add(new MeterFormReadingsTab(meterData, ds, I18n.getInstance().getString("plugin.meters.dialog.tab.readings")));
            }
        } catch (JEVisException jeVisException) {
            logger.error(jeVisException);
            org.jevis.jeconfig.application.ui.Notify.error(org.jevis.jeconfig.application.navigation.PluginSidebar.text("dialog.ui.error.generic", "Das hat nicht geklappt. Verbindung prüfen und erneut versuchen.", "That did not work. Check the connection and try again."));
            close();
        }


        tabPane.getTabs().addAll(tabs);

        getDialogPane().setContent(scrollPane);


    }


    /**
     * @return null when the input can be saved, otherwise the message to show (R05: readings of all registers in a
     * meter exchange)
     */
    public String validate() {
        for (Tab tab : tabs) {
            if (tab instanceof MeterFormReadingsTab) {
                String message = ((MeterFormReadingsTab) tab).validate();
                if (message != null) return message;
            }
        }
        return null;
    }

    /**
     * Writes a meter exchange entered in the readings tab through the web service (R05: as the web app).
     *
     * @return false when the dialog must stay open
     */
    public boolean exchange() {
        for (Tab tab : tabs) {
            if (tab instanceof MeterFormReadingsTab && !((MeterFormReadingsTab) tab).exchange()) return false;
        }
        return true;
    }

    public JEVisObject commit() {
        tabs.forEach(tab -> {
            MeterFormTab meterFormTab = (MeterFormTab) tab;
            meterFormTab.commit();
        });

        return null;
    }


}
