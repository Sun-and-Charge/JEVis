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

/**
 * The i18n keys of the refusals of the web service and of the value checks (keys in JEVis_de/en.properties,
 * {@code plugin.operation.*}). No JavaFX.
 */
public final class OperationTexts {

    private OperationTexts() {
    }

    /**
     * @param status HTTP status of the refusal
     * @param code   {@code code} of the answer (NO_EXECUTE, DISABLED, …), may be null
     * @return the key of the text, null if the server's message is shown as it is (INVALID_VALUE, others)
     */
    public static String refusalKey(int status, String code) {
        if (code != null) {
            switch (code) {
                case "NO_EXECUTE":
                    return "plugin.operation.error.noexecute";
                case "DISABLED":
                    return "plugin.operation.error.disabled";
                case "NOTIFIER_UNREACHABLE":
                    return "plugin.operation.error.unreachable";
                case "OPEN_COMMAND":
                    return "plugin.operation.error.open";
                case "NOT_AVAILABLE":
                    return "plugin.operation.error.notavailable";
                default:
                    break;
            }
        }
        if (status == 404) return "plugin.operation.error.notfound";
        if (status == 403) return "plugin.operation.error.noexecute";
        return null;
    }

    /** the key of a failed {@link ControlPointValues#check} */
    public static String checkKey(String check) {
        if (ControlPointValues.BELOW_MIN.equals(check)) return "plugin.operation.check.min";
        if (ControlPointValues.ABOVE_MAX.equals(check)) return "plugin.operation.check.max";
        if (ControlPointValues.STEP.equals(check)) return "plugin.operation.check.step";
        return "plugin.operation.check.number";
    }

    /** the key of the result of a final command */
    public static String resultKey(OperationCommand command) {
        if (command == null) return "plugin.operation.result.timeout";
        switch (command.status) {
            case OperationCommand.WRITTEN:
                return command.readbackValue != null ? "plugin.operation.result.writtenreadback" : "plugin.operation.result.written";
            case OperationCommand.FAILED:
                return "plugin.operation.result.failed";
            case OperationCommand.CANCELLED:
                return "plugin.operation.result.cancelled";
            default:
                return "plugin.operation.result.timeout";
        }
    }
}
