ALTER TABLE uf_oaones_messagesend_read ADD popup_read_at BIGINT NULL;
ALTER TABLE uf_oaones_messagesend_read ADD last_popup_read_at BIGINT NULL;
UPDATE uf_oaones_messagesend_read
SET popup_read_at = read_at, last_popup_read_at = COALESCE(last_read_at, read_at)
WHERE notice_id IN (SELECT id FROM uf_oaones_messagesend_notice WHERE popup_enabled = 1);
