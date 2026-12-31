/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JENotifier.
 * <p>
 * JENotifier is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JENotifier is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JENotifier. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JENotifier is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jenotifier;

import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.junit.Test;

import java.lang.reflect.Proxy;

import static org.junit.Assert.*;

/**
 * The rule for several JENotifier instances: missing or empty "Default" = default instance.
 */
public class DefaultInstanceTest {

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.util.function.Function<String, Object> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class[]{type}, (p, method, args) -> {
            if (method.getName().equals("toString")) return type.getSimpleName();
            return answers.apply(method.getName() + (args != null && args.length > 0 ? ":" + args[0] : ""));
        });
    }

    /** a service object whose attribute "Default" has the value (attribute missing if {@code present} is false) */
    private static JEVisObject service(boolean present, String value) {
        JEVisSample sample = value == null ? null : proxy(JEVisSample.class, m -> m.equals("getValueAsString") ? value : null);
        JEVisAttribute attribute = proxy(JEVisAttribute.class, m -> m.equals("getLatestSample") ? sample : null);
        return proxy(JEVisObject.class, m -> m.equals("getAttribute:" + JENotifierLauncher.ATTRIBUTE_DEFAULT) && present ? attribute : null);
    }

    @Test
    public void values() {
        assertTrue(JENotifierLauncher.isDefaultValue(null));
        assertTrue(JENotifierLauncher.isDefaultValue(""));
        assertTrue(JENotifierLauncher.isDefaultValue(" "));
        assertTrue(JENotifierLauncher.isDefaultValue("true"));
        assertTrue(JENotifierLauncher.isDefaultValue("1"));
        assertFalse(JENotifierLauncher.isDefaultValue("false"));
        assertFalse(JENotifierLauncher.isDefaultValue("0"));
    }

    @Test
    public void serviceObjects() {
        assertTrue("attribute missing (class not updated yet)", JENotifierLauncher.isDefaultInstance(service(false, null)));
        assertTrue("no value", JENotifierLauncher.isDefaultInstance(service(true, null)));
        assertTrue("empty", JENotifierLauncher.isDefaultInstance(service(true, "")));
        assertTrue(JENotifierLauncher.isDefaultInstance(service(true, "true")));
        assertFalse("instance on a Raspberry Pi at a site", JENotifierLauncher.isDefaultInstance(service(true, "false")));
    }
}
