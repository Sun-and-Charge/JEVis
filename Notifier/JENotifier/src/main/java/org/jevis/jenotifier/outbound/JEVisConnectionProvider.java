/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of Notifier.
 * <p>
 * Notifier is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * Notifier is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * Notifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * Notifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier.outbound;

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisConstants;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisFile;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.jeapi.ws.JEVisDataSourceWS;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the connection object from the JEVis data source of the service, with fresh attribute values for every
 * command (settings changed in the web app apply to the next command).
 */
public class JEVisConnectionProvider implements ConnectionProvider {

    private final JEVisDataSource ds;

    public JEVisConnectionProvider(JEVisDataSource ds) {
        this.ds = ds;
    }

    @Override
    public ConnectionInfo load(long connectionId) throws Exception {
        JEVisObject object = ds.getObject(connectionId);
        if (object == null && ds instanceof JEVisDataSourceWS) {
            /* created after the start of the service */
            object = ((JEVisDataSourceWS) ds).getObjectWS(connectionId);
        }
        if (object == null) {
            throw new JEVisException("Connection object " + connectionId + " not found or not readable for the service user", 404);
        }
        ds.reloadAttribute(object);
        List<String> classNames = new ArrayList<>();
        JEVisClass jc = object.getJEVisClass();
        int guard = 0;
        while (jc != null && guard++ < 20) {
            classNames.add(jc.getName());
            jc = jc.getInheritance();
        }
        Map<String, String> values = new HashMap<>();
        Map<String, byte[]> files = new HashMap<>();
        for (JEVisAttribute attribute : object.getAttributes()) {
            JEVisSample sample = attribute.getLatestSample();
            if (sample == null) continue;
            if (attribute.getPrimitiveType() == JEVisConstants.PrimitiveType.FILE) {
                JEVisFile file = sample.getValueAsFile();
                if (file != null) files.put(attribute.getName(), file.getBytes());
            } else {
                values.put(attribute.getName(), sample.getValueAsString());
            }
        }
        return new ConnectionInfo(object.getID(), object.getName(), classNames, values, files);
    }
}
