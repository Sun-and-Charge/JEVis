/**
 * Copyright (C) JEVis contributors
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
package org.jevis.jeconfig.application.table;


import javafx.scene.control.Button;
import io.jenetics.jpx.GPX;
import javafx.application.Platform;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.util.Callback;
import org.apache.commons.io.FilenameUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisFile;
import org.jevis.api.JEVisSample;
import org.jevis.commons.classes.JC;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.dialog.ImageViewerDialog;
import org.jevis.jeconfig.dialog.PDFViewerDialog;
import org.jevis.jeconfig.plugin.object.attribute.GPSEditor;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;


public class FileCell<T> implements Callback<TableColumn<T, Optional<JEVisSample>>, TableCell<T, Optional<JEVisSample>>> {
    private static final Logger logger = LogManager.getLogger(FileCell.class);

    @Override
    public TableCell<T, Optional<JEVisSample>> call(TableColumn<T, Optional<JEVisSample>> param) {
        return new TableCell<T, Optional<JEVisSample>>() {
            final Button previewButton = new Button("", JEConfig.getSVGImage(Icon.PREVIEW, 20, 20));
            final Button mapButton = new Button("", JEConfig.getSVGImage(Icon.MAP, 20, 20));

            @Override
            protected void updateItem(Optional<JEVisSample> item, boolean empty) {
                super.updateItem(item, empty);

                previewButton.setDisable(true);
                /* a meter without this file has an empty Optional */
                if (item == null || empty || !item.isPresent()) {
                    setText(null);
                    setGraphic(null);
                } else {

                    try {
                        JEVisFile jeVisFile = item.get().getValueAsFile();

                        if (item.get().getAttribute().getType().getName().equals(JC.MeasurementInstrument.a_GPSPosition)) {

                            File tmpFile = File.createTempFile(jeVisFile.getFilename(), "tmp");
                            jeVisFile.saveToFile(tmpFile);

                            AtomicReference<Double> lat = new AtomicReference<>();
                            AtomicReference<Double> lon = new AtomicReference<>();
                            InputStream inputStream = Files.newInputStream(tmpFile.toPath());
                            GPX.Reader.DEFAULT.read(inputStream).tracks()
                                    .forEach(trackSegments -> {
                                        trackSegments.getSegments().forEach(wayPoints -> wayPoints.forEach(wayPoint -> {
                                            lat.set(wayPoint.getLatitude().doubleValue());
                                            lon.set(wayPoint.getLongitude().doubleValue());
                                        }));
                                    });

                            inputStream.close();

                            mapButton.setOnAction(actionEvent -> GPSEditor.openMap(actionEvent, lat.get().toString(), lon.get().toString()));

                            setGraphic(mapButton);
                        } else {
                            previewButton.setOnAction(actionEvent -> {
                                try {

                                    JEVisAttribute jeVisAttribute = item.get().getAttribute();
                                    String fileName = jeVisFile.getFilename();
                                    String fileExtension = FilenameUtils.getExtension(fileName);

                                    if (fileExtension.equals("pdf")) {
                                        Platform.runLater(() -> {
                                            PDFViewerDialog pdfViewerDialog = new PDFViewerDialog();
                                            pdfViewerDialog.show(jeVisAttribute, jeVisFile, JEConfig.getStage());
                                        });
                                    } else {
                                        Platform.runLater(() -> {
                                            ImageViewerDialog imageViewerDialog = new ImageViewerDialog();
                                            imageViewerDialog.show(jeVisAttribute, jeVisFile, JEConfig.getStage());
                                        });
                                    }
                                } catch (Exception e) {
                                    logger.error(e);

                                }

                            });


                            previewButton.setDisable(false);
                            setGraphic(previewButton);
                        }
                    } catch (Exception e) {
                        logger.error(e);
                    }

                }
            }
        };
    }

}





