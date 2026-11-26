package com.customization.oaones.messagesend;

import com.cloudstore.dev.api.bean.MessageBean;
import com.cloudstore.dev.api.bean.MessageType;
import com.cloudstore.dev.api.util.Util_Message;
import com.engine.msgcenter.biz.ConfigManager;
import com.engine.msgcenter.biz.WeaMessageTypeConfig;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import weaver.email.EmailWorkRunnable;
import weaver.email.externalmail.send.EmailSend;
import weaver.email.externalmail.send.entity.EmailSenderEntity;
import weaver.general.Util;
import weaver.system.SystemComInfo;

import javax.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.customization.oaones.messagesend.NoticeSupport.*;

final class NoticeDelivery {
    static final int SYSTEM_MESSAGE = 1;
    static final int EMAIL = 2;
    static final NoticeDelivery NONE = new NoticeDelivery(null, false);

    enum ReportChannel {
        POPUP("popup", 0), MESSAGE("message", SYSTEM_MESSAGE), MAIL("email", EMAIL);

        final String key;
        final int code;

        ReportChannel(String key, int code) { this.key = key; this.code = code; }

        static ReportChannel input(String key) {
            if (key == null || key.isEmpty()) { return POPUP; }
            for (ReportChannel channel : values()) {
                if (channel.key.equals(key)) { return channel; }
            }
            throw bad("通知渠道无效");
        }

        boolean enabled(NoticeStore.Notice notice) {
            if (this == POPUP) { return notice.popup; }
            return this == MESSAGE ? !notice.delivery.messageTypeId.isEmpty() : notice.delivery.emailEnabled;
        }
    }

    final String messageTypeId;
    final boolean emailEnabled;

    NoticeDelivery(String messageTypeId, boolean emailEnabled) {
        this.messageTypeId = clean(messageTypeId);
        this.emailEnabled = emailEnabled;
    }

    static NoticeDelivery input(HttpServletRequest request, NoticeMapper mapper, NoticeDelivery existing) {
        String type = request.getParameter("messageTypeId");
        String email = request.getParameter("emailEnabled");
        boolean enabled = email == null ? existing.emailEnabled : number(email, 0, 1, "邮件提醒开关") == 1;
        String selected = type == null ? existing.messageTypeId : clean(NoticeSupport.input(request, "messageTypeId", 64));
        if (type != null && !selected.isEmpty() && !messageSources(mapper).containsKey(selected)) {
            throw bad("请选择已启用且关联自定义消息来源的 OA 消息类型");
        }
        if (email != null && enabled && !emailAvailable()) {
            throw bad("请先在 OA 后台启用并配置系统群发邮箱");
        }
        return new NoticeDelivery(selected, enabled);
    }

    static boolean emailAvailable() {
        EmailSenderEntity sender = EmailSend.getEmailSenderOfSystemSet();
        return sender != null && Util.isEmail(clean(sender.getEmailAddress()))
                && (!clean(sender.getSmtpServer()).isEmpty() || !clean(sender.getServerUrl()).isEmpty());
    }

    static final class MessageCategory {
        final String id;
        final String name;
        final String sources;

        MessageCategory(String id, String name, String sources) {
            this.id = clean(id);
            this.name = clean(name);
            this.sources = clean(sources);
        }
    }

    private static Map<MessageCategory, String> categories(NoticeMapper mapper) {
        Set<String> custom = new HashSet<>(mapper.customMessageSources());
        Map<MessageCategory, String> result = new LinkedHashMap<>();
        for (MessageCategory category : mapper.messageCategories()) {
            for (String source : category.sources.split(",")) {
                if (custom.contains(source.trim())) {
                    result.put(category, source.trim());
                    break;
                }
            }
        }
        return result;
    }

    static Map<String, String> messageSources(NoticeMapper mapper) {
        Map<String, String> result = new LinkedHashMap<>();
        categories(mapper).forEach((category, source) -> result.put(category.id, source));
        return result;
    }

    static List<Map<String, Object>> messageTypes(NoticeMapper mapper, int language) {
        List<Map<String, Object>> options = new ArrayList<>();
        for (MessageCategory category : categories(mapper).keySet()) {
            String name = clean(Util.formatMultiLang(category.name, String.valueOf(language)));
            options.add(data("id", category.id, "name", name.isEmpty() ? category.id : name));
        }
        return options;
    }

    static long cycle(NoticeStore.Notice notice, long at) {
        return notice.reminder.recurring() ? at - (at - notice.effective) % notice.reminder.seconds : 0;
    }

    static boolean sendMessage(NoticeStore.Notice notice, MessageType source, int userId) throws Exception {
        Set<String> users = Collections.singleton(String.valueOf(userId));
        String category = notice.delivery.messageTypeId;
        Map<WeaMessageTypeConfig, List<String>> configured =
                new ConfigManager().defaultRuleCheckConfig(source, users, category, null);
        for (Map.Entry<WeaMessageTypeConfig, List<String>> entry : configured.entrySet()) {
            if (!category.equals(entry.getKey().getId()) || !entry.getValue().contains(String.valueOf(userId))) { continue; }
            String link = link(notice);
            MessageBean message = Util_Message.createMessage(source, new HashSet<>(users), notice.title, notice.summary,
                    link, link);
            message.setMessageConfig(entry.getKey());
            message.setCreater(1);
            message.setTargetId(String.valueOf(notice.id));
            return Util_Message.sendAndpublishMessage(message);
        }
        // 原生消息中心会根据用户设置屏蔽类别。
        return true;
    }

    static boolean sendEmail(NoticeStore.Notice notice, int userId, String baseUrl) {
        Element body = Jsoup.parseBodyFragment("").body();
        if (!notice.summary.isEmpty()) { body.appendElement("p").text(notice.summary); }
        Element open = body.appendElement("p");
        if (baseUrl.isEmpty()) { open.text("请登录 OA，在历史通知中查看详情。"); }
        else { open.appendElement("a").attr("href", baseUrl + link(notice)).text("查看通知详情"); }
        return new EmailWorkRunnable(String.valueOf(userId), "", "", notice.title, body.html(), true)
                .emailCommonRemind();
    }

    static String emailBaseUrl() {
        return normalizeOaUrl(oaOuterUrl());
    }

    private static String oaOuterUrl() {
        try {
            // 优先使用新版 OA API；旧版 Ecology SDK 未提供这个类或方法。
            Class<?> type = Class.forName("weaver.systeminfo.SystemComInfo");
            return (String) type.getMethod("getOAUrl").invoke(type.getConstructor().newInstance());
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            return new SystemComInfo().getOaaddress();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法读取 OA 外网地址", e);
        }
    }

    static String normalizeOaUrl(String address) {
        try {
            URI uri = URI.create(clean(address));
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null) {
                return uri.toASCIIString().replaceFirst("/+$", "");
            }
        } catch (IllegalArgumentException ignored) {
            // OA 未配置有效 HTTPS 地址时，邮件正文保留登录后查看的文字提示。
        }
        return "";
    }

    private static String link(NoticeStore.Notice notice) {
        return "/oaones/messagesend/noticePopup.jsp?mode=history&id=" + notice.id;
    }
}
