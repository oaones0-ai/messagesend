package com.customization.oaones.messagesend;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Entities;

import java.lang.reflect.Method;
import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class NoticeHtml {
    private static final Method CLEAN;
    private static final Method NAMED_ENTITY;
    private static final Object MARKDOWN;
    private static final Object FORMATTING;
    private static final String CONTEXT_PATH = "((?:/[A-Za-z0-9_-][A-Za-z0-9_.~-]*)*)";
    private static final String ID = "([1-9][0-9]{0,9})";
    private static final String FILE_DOWNLOAD_PATH = "/weaver/weaver.file.FileDownload";
    private static final String DOCUMENT_PATH = "/docs/docs/DocDsp.jsp";
    private static final String IMAGE_REFERENCE = "data-notice-image";
    private static final Pattern IMAGE_DIMENSION = Pattern.compile("[1-9][0-9]{0,3}");
    private static final Pattern IMAGE_ALIGNMENT = Pattern.compile("left|center|right");
    private static final Pattern ATTACHMENT_URL = Pattern.compile(CONTEXT_PATH + Pattern.quote(FILE_DOWNLOAD_PATH)
            + "\\?fileid=" + ID + "&docid=" + ID + "(&download=1)?");
    private static final Pattern DOCUMENT_URL = Pattern.compile(CONTEXT_PATH + Pattern.quote(DOCUMENT_PATH) + "\\?id=" + ID);
    private static final Pattern IMAGE_REFERENCE_VALUE = Pattern.compile(CONTEXT_PATH + "/" + ID + "/" + ID);

    static {
        try {
            // Ecology 节点的 jsoup 版本不同，使用节点已有的白名单实现。
            Class<?> allowlist = allowlistType();
            Class<?> cleaner = Class.forName("org.jsoup.safety.Cleaner", false, Jsoup.class.getClassLoader());
            CLEAN = cleaner.getMethod("clean", Document.class);
            NAMED_ENTITY = Entities.class.getMethod(allowlist.getSimpleName().equals("Safelist")
                    ? "getByName" : "getCharacterByName", String.class);
            MARKDOWN = cleaner.getConstructor(allowlist).newInstance(newAllowlist(allowlist, false));
            FORMATTING = cleaner.getConstructor(allowlist).newInstance(newAllowlist(allowlist, true));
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
        Method enforced = type.getMethod("addEnforcedAttribute", String.class, String.class, String.class);

        tags.invoke(list, (Object) new String[]{"h1", "h2", "h3", "h4", "h5", "h6", "p", "ul", "ol", "li", "blockquote",
                "pre", "code", "strong", "em", "a", "img", "hr", "br", "table", "thead", "tbody", "tr", "th", "td"});
        attributes.invoke(list, "ol", new String[]{"start"});
        attributes.invoke(list, "a", new String[]{"href", "title"});
        attributes.invoke(list, "img", new String[]{"src", "alt", "title", IMAGE_REFERENCE});
        attributes.invoke(list, "td", new String[]{"colspan"});
        enforced.invoke(list, "a", "target", "_blank");
        enforced.invoke(list, "a", "rel", "noopener noreferrer");

        if (formatted) {
            tags.invoke(list, (Object) new String[]{"b", "i", "u", "s", "del", "div", "span", "sub", "sup", "tfoot", "caption"});
            attributes.invoke(list, "th", new String[]{"colspan", "rowspan"});
            attributes.invoke(list, "td", new String[]{"rowspan"});
            attributes.invoke(list, "img", new String[]{"width", "height", "data-notice-align"});
        }
        return list;
    }

    static String clean(String html, boolean formatted) {
        return clean(html, formatted, false);
    }

    static String editorHtml(String html) {
        return clean(html, true, true);
    }

    private static String clean(String html, boolean formatted, boolean editor) {
        try {
            Document document = (Document) CLEAN.invoke(formatted ? FORMATTING : MARKDOWN, Jsoup.parseBodyFragment(html));
            for (Element link : document.select("a[href]")) {
                String url = link.attr("href");
                Matcher attachment = ATTACHMENT_URL.matcher(url);
                if (url.length() <= 1024 && attachment.matches() && attachment.group(4) != null) {
                    // 兼容既有通知中的旧下载链接，不改历史数据。
                    link.attr("href", attachment.group(1) + DOCUMENT_PATH + "?id=" + attachment.group(3));
                } else if (!allowedLink(url)) {
                    link.removeAttr("href");
                }
            }
            for (Element image : document.select("img")) {
                if (!restoreImageSource(image, editor)) {
                    image.remove();
                    continue;
                }
                String width = image.attr("width");
                String height = image.attr("height");
                if (!allowedImageDimension(width)) { image.removeAttr("width"); }
                if (allowedImageDimension(width) && allowedImageDimension(height)) {
                    // 由校验过的数值生成比例，窄屏缩小图片时仍保留用户设置的宽高比例。
                    image.attr("style", "aspect-ratio: " + width + " / " + height);
                } else {
                    image.removeAttr("height");
                }
                if (!IMAGE_ALIGNMENT.matcher(image.attr("data-notice-align")).matches()) {
                    image.removeAttr("data-notice-align");
                }
            }
            return document.body().html();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("通知正文无法清理", e);
        }
    }

    private static boolean allowedImageDimension(String value) {
        return IMAGE_DIMENSION.matcher(value).matches() && Integer.parseInt(value) <= 4096;
    }

    private static boolean restoreImageSource(Element image, boolean editor) {
        String url = image.attr("src");
        Matcher attachment = ATTACHMENT_URL.matcher(url);
        if (url.length() <= 1024 && attachment.matches() && attachment.group(4) == null) {
            if (editor) {
                image.attr(IMAGE_REFERENCE, attachment.group(1) + "/" + attachment.group(2) + "/" + attachment.group(3));
            } else {
                image.removeAttr(IMAGE_REFERENCE);
            }
            return true;
        }
        // Ecology 会在响应中签名 FileDownload 地址。草稿回显后再次保存时，
        // 用稳定的附件标识重建站内地址，不持久化任何会话相关的签名。
        String reference = image.attr(IMAGE_REFERENCE);
        Matcher parts = IMAGE_REFERENCE_VALUE.matcher(reference);
        if (reference.length() > 1024 || !parts.matches()) { return false; }
        String source = parts.group(1) + FILE_DOWNLOAD_PATH + "?fileid=" + parts.group(2) + "&docid=" + parts.group(3);
        if (source.length() > 1024) { return false; }
        image.attr("src", source);
        if (!editor) { image.removeAttr(IMAGE_REFERENCE); }
        return true;
    }

    static boolean allowedImage(String url) {
        Matcher attachment = ATTACHMENT_URL.matcher(url);
        return url.length() <= 1024 && attachment.matches() && attachment.group(4) == null;
    }

    static boolean allowedLink(String url) {
        if (url.length() <= 1024 && (ATTACHMENT_URL.matcher(url).matches() || DOCUMENT_URL.matcher(url).matches())) {
            return true;
        }
        try {
            String scheme = URI.create(url).getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) || "mailto".equalsIgnoreCase(scheme);
        } catch (IllegalArgumentException invalid) {
            return false;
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
