/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEDemo.
 * <p>
 * JEDemo is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEDemo is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEDemo. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEDemo is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jedemo;

import org.jevis.commons.cli.ServiceObjects;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisClass;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.commons.cli.AbstractCliApp;
import org.jevis.jedemo.costs.CostSetup;
import org.jevis.jedemo.costs.SetupReport;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Service "JEDemo": keeps the public demo organisation current (see docs/DEMO.md).
 * <ul>
 * <li>{@code -sm service}: one cycle per "Cycle Time" while the service object is enabled;</li>
 * <li>{@code -sm complete}: one cycle for the configured organisations;</li>
 * <li>{@code -sm single -jid <organisation ids>}: one cycle for the given organisations (settings from the service
 * object).</li>
 * </ul>
 * {@code -o dryrun=true} only logs what would be written. {@code -o invoicesFrom=2025-01} also bills the invoice cases of
 * the months from then on (backfill, existing invoices are skipped), {@code -o invoicesOnly=true} skips the replay and
 * the date rolling. {@code -o realign=23682@2026-11-06} copies the row again from that day with its current offset
 * (overwrites the copies there; repair after rows of one calculation got one offset, see {@link ReplayGroups}).
 * <p>
 * {@code -sm single -jid <organisation id> -o costSetup=dryrun|apply} carries out the setup plan of the demo cost cases
 * once instead of a cycle ({@link CostSetup}, docs/DEMO-COSTS.md): {@code dryrun} only reports, {@code apply} backs up
 * and writes. The report goes to {@code -o costSetupReport=<directory>} (default {@code var/log}), the backup to
 * {@code -o costSetupBackup=<directory>} (default {@code var/backup/costdemo-<time>}). {@code -o costSetupOnly=A.grid,T.A,...}
 * writes only these parts of the plan ({@link CostSetup#setOnly}).
 * <p>
 * {@code -sm single -jid <organisation id> -o r19Setup=dryrun|apply} sets up the R19 demo (areas, allocation, groups,
 * regression baseline, measure, lowered gas replay; {@link R19Setup}); the report goes to the same directory.
 * <p>
 * {@code -sm single -jid <organisation id> -o p15Setup=dryrun|apply} sets up the tender point 15 demo (cost centres,
 * views and plants with links, manual steps for the five role accounts; {@link P15Setup}).
 * <p>
 * {@code -sm single -jid <organisation id> -o p14Setup=dryrun|apply [-o p14Broker=<id>]} sets up the tender point 14
 * demo (control points, read-back channels and rows; {@link P14Setup}). In service mode the demo control device runs
 * when "MQTT Publications" has {@code "controlDevice": true} ({@link ControlDeviceRunner}).
 */
public class Launcher extends AbstractCliApp {

    private static final Logger logger = LogManager.getLogger(Launcher.class);
    private static final String APP_INFO = "JEDemo";
    static final String OPTION_DRY_RUN = "dryrun";
    static final String OPTION_INVOICES_FROM = "invoicesFrom";
    static final String OPTION_INVOICES_ONLY = "invoicesOnly";
    static final String OPTION_REALIGN = "realign";
    static final String OPTION_COST_SETUP = "costSetup";
    static final String OPTION_COST_SETUP_REPORT = "costSetupReport";
    static final String OPTION_COST_SETUP_BACKUP = "costSetupBackup";
    static final String OPTION_COST_SETUP_ONLY = "costSetupOnly";
    static final String OPTION_R19_SETUP = "r19Setup";
    static final String OPTION_P15_SETUP = "p15Setup";
    static final String OPTION_P14_SETUP = "p14Setup";
    static final String OPTION_P14_BROKER = "p14Broker";
    static final String OPTION_R19_RESET_DEPENDENTS = "r19ResetDependents";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final int DEFAULT_CYCLE_TIME = 3600000;

    private final Command commands = new Command();
    private DemoJob job;
    private boolean firstCycle = true;
    private boolean dryRun;
    /**
     * "dryrun" or "apply" for the cost demo setup, null for the normal job
     */
    private String costSetup;
    /**
     * "dryrun" or "apply" for the R19 demo setup, null for the normal job
     */
    private String r19Setup;
    private String p15Setup;
    private String p14Setup;
    /** tender point 14: the demo control device (service mode, "controlDevice" in "MQTT Publications") */
    private final ControlDeviceRunner controlDevice = new ControlDeviceRunner();

    private Launcher(String[] args, String appname) {
        super(args, appname);
    }

    public static void main(String[] args) {
        logger.info("-------Start JEDemo-------");
        System.setProperty("user.timezone", "UTC");
        Launcher app = new Launcher(args, APP_INFO);
        app.execute();
    }

    @Override
    protected void addCommands() {
        comm.addObject(commands);
    }

    @Override
    protected void handleAdditionalCommands() {
        APP_SERVICE_CLASS_NAME = DemoConfig.CLASS_NAME;
        cycleTime = DEFAULT_CYCLE_TIME;
        dryRun = Boolean.parseBoolean(settings.options.getOrDefault(OPTION_DRY_RUN, "false").trim());
        if (dryRun) logger.info("Dry run: nothing is written");
        YearMonth invoicesFrom = null;
        String from = settings.options.get(OPTION_INVOICES_FROM);
        if (from != null && !from.trim().isEmpty()) {
            try {
                invoicesFrom = YearMonth.parse(from.trim());
                logger.info("Invoice cases are billed from {} on", invoicesFrom);
            } catch (DateTimeParseException e) {
                logger.error("Invalid option {}={} (expected yyyy-MM), ignored", OPTION_INVOICES_FROM, from);
            }
        }
        boolean invoicesOnly = Boolean.parseBoolean(settings.options.getOrDefault(OPTION_INVOICES_ONLY, "false").trim());
        job = new DemoJob(ds, dryRun, Clock.systemUTC(), invoicesFrom, invoicesOnly);
        String realign = settings.options.get(OPTION_REALIGN);
        if (realign != null && !realign.trim().isEmpty()) {
            Map<Long, LocalDate> rows = parseRealign(realign);
            if (rows == null) logger.error("Invalid option {}={} (expected <row id>@yyyy-MM-dd[;...]), ignored", OPTION_REALIGN, realign);
            else {
                logger.info("Rows copied again from a date with their aligned offset: {}", rows);
                job.setRealign(rows);
            }
        }
        String setup = settings.options.get(OPTION_COST_SETUP);
        if (setup != null && !setup.trim().isEmpty()) costSetup = setup.trim().toLowerCase(Locale.ROOT);
        String r19 = settings.options.get(OPTION_R19_SETUP);
        if (r19 != null && !r19.trim().isEmpty()) r19Setup = r19.trim().toLowerCase(Locale.ROOT);
        String p15 = settings.options.get(OPTION_P15_SETUP);
        if (p15 != null && !p15.trim().isEmpty()) p15Setup = p15.trim().toLowerCase(Locale.ROOT);
        String p14 = settings.options.get(OPTION_P14_SETUP);
        if (p14 != null && !p14.trim().isEmpty()) p14Setup = p14.trim().toLowerCase(Locale.ROOT);
    }

    /** @return row id -> day of "23682@2026-11-06;23674@2026-11-06", null if a part is invalid */
    static Map<Long, LocalDate> parseRealign(String text) {
        Map<Long, LocalDate> rows = new TreeMap<>();
        for (String part : text.split(";")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int at = p.indexOf('@');
            if (at < 1) return null;
            try {
                rows.put(Long.parseLong(p.substring(0, at).trim()), LocalDate.parse(p.substring(at + 1).trim()));
            } catch (RuntimeException e) {
                return null;
            }
        }
        return rows.isEmpty() ? null : rows;
    }

    /**
     * The cost demo setup for one organisation (single mode only).
     */
    private void runCostSetup(List<Long> ids) {
        if (!CostSetup.DRY_RUN.equals(costSetup) && !CostSetup.APPLY.equals(costSetup)) {
            logger.error("Invalid option {}={} (expected {} or {}), nothing done", OPTION_COST_SETUP, costSetup, CostSetup.DRY_RUN, CostSetup.APPLY);
            return;
        }
        if (ids == null || ids.size() != 1) {
            logger.error("{} needs exactly one organisation: -sm single -jid <organisation id>", OPTION_COST_SETUP);
            return;
        }
        boolean apply = CostSetup.APPLY.equals(costSetup) && !dryRun;
        if (CostSetup.APPLY.equals(costSetup) && dryRun) logger.info("{}=apply with {}=true: dry run", OPTION_COST_SETUP, OPTION_DRY_RUN);
        String stamp = STAMP.format(LocalDateTime.now(ReplayPlanner.ZONE));
        Path reportDir = Paths.get(settings.options.getOrDefault(OPTION_COST_SETUP_REPORT, "var/log").trim());
        Path backupDir = Paths.get(settings.options.getOrDefault(OPTION_COST_SETUP_BACKUP, "var/backup/costdemo-" + stamp).trim());
        try {
            CostSetup setup = new CostSetup(ds, apply, Clock.systemUTC(), CostSetup.classpathPlan(), CostSetup::classpathResource, backupDir);
            List<String> only = CostSetup.parseOnly(settings.options.get(OPTION_COST_SETUP_ONLY));
            if (!only.isEmpty()) {
                logger.info("Only these parts of the plan are written: {}", only);
                setup.setOnly(only);
            }
            SetupReport report = setup.run(ids.get(0));
            Path file = report.write(reportDir, "costdemo-setup-" + (apply ? "apply" : "dryrun") + "-" + stamp);
            logger.info("Cost demo setup: {}", report.getResult());
            logger.info("Report: {} (and .json)", file.toAbsolutePath());
            if (report.getBackupDirectory() != null) logger.info("Backup: {}", report.getBackupDirectory());
            int i = 1;
            for (String step : report.getManualSteps()) logger.info("Manual step {}: {}", i++, step);
        } catch (Exception e) {
            logger.error("Cost demo setup failed", e);
        }
    }

    private void runR19Setup(List<Long> ids) {
        if (!R19Setup.DRY_RUN.equals(r19Setup) && !R19Setup.APPLY.equals(r19Setup)) {
            logger.error("Invalid option {}={} (expected {} or {}), nothing done", OPTION_R19_SETUP, r19Setup, R19Setup.DRY_RUN, R19Setup.APPLY);
            return;
        }
        if (ids == null || ids.size() != 1) {
            logger.error("{} needs exactly one organisation: -sm single -jid <organisation id>", OPTION_R19_SETUP);
            return;
        }
        boolean apply = R19Setup.APPLY.equals(r19Setup) && !dryRun;
        String stamp = STAMP.format(LocalDateTime.now(ReplayPlanner.ZONE));
        Path reportDir = Paths.get(settings.options.getOrDefault(OPTION_COST_SETUP_REPORT, "var/log").trim());
        try {
            R19Setup setup = new R19Setup(ds, apply);
            setup.setResetDependents(Boolean.parseBoolean(settings.options.getOrDefault(OPTION_R19_RESET_DEPENDENTS, "false").trim()));
            setup.run(ids.get(0), serviceObject());
            Path file = setup.write(reportDir, "r19-setup-" + (apply ? "apply" : "dryrun") + "-" + stamp);
            logger.info("R19 demo setup: {} problem(s), report {}", setup.getProblems(), file.toAbsolutePath());
            int i = 1;
            for (String step : setup.getManualSteps()) logger.info("Manual step {}: {}", i++, step);
        } catch (Exception e) {
            logger.error("R19 demo setup failed", e);
        }
    }

    private void runP15Setup(List<Long> ids) {
        if (!P15Setup.DRY_RUN.equals(p15Setup) && !P15Setup.APPLY.equals(p15Setup)) {
            logger.error("Invalid option {}={} (expected {} or {}), nothing done", OPTION_P15_SETUP, p15Setup, P15Setup.DRY_RUN, P15Setup.APPLY);
            return;
        }
        if (ids == null || ids.size() != 1) {
            logger.error("{} needs exactly one organisation: -sm single -jid <organisation id>", OPTION_P15_SETUP);
            return;
        }
        boolean apply = P15Setup.APPLY.equals(p15Setup) && !dryRun;
        String stamp = STAMP.format(LocalDateTime.now(ReplayPlanner.ZONE));
        Path reportDir = Paths.get(settings.options.getOrDefault(OPTION_COST_SETUP_REPORT, "var/log").trim());
        try {
            P15Setup setup = new P15Setup(ds, apply);
            setup.run(ids.get(0));
            Path file = setup.write(reportDir, "p15-setup-" + (apply ? "apply" : "dryrun") + "-" + stamp);
            logger.info("Tender point 15 demo setup: {} problem(s), report {}", setup.getProblems(), file.toAbsolutePath());
            int i = 1;
            for (String step : setup.getManualSteps()) logger.info("Manual step {}: {}", i++, step);
        } catch (Exception e) {
            logger.error("Tender point 15 demo setup failed", e);
        }
    }

    private void runP14Setup(List<Long> ids) {
        if (!P14Setup.DRY_RUN.equals(p14Setup) && !P14Setup.APPLY.equals(p14Setup)) {
            logger.error("Invalid option {}={} (expected {} or {}), nothing done", OPTION_P14_SETUP, p14Setup, P14Setup.DRY_RUN, P14Setup.APPLY);
            return;
        }
        if (ids == null || ids.size() != 1) {
            logger.error("{} needs exactly one organisation: -sm single -jid <organisation id>", OPTION_P14_SETUP);
            return;
        }
        Long broker = null;
        String brokerText = settings.options.get(OPTION_P14_BROKER);
        if (brokerText != null && !brokerText.trim().isEmpty()) {
            try {
                broker = Long.parseLong(brokerText.trim());
            } catch (NumberFormatException e) {
                logger.error("Invalid option {}={} (expected an object id), nothing done", OPTION_P14_BROKER, brokerText);
                return;
            }
        }
        boolean apply = P14Setup.APPLY.equals(p14Setup) && !dryRun;
        String stamp = STAMP.format(LocalDateTime.now(ReplayPlanner.ZONE));
        Path reportDir = Paths.get(settings.options.getOrDefault(OPTION_COST_SETUP_REPORT, "var/log").trim());
        try {
            P14Setup setup = new P14Setup(ds, apply);
            setup.setBroker(broker);
            JEVisObject service = null;
            try {
                service = serviceObject();
            } catch (Exception e) {
                logger.warn("JEDemo service object not readable, the control device switch is not checked: {}", e.getMessage());
            }
            setup.run(ids.get(0), service);
            Path file = setup.write(reportDir, "p14-setup-" + (apply ? "apply" : "dryrun") + "-" + stamp);
            logger.info("Tender point 14 demo setup: {} problem(s), report {}", setup.getProblems(), file.toAbsolutePath());
            int i = 1;
            for (String step : setup.getManualSteps()) logger.info("Manual step {}: {}", i++, step);
        } catch (Exception e) {
            logger.error("Tender point 14 demo setup failed", e);
        }
    }

    private JEVisObject serviceObject() throws JEVisException {
        return ServiceObjects.resolve(ds, APP_SERVICE_CLASS_NAME);
    }

    private void cycle(List<Long> organisations) {
        try {
            if (!firstCycle) ds.reloadObjects();
            firstCycle = false;
            job.runCycle(serviceObject(), organisations);
        } catch (Exception e) {
            logger.error("JEDemo cycle failed", e);
        }
    }

    @Override
    protected void runSingle(List<Long> ids) {
        if (costSetup != null) {
            runCostSetup(ids);
            return;
        }
        if (r19Setup != null) {
            runR19Setup(ids);
            return;
        }
        if (p15Setup != null) {
            runP15Setup(ids);
            return;
        }
        if (p14Setup != null) {
            runP14Setup(ids);
            return;
        }
        cycle(ids);
    }

    @Override
    protected void runComplete() {
        if (costSetup != null || r19Setup != null || p15Setup != null || p14Setup != null) {
            logger.error("{} only runs with -sm single -jid <organisation id>, nothing done", OPTION_COST_SETUP);
            return;
        }
        cycle(null);
    }

    @Override
    protected void runServiceHelp() {
        if (costSetup != null || r19Setup != null || p15Setup != null || p14Setup != null) {
            logger.error("{} only runs with -sm single -jid <organisation id>, the service is not started", OPTION_COST_SETUP);
            System.exit(2);
        }
        if (checkConnection()) {
            getCycleTimeFromService(APP_SERVICE_CLASS_NAME);
            if (checkServiceStatus(APP_SERVICE_CLASS_NAME)) {
                setServiceStatus(APP_SERVICE_CLASS_NAME, 2L);
                cycle(null);
                setServiceStatus(APP_SERVICE_CLASS_NAME, 1L);
                /* tender point 14: the demo control device keeps its own connection between the cycles */
                try {
                    controlDevice.sync(serviceObject(), dryRun);
                } catch (Exception e) {
                    logger.error("Control demo device: {}", e.getMessage());
                }
            } else {
                logger.info("Service is disabled.");
                controlDevice.stop();
            }
        }
        sleep();
    }
}
