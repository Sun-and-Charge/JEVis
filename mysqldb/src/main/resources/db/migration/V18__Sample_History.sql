-- Traceable corrections (R11, docs/CORRECTIONS.md).
-- The webservice writes one row per changed or deleted sample of a raw data row ("Value" of Data, String Data,
-- Base Data and heirs) when a person (not an API key service) overwrites an existing value or deletes it: old and
-- new value and note, time of the change, user and reason. The history is kept as long as the row: the foreign key
-- removes it when the row object is deleted for good (recycle bin emptied). user_name keeps the entry readable when
-- the user object is gone.

CREATE TABLE IF NOT EXISTS `sample_history`
(
    `id`         bigint(20)    NOT NULL AUTO_INCREMENT,
    `object`     bigint(20)    NOT NULL,
    `attribute`  varchar(255)  NOT NULL,
    `timestamp`  datetime      NOT NULL,
    `kind`       varchar(16)   NOT NULL,
    `old_value`  varchar(2048)          DEFAULT NULL,
    `old_note`   varchar(1024)          DEFAULT NULL,
    `new_value`  varchar(2048)          DEFAULT NULL,
    `new_note`   varchar(1024)          DEFAULT NULL,
    `changed_at` datetime(3)   NOT NULL,
    `user_id`    bigint(20)    NOT NULL,
    `user_name`  varchar(255)           DEFAULT NULL,
    `reason`     varchar(1000)          DEFAULT NULL,
    `source`     varchar(32)   NOT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_sample_history_row` (`object`, `attribute`, `timestamp`),
    KEY `idx_sample_history_changed` (`changed_at`),
    CONSTRAINT `fk_sample_history_object` FOREIGN KEY (`object`) REFERENCES `object` (`id`) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8;
