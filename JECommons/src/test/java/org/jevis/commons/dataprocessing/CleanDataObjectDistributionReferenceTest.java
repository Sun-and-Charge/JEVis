/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.dataprocessing;

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.junit.Test;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Clean Data attribute "Distribution Reference" (R12): an object target (its "Value") or an attribute target;
 * nothing when unset or unreadable.
 */
public class CleanDataObjectDistributionReferenceTest {

    private JEVisDataSource ds;

    private CleanDataObject cleanData(JEVisObject cleanObject, String target) throws Exception {
        ds = mock(JEVisDataSource.class);
        when(cleanObject.getDataSource()).thenReturn(ds);
        if (target != null) {
            JEVisAttribute attribute = mock(JEVisAttribute.class);
            JEVisSample sample = mock(JEVisSample.class);
            when(sample.getValueAsString()).thenReturn(target);
            when(attribute.hasSample()).thenReturn(true);
            when(attribute.getLatestSample()).thenReturn(sample);
            when(cleanObject.getAttribute("Distribution Reference")).thenReturn(attribute);
        }
        return new CleanDataObject(cleanObject);
    }

    @Test
    public void notSet() throws Exception {
        assertNull(cleanData(mock(JEVisObject.class), null).getDistributionReference());
    }

    @Test
    public void objectTargetGivesItsValue() throws Exception {
        CleanDataObject cdo = cleanData(mock(JEVisObject.class), "4712");
        JEVisObject reference = mock(JEVisObject.class);
        JEVisAttribute value = mock(JEVisAttribute.class);
        when(reference.getAttribute("Value")).thenReturn(value);
        when(ds.getObject(4712L)).thenReturn(reference);
        assertSame(value, cdo.getDistributionReference());
    }

    @Test
    public void attributeTarget() throws Exception {
        CleanDataObject cdo = cleanData(mock(JEVisObject.class), "4712:Value");
        JEVisObject reference = mock(JEVisObject.class);
        JEVisAttribute value = mock(JEVisAttribute.class);
        when(reference.getAttribute("Value")).thenReturn(value);
        when(ds.getObject(4712L)).thenReturn(reference);
        assertSame(value, cdo.getDistributionReference());
    }

    @Test
    public void missingTargetObject() throws Exception {
        CleanDataObject cdo = cleanData(mock(JEVisObject.class), "4712");
        when(ds.getObject(4712L)).thenReturn(null);
        assertNull(cdo.getDistributionReference());
    }

    @Test
    public void notANumber() throws Exception {
        assertNull(cleanData(mock(JEVisObject.class), "abc").getDistributionReference());
    }
}
