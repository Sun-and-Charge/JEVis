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
package org.jevis.jeconfig.application.Chart.data;

import com.fasterxml.jackson.annotation.JsonIgnore;
import javafx.beans.property.*;
import javafx.scene.paint.Color;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisUnit;
import org.jevis.commons.chart.BubbleType;
import org.jevis.commons.dataprocessing.AggregationInterval;
import org.jevis.commons.dataprocessing.AggregationPeriod;
import org.jevis.commons.dataprocessing.ManipulationMode;
import org.jevis.commons.unit.JEVisUnitImp;
import org.jevis.commons.unit.UnitManager;
import org.jevis.commons.ws.json.JsonUnit;
import org.jevis.jeconfig.application.Chart.ChartType;
import org.joda.time.DateTime;
import tech.units.indriya.AbstractUnit;

import javax.measure.Prefix;
import javax.measure.Unit;
import javax.measure.spi.ServiceProvider;

/**
 * Configuration record for one data series within a chart.
 * <p>
 * A {@code ChartData} instance maps a JEVis object/attribute to a visual series and carries
 * all per-series rendering options:
 * <ul>
 *   <li>Source — {@code id} (JEVis object ID), {@code attributeString} (attribute name),
 *       {@code objectName} (resolved at runtime)</li>
 *   <li>Display — {@code name}, {@code color}, {@code css}</li>
 *   <li>Unit — {@code unit}, {@code unitPrefix}, {@code unitLabel}, {@code unitFormula}</li>
 *   <li>Rendering — {@code chartType}, {@code bubbleType}, {@code axis} (Y-axis index)</li>
 *   <li>Data processing — {@code aggregationPeriod}, {@code manipulationMode},
 *       {@code decimalDigits}</li>
 *   <li>Custom interval — {@code intervalEnabled}, {@code intervalStart},
 *       {@code intervalEnd}</li>
 *   <li>Calculation link — {@code calculation}, {@code calculationId}</li>
 * </ul>
 * The class is serialised to JSON by {@link AnalysisHandler} and supports {@link #clone()}
 * for copy operations in the chart-settings dialog.
 *
 * @see ChartModel
 * @see AnalysisHandler
 */
public class ChartData {
    private static final Logger logger = LogManager.getLogger(ChartData.class);
    private final SimpleLongProperty id = new SimpleLongProperty(this, "id", -1);
    private final SimpleStringProperty attributeString = new SimpleStringProperty(this, "attribute", "");
    private final SimpleStringProperty unitPrefix = new SimpleStringProperty(this, "unitPrefix", new JEVisUnitImp(AbstractUnit.ONE).getPrefix().toString());
    private final SimpleStringProperty unitLabel = new SimpleStringProperty(this, "unitLabel", new JEVisUnitImp(AbstractUnit.ONE).getLabel());
    private final SimpleStringProperty unitFormula = new SimpleStringProperty(this, "unitFormula", new JEVisUnitImp(AbstractUnit.ONE).getFormula());
    private final SimpleObjectProperty<JEVisUnit> unit = new SimpleObjectProperty<>(this, "unit", new JEVisUnitImp(AbstractUnit.ONE));
    private final SimpleObjectProperty<JEVisObject> objectName = new SimpleObjectProperty<>(this, "objectName");
    private final SimpleStringProperty name = new SimpleStringProperty(this, "name", "");
    private final SimpleObjectProperty<Color> color = new SimpleObjectProperty<Color>(this, "color", Color.LIGHTBLUE);
    private final SimpleIntegerProperty axis = new SimpleIntegerProperty(this, "axis", 0);
    private final SimpleBooleanProperty calculation = new SimpleBooleanProperty(this, "calculation", false);
    private final SimpleLongProperty calculationId = new SimpleLongProperty(this, "calculationId", -1);
    private final SimpleObjectProperty<BubbleType> bubbleType = new SimpleObjectProperty<>(this, "bubbleType", BubbleType.NONE);
    private final SimpleObjectProperty<ChartType> chartType = new SimpleObjectProperty<>(this, "chartType", ChartType.AREA);
    private final SimpleObjectProperty<AggregationPeriod> aggregationPeriod = new SimpleObjectProperty<>(this, "aggregationPeriod", AggregationPeriod.NONE);
    private AggregationInterval freeInterval;
    private final SimpleObjectProperty<ManipulationMode> manipulationMode = new SimpleObjectProperty<>(this, "manipulationMode", ManipulationMode.NONE);
    private final SimpleBooleanProperty intervalEnabled = new SimpleBooleanProperty(this, "intervalEnabled", false);
    private final SimpleStringProperty intervalStart = new SimpleStringProperty(this, "intervalStart", DateTime.now().withHourOfDay(0).withMinuteOfHour(0).withSecondOfMinute(0).withMillisOfSecond(0).toString());
    private final SimpleStringProperty intervalEnd = new SimpleStringProperty(this, "intervalEnd", DateTime.now().toString());
    private final SimpleIntegerProperty decimalDigits = new SimpleIntegerProperty(this, "decimalDigits", -1);
    /* tender point 03, row key "timeOffset" {amount, unit} (also set by the web app): where the values come from relative
       to the chart, e.g. -1 YEARS = last year; 0 = as the chart */
    private final SimpleIntegerProperty timeOffsetAmount = new SimpleIntegerProperty(this, "timeOffsetAmount", 0);
    private final SimpleStringProperty timeOffsetUnit = new SimpleStringProperty(this, "timeOffsetUnit", "YEARS");
    private final SimpleStringProperty css = new SimpleStringProperty(this, "css", "");
    /* R12, row key "showEstimated" (also set by the web app): show the marks of values with estimated shares (tag, grey
       italic, mark text); off by default, written only when on */
    private final SimpleBooleanProperty showEstimated = new SimpleBooleanProperty(this, "showEstimated", false);
    /* runtime only, set from the analysis (DataModel) before the charts are created; not serialised */
    private DayFilter dayFilter = null;

    public ChartData() {
        /* table cells set the property directly: a fixed step replaces a free interval (item 04 B) */
        aggregationPeriod.addListener((o, oldValue, newValue) -> {
            if (newValue != AggregationPeriod.CUSTOM) freeInterval = null;
        });
    }

    public long getId() {
        return id.get();
    }

    public void setId(long id) {
        this.id.set(id);
    }

    public SimpleLongProperty idProperty() {
        return id;
    }

    public String getAttributeString() {
        return attributeString.get();
    }

    public void setAttributeString(String attributeString) {
        this.attributeString.set(attributeString);
    }

    public SimpleStringProperty attributeStringProperty() {
        return attributeString;
    }

    public String getUnitPrefix() {
        return unitPrefix.get();
    }

    public void setUnitPrefix(String unitPrefix) {
        this.unitPrefix.set(unitPrefix);
    }

    public SimpleStringProperty unitPrefixProperty() {
        return unitPrefix;
    }

    public String getUnitLabel() {
        /* J25.5: a row without unit has the dimensionless unit, whose label is "one"; widgets showed that text */
        String label = unitLabel.get();
        return "one".equals(label) ? "" : label;
    }

    public void setUnitLabel(String unitLabel) {
        this.unitLabel.set(unitLabel);
    }

    public SimpleStringProperty unitLabelProperty() {
        return unitLabel;
    }

    public String getUnitFormula() {
        return unitFormula.get();
    }

    public void setUnitFormula(String unitFormula) {
        this.unitFormula.set(unitFormula);
    }

    public SimpleStringProperty unitFormulaProperty() {
        return unitFormula;
    }

    /**
     * Constructs and returns the {@link JEVisUnit} from the persisted
     * {@code unitFormula}, {@code unitLabel}, and {@code unitPrefix} strings.
     * <p>Rebuilds the unit object on every call — consider caching if called frequently.</p>
     *
     * @return a {@link JEVisUnit} representing this series' measurement unit
     */
    public JEVisUnit getUnit() {
        JEVisUnitImp jeVisUnitImp = new JEVisUnitImp(getUnitFormula(), getUnitLabel(), getUnitPrefix());
        unit.set(jeVisUnitImp);

        return jeVisUnitImp;
    }

    public void setUnit(JEVisUnit unit) {
        unitPrefix.set(unit.getPrefix().toString());
        unitFormula.set(unit.getFormula());
        unitLabel.set(unit.getLabel());
    }

    public void setUnit(String unitString) {

        try {
            Unit u = ServiceProvider.current().getFormatService().getUnitFormat().parse(unitString);
            JEVisUnitImp jeVisUnitImp = new JEVisUnitImp(u);
            this.unit.set(jeVisUnitImp);
            this.unitPrefix.set(jeVisUnitImp.getPrefix().toString());
            this.unitFormula.set(jeVisUnitImp.getFormula());
            this.unitLabel.set(jeVisUnitImp.getLabel());
        } catch (Exception e) {
            String prefixFromUnit = getPrefixFromUnit(unitString);
            JsonUnit jsonUnit = new JsonUnit();
            jsonUnit.setLabel(unitString);
            jsonUnit.setFormula(unitString);
            jsonUnit.setPrefix(prefixFromUnit);

            JEVisUnitImp jeVisUnitImp = new JEVisUnitImp(jsonUnit);
            this.unit.set(jeVisUnitImp);
            this.unitPrefix.set(jeVisUnitImp.getPrefix().toString());
            this.unitFormula.set(jeVisUnitImp.getFormula());
            this.unitLabel.set(jeVisUnitImp.getLabel());
        }
    }

    private String getPrefixFromUnit(String unitString) {

        if (unitString.length() > 1) {
            if (unitString.equals("m²") || unitString.equals("m³") || unitString.equals("min")) return "";

            String sub = unitString.substring(0, 1);
            Prefix prefixFromShort = UnitManager.getInstance().getPrefixFromShort(sub);

            if (prefixFromShort != null) {
                return prefixFromShort.toString();
            } else return "";
        } else return "";
    }

    public JEVisObject getObjectName() {
        return objectName.get();
    }

    public void setObjectName(JEVisObject objectName) {
        this.objectName.set(objectName);
    }

    public void setObjectName(String objectNameString) {
        this.objectName.set(null);
    }

    public SimpleObjectProperty<JEVisObject> objectNameProperty() {
        return objectName;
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

    public Color getColor() {
        return color.get();
    }

    public void setColor(Color color) {
        this.color.set(color);
    }

    public void setColor(String colorString) {
        this.color.set(Color.web(colorString));
    }

    public SimpleObjectProperty<Color> colorProperty() {
        return color;
    }

    public int getAxis() {
        return axis.get();
    }

    public void setAxis(int axis) {
        this.axis.set(axis);
    }

    public SimpleIntegerProperty axisProperty() {
        return axis;
    }

    public boolean isCalculation() {
        return calculation.get();
    }

    public void setCalculation(boolean calculation) {
        this.calculation.set(calculation);
    }

    public SimpleBooleanProperty calculationProperty() {
        return calculation;
    }

    public long getCalculationId() {
        return calculationId.get();
    }

    public void setCalculationId(long calculationId) {
        this.calculationId.set(calculationId);
    }

    public SimpleLongProperty calculationIdProperty() {
        return calculationId;
    }

    public BubbleType getBubbleType() {
        return bubbleType.get();
    }

    public void setBubbleType(BubbleType bubbleType) {
        this.bubbleType.set(bubbleType);
    }

    public void setBubbleType(String bubbleTypeString) {
        this.bubbleType.set(BubbleType.parseBubbleType(bubbleTypeString));
    }

    public SimpleObjectProperty<BubbleType> bubbleTypeProperty() {
        return bubbleType;
    }

    public ChartType getChartType() {
        return chartType.get();
    }

    public void setChartType(ChartType chartType) {
        this.chartType.set(chartType);
    }

    public void setChartType(String chartTypeString) {
        this.chartType.set(ChartType.parseChartType(chartTypeString));
    }

    public SimpleObjectProperty<ChartType> chartTypeProperty() {
        return chartType;
    }

    public AggregationPeriod getAggregationPeriod() {
        return aggregationPeriod.get();
    }

    public void setAggregationPeriod(AggregationPeriod aggregationPeriod) {
        this.freeInterval = null;
        this.aggregationPeriod.set(aggregationPeriod);
    }

    /** a step name or a free interval such as PT17M (item 04 B) */
    public void setAggregationPeriod(String aggregationPeriodString) {
        setAggregationInterval(AggregationInterval.parseOrNone(aggregationPeriodString));
    }

    /** the stored text: the step name or the free interval */
    @JsonIgnore
    public String getAggregationText() {
        if (freeInterval != null) return freeInterval.toString();
        return getAggregationPeriod() != null ? getAggregationPeriod().toString() : null;
    }

    /** the free interval (item 04 B, e.g. PT17M), {@code null} for a fixed step; the aggregation period is CUSTOM then */
    @JsonIgnore
    public AggregationInterval getFreeInterval() {
        return freeInterval;
    }

    /** the fixed step or the free interval */
    @JsonIgnore
    public AggregationInterval getAggregationInterval() {
        return freeInterval != null ? freeInterval : AggregationInterval.of(getAggregationPeriod());
    }

    @JsonIgnore
    public void setAggregationInterval(AggregationInterval interval) {
        if (interval != null && interval.isFree()) {
            setAggregationPeriod(AggregationPeriod.CUSTOM);
            this.freeInterval = interval;
        } else {
            setAggregationPeriod(interval != null ? interval.getAggregationPeriod() : AggregationPeriod.NONE);
        }
    }


    public SimpleObjectProperty<AggregationPeriod> aggregationPeriodProperty() {
        return aggregationPeriod;
    }

    public ManipulationMode getManipulationMode() {
        return manipulationMode.get();
    }

    public void setManipulationMode(ManipulationMode manipulationMode) {
        this.manipulationMode.set(manipulationMode);
    }

    public void setManipulationMode(String manipulationModeString) {
        this.manipulationMode.set(ManipulationMode.parseManipulation(manipulationModeString));
    }

    public SimpleObjectProperty<ManipulationMode> manipulationModeProperty() {
        return manipulationMode;
    }

    public String getIntervalStart() {
        return intervalStart.get();
    }

    public void setIntervalStart(String intervalStart) {
        this.intervalStart.set(intervalStart);
    }

    public void setIntervalStart(DateTime intervalStart) {
        this.intervalStart.set(intervalStart.toString());
    }

    public DateTime getIntervalStartDateTime() {
        return new DateTime(intervalStart.get());
    }

    public SimpleStringProperty intervalStartProperty() {
        return intervalStart;
    }

    public String getIntervalEnd() {
        return intervalEnd.get();
    }

    public void setIntervalEnd(String intervalEnd) {
        this.intervalEnd.set(intervalEnd);
    }

    public void setIntervalEnd(DateTime intervalEnd) {
        this.intervalEnd.set(intervalEnd.toString());
    }

    public DateTime getIntervalEndDateTime() {
        return new DateTime(intervalEnd.get());
    }

    public SimpleStringProperty intervalEndProperty() {
        return intervalEnd;
    }

    /** JSON key "timeOffset": null when the row has no offset. */
    public RowTimeOffset getTimeOffset() {
        return getTimeOffsetAmount() == 0 ? null : new RowTimeOffset(getTimeOffsetAmount(), getTimeOffsetUnit());
    }

    public void setTimeOffset(RowTimeOffset offset) {
        setTimeOffsetAmount(offset == null ? 0 : offset.getAmount());
        if (offset != null && offset.getUnit() != null) setTimeOffsetUnit(offset.getUnit());
    }

    @JsonIgnore
    public int getTimeOffsetAmount() {
        return timeOffsetAmount.get();
    }

    @JsonIgnore
    public void setTimeOffsetAmount(int amount) {
        this.timeOffsetAmount.set(amount);
    }

    public SimpleIntegerProperty timeOffsetAmountProperty() {
        return timeOffsetAmount;
    }

    @JsonIgnore
    public String getTimeOffsetUnit() {
        return timeOffsetUnit.get();
    }

    @JsonIgnore
    public void setTimeOffsetUnit(String unit) {
        this.timeOffsetUnit.set(unit);
    }

    public SimpleStringProperty timeOffsetUnitProperty() {
        return timeOffsetUnit;
    }

    public boolean isIntervalEnabled() {
        return intervalEnabled.get();
    }

    public void setIntervalEnabled(boolean intervalEnabled) {
        this.intervalEnabled.set(intervalEnabled);
    }

    public SimpleBooleanProperty intervalEnabledProperty() {
        return intervalEnabled;
    }

    public int getDecimalDigits() {
        return decimalDigits.get();
    }

    public void setDecimalDigits(int decimalDigits) {
        this.decimalDigits.set(decimalDigits);
    }

    public SimpleIntegerProperty decimalDigitsProperty() {
        return decimalDigits;
    }

    public boolean isShowEstimated() {
        return showEstimated.get();
    }

    public void setShowEstimated(boolean showEstimated) {
        this.showEstimated.set(showEstimated);
    }

    public SimpleBooleanProperty showEstimatedProperty() {
        return showEstimated;
    }

    public String getCss() {
        return css.get();
    }

    public void setCss(String css) {
        this.css.set(css);
    }

    public SimpleStringProperty cssProperty() {
        return css;
    }

    /**
     * @return the day filter of the analysis this series belongs to, or {@code null} if none
     */
    @JsonIgnore
    public DayFilter getDayFilter() {
        return dayFilter;
    }

    @JsonIgnore
    public void setDayFilter(DayFilter dayFilter) {
        this.dayFilter = dayFilter;
    }

    /**
     * Creates a deep copy of this {@code ChartData} with all fields duplicated.
     * <p>
     * The cloned instance shares no mutable state with the original and is safe to
     * modify independently (e.g. when the user copies a series in the chart-settings dialog).
     * </p>
     *
     * @return a new {@code ChartData} with identical field values
     */
    @Override
    public ChartData clone() {
        ChartData newData = new ChartData();

        newData.setId(this.getId());
        newData.setAttributeString(this.getAttributeString());
        newData.setUnit(this.getUnit());
        newData.setObjectName(this.getObjectName());
        newData.setName(this.getName());
        newData.setColor(this.getColor());
        newData.setAxis(this.getAxis());
        newData.setCalculation(this.isCalculation());
        newData.setCalculationId(this.getCalculationId());
        newData.setBubbleType(this.getBubbleType());
        newData.setChartType(this.getChartType());
        newData.setAggregationInterval(this.getAggregationInterval());
        newData.setManipulationMode(this.getManipulationMode());
        newData.setIntervalEnabled(this.isIntervalEnabled());
        newData.setTimeOffsetAmount(this.getTimeOffsetAmount());
        newData.setTimeOffsetUnit(this.getTimeOffsetUnit());
        newData.setIntervalStart(this.getIntervalStart());
        newData.setIntervalEnd(this.getIntervalEnd());
        newData.setDecimalDigits(this.getDecimalDigits());
        newData.setCss(this.getCss());
        newData.setShowEstimated(this.isShowEstimated());
        newData.setDayFilter(this.getDayFilter());

        return newData;
    }
}
