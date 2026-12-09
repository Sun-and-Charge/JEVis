/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEConfig.
 * <p>
 * JEConfig is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEConfig is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEConfig is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.ui;

import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextFormatter;
import javafx.scene.layout.VBox;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.jeapi.ws.CorrectionContext;

import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * „Grund der Korrektur“ (R11, docs/CORRECTIONS.md): asked before an existing measured value is overwritten or
 * deleted. The reason is required (max. 1000 characters); „Abbrechen“ means the action is not done.
 */
public final class ReasonDialog {

    private static final Logger logger = LogManager.getLogger(ReasonDialog.class);

    private ReasonDialog() {
    }

    /**
     * Asks for the reason; may be called from any thread (waits for the JavaFX thread).
     *
     * @param what what is corrected, e.g. „2 Werte von „Strom Halle 1“ werden überschrieben.“; may be null
     * @return the trimmed reason, or empty when cancelled
     */
    public static Optional<String> ask(String what) {
        if (Platform.isFxApplicationThread()) return show(what);
        FutureTask<Optional<String>> task = new FutureTask<>(() -> show(what));
        Platform.runLater(task);
        try {
            return task.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (ExecutionException ex) {
            logger.error("Could not ask for the reason of a correction", ex);
            return Optional.empty();
        }
    }

    private static Optional<String> show(String what) {
        SucDialog<ButtonType> dialog = new SucDialog<>(
                text("correction.reason.title", "Grund der Korrektur", "Reason for the correction"),
                what != null && !what.isEmpty() ? what
                        : text("correction.reason.description", "Der alte Wert bleibt im Änderungsverlauf erhalten.",
                        "The old value is kept in the change history."),
                SucDialog.Size.S);

        Label label = new Label(text("correction.reason.label", "Grund *", "Reason *"));
        label.getStyleClass().add("suc-form-label");
        TextArea reason = new TextArea();
        reason.setWrapText(true);
        reason.setPrefRowCount(3);
        reason.setPromptText(text("correction.reason.prompt", "z. B. Ablesefehler, Zähler getauscht", "e.g. reading error, meter replaced"));
        reason.setTextFormatter(new TextFormatter<String>(change ->
                change.getControlNewText().length() <= CorrectionContext.MAX_REASON_LENGTH ? change : null));
        label.setLabelFor(reason);

        Label hint = new Label();
        hint.getStyleClass().add("suc-field-hint");
        hint.textProperty().bind(reason.lengthProperty().asString("%d / " + CorrectionContext.MAX_REASON_LENGTH));
        Label error = new Label(text("correction.reason.required", "Grund eingeben, damit die Korrektur nachvollziehbar bleibt.",
                "Enter a reason so that the correction stays traceable."));
        error.getStyleClass().add("suc-inline-error");
        error.setWrapText(true);
        error.setVisible(false);
        error.setManaged(false);
        reason.textProperty().addListener((observable, oldValue, newValue) -> {
            dialog.dirtyProperty().set(newValue != null && !newValue.trim().isEmpty());
            if (newValue != null && !newValue.trim().isEmpty()) {
                error.setVisible(false);
                error.setManaged(false);
            }
        });

        VBox body = new VBox(6, label, reason, hint, error);
        dialog.setBody(body);

        /* not a default button: Enter makes a new line in the text area */
        ButtonType saveType = dialog.addFormPrimary(text("correction.reason.action", "Weiter", "Continue"));
        Button save = (Button) dialog.getDialogPane().lookupButton(saveType);
        save.addEventFilter(ActionEvent.ACTION, event -> {
            if (CorrectionContext.normalizeReason(reason.getText()) == null) {
                error.setVisible(true);
                error.setManaged(true);
                reason.requestFocus();
                event.consume();
            } else {
                dialog.dirtyProperty().set(false);
            }
        });
        dialog.addCancel();
        Platform.runLater(reason::requestFocus);

        return dialog.open()
                .filter(result -> result == saveType)
                .map(result -> CorrectionContext.normalizeReason(reason.getText()));
    }

    private static String text(String key, String german, String english) {
        return SucDialog.text(key, german, english);
    }
}
