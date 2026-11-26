SET XACT_ABORT ON;
BEGIN TRANSACTION;

IF EXISTS (SELECT 1 FROM sys.check_constraints
           WHERE parent_object_id = OBJECT_ID('uf_oaones_messagesend_notice') AND name = 'ck_oa_msgsend_type')
    ALTER TABLE uf_oaones_messagesend_notice DROP CONSTRAINT ck_oa_msgsend_type;

IF EXISTS (SELECT 1 FROM sys.check_constraints
           WHERE parent_object_id = OBJECT_ID('uf_oaones_messagesend_notice') AND name = 'ck_oa_msgsend_custom_type')
    ALTER TABLE uf_oaones_messagesend_notice DROP CONSTRAINT ck_oa_msgsend_custom_type;

ALTER TABLE uf_oaones_messagesend_notice ALTER COLUMN notice_type INT NOT NULL;
ALTER TABLE uf_oaones_messagesend_notice ADD CONSTRAINT ck_oa_msgsend_type
    CHECK (notice_type BETWEEN 1 AND 2147483647);

COMMIT TRANSACTION;
