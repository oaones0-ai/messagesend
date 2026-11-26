package com.customization.oaones.messagesend;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Entities;

import java.lang.reflect.Method;

final class NoticeHtml {
    private static final Method CLEAN;
    private static final Method NAMED_ENTITY;
    private static final Object MARKDOWN;
    private static final Object FORMATTING;

    static {
        try {
            // Ecology 节点的 jsoup 版本不同，使用节点已有的白名单实现。
            Class<?> allowlist = allowlistType();
            CLEAN = Jsoup.class.getMethod("clean", String.class, allowlist);
            NAMED_ENTITY = Entities.class.getMethod(allowlist.getSimpleName().equals("Safelist")
                    ? "getByName" : "getCharacterByName", String.class);
            MARKDOWN = newAllowlist(allowlist, false);
            FORMATTING = newAllowlist(allowlist, true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private NoticeHtml() {}

    private static Class<?> allowlistType() throws ClassNotFoundException {
        ClassLoader loader = Jsoup.class.getClassLoader();
        try {
            return Class.forName("org.jsoup.safety.Safelist", false, loader);
        } catch (ClassNotFoundException e) {
            return Class.forName("org.jsoup.safety.Whitelist", false, loader);
        }
    }

    private static Object newAllowlist(Class<?> type, boolean formatted) throws ReflectiveOperationException {
        Object list = type.getConstructor().newInstance();
        Method tags = type.getMethod("addTags", String[].class);
        Method attributes = type.getMethod("addAttributes", String.class, String[].class);
        Method protocols = type.getMethod("addProtocols", String.class, String.class, String[].class);
        Method enforced = type.getMethod("addEnforcedAttribute", String.class, String.class, String.class);

        tags.invoke(list, (Object) new String[]{"h1", "h2", "h3", "h4", "h5", "h6", "p", "ul", "ol", "li", "blockquote",
                "pre", "code", "strong", "em", "a", "hr", "br", "table", "thead", "tbody", "tr", "th", "td"});
        attributes.invoke(list, "ol", new String[]{"start"});
        attributes.invoke(list, "a", new String[]{"href", "title"});
        attributes.invoke(list, "td", new String[]{"colspan"});
        protocols.invoke(list, "a", "href", new String[]{"http", "https", "mailto"});
        enforced.invoke(list, "a", "target", "_blank");
        enforced.invoke(list, "a", "rel", "noopener noreferrer");

        if (formatted) {
            tags.invoke(list, (Object) new String[]{"b", "i", "u", "s", "del", "div", "span", "sub", "sup", "tfoot", "caption"});
            attributes.invoke(list, "th", new String[]{"colspan", "rowspan"});
            attributes.invoke(list, "td", new String[]{"rowspan"});
        }
        return list;
    }

    static String clean(String html, boolean formatted) {
        try {
            return (String) CLEAN.invoke(null, html, formatted ? FORMATTING : MARKDOWN);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("通知正文无法清理", e);
        }
    }

    static String namedEntity(String entity) {
        try {
            Object value = NAMED_ENTITY.invoke(null, entity);
            return value == null || value.equals("") ? "&" + entity + ";" : value.toString();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("通知正文字符实体无法解析", e);
        }
    }
}
