package com.customization.oaones.messagesend;

import weaver.general.Util;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.customization.oaones.messagesend.NoticeSupport.*;

final class NoticeTypes {
    private static final String BOX_PROPERTY = "notice.type.select.id";

    private final List<Map<String, Object>> options = new ArrayList<>();
    private boolean hasActiveOptions;

    static NoticeTypes load(NoticeMapper mapper, int language) {
        return new NoticeTypes(mapper, property(BOX_PROPERTY), language);
    }

    NoticeTypes(NoticeMapper mapper, String box, int language) {
        if (box.isEmpty()) { return; }
        int boxId;
        try {
            boxId = (int) number(box, 1, Integer.MAX_VALUE, BOX_PROPERTY);
        } catch (Failure ignored) {
            return;
        }
        for (Option option : mapper.publicNoticeTypes(boxId)) {
            String name = clean(option.name);
            if (!name.isEmpty()) { name = clean(Util.formatMultiLang(name, String.valueOf(language))); }
            boolean enabled = option.cancelled != 1 && !name.isEmpty();
            options.add(data("id", option.id, "name", name, "active", enabled));
            hasActiveOptions |= enabled;
        }
    }

    List<Map<String, Object>> options() { return options; }

    String status() {
        return hasActiveOptions ? "" : "没有可用的通知类型，请检查 " + BOX_PROPERTY + " 和流程引擎中的公共选择框。";
    }

    void validate(int type) {
        for (Map<String, Object> option : options) {
            if (Integer.valueOf(type).equals(option.get("id")) && Boolean.TRUE.equals(option.get("active"))) { return; }
        }
        throw bad(hasActiveOptions ? "通知类型已停用或不在当前公共选择框中，请重新选择" : status());
    }

    static final class Option {
        final int id;
        final String name;
        final int cancelled;

        Option(int id, String name, int cancelled) {
            this.id = id;
            this.name = name;
            this.cancelled = cancelled;
        }
    }
}
