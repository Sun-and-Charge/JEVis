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
package org.jevis.jeconfig.application.Chart.ChartElements;

import com.ibm.icu.text.NumberFormat;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.scene.paint.Color;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.application.Chart.data.ValueWithDateTime;

/**
 * @author broder
 */
public class TableEntry {

    private final SimpleStringProperty date = new SimpleStringProperty(this, "date", "-");
    private final SimpleStringProperty value = new SimpleStringProperty(this, "value", "-");
    private final SimpleStringProperty name = new SimpleStringProperty(this, "name", "-");
    private final SimpleObjectProperty<Color> color = new SimpleObjectProperty<>(this, "color", Color.BLUE);
    private final SimpleObjectProperty<ValueWithDateTime> min = new SimpleObjectProperty<>(this, "min", new ValueWithDateTime(0d, NumberFormat.getInstance(I18n.getInstance().getLocale())));
    private final SimpleObjectProperty<ValueWithDateTime> max = new SimpleObjectProperty<>(this, "max", new ValueWithDateTime(0d, NumberFormat.getInstance(I18n.getInstance().getLocale())));
    private final SimpleStringProperty avg = new SimpleStringProperty(this, "avg", "-");
    private final SimpleStringProperty enpi = new SimpleStringProperty(this, "enpi", "-");
    private final SimpleStringProperty sum = new SimpleStringProperty(this, "sum", "-");
    private final SimpleStringProperty note = new SimpleStringProperty(this, "note", "");
    /** R11: tooltip text when the shown value was corrected, empty otherwise */
    private final SimpleStringProperty correction = new SimpleStringProperty(this, "correction", "");
    /** R12: readable text of the marks of the shown value ("" when unmarked) */
    private final SimpleStringProperty mark = new SimpleStringProperty(this, "mark", "");
    /** expected band at the shown value: temperature adjustment ("" without one) */
    private final SimpleStringProperty expected = new SimpleStringProperty(this, "expected", "");
    /** R12: whether the shown value is (partly) estimated */
    private final SimpleBooleanProperty estimated = new SimpleBooleanProperty(this, "estimated", false);
    /** R12: "davon geschätzt 12 %" of the whole series ("" when nothing is estimated) */
    private final SimpleStringProperty estimatedShare = new SimpleStringProperty(this, "estimatedShare", "");
    private final SimpleStringProperty period = new SimpleStringProperty(this, "period", "-");
    private final SimpleStringProperty xValue = new SimpleStringProperty(this, "xValue", "-");
    private final SimpleStringProperty yValue = new SimpleStringProperty(this, "yValue", "-");
    private final SimpleStringProperty standardDeviation = new SimpleStringProperty(this, "standardDeviation", "-");
    private final SimpleStringProperty variance = new SimpleStringProperty(this, "variance", "-");

    public TableEntry(String name) {
        setName(name);
    }

    public String getPeriod() {
        return period.get();
    }

    public void setPeriod(String period) {
        this.period.set(period);
    }

    public SimpleStringProperty periodProperty() {
        return period;
    }

    public String getName() {
        return name.get();
    }

    public void setName(String name) {
        this.name.set(name);
    }

    public String getValue() {
        return value.get();
    }

    public void setValue(String value) {
        this.value.set(value);
    }

    public String getDate() {
        return date.get();
    }

    public void setDate(String date) {
        this.date.set(date);
    }

    public String getNote() {
        return note.get();
    }

    public void setNote(String note) {
        this.note.set(note);
    }

    public String getCorrection() {
        return correction.get();
    }

    public void setCorrection(String correction) {
        this.correction.set(correction == null ? "" : correction);
    }

    public String getMark() {
        return mark.get();
    }

    public void setMark(String mark) {
        this.mark.set(mark == null ? "" : mark);
    }

    public SimpleStringProperty markProperty() {
        return mark;
    }

    public String getExpected() {
        return expected.get();
    }

    public void setExpected(String expected) {
        this.expected.set(expected == null ? "" : expected);
    }

    public SimpleStringProperty expectedProperty() {
        return expected;
    }

    public boolean isEstimated() {
        return estimated.get();
    }

    public void setEstimated(boolean estimated) {
        this.estimated.set(estimated);
    }

    public SimpleBooleanProperty estimatedProperty() {
        return estimated;
    }

    public String getEstimatedShare() {
        return estimatedShare.get();
    }

    public void setEstimatedShare(String estimatedShare) {
        this.estimatedShare.set(estimatedShare == null ? "" : estimatedShare);
    }

    public SimpleStringProperty estimatedShareProperty() {
        return estimatedShare;
    }

    public SimpleStringProperty correctionProperty() {
        return correction;
    }

    public SimpleStringProperty noteProperty() {
        return note;
    }

    public Color getColor() {
        return color.getValue();
    }

    public void setColor(Color name) {
        this.color.set(name);
    }

    public ValueWithDateTime getMin() {
        return min.get();
    }

    public void setMin(ValueWithDateTime min) {
        this.min.set(min);
    }

    public SimpleObjectProperty<ValueWithDateTime> minProperty() {
        return min;
    }

    public ValueWithDateTime getMax() {
        return max.get();
    }

    public void setMax(ValueWithDateTime max) {
        this.max.set(max);
    }

    public SimpleObjectProperty<ValueWithDateTime> maxProperty() {
        return max;
    }

    public String getAvg() {
        return avg.get();
    }

    public void setAvg(String avg) {
        this.avg.set(avg);
    }

    public SimpleStringProperty avgProperty() {
        return avg;
    }

    public String getSum() {
        return sum.get();
    }

    public void setSum(String sum) {
        this.sum.set(sum);
    }

    public SimpleStringProperty sumProperty() {
        return sum;
    }

    public SimpleStringProperty dateProperty() {
        return date;
    }

    public SimpleStringProperty valueProperty() {
        return value;
    }

    public SimpleStringProperty nameProperty() {
        return name;
    }

    public SimpleObjectProperty<Color> colorProperty() {
        return color;
    }

    public String getEnpi() {
        return enpi.get();
    }

    public void setEnpi(String enpi) {
        this.enpi.set(enpi);
    }

    public SimpleStringProperty enpiProperty() {
        return enpi;
    }

    public String getxValue() {
        return xValue.get();
    }

    public void setxValue(String xValue) {
        this.xValue.set(xValue);
    }

    public SimpleStringProperty xValueProperty() {
        return xValue;
    }

    public String getyValue() {
        return yValue.get();
    }

    public void setyValue(String yValue) {
        this.yValue.set(yValue);
    }

    public SimpleStringProperty yValueProperty() {
        return yValue;
    }

    public String getStandardDeviation() {
        return standardDeviation.get();
    }

    public void setStandardDeviation(String standardDeviation) {
        this.standardDeviation.set(standardDeviation);
    }

    public SimpleStringProperty standardDeviationProperty() {
        return standardDeviation;
    }

    public String getVariance() {
        return variance.get();
    }

    public void setVariance(String variance) {
        this.variance.set(variance);
    }

    public SimpleStringProperty varianceProperty() {
        return variance;
    }

    @Override
    public boolean equals(Object obj) {
        return (obj instanceof TableEntry && getName().equals(((TableEntry) obj).getName()));
    }
}
