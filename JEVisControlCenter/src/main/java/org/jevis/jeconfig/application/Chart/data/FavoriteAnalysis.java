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
package org.jevis.jeconfig.application.Chart.data;

import javafx.beans.property.SimpleLongProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import org.jevis.api.JEVisDataSource;
import com.fasterxml.jackson.annotation.JsonIgnore;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.application.Chart.ChartPluginElements.Boxes.FreeIntervalPane;
import org.jevis.jeconfig.application.Chart.TimeFrame;
import org.joda.time.DateTime;

public class FavoriteAnalysis {
    private final SimpleLongProperty id = new SimpleLongProperty(this, "id", -1);
    private final SimpleStringProperty name = new SimpleStringProperty(this, "name", "");
    private final SimpleObjectProperty<TimeFrame> timeFrame = new SimpleObjectProperty<>(this, "timeframe", TimeFrame.TODAY);
    private final SimpleStringProperty start = new SimpleStringProperty(this, "start", null);
    private final SimpleStringProperty end = new SimpleStringProperty(this, "end", null);
    private final SimpleObjectProperty<AggregationPeriod> aggregationPeriod = new SimpleObjectProperty<>(this, "aggregationPeriod", AggregationPeriod.NONE);
    private String aggregationInterval;
    private final SimpleObjectProperty<ManipulationMode> manipulationMode = new SimpleObjectProperty<>(this, "manipulationMode", ManipulationMode.NONE);

    public long getId() {
        return id.get();
    }

    public void setId(long id) {
        this.id.set(id);
    }

    public SimpleLongProperty idProperty() {
        return id;
    }

    public String getName() {
        return name.get();
    }

    public void setName(String name) {
        this.name.set(name);
    }

    public SimpleStringProperty nameProperty() {
        return name;
    }

    public TimeFrame getTimeFrame() {
        return timeFrame.get();
    }

    public void setTimeFrame(TimeFrame timeFrame) {
        this.timeFrame.set(timeFrame);
    }

    public SimpleObjectProperty<TimeFrame> timeFrameProperty() {
        return timeFrame;
    }

    public String getStart() {
        return start.get();
    }

    public void setStart(String start) {
        this.start.set(start);
    }

    public SimpleStringProperty startProperty() {
        return start;
    }

    public String getEnd() {
        return end.get();
    }

    public void setEnd(String end) {
        this.end.set(end);
    }

    public SimpleStringProperty endProperty() {
        return end;
    }

    public AggregationPeriod getAggregationPeriod() {
        return aggregationPeriod.get();
    }

    public void setAggregationPeriod(AggregationPeriod aggregationPeriod) {
        this.aggregationPeriod.set(aggregationPeriod);
    }

    public SimpleObjectProperty<AggregationPeriod> aggregationPeriodProperty() {
        return aggregationPeriod;
    }

    /**
     * Item 04 B: the free interval as ISO text (key "aggregationInterval"); "aggregationPeriod" stays a step name, so
     * favourite lists stay readable for Control Centers that do not know free intervals.
     */
    public String getAggregationInterval() {
        return aggregationInterval;
    }

    public void setAggregationInterval(String aggregationInterval) {
        this.aggregationInterval = AggregationInterval.parseOrNone(aggregationInterval).isFree() ? aggregationInterval : null;
    }

    /** the free interval or {@code null} */
    @JsonIgnore
    public AggregationInterval getFreeInterval() {
        AggregationInterval interval = AggregationInterval.parseOrNone(aggregationInterval);
        return interval.isFree() ? interval : null;
    }

    public ManipulationMode getManipulationMode() {
        return manipulationMode.get();
    }

    public void setManipulationMode(ManipulationMode manipulationMode) {
        this.manipulationMode.set(manipulationMode);
    }

    public SimpleObjectProperty<ManipulationMode> manipulationModeProperty() {
        return manipulationMode;
    }

    public String createName(JEVisDataSource ds) {

        String name = "";
        try {
            name = ds.getObject(getId()).getLocalName(I18n.getInstance().getLocale().getLanguage());

            name += " (" + TimeFrame.getTranslationName(getTimeFrame());
            if (getFreeInterval() != null) {
                name += ", " + FreeIntervalPane.label(getFreeInterval());
            }

            if (getAggregationPeriod() != AggregationPeriod.NONE && getManipulationMode() != ManipulationMode.NONE) {
                if (getAggregationPeriod() != AggregationPeriod.CUSTOM) {
                    name += ", " + AggregationPeriod.getListNamesAggregationPeriods().get(AggregationPeriod.parseAggregationIndex(getAggregationPeriod()))
                            + ", " + ManipulationMode.getListNamesManipulationModes().get(ManipulationMode.parseManipulationIndex(getManipulationMode()));
                } else {
                    name += ", " + new DateTime(getStart()).toString("yyyy-MM-dd HH:mm:ss") + " - " + new DateTime(getEnd()).toString("yyyy-MM-dd HH:mm:ss")
                            + ", " + ManipulationMode.getListNamesManipulationModes().get(ManipulationMode.parseManipulationIndex(getManipulationMode()));
                }
            } else if (getAggregationPeriod() != AggregationPeriod.NONE) {
                if (getAggregationPeriod() != AggregationPeriod.CUSTOM) {
                    name += ", " + AggregationPeriod.getListNamesAggregationPeriods().get(AggregationPeriod.parseAggregationIndex(getAggregationPeriod()));
                } else {
                    name += ", " + new DateTime(getStart()).toString("yyyy-MM-dd HH:mm:ss") + " - " + new DateTime(getEnd()).toString("yyyy-MM-dd HH:mm:ss");
                }
            } else if (getManipulationMode() != ManipulationMode.NONE) {
                name += ", " + ManipulationMode.getListNamesManipulationModes().get(ManipulationMode.parseManipulationIndex(getManipulationMode()));
            }

            name += ")";
        } catch (Exception e) {

        }

        return name;
    }
}
