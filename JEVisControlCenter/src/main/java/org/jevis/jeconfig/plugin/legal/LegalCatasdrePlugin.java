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
package org.jevis.jeconfig.plugin.legal;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.scene.Node;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.commons.classes.JEVisClassPrinter;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.Plugin;
import org.jevis.jeconfig.application.navigation.Sites;

public class LegalCatasdrePlugin implements Plugin, Sites.SiteAware {

    private final BorderPane rootPane = new BorderPane();
    private final StringProperty uuidProperty = new SimpleStringProperty("Nonconformity");
    public LegalCadastreController legalCadastreController;
    private final SimpleStringProperty nameProperty = new SimpleStringProperty(I18n.getInstance().getString("plugin.nonconformities.name"));
    private JEVisDataSource ds;
    private boolean isInit = false;
    private final LegalCatasdreToolbar toolbar;
    public static final String PLUGIN_NAME = "Index of Legal Provisions Plugin";

    BooleanProperty inAlarm = new SimpleBooleanProperty();


    public LegalCatasdrePlugin(JEVisDataSource ds, String name) {
        this.ds = ds;
        this.nameProperty.set(name);

        legalCadastreController = new LegalCadastreController(this);
        rootPane.setCenter(legalCadastreController.getContent());
        toolbar = new LegalCatasdreToolbar(legalCadastreController);
        //initGUI();
    }

    @Override
    public void siteChanged() {
        if (isInit) legalCadastreController.showSite();
    }

    private void initGUI() {


        JEVisClassPrinter jeVisClassPrinter = new JEVisClassPrinter(ds);
        JEVisClass jeVisClass = null;
        //JC
        try {
            jeVisClass = ds.getJEVisClass("Legislation");
            jeVisClassPrinter.printClass(3, jeVisClass);
        } catch (Exception e) {
            e.printStackTrace();
        }

        if (isInit) return;
        isInit = true;

        legalCadastreController.loadIndexOfLegalProvisions();
        legalCadastreController.loadLegalPlans();

    }

    @Override
    public String getClassName() {
        return PLUGIN_NAME;
    }

    @Override
    public String getName() {
        return nameProperty.getValue();
    }

    @Override
    public void setName(String name) {
        nameProperty.set(name);
    }

    @Override
    public StringProperty nameProperty() {
        return nameProperty;
    }

    @Override
    public String getUUID() {
        return this.uuidProperty.getValue();
    }

    @Override
    public void setUUID(String id) {
        this.uuidProperty.setValue(id);
    }

    @Override
    public String getToolTip() {
        return nameProperty.get();
    }

    @Override
    public StringProperty uuidProperty() {
        return uuidProperty;
    }

    @Override
    public Node getMenu() {
        return new Pane();
    }

    @Override
    public boolean supportsRequest(int cmdType) {
        return false;
    }

    @Override
    public Node getToolbar() {
        return toolbar;
    }

    @Override
    public void updateToolbar() {

    }

    @Override
    public JEVisDataSource getDataSource() {
        return ds;
    }

    @Override
    public void setDataSource(JEVisDataSource ds) {
        this.ds = ds;
    }

    @Override
    public void handleRequest(int cmdType) {

    }

    @Override
    public Node getContentNode() {
        return rootPane;
    }

    @Override
    public Region getIcon() {
        return JEConfig.getSVGImage(Icon.BALANCE, Plugin.IconSize, Plugin.IconSize, Icon.CSS_PLUGIN);
    }

    @Override
    public void fireCloseEvent() {

    }

    @Override
    public void setHasFocus() {
        initGUI();
    }

    @Override
    public void lostFocus() {

    }

    @Override
    public void openObject(Object object) {

    }

    @Override
    public int getPrefTapPos() {
        return 8;
    }

    public boolean isInAlarm() {
        return inAlarm.get();
    }

    public BooleanProperty inAlarmProperty() {
        return inAlarm;
    }

    public void setInAlarm(boolean inAlarm) {
        this.inAlarm.set(inAlarm);
    }
}
