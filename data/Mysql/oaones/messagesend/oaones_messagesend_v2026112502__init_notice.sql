CREATE TABLE uf_oaones_messagesend_notice (
    id BIGINT AUTO_INCREMENT NOT NULL,
    title VARCHAR(200) NOT NULL,
    summary VARCHAR(500),
    notice_type SMALLINT NOT NULL,
    body_md LONGTEXT NOT NULL,
    effective_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    popup_enabled SMALLINT NOT NULL,
    range_config LONGTEXT NOT NULL,
    manage_scope_id BIGINT NOT NULL,
    created_by BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    updated_by BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    row_version BIGINT DEFAULT 1 NOT NULL,
    body_format SMALLINT DEFAULT 0 NOT NULL,
    repeat_unit SMALLINT DEFAULT 0 NOT NULL,
    repeat_seconds INT DEFAULT 0 NOT NULL,
    message_type_id VARCHAR(64),
    email_enabled SMALLINT DEFAULT 0 NOT NULL,
    CONSTRAINT ck_oa_msgsend_email CHECK (email_enabled IN (0, 1)),
    CONSTRAINT pk_oa_msgsend_notice PRIMARY KEY (id),
    CONSTRAINT ck_oa_msgsend_type CHECK (notice_type IN (1, 2, 3)),
    CONSTRAINT ck_oa_msgsend_popup CHECK (popup_enabled IN (0, 1)),
    CONSTRAINT ck_oa_msgsend_time CHECK (effective_at < expires_at),
    CONSTRAINT ck_oa_msgsend_scope CHECK (manage_scope_id >= 0),
    CONSTRAINT ck_oa_msgsend_version CHECK (row_version >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE uf_oaones_messagesend_read (
    notice_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    read_at BIGINT NOT NULL,
    last_read_at BIGINT NOT NULL,
    CONSTRAINT pk_oa_msgsend_read PRIMARY KEY (notice_id, user_id),
    CONSTRAINT fk_oa_msgsend_read_notice FOREIGN KEY (notice_id) REFERENCES uf_oaones_messagesend_notice (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE uf_oaones_messagesend_delivery (
    notice_id BIGINT NOT NULL,
    channel SMALLINT NOT NULL,
    cycle_at BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    lease_token VARCHAR(36),
    next_attempt_at BIGINT NOT NULL,
    attempts SMALLINT NOT NULL,
    finished SMALLINT NOT NULL,
    CONSTRAINT pk_oa_msgsend_delivery PRIMARY KEY (notice_id, channel, cycle_at, user_id),
    CONSTRAINT fk_oa_msgsend_delivery FOREIGN KEY (notice_id) REFERENCES uf_oaones_messagesend_notice (id),
    CONSTRAINT ck_oa_msgsend_channel CHECK (channel IN (1, 2)),
    CONSTRAINT ck_oa_msgsend_finished CHECK (finished IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX ix_oa_msgsend_popup ON uf_oaones_messagesend_notice (popup_enabled, effective_at, id);
CREATE INDEX ix_oa_msgsend_history ON uf_oaones_messagesend_notice (effective_at, id);
CREATE INDEX ix_oa_msgsend_read_user ON uf_oaones_messagesend_read (user_id, notice_id);
