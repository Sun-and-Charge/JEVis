-- Device tokens of the Sun and Charge app for push messages through Firebase Cloud Messaging (R10, docs/PUSH.md).
-- One row per device token; a token belongs to the user who registered it last. The token is an opaque ASCII id
-- of FCM (about 160 characters today, 512 allowed). summary_day is the day the user's devices got the daily reading
-- summary, so it is sent at most once a day. The rows of a deleted user object go with it.

CREATE TABLE IF NOT EXISTS `push_token`
(
    `token`       varchar(512) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `user_id`     bigint(20)                                         NOT NULL,
    `platform`    varchar(16)                                        NOT NULL,
    `locale`      varchar(16)                                                 DEFAULT NULL,
    `app_version` varchar(64)                                                 DEFAULT NULL,
    `created`     datetime                                           NOT NULL,
    `last_seen`   datetime                                           NOT NULL,
    `summary_day` date                                                        DEFAULT NULL,
    PRIMARY KEY (`token`),
    KEY `idx_push_token_user` (`user_id`, `last_seen`),
    CONSTRAINT `fk_push_token_object` FOREIGN KEY (`user_id`) REFERENCES `object` (`id`) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8;
