/**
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
package org.jevis.jeconfig.plugin.operation;

import org.junit.Test;

import static org.junit.Assert.*;

public class OperationCommandTest {

    @Test
    public void readsTheCommandOfTheServer() throws Exception {
        OperationCommand c = OperationCommand.of(ControlPointTest.json("{'id':4711,'point':9001,'site':12,'value':'21.5',"
                + "'status':'WRITTEN','final':true,'oldValue':'20','readbackValue':'21.5','message':null,'timeout':30}"));
        assertEquals(4711, c.id);
        assertEquals(9001, c.point);
        assertEquals("21.5", c.value);
        assertTrue(c.isFinal());
        assertTrue(c.isWritten());
        assertEquals("20", c.oldValue);
        assertEquals("21.5", c.readbackValue);
        assertNull(c.message);
        assertEquals(40_000, c.pollLimitMillis());
        assertEquals("plugin.operation.result.writtenreadback", OperationTexts.resultKey(c));
    }

    @Test
    public void openStatesAreNotFinal() throws Exception {
        for (String status : new String[]{"PENDING", "CLAIMED", "pending"}) {
            OperationCommand c = OperationCommand.of(ControlPointTest.json("{'id':1,'status':'" + status + "'}"));
            assertFalse(status, c.isFinal());
        }
        for (String status : new String[]{"FAILED", "TIMEOUT", "CANCELLED"}) {
            OperationCommand c = OperationCommand.of(ControlPointTest.json("{'id':1,'status':'" + status + "','message':'BadNotWritable'}"));
            assertTrue(status, c.isFinal());
            assertFalse(c.isWritten());
        }
        OperationCommand noTimeout = OperationCommand.of(ControlPointTest.json("{'id':1,'timeout':0}"));
        assertEquals(30, noTimeout.timeout);
        assertEquals(OperationCommand.PENDING, noTimeout.status);
        assertNull(OperationCommand.of(ControlPointTest.json("{'status':'PENDING'}")));
    }

    @Test
    public void textsOfRefusalsAndResults() throws Exception {
        assertEquals("plugin.operation.error.noexecute", OperationTexts.refusalKey(403, "NO_EXECUTE"));
        assertEquals("plugin.operation.error.disabled", OperationTexts.refusalKey(423, "DISABLED"));
        assertEquals("plugin.operation.error.unreachable", OperationTexts.refusalKey(503, "NOTIFIER_UNREACHABLE"));
        assertEquals("plugin.operation.error.open", OperationTexts.refusalKey(409, "OPEN_COMMAND"));
        assertEquals("plugin.operation.error.notavailable", OperationTexts.refusalKey(503, "NOT_AVAILABLE"));
        assertEquals("plugin.operation.error.notfound", OperationTexts.refusalKey(404, null));
        assertNull("the server's message says what is wrong", OperationTexts.refusalKey(400, "INVALID_VALUE"));
        assertEquals("plugin.operation.check.step", OperationTexts.checkKey(ControlPointValues.STEP));
        assertEquals("plugin.operation.check.number", OperationTexts.checkKey(ControlPointValues.NOT_A_NUMBER));
        assertEquals("plugin.operation.result.timeout", OperationTexts.resultKey(null));
        OperationCommand failed = OperationCommand.of(ControlPointTest.json("{'id':1,'status':'FAILED'}"));
        assertEquals("plugin.operation.result.failed", OperationTexts.resultKey(failed));
        OperationCommand written = OperationCommand.of(ControlPointTest.json("{'id':1,'status':'WRITTEN'}"));
        assertEquals("plugin.operation.result.written", OperationTexts.resultKey(written));
    }
}
