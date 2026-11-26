package com.customization.oaones.messagesend;

import static com.customization.oaones.messagesend.NoticeSupport.bad;

enum NoticeBody {
    MARKDOWN("markdown", 0), HTML("html", 1), RICH_TEXT("richtext", 2);

    final String key;
    final int code;

    NoticeBody(String key, int code) {
        this.key = key;
        this.code = code;
    }

    static NoticeBody input(String key) {
        if (key == null || key.isEmpty()) { return MARKDOWN; }
        for (NoticeBody format : values()) {
            if (format.key.equals(key)) { return format; }
        }
        throw bad("正文格式无效");
    }

    static NoticeBody stored(int code) {
        for (NoticeBody format : values()) {
            if (format.code == code) { return format; }
        }
        throw new IllegalStateException("通知正文格式无效");
    }

    String render(String body) {
        return this == MARKDOWN ? NoticeMarkdown.render(body) : NoticeHtml.clean(body, true);
    }
}
