package com.customization.oaones.messagesend;

import weaver.general.BaseBean;
import weaver.hrm.HrmUserVarify;
import weaver.hrm.User;
import weaver.security.util.SecurityMethodUtil;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class NoticeSupport {
    static final int MAX_TARGETS = 100;
    static final int MAX_READ_BATCH = 30;
    static final int NOTICE_PAGE_SIZE = 10;
    private static final String SESSION_STATE = NoticeSupport.class.getName() + ".session.";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");

    private NoticeSupport() {}

    static final class Failure extends RuntimeException {
        final int status;
        final String code;

        Failure(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    static Failure bad(String message) { return new Failure(400, "INVALID_INPUT", message); }
    static Failure denied() { return new Failure(403, "FORBIDDEN", "没有操作权限"); }
    static Failure missing() { return new Failure(404, "NOT_AVAILABLE", "通知不存在或当前不可访问"); }
    static Failure conflict() { return new Failure(409, "VERSION_CONFLICT", "通知已更新，请重新加载后再保存"); }

    public static User user(HttpServletRequest request, HttpServletResponse response) {
        User user = HrmUserVarify.getUser(request, response);
        return user != null && user.getUID() > 0 && "1".equals(user.getLogintype()) ? user : null;
    }

    static String property(String name) {
        return clean(new BaseBean().getPropValue("oaones.messagesend", name));
    }

    public static String allNoticesUrl(String contextPath) {
        String configured = property("all.notices.url");
        String link = configuredAllNoticesUrl(configured);
        return link == null ? contextPath + "/oaones/messagesend/noticePopup.jsp?mode=history" : link;
    }

    static String configuredAllNoticesUrl(String configured) {
        try {
            URI uri = URI.create(configured);
            if (configured.startsWith("/") && !configured.startsWith("//") && uri.getRawAuthority() == null) {
                return uri.toASCIIString();
            }
            if (("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null) {
                return uri.toASCIIString();
            }
        } catch (IllegalArgumentException ignored) {
            // 配置无效时回退到模块自带的历史页面。
        }
        return null;
    }

    static ZoneId zone() {
        String value = property("business.timezone");
        return ZoneId.of(value.isEmpty() ? "Asia/Shanghai" : value);
    }

    static long now() { return Instant.now().getEpochSecond(); }

    static long time(String value, ZoneId zone) {
        try {
            LocalDateTime local = LocalDateTime.parse(value);
            if (local.getYear() < 1 || local.getYear() > 9999 || local.getNano() != 0
                    || zone.getRules().getValidOffsets(local).size() != 1) {
                throw bad("请输入有效且明确的业务时区日期时间");
            }
            return local.atZone(zone).toEpochSecond();
        } catch (DateTimeParseException e) {
            throw bad("请输入有效的生效和失效时间");
        }
    }

    static String time(long seconds, ZoneId zone) {
        return LOCAL_TIME.format(Instant.ofEpochSecond(seconds).atZone(zone));
    }

    static String clean(String value) { return value == null ? "" : value.trim(); }

    static String input(HttpServletRequest request, String name, int max) {
        String value = request.getParameter(name);
        if (value == null) { return ""; }
        if (value.length() > max) { throw bad("字段 " + name + " 超出允许长度"); }
        return value;
    }

    static long number(String value, long minimum, long maximum, String field) {
        try {
            if (value == null || !value.matches("[0-9]{1,19}")) { throw new NumberFormatException(); }
            long number = Long.parseLong(value);
            if (number >= minimum && number <= maximum) { return number; }
        } catch (NumberFormatException ignored) {
            // 统一返回字段错误。
        }
        throw bad(field + " 无效");
    }

    static long id(HttpServletRequest request) {
        return number(request.getParameter("id"), 1, Long.MAX_VALUE, "通知 ID");
    }

    static Set<Long> ids(String value, int limit, long maximum, String field) {
        Set<Long> ids = new LinkedHashSet<>();
        if (clean(value).isEmpty()) { return ids; }
        String[] parts = value.split(",", -1);
        if (parts.length > limit) { throw bad(field + " 数量超出上限"); }
        for (String part : parts) { ids.add(number(clean(part), 1, maximum, field)); }
        return ids;
    }

    static String keyword(HttpServletRequest request) {
        return clean(input(request, "keyword", 100));
    }

    static String like(String keyword) {
        return "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_")
                .replace("[", "![") + "%";
    }

    static int type(HttpServletRequest request, boolean required) {
        String value = input(request, "type", 11);
        if (!required && clean(value).isEmpty()) { return 0; }
        return (int) number(value, 1, Integer.MAX_VALUE, "通知类型");
    }

    static int noticePage(String value) {
        return (int) number(value, 1, Integer.MAX_VALUE, "通知页码");
    }

    static long noticePageCount(long total) {
        return total / NOTICE_PAGE_SIZE + (total % NOTICE_PAGE_SIZE == 0 ? 0 : 1);
    }

    static Map<String, Object> noticePage(List<Map<String, Object>> items, int requested, long total) {
        long pages = noticePageCount(total);
        return data("items", items, "page", Math.min(requested, pages),
                "totalPages", pages, "pageSize", NOTICE_PAGE_SIZE);
    }

    static int pageSize(HttpServletRequest request) {
        String value = request.getParameter("pageSize");
        return value == null ? 15 : (int) number(value, 1, 30, "每页条数");
    }

    static Map<String, Object> data(Object... entries) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put((String) entries[i], entries[i + 1]);
        }
        return map;
    }

    static String sessionKey(HttpServletRequest request, User user) {
        HttpSession session = request.getSession(false);
        if (session == null) { throw new Failure(401, "LOGIN_REQUIRED", "请重新登录 OA"); }
        synchronized (session) {
            String login = user.getUID() + ":" + user.getLogintype() + ":" + session.getAttribute("logmessage");
            String key = (String) session.getAttribute(SESSION_STATE + "key");
            if (!login.equals(session.getAttribute(SESSION_STATE + "login")) || key == null) {
                byte[] random = new byte[32];
                RANDOM.nextBytes(random);
                key = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
                session.setAttribute(SESSION_STATE + "login", login);
                session.setAttribute(SESSION_STATE + "key", key);
            }
            return key;
        }
    }

    static Map<String, Object> sessionData(HttpServletRequest request, User user) {
        String key = sessionKey(request, user);
        return data("sessionMarker", sign(key, "portal"), "csrf", sign(key, "write"),
                "oaCsrfName", SecurityMethodUtil.getCsrfTokenKey(), "oaCsrf", SecurityMethodUtil.createCsrfToken());
    }

    static void verifySession(HttpServletRequest request, User user) {
        String marker = request.getHeader("X-Notice-Session");
        if (marker != null && !same(sign(sessionKey(request, user), "portal"), marker)) {
            throw new Failure(401, "SESSION_CHANGED", "登录账号已变化，请重新打开通知页面");
        }
    }

    static void verifyWrite(HttpServletRequest request, User user) {
        if (!"POST".equals(request.getMethod())) {
            throw new Failure(405, "METHOD_NOT_ALLOWED", "请使用 POST 请求");
        }
        String contentType = clean(request.getContentType()).toLowerCase(java.util.Locale.ROOT);
        String oaToken = request.getParameter(SecurityMethodUtil.getCsrfTokenKey());
        if (!contentType.startsWith("application/x-www-form-urlencoded")
                || !"XMLHttpRequest".equals(request.getHeader("X-Requested-With"))
                || !same(sign(sessionKey(request, user), "write"), request.getHeader("X-Notice-CSRF"))
                || clean(oaToken).isEmpty() || !SecurityMethodUtil.isCsrfTokenValid(request, false)) {
            throw new Failure(403, "CSRF_REJECTED", "页面验证已失效，请重试");
        }
    }

    static boolean same(String expected, String actual) {
        return actual != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    static String sign(String key, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getUrlDecoder().decode(key), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static final class Cursor {
        final long time;
        final long id;

        Cursor(long time, long id) {
            this.time = time;
            this.id = id;
        }

        String token(String key, String filter) {
            String position = time + "." + id;
            return position + "." + sign(key, position + "\n" + filter);
        }

        static Cursor parse(String token, String key, String filter) {
            if (token.isEmpty()) { return null; }
            int separator = token.lastIndexOf('.');
            if (separator < 0 || !same(sign(key, token.substring(0, separator) + "\n" + filter),
                    token.substring(separator + 1))) { throw bad("分页位置已失效，请重新查询"); }
            String[] parts = token.substring(0, separator).split("\\.", -1);
            if (parts.length != 2) { throw bad("分页位置无效"); }
            try {
                return new Cursor(Long.parseLong(parts[0]), number(parts[1], 1, Long.MAX_VALUE, "分页 ID"));
            } catch (NumberFormatException e) {
                throw bad("分页时间无效");
            }
        }
    }
}
