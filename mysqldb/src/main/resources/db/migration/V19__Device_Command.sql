-- Commands to devices and their audit "Bedienprotokoll" (tender point 14, docs/WRITE-BACK.md section 3).
-- One row per request to write a value of a control point ("Steuerung") to a device: the web service inserts it
-- (PENDING), a JENotifier instance claims it atomically (CLAIMED), writes the value and reports WRITTEN or FAILED;
-- the web service sets TIMEOUT when no result arrived within timeout_s (+5 s), CANCELLED when the user withdraws a
-- PENDING command. Rows are kept as long as the database (no retention, no foreign key: the audit survives moves and
-- the deletion of the point); the organisation purge deletes the rows of the site. Times are UTC. site is the
-- building or organisation of the point at the time of the request, target the connection id and address then,
-- timeout_s the timeout of the point then.

CREATE TABLE IF NOT EXISTS `device_command`
(
    `id`             bigint(20)   NOT NULL AUTO_INCREMENT,
    `write_point`    bigint(20)   NOT NULL,
    `site`           bigint(20)            DEFAULT NULL,
    `value`          varchar(64)  NOT NULL,
    `requested_by`   bigint(20)   NOT NULL,
    `requested_name` varchar(255)          DEFAULT NULL,
    `requested_at`   datetime(3)  NOT NULL,
    `source`         varchar(16)  NOT NULL,
    `reason`         varchar(500)          DEFAULT NULL,
    `status`         varchar(12)  NOT NULL,
    `notifier`       bigint(20)            DEFAULT NULL,
    `claimed_at`     datetime(3)           DEFAULT NULL,
    `finished_at`    datetime(3)           DEFAULT NULL,
    `old_value`      varchar(64)           DEFAULT NULL,
    `readback_value` varchar(64)           DEFAULT NULL,
    `message`        varchar(500)          DEFAULT NULL,
    `target`         varchar(255)          DEFAULT NULL,
    `timeout_s`      int(11)      NOT NULL DEFAULT 30,
    PRIMARY KEY (`id`),
    KEY `idx_device_command_point` (`write_point`, `requested_at`),
    KEY `idx_device_command_status` (`status`, `notifier`),
    KEY `idx_device_command_site` (`site`, `requested_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8;
