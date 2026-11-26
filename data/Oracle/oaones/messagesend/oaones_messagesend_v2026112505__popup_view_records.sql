-- 在客户端开启自动提交后逐条执行，使弹窗查看时间回填生效。
ALTER TABLE uf_oaones_messagesend_read ADD popup_read_at NUMBER(19) NULL;
ALTER TABLE uf_oaones_messagesend_read ADD last_popup_read_at NUMBER(19) NULL;
UPDATE uf_oaones_messagesend_read
SET popup_read_at = read_at, last_popup_read_at = COALESCE(last_read_at, read_at)
WHERE notice_id IN (SELECT id FROM uf_oaones_messagesend_notice WHERE popup_enabled = 1);
