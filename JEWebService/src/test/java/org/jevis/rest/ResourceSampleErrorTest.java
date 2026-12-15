/*
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 *
 * This file is part of JEWebService.
 *
 * JEWebService is free software: you can redistribute it and/or modify it under the terms of the GNU General Public
 * License as published by the Free Software Foundation in version 3.
 *
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 *
 * You should have received a copy of the GNU General Public License along with JEWebService. If not, see
 * <http://www.gnu.org/licenses/>.
 */
package org.jevis.rest;

import jakarta.ws.rs.core.Response;
import org.jevis.api.JEVisException;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Error answers of the v1 sample resource: a failed rights check is 403, not 500. */
public class ResourceSampleErrorTest {

    @Test
    public void permissionDeniedIs403() {
        for (int code : new int[]{3021, 3022, 3023}) {
            Response response = ResourceSample.failure(new JEVisException("permission denied", code));
            assertEquals("code " + code, 403, response.getStatus());
            assertEquals("permission denied", response.getEntity());
        }
    }

    @Test
    public void otherErrorsAre500() {
        assertEquals(500, ResourceSample.failure(new JEVisException("database down", 500)).getStatus());
        assertEquals(500, ResourceSample.failure(new IllegalStateException("boom")).getStatus());
    }
}
