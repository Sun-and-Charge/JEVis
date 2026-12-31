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
package org.jevis.jenotifier;

import org.jevis.jenotifier.notifier.Email.EmailNotificationDriver;

/**
 * Settings of the running JENotifier that the jobs share: the default e-mail driver (the "EMail Plugin" below the
 * service object marked "Default"), reloaded every cycle. Replaces the old XML based {@code JENotifierConfig}.
 */
public class NotifierContext {

    private volatile EmailNotificationDriver defaultEmailNotificationDriver;

    /** @return the default e-mail driver, null if none is configured */
    public EmailNotificationDriver getDefaultEmailNotificationDriver() {
        return defaultEmailNotificationDriver;
    }

    public void setDefaultEmailNotificationDriver(EmailNotificationDriver defaultEmailNotificationDriver) {
        this.defaultEmailNotificationDriver = defaultEmailNotificationDriver;
    }
}
