CREATE TABLE uf_oaones_messagesend_notice (
    id NUMBER(19) NOT NULL,
    title VARCHAR2(200 CHAR) NOT NULL,
    summary VARCHAR2(500 CHAR),
    notice_type NUMBER(2) NOT NULL,
    body_md CLOB NOT NULL,
    effective_at NUMBER(19) NOT NULL,
    expires_at NUMBER(19) NOT NULL,
    popup_enabled NUMBER(2) NOT NULL,
    range_config CLOB NOT NULL,
    manage_scope_id NUMBER(19) NOT NULL,
    created_by NUMBER(19) NOT NULL,
    created_at NUMBER(19) NOT NULL,
    updated_by NUMBER(19) NOT NULL,
    updated_at NUMBER(19) NOT NULL,
    row_version NUMBER(19) DEFAULT 1 NOT NULL,
    body_format NUMBER(5) DEFAULT 0 NOT NULL,
    repeat_unit NUMBER(5) DEFAULT 0 NOT NULL,
    repeat_seconds NUMBER(10) DEFAULT 0 NOT NULL,
    message_type_id VARCHAR2(64),
    email_enabled NUMBER(5) DEFAULT 0 NOT NULL,
    CONSTRAINT ck_oa_msgsend_email CHECK (email_enabled IN (0, 1)),
    CONSTRAINT pk_oa_msgsend_notice PRIMARY KEY (id),
    CONSTRAINT ck_oa_msgsend_type CHECK (notice_type IN (1, 2, 3)),
    CONSTRAINT ck_oa_msgsend_popup CHECK (popup_enabled IN (0, 1)),
    CONSTRAINT ck_oa_msgsend_time CHECK (effective_at < expires_at),
    CONSTRAINT ck_oa_msgsend_scope CHECK (manage_scope_id >= 0),
    CONSTRAINT ck_oa_msgsend_version CHECK (row_version >= 1)
);

CREATE TABLE uf_oaones_messagesend_read (
    notice_id NUMBER(19) NOT NULL,
    user_id NUMBER(19) NOT NULL,
    read_at NUMBER(19) NOT NULL,
    last_read_at NUMBER(19) NOT NULL,
    CONSTRAINT pk_oa_msgsend_read PRIMARY KEY (notice_id, user_id),
    CONSTRAINT fk_oa_msgsend_read_notice FOREIGN KEY (notice_id) REFERENCES uf_oaones_messagesend_notice (id)
);

CREATE TABLE uf_oaones_messagesend_delivery (
    notice_id NUMBER(19) NOT NULL,
    channel NUMBER(5) NOT NULL,
    cycle_at NUMBER(19) NOT NULL,
    user_id NUMBER(19) NOT NULL,
    lease_token VARCHAR2(36),
    next_attempt_at NUMBER(19) NOT NULL,
    attempts NUMBER(5) NOT NULL,
    finished NUMBER(5) NOT NULL,
    CONSTRAINT pk_oa_msgsend_delivery PRIMARY KEY (notice_id, channel, cycle_at, user_id),
    CONSTRAINT fk_oa_msgsend_delivery FOREIGN KEY (notice_id) REFERENCES uf_oaones_messagesend_notice (id),
    CONSTRAINT ck_oa_msgsend_channel CHECK (channel IN (1, 2)),
    CONSTRAINT ck_oa_msgsend_finished CHECK (finished IN (0, 1))
);

CREATE INDEX ix_oa_msgsend_popup ON uf_oaones_messagesend_notice (popup_enabled, effective_at, id);
CREATE INDEX ix_oa_msgsend_history ON uf_oaones_messagesend_notice (effective_at, id);
CREATE INDEX ix_oa_msgsend_read_user ON uf_oaones_messagesend_read (user_id, notice_id);

CREATE SEQUENCE oaones_messagesend_notice_seq START WITH 1 INCREMENT BY 1 CACHE 50 NOCYCLE;
