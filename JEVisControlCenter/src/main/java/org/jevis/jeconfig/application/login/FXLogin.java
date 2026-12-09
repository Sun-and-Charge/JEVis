/**
 * Copyright (C) 20156Envidatec GmbH <info@envidatec.com>
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEApplication.
 * <p>
 * JEApplication is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEApplication is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEConfig. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEApplication is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.application.login;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Callback;
import javafx.util.Duration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.controlsfx.control.NotificationPane;
import org.controlsfx.control.PopOver;
import org.controlsfx.control.action.Action;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisOption;
import org.jevis.commons.application.ApplicationInfo;
import org.jevis.commons.config.CommonOptions;
import org.jevis.commons.datasource.DataSourceLoader;
import org.jevis.commons.i18n.I18n;
import org.jevis.commons.ws.json.JsonLoginResult;
import org.jevis.jeapi.ws.JEVisDataSourceWS;
import org.jevis.jeconfig.Icon;
import org.jevis.jeconfig.JEConfig;
import org.jevis.jeconfig.application.ParameterHelper;
import org.jevis.jeconfig.application.resource.ResourceLoader;
import org.jevis.jeconfig.tool.Layouts;

import java.awt.*;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/**
 * The FXLogin represents the common JEVis login dialog with all necessary
 * parameters like username, password, server and so on.
 *
 * @author Florian Simon
 */
public class FXLogin extends AnchorPane {
    private static final Logger logger = LogManager.getLogger(FXLogin.class);
    public static String checkMarkSymbol = "\uD83D\uDDF8";
    private final Stage mainStage;
    private final Button loginButton = new Button();
    private final Button closeButton = new Button();
    private final TextField userName = new TextField();
    private final CheckBox storeConfig = new CheckBox();
    private final Label userLabel = new Label();
    private final Label passwordLabel = new Label();
    private final Label languageLabel = new Label();
    private Hyperlink registerLink;
    private Hyperlink forgotLink;
    private final PasswordField userPassword = new PasswordField();
    private final GridPane authGrid = new GridPane();
    /** J25.5: a failed login is shown inline in the form instead of an error window */
    private final javafx.scene.control.Label loginError = new javafx.scene.control.Label();
    private final Preferences jevisPref = Preferences.userRoot().node("JEVis");
    private final TextArea messageBox = new TextArea("");
    private final List<JEVisObject> rootObjects = new ArrayList<>();
    private final List<JEVisClass> classes = new ArrayList<>();
    private final Stage statusDialog = new Stage(StageStyle.TRANSPARENT);
    private final SimpleBooleanProperty loginStatus = new SimpleBooleanProperty(false);
    private final ProgressIndicator progress = new ProgressIndicator(ProgressIndicator.INDETERMINATE_PROGRESS);
    private final NotificationPane notificationPane = new NotificationPane();

    {
        /* the ControlsFX bar uses Modena colours that our theme (SunCharge.css) defines only after the login; without
           them every start logged a ClassCastException warning for -fx-background-color */
        notificationPane.setStyle("-fx-outer-border: #d3d9e3; -fx-inner-border: #ffffff; -fx-body-color: #eef1f6;");
    }
    private final StringBuilder messageText = new StringBuilder();
    private JEVisDataSource _ds;
    private VBox mainHBox = new VBox();
    private Application.Parameters parameters;
    private List<JEVisOption> configuration;
    private JEVisOption fxoptions;
    private boolean useCSSFile = false;
    private ApplicationInfo app = new ApplicationInfo("FXLogin", "");
    /**
     * Language of the startup parameters, otherwise set by {@link #applyInitialLocale()}.
     */
    private Locale selectedLocale = null;
    private ComboBox<Locale> langSelect;
    private boolean hasCredentials = false;
    private String token = null;
    private static final String PREF_USER = "JEVisUser";
    private static final String PREF_REFRESH_TOKEN = "JEVisRefreshToken";
    private static final String PREF_LEGACY_PASSWORD = "JEVisPW";
    private static final String PREF_LANGUAGE = "JEVisLanguage";
    /**
     * Single-use login code of the JEVis Launcher.
     */
    private String handoff = null;
    /**
     * Refresh token of "remember me", replaces the formerly stored plaintext password.
     */
    private String storedRefreshToken = null;

    private FXLogin() {
        this.mainStage = null;
    }

    public FXLogin(Stage stage, Application.Parameters parameters, ApplicationInfo app) {
        super();
        this.mainStage = stage;
        this.app = app;

        this.messageBox.getStylesheets().add(FXLogin.class.getResource("/styles/LoginMessageBox.css").toExternalForm());
//
        this.messageBox.setId("LoginMessageBox");
        this.messageBox.setBorder(null);
        this.messageBox.setPadding(new Insets(0));
        this.messageBox.setEditable(false);
        this.messageBox.setMouseTransparent(true);
        this.messageBox.setFocusTraversable(false);


        loginButton.setStyle("-fx-background-color: #ffde00");
        loginButton.setTextFill(javafx.scene.paint.Paint.valueOf("#1a2a45"));
        closeButton.setStyle("-fx-background-color: #1a2a45");
        closeButton.setTextFill(javafx.scene.paint.Paint.valueOf("#FFFFFF"));


        this.configuration = parseConfig(parameters);
        for (JEVisOption opt : this.configuration) {
            if (opt.equals(CommonOptions.FXLogin.FXLogin)) {
                this.fxoptions = opt;
            }
        }

        setStyleSheet();
        removeLegacyPassword();

        try {
            this._ds = loadDataSource(this.configuration);


        } catch (ClassNotFoundException ex) {
            logger.fatal(ex);
        } catch (InstantiationException ex) {
            logger.fatal(ex);
        } catch (IllegalAccessException ex) {
            logger.fatal(ex);
        }

        boolean credentials = hasLoginCredentials(this.configuration);
        applyInitialLocale();

        if (credentials) {
            initSlim();

            hasCredentials = true;
        } else {
            init();


            Platform.runLater(() -> {
                this.userName.setEditable(true);
                this.mainStage.setMaximized(false);
                this.mainStage.setMaximized(true);
            });
        }
    }

    /**
     * Create an new Loginpanel
     *
     * @param stage      The Stage will be used of eventuell dialogs
     * @param parameters
     */
    public FXLogin(Stage stage, Application.Parameters parameters) {
        this(stage, parameters, new ApplicationInfo("FXLogin", ""));
    }

    /**
     * Runs a dialog on the JavaFX thread and waits for its result.
     */
    private static <T> T onFxThread(Callable<T> callable) throws Exception {
        if (Platform.isFxApplicationThread()) return callable.call();
        FutureTask<T> task = new FutureTask<>(callable);
        Platform.runLater(task);
        try {
            return task.get();
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof Exception) throw (Exception) ex.getCause();
            throw ex;
        }
    }

    private boolean hasLoginCredentials(List<JEVisOption> configuration) {

        AtomicBoolean hasUsername = new AtomicBoolean(false);
        AtomicBoolean hasPassword = new AtomicBoolean(false);
        for (JEVisOption opt : configuration) {
            String key = opt.getKey();
            if (opt.getKey().equals(CommonOptions.DataSource.DataSource.getKey())) {
                opt.getOptions().forEach(jeVisOption -> {
                    logger.trace("Option: {} {}", jeVisOption.getKey(), jeVisOption.getValue());
                    if (jeVisOption.getKey().equals(CommonOptions.DataSource.USERNAME.getKey())) {
                        hasUsername.set(true);
                        this.userName.setText(jeVisOption.getValue());
                    } else if (jeVisOption.getKey().equals(CommonOptions.DataSource.PASSWORD.getKey())) {
                        hasPassword.set(true);
                        this.userPassword.setText(jeVisOption.getValue());
                    } else if (jeVisOption.getKey().equals(CommonOptions.DataSource.LOCALE.getKey())) {
                        this.selectedLocale = Locale.forLanguageTag(jeVisOption.getValue());
                    } else if (jeVisOption.getKey().equals(CommonOptions.DataSource.TOKEN.getKey())) {
                        this.token = jeVisOption.getValue();
                    } else if (jeVisOption.getKey().equals(CommonOptions.DataSource.HANDOFF.getKey())) {
                        this.handoff = jeVisOption.getValue();
                    }
                });
            }

            //backwards compatibility
            //JECC is using the wrong --username parameter
            if (opt.getKey().equals(CommonOptions.DataSource.USERNAME.getKey())) {
                hasUsername.set(true);
                this.userName.setText(opt.getValue());
            } else if (opt.getKey().equals(CommonOptions.DataSource.PASSWORD.getKey())) {
                hasPassword.set(true);
                this.userPassword.setText(opt.getValue());
            } else if (opt.getKey().equals(CommonOptions.DataSource.LOCALE.getKey())) {
                this.selectedLocale = Locale.forLanguageTag(opt.getValue());
            } else if (opt.getKey().equals(CommonOptions.DataSource.TOKEN.getKey())) {
                this.token = opt.getValue();
            } else if (opt.getKey().equals(CommonOptions.DataSource.HANDOFF.getKey())) {
                this.handoff = opt.getValue();
            }


        }

        if (handoff != null && !handoff.isEmpty()) {
            /* the launcher passes a single-use code, the SSO token is only a fallback for old webservices */
            return true;
        } else if (token != null && !token.isEmpty()) {
            return true;
        } else return hasUsername.get() && hasPassword.get();
    }

    /**
     * This function will try to connect to the JEVisDataSource with the
     * configures server settings.
     */
    public void doLogin() {

        Platform.runLater(() -> {
            this.loginButton.setDisable(true);
            this.authGrid.setDisable(true);
            this.progress.setVisible(true);
            this.progress.setVisible(true);
        });

        Runnable runnable = () -> {
            try {
                JEVisDataSourceWS ws = this._ds instanceof JEVisDataSourceWS ? (JEVisDataSourceWS) this._ds : null;
                boolean success;
                boolean formLogin = false;

                if (handoff != null && !handoff.isEmpty() && ws != null) {
                    String code = handoff;
                    handoff = null;
                    success = ws.connectWithHandoff(code);
                    if (!success && token != null) {
                        /* old webservice without handoff: use the SSO token of the launcher */
                        success = this._ds.connect(token);
                    }
                } else if (token != null) {
                    success = this._ds.connect(token);
                } else if (canUseStoredLogin() && ws != null) {
                    String refreshToken = storedRefreshToken;
                    storedRefreshToken = null;
                    success = ws.connectWithRefreshToken(refreshToken);
                    if (!success) {
                        /* expired or revoked: show the form */
                        logger.info("Stored login is not valid anymore");
                        this.jevisPref.remove(PREF_REFRESH_TOKEN);
                        Platform.runLater(() -> {
                            this.userPassword.setPromptText(null);
                            resetLoginForm();
                        });
                        return;
                    }
                    formLogin = true;
                } else if (ws != null) {
                    success = passwordLogin(ws);
                    formLogin = true;
                } else {
                    success = this._ds.connect(this.userName.getText(), this.userPassword.getText());
                }

                if (success) {
                    logger.trace("Login succeeded");
                    if (formLogin && ws != null) {
                        storePreference(ws);
                    }
                    Platform.runLater(() -> {
                        this.userPassword.clear();
                        this.loginStatus.setValue(Boolean.TRUE);
                        this.statusDialog.hide();
                    });
                } else {
                    I18n.getInstance().selectBundle(getSelectedLocale());
                    throw new RuntimeException(I18n.getInstance().getString("app.login.exception.runtime"));
                }

            } catch (LoginCancelledException ex) {
                Platform.runLater(this::resetLoginForm);
            } catch (Exception ex) {
                I18n.getInstance().selectBundle(getSelectedLocale());
                logger.trace("{}: {}", I18n.getInstance().getString("app.login.error.message"), ex, ex);
                String reason;
                if (hasCause(ex, javax.net.ssl.SSLException.class)) {
                    reason = I18n.getInstance().getString("app.login.error.ssl");
                } else if (hasCause(ex, IOException.class)) {
                    reason = I18n.getInstance().getString("app.login.error.connection");
                } else {
                    reason = I18n.getInstance().getString("app.login.error.wronglogin");
                }
                Platform.runLater(() -> {
                    /* the reason first (what to do), the technical message in the tooltip */
                    this.loginError.setText(reason);
                    this.loginError.setTooltip(ex.getMessage() != null ? new javafx.scene.control.Tooltip(ex.getMessage()) : null);
                    this.loginError.setVisible(true);
                    this.loginError.setManaged(true);
                    /* started with credentials (launcher): the form is not shown, so the error needs a window */
                    if (this.loginError.getScene() == null || this.loginError.getScene().getWindow() == null
                            || !this.loginError.getScene().getWindow().isShowing() || !this.authGrid.isVisible()) {
                        org.jevis.jeconfig.application.ui.SucDialog<javafx.scene.control.ButtonType> failed = org.jevis.jeconfig.application.ui.SucDialog.result(
                                org.jevis.jeconfig.application.navigation.PluginSidebar.text("app.login.failed.title", "Anmeldung fehlgeschlagen", "Sign-in failed"), null, org.jevis.jeconfig.application.ui.SucDialog.Size.S);
                        failed.setContentText(reason);
                        failed.showAndWait();
                    }

                    this.loginButton.setDisable(false);
                    this.authGrid.setDisable(false);
                    this.progress.setVisible(false);
                    this.progress.setVisible(false);

                    /* certificate of the chosen server not trusted: offer it for import, then sign in again */
                    if (hasCause(ex, javax.net.ssl.SSLException.class)) {
                        offerCertificate();
                    }
                });

            }

        };

        Thread thread = new Thread(runnable);
        thread.start();

    }

    /**
     * Login with the form, including the second factor if the account needs it.
     */
    /**
     * @return {@code true} if the exception or one of its causes is of the given type
     */
    private boolean certificateOffered = false;

    /**
     * Shows the certificate of the selected server for import (once per program start) and signs in again if the
     * user accepted it.
     */
    private void offerCertificate() {
        if (certificateOffered) return;
        certificateOffered = true;
        try {
            String host = null;
            for (JEVisOption opt : configuration) {
                if (opt.getKey().equals(CommonOptions.DataSource.DataSource.getKey())) {
                    host = opt.getOption(CommonOptions.DataSource.HOST.getKey()).getValue();
                }
            }
            if (host == null || !host.startsWith("https")) return;
            boolean accepted = new org.jevis.jeconfig.ws.CertificateImporter()
                    .checkAndImport(new java.net.URL(host), null, "changeit", true, false);
            if (accepted) {
                doLogin();
            }
        } catch (Exception e) {
            logger.error("Could not offer the server certificate", e);
        }
    }

    private static boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
        Throwable current = ex;
        while (current != null) {
            if (type.isInstance(current)) return true;
            if (current.getCause() == current) break;
            current = current.getCause();
        }
        return false;
    }

    /**
     * Selects the language of the startup parameters, the last selected language or the system language before the
     * form is built.
     */
    private void applyInitialLocale() {
        Locale wanted = this.selectedLocale;
        if (wanted == null) {
            String tag = this.jevisPref.get(PREF_LANGUAGE, "");
            if (!tag.isEmpty()) wanted = Locale.forLanguageTag(tag);
        }
        if (wanted == null) wanted = Locale.getDefault();
        Locale available = findAvailableLocale(wanted);
        this.selectedLocale = available != null ? available : wanted;
        I18n.getInstance().selectBundle(this.selectedLocale);
    }

    /**
     * @return the available language matching the locale or only its language, {@code null} if there is none
     */
    private Locale findAvailableLocale(Locale locale) {
        List<Locale> available = I18n.getInstance().getAvailableLang();
        if (available.contains(locale)) return locale;
        for (Locale lang : available) {
            if (lang.getLanguage().equals(locale.getLanguage())) return lang;
        }
        return null;
    }

    /**
     * Sets the texts of the login form in the selected language.
     */
    private void applyTexts() {
        I18n i18n = I18n.getInstance();
        this.loginButton.setText(i18n.getString("app.login.button.login"));
        this.closeButton.setText(i18n.getString("app.login.button.close"));
        this.storeConfig.setText(i18n.getString("app.login.rememberme"));
        this.userLabel.setText(i18n.getString("app.login.username"));
        this.passwordLabel.setText(i18n.getString("app.login.password"));
        this.languageLabel.setText(i18n.getString("app.login.language"));
        if (this.registerLink != null && this.registerLink.isVisible()) {
            this.registerLink.setText(i18n.getString("app.login.register"));
        }
        if (this.forgotLink != null) {
            this.forgotLink.setText(i18n.getString("app.login.forgot.link"));
        }
        if (this.storedRefreshToken != null) {
            this.userPassword.setPromptText(i18n.getString("app.login.remembered"));
        }
    }

    private boolean passwordLogin(JEVisDataSourceWS ws) throws Exception {
        JsonLoginResult result = ws.login(this.userName.getText(), this.userPassword.getText());
        switch (result.getStatus()) {
            case SUCCESS:
                return true;
            case MFA_REQUIRED:
                String message = null;
                for (int attempt = 0; attempt < 5; attempt++) {
                    final String previousError = message;
                    String code = onFxThread(() -> TwoFactorDialogs.askCode(this.mainStage, previousError));
                    if (code == null) throw new LoginCancelledException();
                    JsonLoginResult mfa = ws.completeMfa(result.getMfaToken(), code);
                    if (mfa.getStatus() == JsonLoginResult.Status.SUCCESS) return true;
                    message = mfa.getMessage() != null ? mfa.getMessage() : I18n.getInstance().getString("app.login.mfa.wrongcode");
                }
                throw new RuntimeException(message);
            case MFA_ENROLLMENT_REQUIRED:
                Boolean enrolled = onFxThread(() -> TwoFactorDialogs.enrollDuringLogin(this.mainStage, ws, result.getMfaToken()));
                if (!Boolean.TRUE.equals(enrolled)) throw new LoginCancelledException();
                return true;
            default:
                throw new RuntimeException(result.getMessage() != null ? result.getMessage() : I18n.getInstance().getString("app.login.exception.runtime"));
        }
    }

    private void resetLoginForm() {
        this.loginButton.setDisable(false);
        this.authGrid.setDisable(false);
        this.progress.setVisible(false);
        this.statusDialog.hide();
    }

    /**
     * @return {@code true} if a login is possible without user input (startup parameters).
     * A "remember me" login is not started automatically, the user still clicks Login.
     */
    public boolean canAutoLogin() {
        return hasCredentials;
    }

    /**
     * The stored "remember me" login is used when the password field is left empty and the user name was not changed.
     */
    private boolean canUseStoredLogin() {
        return storedRefreshToken != null
                && this.userPassword.getText().isEmpty()
                && this.userName.getText().equals(this.jevisPref.get(PREF_USER, ""));
    }

    /**
     * Older versions stored the plaintext password in the preferences, remove it.
     */
    private void removeLegacyPassword() {
        try {
            if (this.jevisPref.get(PREF_LEGACY_PASSWORD, null) != null) {
                this.jevisPref.remove(PREF_LEGACY_PASSWORD);
                this.jevisPref.sync();
                logger.info("Removed stored plaintext password of an older version");
            }
        } catch (Exception ex) {
            logger.error("Could not remove legacy password", ex);
        }
    }

    /**
     * Load usersettings from Prederence.
     *
     * @param showServer
     */
    private void loadPreference(boolean showServer) {
//        logger.info("load from disk");
        if (!this.jevisPref.get(PREF_USER, "").isEmpty() && !hasCredentials) {
            this.storeConfig.setSelected(true);
            this.userName.setText(this.jevisPref.get(PREF_USER, ""));
            String refreshToken = this.jevisPref.get(PREF_REFRESH_TOKEN, null);
            this.storedRefreshToken = refreshToken != null && !refreshToken.isEmpty() ? refreshToken : null;
            if (this.storedRefreshToken != null) {
                this.userPassword.setPromptText(I18n.getInstance().getString("app.login.remembered"));
            }
        } else {
            this.storeConfig.setSelected(false);
        }
    }

    private String getJEVisError(Exception ex) {
        for (StackTraceElement stackTraceElement : ex.getStackTrace()) {
            if (stackTraceElement.getClassName().startsWith("org.jevis")) {
                return stackTraceElement.toString();
            }
        }
        return "";
    }

    /**
     * Load the DataSource from an configuration object.
     *
     * @param config
     * @return
     * @throws ClassNotFoundException
     * @throws InstantiationException
     * @throws IllegalAccessException
     */
    private JEVisDataSource loadDataSource(List<JEVisOption> config) throws ClassNotFoundException, InstantiationException, IllegalAccessException {
        for (JEVisOption opt : config) {
            logger.trace("Option: {} {}", opt.getKey(), opt.getValue());
            if (opt.getKey().equals(CommonOptions.DataSource.DataSource.getKey())) {
                DataSourceLoader dsl = new DataSourceLoader();
                JEVisDataSource ds = dsl.getDataSource(opt);
//            config.completeWith(ds.getConfiguration());

                ds.setConfiguration(config);
                return ds;
            }
        }

        return null;
    }

    /**
     * Try to set the StyleSheet is the user set the parameter
     */
    private void setStyleSheet() {
        try {
            if (this.fxoptions != null) {
                if (this.fxoptions.hasOption(CommonOptions.FXLogin.URL_CSS.getKey())) {
                    JEVisOption opt = this.fxoptions.getOption(CommonOptions.FXLogin.URL_CSS.getKey());
                    this.mainStage.getScene().getStylesheets().add(opt.getValue());
                    this.useCSSFile = true;
                }
            }

        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    /**
     * Parse a JEVisConfiguration out of the Application.Parameters
     *
     * @param parameter
     * @return
     */
    private List<JEVisOption> parseConfig(Application.Parameters parameter) {
        return ParameterHelper.ParseJEVisConfiguration(parameter);
    }

    /**
     * Returns all JEVisClasses after successfull login.
     *
     * @return List of every JEVisClass on the server
     */
    public List<JEVisClass> getAllClasses() {
        return this.classes;
    }

    /**
     * Returns all root JEVisOBjects which the user has access to after an
     * successfull login.
     *
     * @return
     */
    public List<JEVisObject> getRootObjects() {
        return this.rootObjects;
    }

    /**
     * Build an language selection box
     *
     * @return
     */
    private ComboBox<Locale> buildLanguageBox() {

        Callback<ListView<Locale>, ListCell<Locale>> cellFactory = new Callback<ListView<Locale>, ListCell<Locale>>() {
            @Override
            public ListCell<Locale> call(ListView<Locale> param) {
                return new ListCell<Locale>() {
                    {
                        super.setPrefWidth(260);
                    }

                    @Override
                    public void updateItem(Locale item, boolean empty) {
                        super.updateItem(item, empty);
                        if (item != null) {
                            try {
                                HBox box = new HBox(5);
                                box.setAlignment(Pos.CENTER_LEFT);

                                Image img = new Image("/icons/flags2/" + item.getLanguage() + ".png");
                                ImageView iv = new ImageView(img);
                                iv.fitHeightProperty().setValue(20);
                                iv.fitWidthProperty().setValue(20);
                                iv.setSmooth(true);

                                Label name = new Label(item.getDisplayLanguage());
                                name.setTextFill(javafx.scene.paint.Color.BLACK);

                                box.getChildren().setAll(iv, name);
                                setGraphic(box);
                            } catch (Exception ex) {
                                setGraphic(null);
                            }
                        }
                    }
                };
            }
        };

        ObservableList<Locale> options = FXCollections.observableArrayList(I18n.getInstance().getAvailableLang());

        final ComboBox<Locale> comboBox = new ComboBox<Locale>(options);
        comboBox.setCellFactory(cellFactory);
        comboBox.setButtonCell(cellFactory.call(null));

        if (I18n.getInstance().getAvailableLang().contains(this.selectedLocale)) {
            comboBox.getSelectionModel().select(this.selectedLocale);
        }

        comboBox.setMinWidth(250);
        comboBox.setMaxWidth(Integer.MAX_VALUE);//workaround

        comboBox.valueProperty().addListener((observable, oldValue, newValue) -> {
            if (newValue == null) return;
            this.selectedLocale = newValue;
            I18n.getInstance().selectBundle(newValue);
            this.jevisPref.put(PREF_LANGUAGE, newValue.toLanguageTag());
            applyTexts();
        });

        return comboBox;

    }

    /**
     * returns the JEVisDataSource after an successfull login
     *
     * @return
     */
    public JEVisDataSource getDataSource() {
        return this._ds;
    }

    private void setDefaultStyle(Node node, String style) {
        if (!this.useCSSFile) {
            node.setStyle(style);
        }
    }

    /**
     * Build an header GUI element.
     *
     * @return
     */
    private Node buildHeader() {
        AnchorPane header = new AnchorPane();
        header.setId("fxlogin-header");
        setDefaultStyle(header, "-fx-background-color: " + Color.MID_GREY);

        ImageView logo = null;

        String defaultLogo = "/icons/suc_login_banner.png";

        if (this.fxoptions != null) {
            if (this.fxoptions.hasOption(CommonOptions.FXLogin.URL_LOGO.getKey())) {
                JEVisOption opt = this.fxoptions.getOption(CommonOptions.FXLogin.URL_LOGO.getKey());
                if (opt.getValue() != null && !opt.getValue().isEmpty()) {
                    try {
                        logo = new ImageView(new Image(opt.getValue()));
                    } catch (Exception ex) {
                        logo = new ImageView(new Image(defaultLogo));
                    }
                } else {
                    logo = new ImageView(new Image(defaultLogo));
                }
            }
        } else {
            logo = new ImageView(new Image(defaultLogo));
        }
        if (logo != null) {
            logo.setPreserveRatio(true);
        }

        logo.fitWidthProperty().bind(this.mainStage.widthProperty());

        header.getChildren().add(logo);
        AnchorPane.setBottomAnchor(logo, 0.0);
        AnchorPane.setLeftAnchor(logo, 0.0);

        logo.setId("fxlogin-header-logo");

        return header;
    }

    /**
     * Build a footer GUI element
     *
     * @return
     */
    private Node buildFooter() {
        AnchorPane footer = new AnchorPane();
        footer.setId("fx-login-footer");
        setDefaultStyle(footer, "-fx-background-color: " + Color.MID_GREY);

        Node buildInfo = buildBuildInfo();
        buildInfo.setId("fx-login-footer-info");
        AnchorPane.setBottomAnchor(buildInfo, 5.0);
        AnchorPane.setRightAnchor(buildInfo, 5.0);
        footer.getChildren().add(buildInfo);

        return footer;
    }

    /**
     * Build an bottom button bar element
     *
     * @return
     */
    private Node buildButtonsbar() {
        Region spacer = new Region();
        setDefaultStyle(spacer, "-fx-background-color: transparent;");

        HBox buttonBox = new HBox(10);
        Node link = buildLink();
        buttonBox.getChildren().setAll(link, buildForgotPasswordLink(), spacer, this.closeButton, this.loginButton);
        HBox.setHgrow(link, Priority.NEVER);
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox.setHgrow(this.loginButton, Priority.NEVER);
        return buttonBox;
    }

    /**
     * Build an authentification (user, passwort-..) GUI element
     *
     * @return
     */
    private Node buildAuthForm() {

        Node buttonBox = buildButtonsbar();
//        Node serverConfigBox = buildServerSelection();
        Region serverConfigBox = new Region();
        this.langSelect = buildLanguageBox();

        Label userL = this.userLabel;
        userL.setId("fxlogin-form-user-label");
        Label passwordL = this.passwordLabel;
        passwordL.setId("fxlogin-form-password-label");
        Label languageL = this.languageLabel;
        languageL.setId("fxlogin-form-language-label");

        this.loginButton.setDefaultButton(true);
        this.closeButton.setCancelButton(true);

        this.langSelect.setId("fxlogin-form-language");
        //this.loginButton.setId("fxlogin-form-login");
        //this.closeButton.setId("fxlogin-form-close");
        this.userName.setId("fxlogin-form-username");
        this.userPassword.setId("fxlogin-form-password");
        this.authGrid.setId("fxlogin-form");

        this.closeButton.setOnAction(event -> {
            this.loginStatus.setValue(Boolean.FALSE);
            this.statusDialog.hide();
            System.exit(0);//Not the fine ways but ok for now
        });


        this.userName.requestFocus();

        this.loginButton.setOnAction(event -> {
            this.loginButton.setDisable(true);
            this.loginError.setVisible(false);
            this.loginError.setManaged(false);
            doLogin();

        });
        this.userName.setEditable(false);

        this.authGrid.setHgap(10);
        this.authGrid.setVgap(5);
        this.authGrid.setPadding(new Insets(10, 10, 10, 10));

        int columns = 2;
        //x,x...
        int row = 0;
        this.authGrid.add(userL, 0, row);
        this.authGrid.add(this.userName, 1, row);

        row++;
        this.authGrid.add(passwordL, 0, row);
        this.authGrid.add(this.userPassword, 1, row);

        row++;
        this.authGrid.add(languageL, 0, row);
        this.authGrid.add(langSelect, 1, row);

        row++;
//        authGrid.add(serverL, 0, row);
//        authGrid.add(serverConfigBox, 1, row);
        this.authGrid.add(new Region(), 0, row);
        this.authGrid.add(new Region(), 1, row);

        row++;
//        grid.add(serverL, 0, row);
        this.authGrid.add(this.storeConfig, 1, row);

        row++;
        this.loginError.setWrapText(true);
        this.loginError.setMaxWidth(Double.MAX_VALUE);
        this.loginError.setStyle("-fx-text-fill: #b42318; -fx-background-color: #fdecea; -fx-background-radius: 6; -fx-padding: 8 12 8 12;");
        this.loginError.setVisible(false);
        this.loginError.setManaged(false);
        this.authGrid.add(this.loginError, 0, row, 2, 1);

        Region cTobSpacer = new Region();
        setDefaultStyle(cTobSpacer, "-fx-background-color: transparent;");
        cTobSpacer.setPrefHeight(30);

        row++;
        this.authGrid.add(cTobSpacer, 0, row, columns, 1);

        row++;
        this.authGrid.add(buttonBox, 0, row, columns, 1);

        this.storeConfig.setId("fxlogin-form-rememberme");
        applyTexts();

        return this.authGrid;
    }

    private void initSlim() {

        //TODO load from URL/RESOURCE
        ImageView logo = new ImageView(new Image("/icons/suc_logo.png"));
        logo.setPreserveRatio(true);

        AnchorPane leftSpacer = new AnchorPane();
        AnchorPane rightSpacer = new AnchorPane();

        leftSpacer.setId("fxlogin-body-left");
        rightSpacer.setId("fxlogin-body-right");

        // 200px when there is room, may shrink on small screens or with 125 % scaling (#1768)
        leftSpacer.setPrefWidth(200);
        leftSpacer.setMinWidth(20);

        HBox body = new HBox();
        body.setId("fxlogin-body");
        body.getChildren().setAll(leftSpacer, messageBox, rightSpacer);
        HBox.setHgrow(messageBox, Priority.NEVER);
        HBox.setHgrow(leftSpacer, Priority.NEVER);
        HBox.setHgrow(rightSpacer, Priority.ALWAYS);

        Node header = buildHeader();
        Node footer = buildFooter();

        this.mainHBox = new VBox();
        this.mainHBox.getChildren().setAll(header, body, footer);
        VBox.setVgrow(body, Priority.NEVER);
        VBox.setVgrow(header, Priority.ALWAYS);
        VBox.setVgrow(footer, Priority.ALWAYS);

        setDefaultStyle(body, "-fx-background-color: white;");
        setDefaultStyle(leftSpacer, "-fx-background-color: white;");
        setDefaultStyle(rightSpacer, "-fx-background-color: white;");
        setDefaultStyle(this.mainHBox, "-fx-background-color: yellow;");

        AnchorPane.setTopAnchor(this.mainHBox, 0.0);
        AnchorPane.setRightAnchor(this.mainHBox, 0.0);
        AnchorPane.setLeftAnchor(this.mainHBox, 0.0);
        AnchorPane.setBottomAnchor(this.mainHBox, 0.0);
        notificationPane.setContent(this.mainHBox);

        AnchorPane root = new AnchorPane(notificationPane);
        Layouts.setAnchor(notificationPane, 0);
        Layouts.setAnchor(root, 0);
        getChildren().setAll(root);

    }

    public void checkVersion() {
        try {
            String serverJECCVersion = ((JEVisDataSourceWS) _ds).getJEVisCCVersion();
            String ownVersion = JEConfig.class.getPackage().getImplementationVersion();
            if (serverJECCVersion != null && !serverJECCVersion.isEmpty() && !"0".equals(serverJECCVersion) && ownVersion != null) {
                DefaultArtifactVersion thisVersion = new DefaultArtifactVersion(ownVersion);
                DefaultArtifactVersion serverVersion = new DefaultArtifactVersion(serverJECCVersion);
                if (thisVersion.compareTo(serverVersion) < 0) {
                    //notificationPane.setStyle("-fx-focus-color: transparent;");
                    //notificationPane.getStyleClass().add(NotificationPane.STYLE_CLASS_DARK);

                    ImageView image = new ImageView(new Image(FXLogin.class.getResourceAsStream(Icon.PNG_UPDATE)));
                    image.fitHeightProperty().set(32);
                    image.fitWidthProperty().set(32);


                    Action openWebAction = new Action(new Consumer<ActionEvent>() {
                        @Override
                        public void accept(ActionEvent actionEvent) {
                            try {
                                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                                    Desktop.getDesktop().browse(new URI(getHost()));
                                } else {
                                    new ProcessBuilder("x-www-browser", getHost()).start();
                                }
                                Platform.exit();
                                System.exit(0);
                            } catch (Exception ex) {
                                logger.error(ex);
                            }
                        }
                    });
                    openWebAction.setText(I18n.getInstance().getString("fxlogin.update.button"));

                    Platform.runLater(() -> {
                        notificationPane.show(
                                String.format(I18n.getInstance().getString("fxlogin.update.message"), serverJECCVersion)
                                , image, openWebAction);
                    });

                    /**
                     Notifications.create()
                     .title("JEVis Control Center Update")
                     .text("New version " + serverJECCVersion + " is available")
                     .hideAfter(Duration.INDEFINITE)
                     .showInformation();
                     **/
                } else {
                    logger.debug("We are up to date");
                }
            } else {
                /* no Control Center build on the server (only the web service is built there) or started without a
                   version (IDE): nothing to compare, not an error */
                logger.debug("No version check: server offers '{}', this Control Center is '{}'", serverJECCVersion, ownVersion);
            }
        } catch (Exception ex) {
            logger.error(ex, ex);
        }
    }

    private String getHost() {
        for (JEVisOption opt : configuration) {
            if (opt.getKey().equals(CommonOptions.DataSource.DataSource.getKey())) {
                try {
                    URI uri = new URI(opt.getOption(CommonOptions.DataSource.HOST.getKey()).getValue());
                    return uri.getScheme() + "://" + uri.getHost();
                } catch (URISyntaxException e) {
                    e.printStackTrace();
                }

                //return  opt.getOption(CommonOptions.DataSource.HOST.getKey()).getValue().split(":8000");
            }
        }
        return "http://my-jevis.com";
    }

    /**
     * This version has no function to add new servers. this may change in te
     * future again.
     *
     * @return
     * @deprecated
     */
    @Deprecated
    private Node buildServerSelection() {
        VBox root = new VBox(10);
        Label titel = new Label("Server Configuration");
        setDefaultStyle(titel, "-fx-font-weight: bold;");

        Label nameLabel = new Label("Name:");
        TextField nameF = new TextField();
        Label urlLabel = new Label("Server:");
        TextField urlF = new TextField();
        Label portLabel = new Label("Port:");
        TextField portF = new TextField();
        Label schema = new Label("Schema:");
        TextField schemaF = new TextField();
        Label userL = new Label("Username:");
        TextField userF = new TextField();
        Label passL = new Label("Password:");
        TextField passF = new TextField();

        Button ok = new Button("Save");
        ok.setDefaultButton(true);
        Button addNewButton = new Button("Save as new");
        ok.setDefaultButton(true);
        Button cancel = new Button("Cancel");
        cancel.setCancelButton(true);
        Region spacer = new Region();

        HBox buttons = new HBox(8);
        buttons.getChildren().setAll(spacer, ok, addNewButton, cancel);
        HBox.setHgrow(spacer, Priority.ALWAYS);

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(10, 10, 10, 10));

        int columns = 2;
        //x,x...
        int row = 0;
        grid.add(nameLabel, 0, row);
        grid.add(nameF, 1, row);
        row++;
        grid.add(urlLabel, 0, row);
        grid.add(urlF, 1, row);
        row++;
        grid.add(portLabel, 0, row);
        grid.add(portF, 1, row);
        row++;
        grid.add(schema, 0, row);
        grid.add(schemaF, 1, row);
        row++;
        grid.add(userL, 0, row);
        grid.add(userF, 1, row);
        row++;
        grid.add(passL, 0, row);
        grid.add(passF, 1, row);

        VBox.setMargin(titel, new Insets(10, 30, 10, 30));
        Region bottomSpacer = new Region();
        bottomSpacer.setPrefHeight(10);

        root.getChildren().setAll(titel, grid, buttons, bottomSpacer);
        root.setPadding(new Insets(10));

//        Button configureServer = new Button("", JEConfig.getSVGImage(Icon.SETTINGS, 16, 16));
        Button configureServer = new Button("", JEConfig.getSVGImage(Icon.SETTINGS, 16, 16));

        PopOver serverConfigPop = new PopOver(root);
        serverConfigPop.setArrowLocation(PopOver.ArrowLocation.LEFT_CENTER);
        serverConfigPop.setDetachable(true);
        serverConfigPop.setHideOnEscape(true);
        serverConfigPop.setAutoFix(true);

//        serverSelection.setItems(serverConfigurations);
//        serverSelection.getSelectionModel().selectFirst();
        HBox serverConfBox = new HBox(10);
//        serverConfBox.getChildren().setAll(serverSelection, configureServer);

        HBox.setHgrow(configureServer, Priority.NEVER);
//        HBox.setHgrow(serverSelection, Priority.ALWAYS);

        ok.setOnAction(event -> serverConfigPop.hide(Duration.seconds(0.3)));
        cancel.setOnAction(event -> serverConfigPop.hide(Duration.seconds(1)));

        addNewButton.setOnAction(event -> {

        });

        return serverConfBox;
    }

    /**
     * "Remember me": stores the user name and the refresh token, never the password. The refresh token can be
     * revoked on the server and expires. Without "remember me" both are removed.
     */
    private void storePreference(JEVisDataSourceWS ws) {
        String refreshToken = ws.getRefreshToken();
        if (this.storeConfig.isSelected() && refreshToken != null) {
            this.jevisPref.put(PREF_USER, this.userName.getText());
            this.jevisPref.put(PREF_REFRESH_TOKEN, refreshToken);
            /* keep the stored token valid when the application is closed */
            ws.setKeepRefreshTokenOnDisconnect(true);
        } else if (this.storeConfig.isSelected()) {
            /* legacy webservice without tokens: only remember the user name */
            this.jevisPref.put(PREF_USER, this.userName.getText());
            this.jevisPref.remove(PREF_REFRESH_TOKEN);
        } else {
            this.jevisPref.remove(PREF_USER);
            this.jevisPref.remove(PREF_REFRESH_TOKEN);
        }
        try {
            this.jevisPref.sync();
        } catch (BackingStoreException ex) {
            logger.fatal(ex);
        }
    }

    public Locale getSelectedLocale() {
        return this.selectedLocale;
    }

    /**
     * Link to the self-service password reset with a code by mail (OpenJEVis #2267).
     */
    private Node buildForgotPasswordLink() {
        Hyperlink link = new Hyperlink(I18n.getInstance().getString("app.login.forgot.link"));
        link.setId("fxlogin-form-forgot");
        this.forgotLink = link;
        link.setOnAction(event -> {
            if (!(this._ds instanceof JEVisDataSourceWS)) {
                logger.warn("Password reset is only available for webservice connections");
                return;
            }
            String login = new PasswordResetDialog(this.mainStage, (JEVisDataSourceWS) this._ds).show(this.userName.getText());
            if (login != null) {
                this.userName.setText(login);
                this.userPassword.clear();
                this.userPassword.requestFocus();
            }
        });
        return link;
    }

    /**
     * Build an remote link for the userregistration
     *
     * @return
     */
    private Node buildLink() {
        Hyperlink link = new Hyperlink();
        link.setId("fxlogin-form-register");
        link.setText(I18n.getInstance().getString("app.login.register"));
        this.registerLink = link;

        final String url;

        if (this.fxoptions != null) {
            if (this.fxoptions.hasOption(CommonOptions.FXLogin.URL_REGISTER.getKey())) {
                JEVisOption opt = this.fxoptions.getOption(CommonOptions.FXLogin.URL_REGISTER.getKey());
                if (opt.getValue().equals("off")) {
                    link.setText("");
                    link.setVisible(false);
                    url = "";
                } else {
                    url = opt.getValue();
                }
            } else {
                link.setVisible(false);
                url = "";
            }
        } else {
            link.setVisible(false);
            url = "";

        }

        link.setOnAction(event -> new Thread(() -> {
            try {
                Desktop.getDesktop().browse(new URI(url));
            } catch (IOException | URISyntaxException e1) {
                logger.fatal(e1);
            }
        }).start());

        return link;
    }

    /**
     * Build an infoBox where some information about the application are
     * displayed
     *
     * @return
     */
    public Node buildBuildInfo() {
        VBox vbox = new VBox();
        setDefaultStyle(vbox, "-fx-background-color: transparent;");
        logger.info(this.app.toString());
        Label copyLeft = new Label(this.app.getName() + " " + this.app.getVersion());
        Label java = new Label("Java: " + System.getProperty("java.vendor") + " " + System.getProperty("java.version"));
        Label javafxlabel = new Label("JavaFX: " + System.getProperties().get("javafx.runtime.version"));


        copyLeft.setTextFill(javafx.scene.paint.Color.WHITE);
        java.setTextFill(javafx.scene.paint.Color.WHITE);
        javafxlabel.setTextFill(javafx.scene.paint.Color.WHITE);

        vbox.getChildren().setAll(copyLeft, java, javafxlabel);
        return vbox;
    }

    /**
     * Initilize this class, this will build most of the GUI
     */
    private void init() {
        loadPreference(true);

        //TODO load from URL/RESOURCE
        ImageView logo = new ImageView(new Image("/icons/suc_logo.png"));
        logo.setPreserveRatio(true);

        AnchorPane leftSpacer = new AnchorPane();
        AnchorPane rightSpacer = new AnchorPane();

        leftSpacer.setId("fxlogin-body-left");
        rightSpacer.setId("fxlogin-body-right");
        this.progress.setId("fxlogin-body-progress");

        this.progress.setPrefSize(80, 80);
        this.progress.setVisible(false);
        AnchorPane.setTopAnchor(this.progress, 70d);
        AnchorPane.setLeftAnchor(this.progress, 100d);
        rightSpacer.getChildren().setAll(this.progress);

        // 200px when there is room, may shrink on small screens or with 125 % scaling (#1768)
        leftSpacer.setPrefWidth(200);
        leftSpacer.setMinWidth(20);

        Node authForm = buildAuthForm();

        HBox body = new HBox();
        body.setId("fxlogin-body");
        body.getChildren().setAll(leftSpacer, authForm, rightSpacer, messageBox);
        HBox.setHgrow(authForm, Priority.NEVER);
        HBox.setHgrow(leftSpacer, Priority.NEVER);
        HBox.setHgrow(rightSpacer, Priority.ALWAYS);

        Node header = buildHeader();
        Node footer = buildFooter();

        this.mainHBox = new VBox();
        this.mainHBox.getChildren().setAll(header, body, footer);
        VBox.setVgrow(body, Priority.NEVER);
        VBox.setVgrow(header, Priority.ALWAYS);
        VBox.setVgrow(footer, Priority.ALWAYS);

        setDefaultStyle(body, "-fx-background-color: white;");
        setDefaultStyle(leftSpacer, "-fx-background-color: white;");
        setDefaultStyle(rightSpacer, "-fx-background-color: white;");
        setDefaultStyle(this.mainHBox, "-fx-background-color: yellow;");

        AnchorPane.setTopAnchor(this.mainHBox, 0.0);
        AnchorPane.setRightAnchor(this.mainHBox, 0.0);
        AnchorPane.setLeftAnchor(this.mainHBox, 0.0);
        AnchorPane.setBottomAnchor(this.mainHBox, 0.0);
        notificationPane.setContent(this.mainHBox);

        AnchorPane root = new AnchorPane(notificationPane);
        Layouts.setAnchor(notificationPane, 0);
        Layouts.setAnchor(root, 0);
        getChildren().setAll(root);

    }

    public void addLoginMessage(String message, boolean newLIne) {
        messageText.append(message);
        if (messageText.length() > 0 && newLIne) {
            messageText.append(System.getProperty("line.separator"));
        }

        Platform.runLater(() -> {
            messageBox.setText(messageText.toString());
            messageBox.setScrollTop(Double.MAX_VALUE);
        });
    }

    /**
     * The an BooleanProperty which is true if the user logged in successfully
     *
     * @return
     */
    public SimpleBooleanProperty getLoginStatus() {
        return this.loginStatus;
    }

    /**
     * Thrown if the user cancels the second login step.
     */
    private static class LoginCancelledException extends Exception {
    }

    public boolean hasCredentials() {
        return hasCredentials;
    }

    public interface Color {

        String MID_BLUE = "#005782";
        String MID_GREY = "#666666";
        String LIGHT_BLUE = "#1a719c";
        String LIGHT_BLUE2 = "#0E8CCC";
        String LIGHT_GREY = "#efefef";
        String LIGHT_GREY2 = "#f4f4f4";
    }
}
