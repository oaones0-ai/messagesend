-- 页面范围：NULL=全系统；p:=页面前缀；a:=流程全部版本；w:=指定版本。
-- scope_repeat 只用于定向通知，按进入匹配页面触发，不使用时间间隔。
ALTER TABLE uf_oaones_messagesend_notice ADD (page_scope VARCHAR2(1024 CHAR) NULL, scope_repeat NUMBER(1) DEFAULT 0 NOT NULL);
