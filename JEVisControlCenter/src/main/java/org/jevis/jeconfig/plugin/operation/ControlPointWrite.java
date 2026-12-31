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

import javafx.application.Platform;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisDataSource;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.application.ui.Confirm;
import org.jevis.jeconfig.application.ui.Notify;

import java.util.concurrent.FutureTask;

/**
 * Writes a value to a device through a control point ("Auf Anlage schreiben" of the dashboard input widgets,
 * docs/WRITE-BACK.md section 7): reads the point, checks right and limits, asks with old and new value when the point
 * wants a confirmation, sends the command, polls it every second off the FX thread until it is final and shows the
 * result as a notification.
 */
public final class ControlPointWrite {

    private static final Logger logger = LogManager.getLogger(ControlPointWrite.class);

    /** what the widget does while and after writing; called on the FX thread */
    public interface Listener {
        /** a command is sent and not final yet */
        default void busy(boolean busy) {
        }

        /**
         * @param written true if the device took the value (WRITTEN); false for refusals, failures, timeouts and a
         *                cancelled confirmation, then the widget shows the point's value again
         * @param point   the point if it could be read, else null
         */
        void done(boolean written, ControlPoint point, OperationCommand command);
    }

    private ControlPointWrite() {
    }

    /**
     * Starts the write in a background thread; returns at once.
     *
     * @param value the value of the widget (booleans 1/0)
     */
    public static void write(JEVisDataSource ds, long pointId, double value, Listener listener) {
        Thread thread = new Thread(() -> run(ds, pointId, value, listener), "control-point-write-" + pointId);
        thread.setDaemon(true);
        thread.start();
    }

    private static void run(JEVisDataSource ds, long pointId, double raw, Listener listener) {
        ControlPoint point = null;
        OperationCommand command = null;
        boolean written = false;
        boolean sent = false;
        try {
            OperationClient client = OperationClient.of(ds);
            if (client == null) {
                error(t("plugin.operation.error.nows"));
                return;
            }
            point = client.point(pointId);
            if (point == null) {
                error(t("plugin.operation.error.notfound"));
                return;
            }
            String name = point.name != null ? point.name : "#" + point.id;
            if (!point.canOperate) {
                error(t("plugin.operation.error.noexecute"));
                return;
            }
            if (point.unavailable != null) {
                String key = OperationTexts.refusalKey(0, point.unavailable);
                error(key != null ? t(key) : point.unavailable);
                return;
            }
            double value = point.isBoolean() ? (raw != 0 ? 1 : 0) : raw;
            String check = ControlPointValues.check(point, value);
            if (check != null) {
                error(checkText(point, check));
                return;
            }
            if (point.openCommand != null) {
                error(t("plugin.operation.error.open"));
                return;
            }
            String commandValue = ControlPointValues.commandValue(point, value);
            String newText = ControlPointValues.display(point, commandValue, locale());
            if (point.confirm) {
                String oldText = ControlPointValues.display(point, point.setpoint, locale());
                ControlPoint shown = point;
                FutureTask<Boolean> ask = new FutureTask<>(() -> Confirm.ask(
                        t("plugin.operation.confirm.title", name, newText),
                        t("plugin.operation.confirm.text", oldText, newText) + (shown.path != null ? "\n" + shown.path : ""),
                        t("plugin.operation.confirm.action"), false));
                Platform.runLater(ask);
                if (!ask.get()) return;
            }
            sent = true;
            Platform.runLater(() -> listener.busy(true));
            OperationClient.Request request = client.request(pointId, commandValue, OperationClient.SOURCE_WIDGET);
            if (!request.accepted()) {
                String key = OperationTexts.refusalKey(request.status, request.code);
                error(key != null ? t(key) : request.message);
                return;
            }
            command = request.command;
            long deadline = System.currentTimeMillis() + command.pollLimitMillis();
            while (!command.isFinal() && System.currentTimeMillis() < deadline) {
                Thread.sleep(1000);
                try {
                    OperationCommand next = client.command(command.id);
                    if (next != null) command = next;
                } catch (Exception e) {
                    logger.warn("Could not read command {}: {}", command.id, e.getMessage());
                }
            }
            written = command.isWritten();
            showResult(point, name, command);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            logger.error("Writing to control point {} failed", pointId, e);
            Platform.runLater(() -> Notify.error(t("plugin.operation.error.request", String.valueOf(e.getMessage())), e));
        } finally {
            boolean ok = written;
            boolean wasSent = sent;
            ControlPoint p = point;
            OperationCommand c = command;
            Platform.runLater(() -> {
                if (wasSent) listener.busy(false);
                listener.done(ok, p, c);
            });
        }
    }

    private static void showResult(ControlPoint point, String name, OperationCommand command) {
        String key = OperationTexts.resultKey(command.isFinal() ? command : null);
        String value = ControlPointValues.display(point, command.value, locale());
        String message = command.message != null ? command.message : "";
        String text;
        switch (key) {
            case "plugin.operation.result.writtenreadback":
                text = t(key, name, value, ControlPointValues.display(point, command.readbackValue, locale()));
                break;
            case "plugin.operation.result.written":
                text = t(key, name, value);
                break;
            case "plugin.operation.result.failed":
            case "plugin.operation.result.cancelled":
                text = t(key, name, message);
                break;
            default:
                text = t(key, name);
        }
        boolean written = command.isWritten();
        Platform.runLater(() -> {
            if (written) {
                Notify.success(text + (!message.isEmpty() ? " (" + message + ")" : ""));
            } else {
                Notify.error(text);
            }
        });
    }

    /** the text of a failed value check, e.g. "Wert muss mindestens 16 °C sein." */
    public static String checkText(ControlPoint point, String check) {
        String key = OperationTexts.checkKey(check);
        if (ControlPointValues.BELOW_MIN.equals(check)) return t(key, ControlPointValues.display(point, String.valueOf(point.min), locale()));
        if (ControlPointValues.ABOVE_MAX.equals(check)) return t(key, ControlPointValues.display(point, String.valueOf(point.max), locale()));
        if (ControlPointValues.STEP.equals(check)) {
            String base = point.min != null ? ControlPointValues.display(point, String.valueOf(point.min), locale()) : "0";
            return t(key, ControlPointValues.display(point, String.valueOf(point.step), locale()), base);
        }
        return t(key);
    }

    private static void error(String text) {
        Platform.runLater(() -> Notify.error(text));
    }

    static java.util.Locale locale() {
        return I18n.getInstance().getLocale();
    }

    static String t(String key, Object... args) {
        return args.length == 0 ? I18n.getInstance().getString(key) : I18n.getInstance().getString(key, args);
    }
}
