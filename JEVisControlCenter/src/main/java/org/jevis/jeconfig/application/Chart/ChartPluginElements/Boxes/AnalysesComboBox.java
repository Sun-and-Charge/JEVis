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
package org.jevis.jeconfig.application.Chart.ChartPluginElements.Boxes;

import javafx.scene.control.ComboBox;
import javafx.scene.control.Tooltip;
import javafx.util.StringConverter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.*;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.relationship.ObjectRelations;
import org.jevis.commons.utils.AlphanumComparator;
import org.jevis.jeconfig.application.Chart.ChartTools;
import org.jevis.jeconfig.application.Chart.data.DataModel;
import org.jevis.jeconfig.application.navigation.Sites;
import org.jevis.jeconfig.application.tools.JEVisHelp;
import org.jevis.jeconfig.plugin.charts.ChartPlugin;
import org.joda.time.DateTime;
import org.joda.time.Period;
import org.joda.time.format.PeriodFormat;

import java.util.ArrayList;
import java.util.List;

import static org.jevis.jeconfig.application.Chart.data.AnalysisHandler.ANALYSIS_FILE_ATTRIBUTE_NAME;

public class AnalysesComboBox extends ComboBox<JEVisObject> {
    public static final String ORGANIZATION_CLASS_NAME = "Organization";
    public static final String ANALYSES_DIRECTORY_CLASS_NAME = "Analyses Directory";
    public static final String BUILDING_CLASS_NAME = "Building";
    public static final String ANALYSIS_CLASS_NAME = "Analysis";
    public static final String USER_CLASS_NAME = "User";
    private static final Logger logger = LogManager.getLogger(AnalysesComboBox.class);
    private final JEVisDataSource ds;
    private final DataModel dataModel;
    private final ObjectRelations objectRelations;
    private Boolean multiSite = null;
    private Boolean multiDir = null;
    /* display name with site/directory prefix per analysis id; working them out walks the object tree, so they are
       computed once per list update and not on every comparison or cell paint (2000+ analyses took minutes) */
    private final java.util.Map<Long, String> labels = new java.util.HashMap<>();
    private final java.util.Map<Long, Boolean> multiDirByParent = new java.util.HashMap<>();

    public AnalysesComboBox(JEVisDataSource ds, DataModel dataModel) {
        super();
        this.ds = ds;
        this.dataModel = dataModel;
        this.objectRelations = new ObjectRelations(ds);
        this.setTooltip(new Tooltip(I18n.getInstance().getString("plugin.graph.toolbar.tooltip.list")));
        this.setId("Graph Analysis List");
        /* recently opened analyses for the search (J25.5) */
        valueProperty().addListener((observable, oldValue, newValue) -> {
            try {
                if (newValue != null && ANALYSIS_CLASS_NAME.equals(newValue.getJEVisClassName())) {
                    org.jevis.jeconfig.application.navigation.NavigationStore.recordOpened(newValue);
                }
            } catch (Exception ignored) {
            }
        });

        /* the list opens at the current analysis, not at the top (lost with the JFoenix skin, was fb047b6fd/45f4b2b6b) */
        addEventHandler(javafx.scene.control.ComboBoxBase.ON_SHOWN, event -> javafx.application.Platform.runLater(() -> {
            int index = getItems().indexOf(getValue());
            if (index < 0 || !(getSkin() instanceof javafx.scene.control.skin.ComboBoxListViewSkin)) return;
            javafx.scene.Node content = ((javafx.scene.control.skin.ComboBoxListViewSkin<?>) getSkin()).getPopupContent();
            if (content instanceof javafx.scene.control.ListView) {
                javafx.scene.control.ListView<?> list = (javafx.scene.control.ListView<?>) content;
                list.scrollTo(Math.max(0, index - 3));
                list.getFocusModel().focus(index);
            }
        }));

        JEVisHelp.getInstance().addHelpControl(ChartPlugin.class.getSimpleName(), "", JEVisHelp.LAYOUT.VERTICAL_BOT_CENTER, this);

        setConverter(new StringConverter<JEVisObject>() {
            @Override
            public String toString(JEVisObject obj) {
                if (obj != null) {
                    String name = "";

                    try {
                        if (obj.getJEVisClassName().equals(ANALYSIS_CLASS_NAME)) {
                            name = label(obj);
                        } else {
                            if (obj.getJEVisClassName().equals(USER_CLASS_NAME)) {
                                name = I18n.getInstance().getString("plugin.graph.analysis.tempanalysis");
                            }
                        }
                    } catch (Exception e) {
                        logger.error("could not get JEVisClassName", e);
                    }

                    return name;
                } else return "";
            }

            @Override
            public JEVisObject fromString(String s) {
                JEVisObject returnObject = null;
                for (JEVisObject obj : getItems()) {
                    String name = "";
                    try {
                        if (obj.getJEVisClassName().equals(ANALYSIS_CLASS_NAME)) {
                            name = label(obj);
                        } else {
                            if (obj.getJEVisClassName().equals(USER_CLASS_NAME)) {
                                name = I18n.getInstance().getString("plugin.graph.analysis.tempanalysis");
                            }
                        }
                    } catch (Exception e) {
                        logger.error("could not get JEVisClassName", e);
                    }
                    if (s.equals(name)) {
                        returnObject = obj;
                        break;
                    }
                }

                return returnObject;
            }
        });
    }

    /**
     * @return the name of the analysis, with the site path and the directory path in front when there are several
     * sites or directories
     */
    private String label(JEVisObject analysis) {
        String cached = labels.get(analysis.getID());
        if (cached != null) return cached;
        if (multiSite == null) multiSite = ChartTools.isMultiSite(ds);
        if (multiDir == null) multiDir = ChartTools.isMultiDir(ds);
        String name = analysis.getName();
        if (multiSite || multiDir) {
            String prefix = "";
            if (multiSite) {
                prefix += objectRelations.getObjectPath(analysis);
            }
            if (multiDir && multiDirBelowParent(analysis)) {
                prefix += objectRelations.getRelativePath(analysis);
            }
            name = prefix + name;
        }
        labels.put(analysis.getID(), name);
        return name;
    }

    private boolean multiDirBelowParent(JEVisObject analysis) {
        JEVisObject parent = objectRelations.getPrimaryParent(analysis);
        if (parent == null) return ChartTools.isMultiDir(ds, analysis);
        return multiDirByParent.computeIfAbsent(parent.getID(), id -> ChartTools.isMultiDir(ds, analysis));
    }

    public void updateListAnalyses() {
        logger.debug("Updating analyses...");
        DateTime updateStart = new DateTime();

        List<JEVisObject> listAnalysesDirectories = new ArrayList<>();
        multiDir = null;
        multiSite = null;
        JEVisObject selectedAnalysis = getSelectionModel().getSelectedItem();

        try {
            JEVisClass analysesDirectory = ds.getJEVisClass(ANALYSES_DIRECTORY_CLASS_NAME);
            listAnalysesDirectories = ds.getObjects(analysesDirectory, false);
        } catch (JEVisException e) {
            logger.error("Error: could not get analyses directories", e);
        }

        List<JEVisObject> analysisObjects = new ArrayList<>();
        if (listAnalysesDirectories.isEmpty()) {
            List<JEVisObject> listBuildings = new ArrayList<>();
            try {
                JEVisClass building = ds.getJEVisClass(BUILDING_CLASS_NAME);
                listBuildings = ds.getObjects(building, false);

                if (!listBuildings.isEmpty()) {
                    JEVisClass analysesDirectory = ds.getJEVisClass(ANALYSES_DIRECTORY_CLASS_NAME);
                    JEVisObject analysesDir = listBuildings.get(0).buildObject(I18n.getInstance().getString("plugin.graph.analysesdir.defaultname"), analysesDirectory);
                    analysesDir.commit();
                }
            } catch (JEVisException e) {
                logger.error("Error: could not create new analyses directory", e);
            }
        }
        try {
            /* only the analyses of the site chosen in the top bar */
            analysisObjects.addAll(Sites.filter(ds.getObjects(ds.getJEVisClass(ANALYSIS_CLASS_NAME), false)));
            /* the open analysis stays in the list (and open) even if it lies outside the site */
            if (selectedAnalysis != null && !analysisObjects.contains(selectedAnalysis)
                    && ANALYSIS_CLASS_NAME.equals(selectedAnalysis.getJEVisClassName())) {
                analysisObjects.add(selectedAnalysis);
            }
        } catch (JEVisException e) {
            logger.error("Error: could not get analysis", e);
        }

        labels.clear();
        multiDirByParent.clear();
        multiSite = ChartTools.isMultiSite(ds);
        multiDir = ChartTools.isMultiDir(ds);
        for (JEVisObject analysis : analysisObjects) {
            label(analysis);
        }
        AlphanumComparator ac = new AlphanumComparator();
        analysisObjects.sort((o1, o2) -> ac.compare(label(o1), label(o2)));

        try {
            JEVisObject userObject = ds.getCurrentUser().getUserObject();
            JEVisAttribute analysisFileAttribute = userObject.getAttribute(ANALYSIS_FILE_ATTRIBUTE_NAME);
            if (analysisFileAttribute != null && analysisFileAttribute.hasSample()) {
                analysisObjects.add(userObject);
            }
        } catch (Exception e) {
            logger.error("Error while checking temp analysis attribute", e);
        }

        getItems().clear();
        getItems().addAll(analysisObjects);

        logger.debug("Updated analyses in {}", new Period(new DateTime().getMillis() - updateStart.getMillis()).toString(PeriodFormat.wordBased(I18n.getInstance().getLocale())));
        logger.debug("selecting old Analysis...");
        updateStart = new DateTime();

        if (selectedAnalysis != null) {
            int selectedIndex = getItems().indexOf(selectedAnalysis);

            if (selectedIndex > -1 && getItems().size() > selectedIndex) {
                getSelectionModel().select(selectedIndex);
            }
        }

        logger.debug("Selected old analysis in {}", new Period(new DateTime().getMillis() - updateStart.getMillis()).toString(PeriodFormat.wordBased(I18n.getInstance().getLocale())));
    }

}
