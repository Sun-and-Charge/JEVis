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
package org.jevis.jeconfig.plugin.dashboard.widget;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import org.apache.commons.io.FilenameUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisFile;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.JEVisFileImp;
import org.jevis.commons.i18n.I18n;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.plugin.dashboard.DashboardControl;
import org.jevis.jeconfig.plugin.dashboard.config2.ConfigTab;
import org.jevis.jeconfig.plugin.dashboard.config2.Size;
import org.jevis.jeconfig.plugin.dashboard.config2.VideoNode;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetConfigDialog;
import org.jevis.jeconfig.plugin.dashboard.config2.WidgetPojo;
import org.joda.time.DateTime;
import org.joda.time.Interval;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Video widget (tender point 05): plays an MP4 or WebM file stored as "File" child object of the dashboard (latest
 * sample of the attribute "File"), with autoplay, loop, sound off and simple controls. JavaFX needs a file or http
 * URL, so the video is written to a temporary file once per load; the file is deleted when the widget leaves the
 * dashboard.
 */
public class VideoWidget extends Widget {

    public static final String WIDGET_ID = "Video";
    public static final String VIDEO_NODE_NAME = "video";
    private static final Logger logger = LogManager.getLogger(VideoWidget.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final StackPane rootPane = new StackPane();
    private final MediaView mediaView = new MediaView();
    private final Label message = new Label();
    private final HBox controlBar = new HBox(6);
    private final Button playButton = new Button();
    private final ToggleButton muteButton = new ToggleButton();
    private VideoNode videoNode = new VideoNode();
    private MediaPlayer player;
    private File tempFile;
    /** object id and sample time of the loaded video, to load it only once */
    private String loadedKey;

    public VideoWidget(DashboardControl control, WidgetPojo config) {
        super(control, config);
        setId(WIDGET_ID);
    }

    static String text(String key, String de, String en) {
        try {
            String text = I18n.getInstance().getString(key);
            if (text != null && !text.isEmpty() && !text.equals(key)) return text;
        } catch (Exception ignored) {
        }
        return "de".equals(I18n.getInstance().getLocale().getLanguage()) ? de : en;
    }

    @Override
    public void debug() {
    }

    @Override
    public WidgetPojo createDefaultConfig() {
        WidgetPojo widgetPojo = new WidgetPojo();
        widgetPojo.setTitle(text("plugin.dashboard.videowidget.newname", "Neues Video", "New video"));
        widgetPojo.setType(typeID());
        widgetPojo.setSize(new Size(control.getActiveDashboard().yGridInterval * 8, control.getActiveDashboard().xGridInterval * 12));
        widgetPojo.setBorderSize(BorderWidths.EMPTY);
        return widgetPojo;
    }

    @Override
    public void updateData(Interval interval) {
    }

    @Override
    public void updateLayout() {
    }

    @Override
    public void updateConfig() {
        Platform.runLater(() -> {
            rootPane.setBackground(new Background(new BackgroundFill(this.config.getBackgroundColor(), CornerRadii.EMPTY, Insets.EMPTY)));
            controlBar.setVisible(videoNode.isControls());
            controlBar.setManaged(videoNode.isControls());
            if (player != null) {
                player.setCycleCount(videoNode.isLoop() ? MediaPlayer.INDEFINITE : 1);
                player.setMute(videoNode.isMuted() || muteButton.isSelected());
            }
        });
        loadVideo(false);
    }

    /** Loads the video in the background, unless the same file is already loaded (or {@code force}). */
    private void loadVideo(boolean force) {
        long id = videoNode.getFileObjectID();
        if (id < 1) {
            Platform.runLater(() -> {
                disposePlayer();
                showMessage(text("plugin.dashboard.videowidget.none", "Kein Video ausgewählt", "No video selected"));
            });
            loadedKey = null;
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                JEVisObject object = getDataSource().getObject(id);
                if (object == null || object.getAttribute("File") == null) {
                    Platform.runLater(() -> showMessage(text("plugin.dashboard.videowidget.missing",
                            "Das Video ist nicht vorhanden oder nicht lesbar.", "The video does not exist or is not readable.")));
                    return;
                }
                JEVisSample sample = object.getAttribute("File").getLatestSample();
                if (sample == null) {
                    Platform.runLater(() -> showMessage(text("plugin.dashboard.videowidget.none", "Kein Video ausgewählt", "No video selected")));
                    return;
                }
                String key = id + ":" + sample.getTimestamp();
                if (!force && key.equals(loadedKey) && player != null) return;
                JEVisFile file = sample.getValueAsFile();
                byte[] bytes = file != null ? file.getBytes() : null;
                String type = VideoFiles.type(bytes);
                if (type == null) {
                    Platform.runLater(() -> showMessage(text("plugin.dashboard.videowidget.format",
                            "Die Datei ist kein MP4- oder WebM-Video.", "The file is no MP4 or WebM video.")));
                    return;
                }
                File temp = File.createTempFile("jevis-video-", "." + type);
                temp.deleteOnExit();
                Files.write(temp.toPath(), bytes);
                loadedKey = key;
                Platform.runLater(() -> play(temp, type));
            } catch (Exception ex) {
                logger.error("Could not load the video of widget {}", config.getUuid(), ex);
                Platform.runLater(() -> showMessage(ex.getMessage()));
            }
        }, "video-widget-load");
        thread.setDaemon(true);
        thread.start();
    }

    private void play(File file, String type) {
        disposePlayer();
        tempFile = file;
        try {
            Media media = new Media(file.toURI().toString());
            MediaPlayer mediaPlayer = new MediaPlayer(media);
            mediaPlayer.setCycleCount(videoNode.isLoop() ? MediaPlayer.INDEFINITE : 1);
            mediaPlayer.setMute(videoNode.isMuted());
            muteButton.setSelected(videoNode.isMuted());
            mediaPlayer.setAutoPlay(videoNode.isAutoplay());
            /* only the current player reports: a player replaced by a newer load (its temp file is deleted) fails later */
            mediaPlayer.setOnError(() -> {
                if (player == mediaPlayer) showMessage(errorText(type, mediaPlayer.getError()));
            });
            media.setOnError(() -> {
                if (player == mediaPlayer) showMessage(errorText(type, media.getError()));
            });
            mediaPlayer.statusProperty().addListener((o, oldValue, newValue) -> updatePlayButton());
            mediaView.setMediaPlayer(mediaPlayer);
            player = mediaPlayer;
            message.setVisible(false);
            mediaView.setVisible(true);
            updatePlayButton();
        } catch (Exception ex) {
            logger.warn("Could not play video {} of widget {}", file, config.getUuid(), ex);
            showMessage(errorText(type, ex));
        }
    }

    private static String errorText(String type, Throwable error) {
        if ("webm".equals(type)) {
            return text("plugin.dashboard.videowidget.webm",
                    "WebM-Videos kann die Desktop-Anwendung nicht abspielen (im Browser schon). Bitte ein MP4-Video (H.264) hochladen.",
                    "The desktop application cannot play WebM videos (the browser can). Please upload an MP4 video (H.264).");
        }
        return text("plugin.dashboard.videowidget.error", "Das Video kann nicht abgespielt werden", "The video cannot be played")
                + (error != null && error.getMessage() != null ? ": " + error.getMessage() : ".");
    }

    private void showMessage(String text) {
        disposePlayer();
        mediaView.setVisible(false);
        message.setText(text);
        message.setVisible(true);
    }

    private void updatePlayButton() {
        boolean playing = player != null && player.getStatus() == MediaPlayer.Status.PLAYING;
        playButton.setGraphic(JEConfig.getSVGImage(playing ? Icon.PAUSE : Icon.PLAY, 18, 18));
        playButton.setTooltip(new Tooltip(playing
                ? text("plugin.dashboard.videowidget.pause", "Anhalten", "Pause")
                : text("plugin.dashboard.videowidget.play", "Abspielen", "Play")));
    }

    private void disposePlayer() {
        if (player != null) {
            try {
                player.stop();
                player.dispose();
            } catch (Exception ex) {
                logger.debug("Could not dispose the video player", ex);
            }
            player = null;
        }
        mediaView.setMediaPlayer(null);
        if (tempFile != null) {
            if (!tempFile.delete()) tempFile.deleteOnExit();
            tempFile = null;
        }
    }

    @Override
    public boolean isStatic() {
        return true;
    }

    @Override
    public List<DateTime> getMaxTimeStamps() {
        return new ArrayList<>();
    }

    @Override
    public void init() {
        try {
            JsonNode node = this.config.getConfigNode(VIDEO_NODE_NAME);
            if (node != null) {
                videoNode = mapper.treeToValue(node, VideoNode.class);
            }
        } catch (Exception ex) {
            logger.error("Failed to read video widget config", ex);
        }

        mediaView.setPreserveRatio(true);
        mediaView.fitWidthProperty().bind(rootPane.widthProperty());
        mediaView.fitHeightProperty().bind(rootPane.heightProperty().subtract(controlBar.heightProperty()));
        message.setWrapText(true);
        message.setTextFill(Color.web("#5f6b7a"));
        message.setPadding(new Insets(8));
        message.setVisible(false);

        playButton.setOnAction(event -> {
            if (player == null) return;
            if (player.getStatus() == MediaPlayer.Status.PLAYING) player.pause();
            else player.play();
        });
        muteButton.setText(text("plugin.dashboard.videowidget.muted", "Ton aus", "Sound off"));
        muteButton.selectedProperty().addListener((o, oldValue, newValue) -> {
            if (player != null) player.setMute(newValue);
        });
        controlBar.getChildren().setAll(playButton, muteButton);
        controlBar.setAlignment(Pos.CENTER_LEFT);
        controlBar.setPadding(new Insets(4));
        controlBar.setMaxHeight(Region.USE_PREF_SIZE);
        controlBar.setStyle("-fx-background-color: rgba(255,255,255,0.75);");
        StackPane.setAlignment(controlBar, Pos.BOTTOM_LEFT);
        updatePlayButton();

        rootPane.getChildren().setAll(mediaView, message, controlBar);
        controlBar.setVisible(videoNode.isControls());
        controlBar.setManaged(videoNode.isControls());

        /* stop the player and remove the temporary file when the widget leaves the dashboard */
        rootPane.sceneProperty().addListener((o, oldValue, newValue) -> {
            if (newValue == null) {
                disposePlayer();
                loadedKey = null;
            } else if (player == null) {
                loadVideo(true);
            }
        });
        setGraphic(rootPane);
    }

    @Override
    public void openConfig() {
        WidgetConfigDialog widgetConfigDialog = new WidgetConfigDialog(this);
        widgetConfigDialog.addGeneralTabsDataModel(null);
        widgetConfigDialog.addTab(new VideoTab());

        Optional<ButtonType> result = widgetConfigDialog.showAndWait();
        if (result.isPresent() && result.get() == ButtonType.OK) {
            try {
                widgetConfigDialog.commitSettings();
                control.updateWidget(this);
                loadVideo(true);
            } catch (Exception ex) {
                logger.error(ex);
            }
        }
    }

    /** settings tab: upload, autoplay, loop, sound off, controls */
    private class VideoTab extends Tab implements ConfigTab {
        private final CheckBox autoplay = new CheckBox(text("plugin.dashboard.videowidget.autoplay", "Automatisch abspielen", "Play automatically"));
        private final CheckBox loop = new CheckBox(text("plugin.dashboard.videowidget.loop", "Endlos wiederholen", "Loop"));
        private final CheckBox muted = new CheckBox(text("plugin.dashboard.videowidget.muted", "Ton aus", "Sound off"));
        private final CheckBox controls = new CheckBox(text("plugin.dashboard.videowidget.controls", "Steuerung anzeigen", "Show controls"));
        private long uploadedID;

        VideoTab() {
            super(text("plugin.dashboard.videowidget.tab", "Video", "Video"));
            uploadedID = videoNode.getFileObjectID();
            autoplay.setSelected(videoNode.isAutoplay());
            loop.setSelected(videoNode.isLoop());
            muted.setSelected(videoNode.isMuted());
            controls.setSelected(videoNode.isControls());

            Label fileLabel = new Label(currentFileText());
            fileLabel.setWrapText(true);
            Button upload = new Button(text("plugin.dashboard.videowidget.upload", "Video hochladen …", "Upload video …"));
            Label hint = new Label(text("plugin.dashboard.videowidget.hint",
                    "MP4 (H.264) oder WebM, höchstens 50 MB. Die Desktop-Anwendung spielt nur MP4 ab.",
                    "MP4 (H.264) or WebM, at most 50 MB. The desktop application only plays MP4."));
            hint.setWrapText(true);
            hint.setTextFill(Color.web("#5f6b7a"));
            upload.setOnAction(event -> {
                FileChooser chooser = new FileChooser();
                FileChooser.ExtensionFilter videos = new FileChooser.ExtensionFilter("Video (MP4, WebM)", "*.mp4", "*.m4v", "*.webm");
                chooser.getExtensionFilters().add(videos);
                chooser.setSelectedExtensionFilter(videos);
                File file = chooser.showOpenDialog(upload.getScene() != null ? upload.getScene().getWindow() : JEConfig.getStage());
                if (file == null) return;
                try {
                    if (file.length() > VideoFiles.MAX_SIZE) {
                        fileLabel.setText(text("plugin.dashboard.videowidget.toolarge", "Die Datei ist größer als 50 MB.", "The file is larger than 50 MB."));
                        return;
                    }
                    byte[] bytes = Files.readAllBytes(file.toPath());
                    if (VideoFiles.type(bytes) == null) {
                        fileLabel.setText(text("plugin.dashboard.videowidget.format", "Die Datei ist kein MP4- oder WebM-Video.", "The file is no MP4 or WebM video."));
                        return;
                    }
                    JEVisObject fileObject = uploadedID > 0 ? getDataSource().getObject(uploadedID) : null;
                    if (fileObject == null || fileObject.getAttribute("File") == null) {
                        JEVisClass fileClass = getDataSource().getJEVisClass("File");
                        fileObject = control.getActiveDashboard().getDashboardObject().buildObject(FilenameUtils.removeExtension(file.getName()), fileClass);
                        fileObject.commit();
                    }
                    JEVisFile jeVisFile = new JEVisFileImp(file.getName(), bytes);
                    fileObject.getAttribute("File").buildSample(DateTime.now(), jeVisFile).commit();
                    uploadedID = fileObject.getID();
                    fileLabel.setText(file.getName() + " (" + (bytes.length / 1024) + " KB)");
                } catch (Exception ex) {
                    logger.error("Failed to upload video {}", file, ex);
                    fileLabel.setText(ex.getMessage());
                }
            });

            GridPane grid = new GridPane();
            grid.setPadding(new Insets(10));
            grid.setHgap(8);
            grid.setVgap(8);
            grid.add(new Label(text("plugin.dashboard.videowidget.file", "Datei", "File")), 0, 0);
            grid.add(fileLabel, 1, 0);
            grid.add(upload, 1, 1);
            grid.add(hint, 1, 2);
            grid.add(autoplay, 1, 3);
            grid.add(loop, 1, 4);
            grid.add(muted, 1, 5);
            grid.add(controls, 1, 6);
            setContent(grid);
        }

        private String currentFileText() {
            try {
                JEVisObject object = uploadedID > 0 ? getDataSource().getObject(uploadedID) : null;
                if (object != null && object.getAttribute("File") != null && object.getAttribute("File").getLatestSample() != null) {
                    JEVisFile file = object.getAttribute("File").getLatestSample().getValueAsFile();
                    return file != null ? file.getFilename() : object.getName();
                }
            } catch (Exception ex) {
                logger.debug("Could not read the video file name", ex);
            }
            return text("plugin.dashboard.videowidget.none", "Kein Video ausgewählt", "No video selected");
        }

        @Override
        public void commitChanges() {
            videoNode.setFileObjectID(uploadedID);
            videoNode.setAutoplay(autoplay.isSelected());
            videoNode.setLoop(loop.isSelected());
            videoNode.setMuted(muted.isSelected());
            videoNode.setControls(controls.isSelected());
        }
    }

    @Override
    public String typeID() {
        return WIDGET_ID;
    }

    @Override
    public ObjectNode toNode() {
        ObjectNode dashBoardNode = super.createDefaultNode();
        dashBoardNode.set(VIDEO_NODE_NAME, mapper.valueToTree(videoNode));
        return dashBoardNode;
    }

    @Override
    public ImageView getImagePreview() {
        return JEConfig.getImage(Icon.PNG_IMAGE, this.previewSize.getHeight(), this.previewSize.getWidth());
    }
}
