package com.customization.oaones.messagesend;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import weaver.hrm.User;

import javax.servlet.http.HttpServletRequest;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.customization.oaones.messagesend.NoticeDelivery.ReportChannel.*;
import static com.customization.oaones.messagesend.NoticeRangeUtil.PopupViewFilter.*;
import static com.customization.oaones.messagesend.NoticeSupport.*;

public final class NoticeSmokeTest {
    public static void main(String[] arguments) {
        try {
            runChecks(arguments);
        } catch (Throwable error) {
            error.printStackTrace(System.err);
            System.exit(1);
        }
        // OA SDK 会保留后台线程，独立冒烟进程须主动退出。
        System.exit(0);
    }

    private static void runChecks(String[] arguments) throws Exception {
        checkSystemAdministrator();
        checkTimeCursorAndMarkdown();
        checkAttachmentRendering();
        checkNoticeTypeInput();
        checkPublicationFilterInput();
        checkPageScopeInput();
        if (arguments.length == 1 && "--no-db".equals(arguments[0])) {
            System.out.println("Notice time, cursor and rendering checks passed");
            return;
        }
        if (arguments.length == 0) {
            for (Dialect dialect : Dialect.values()) {
                String mode = dialect == Dialect.SQLSERVER ? "MSSQLServer" : dialect.name();
                try (Connection db = DriverManager.getConnection("jdbc:h2:mem:notice" + mode + ";MODE=" + mode, "sa", "")) {
                    checkDatabase(db, dialect);
                }
            }
        } else {
            if (arguments.length != 2) { throw new IllegalArgumentException("参数为隔离测试 JDBC URL 和用户名"); }
            try (Connection db = DriverManager.getConnection(arguments[0], arguments[1],
                    System.getenv("NOTICE_TEST_DB_PASSWORD"))) {
                checkDatabase(db, Dialect.from(db.getMetaData().getDatabaseProductName()));
            }
        }
        System.out.println("Notice smoke tests passed");
    }

    private static void checkSystemAdministrator() throws Exception {
        User user = new User();
        user.setUid(1);
        user.setLoginid("sysadmin");
        user.setLogintype("1");
        check(NoticeAdminAction.canOpen(user), "sysadmin 无需角色配置即可打开维护页");
        check(NoticeRecipientScope.forUser(user) == NoticeRecipientScope.ALL, "sysadmin 可以选择所有人员");
        user.setLogintype("2");
        check(!NoticeRangeUtil.isSystemAdministrator(user), "外部账号不能使用 sysadmin 权限");
        user.setLogintype("1");
        user.setLoginid("ordinary");
        check(!NoticeRangeUtil.isSystemAdministrator(user), "同 ID 的普通账号不能使用 sysadmin 权限");
    }

    private static void checkTimeCursorAndMarkdown() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long midnight = time("2026-11-25T00:00", zone);
        check(NoticeAdminAction.expiration("", midnight, zone) == null, "留空即永久有效");
        check(NoticeAdminAction.expiration("2026-11-25T00:00:00", midnight, zone) == midnight, "允许同一时刻失效");
        expectFailure(400, () -> NoticeAdminAction.expiration("2026-11-24T23:59:59", midnight, zone));
        check("/notice/all?a=1&b=2".equals(NoticeSupport.configuredAllNoticesUrl("/notice/all?a=1&b=2"))
                && "https://oa.example.test/all".equals(NoticeSupport.configuredAllNoticesUrl("https://oa.example.test/all"))
                && NoticeSupport.configuredAllNoticesUrl("//external.test") == null
                && NoticeSupport.configuredAllNoticesUrl("javascript:ignored") == null, "查看所有通知的链接校验");
        check("https://oa.example.test/ecology".equals(NoticeDelivery.normalizeOaUrl(" https://oa.example.test/ecology/ "))
                && NoticeDelivery.normalizeOaUrl(null).isEmpty()
                && NoticeDelivery.normalizeOaUrl("http://oa.example.test").isEmpty()
                && NoticeDelivery.normalizeOaUrl("https://user@oa.example.test").isEmpty()
                && NoticeDelivery.normalizeOaUrl("https://oa.example.test?redirect=1").isEmpty(),
                "OA 邮件网址仅使用有效的 HTTPS 入口并保留部署上下文");
        check(time(0L, zone).equals("1970-01-01T08:00:00"), "业务时区显示");
        check(time("2026-11-23T17:00", zone) == time("2026-11-23T09:00", ZoneId.of("UTC")), "UTC 持久化");
        expectFailure(400, () -> time("2026-11-01T01:30:00", ZoneId.of("America/New_York")));
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
        String token = new Cursor(100, 5).token(key, "用户及筛选条件");
        check(Cursor.parse(token, key, "用户及筛选条件").id == 5, "游标签名");
        check(Cursor.parse(new Cursor(-1, 5).token(key, "历史"), key, "历史").time == -1, "早期日期游标");
        expectFailure(400, () -> Cursor.parse(token, key, "不同条件"));
        check(noticePage("2") == 2 && noticePageCount(0) == 0 && noticePageCount(10) == 1
                && noticePageCount(11) == 2, "通知固定每页 10 条");
        expectFailure(400, () -> noticePage("0"));
        String html = NoticeMarkdown.render("# 标题\n\n- **加粗**\n\n```\n代码\n```\n\n"
                + "[帮助](https://example.com) [不安全链接](javascript:ignored)\n\n"
                + "<div onclick='ignored'>文本</div>\n\n| 名称 | 值 |\n| --- | --- |\n| A | B |");
        check(html.contains("<h1>标题</h1>") && html.contains("<li>") && html.contains("<pre><code>")
                && html.contains("<table>") && html.contains("href=\"https://example.com\""), "Markdown 渲染");
        check(!html.contains("href=\"javascript:") && !html.contains("<div") && !html.contains(" onclick=\""),
                "Markdown HTML 与协议过滤");
        html = NoticeMarkdown.render("二级标题\n---\n\n> 引用\n>\n> 3. 第三项\n>    - 子项\n\n"
                + "~~~java\r\n<a>&\r\n~~~\r\n\n行内 `<a>&`、*斜体*、**粗体和 *斜体***\n"
                + "换行  \n下一行\n\n\\*文本\\* 和 &lt;script&gt;\n\n"
                + "[链接](https://example.com/a_(b) \"说明\") <mailto:notice@example.com>\n\n"
                + "| 一 | 二 | 三 |\n| :--- | ---: | --- |\n| A\\|B |");
        check(html.contains("<h2>二级标题</h2>") && html.contains("<blockquote>") && html.contains("<ol start=\"3\">")
                && html.contains("<ul>") && html.contains("<li>子项"), "Markdown 标题、引用及嵌套列表");
        check(html.contains("<pre><code>&lt;a&gt;&amp;") && html.contains("<code>&lt;a&gt;&amp;</code>")
                && html.contains("<strong>粗体和 <em>斜体</em></strong>") && html.contains("<br")
                && html.contains("*文本*") && html.contains("&lt;script&gt;"), "Markdown 行内格式和文本转义");
        check(html.contains("href=\"https://example.com/a_(b)\"") && html.contains("title=\"说明\"")
                && html.contains("href=\"mailto:notice@example.com\"") && html.contains("rel=\"noopener noreferrer\"")
                && html.contains("<td>A|B</td>") && html.contains("colspan=\"2\""), "Markdown 链接与表格");
        html = NoticeMarkdown.render("[链接](java&#x73;cript:ignored) ![图](https://example.com/image.png)");
        check(!html.contains(" href=") && !html.contains("<img"), "Markdown 编码协议和图片过滤");
        String attachment = "/ecology/weaver/weaver.file.FileDownload?fileid=123&docid=456";
        String escapedAttachment = attachment.replace("&", "&amp;");
        html = NoticeMarkdown.render("![示意\\[图\\]](" + attachment + ") [附件](" + attachment + "&download=1)");
        check(html.contains("src=\"" + escapedAttachment + "\"") && html.contains("alt=\"示意[图]\"")
                && html.contains("href=\"/ecology/docs/docs/DocDsp.jsp?id=456\""), "Markdown 泛微图片和旧附件预览链接");
        char[] nesting = new char[160];
        Arrays.fill(nesting, '>');
        expectFailure(400, () -> NoticeMarkdown.render(new String(nesting)));
        char[] longRule = new char[NoticeMarkdown.MAX_LENGTH];
        Arrays.fill(longRule, '-');
        check(NoticeMarkdown.render(new String(longRule)).contains("<hr"), "Markdown 长分隔线");
        expectFailure(400, () -> NoticeMarkdown.render(new String(longRule) + "-"));
        for (NoticeBody format : Arrays.asList(NoticeBody.HTML, NoticeBody.RICH_TEXT)) {
            html = format.render("<div onclick='x()'><u>下划线</u><b>加粗</b>"
                    + "<a href='jav&#x61;script:ignored'>链接</a><iframe src='https://example.com'></iframe></div>");
            check(html.contains("<u>下划线</u>") && html.contains("<b>加粗</b>")
                    && !html.contains("onclick") && !html.contains("href=") && !html.contains("<iframe"), "HTML 白名单");
            html = format.render("<img src='" + escapedAttachment + "' onerror='x()'>"
                    + "<img src='//example.com/image.png'><img src='data:image/png;base64,abc'>"
                    + "<img src='/../weaver/weaver.file.FileDownload?fileid=123&amp;docid=456'>"
                    + "<a href='" + escapedAttachment + "&amp;download=1'>附件</a><a href='/login.jsp'>链接</a>");
            check(html.contains("src=\"" + escapedAttachment + "\"")
                    && html.contains("href=\"/ecology/docs/docs/DocDsp.jsp?id=456\"")
                    && !html.contains("onerror") && !html.contains("example.com") && !html.contains("data:")
                    && !html.contains("/../") && !html.contains("href=\"/login.jsp\""), "HTML 泛微附件白名单");
            html = format.render("<img src='" + escapedAttachment + "' width='320' data-notice-align='center' style='opacity:0'>"
                    + "<img src='" + escapedAttachment + "' width='4097' data-notice-align='top'>"
                    + "<img src='" + escapedAttachment + "' width='50%' data-notice-align='right'>");
            check(html.contains("width=\"320\"") && html.contains("data-notice-align=\"center\"")
                    && html.contains("data-notice-align=\"right\"") && !html.contains("width=\"4097\"")
                    && !html.contains("50%") && !html.contains("=\"top\"") && !html.contains("style="), "图片宽度和位置白名单");
            check(Jsoup.parseBodyFragment(format.render(html)).select("img").outerHtml().equals(
                    Jsoup.parseBodyFragment(html).select("img").outerHtml()), "图片宽度和位置在重复渲染后保留");
            html = format.render("<img src='" + escapedAttachment + "' width='320' height='180' style='opacity:0'>"
                    + "<img src='" + escapedAttachment + "' width='200' height='4097'>"
                    + "<img src='" + escapedAttachment + "' width='50%' height='100'>");
            check(html.contains("width=\"320\"") && html.contains("height=\"180\"")
                    && html.contains("style=\"aspect-ratio: 320 / 180\"") && !html.contains("opacity")
                    && !html.contains("height=\"4097\"") && !html.contains("height=\"100\""), "独立宽高只生成经校验的图片比例");
            check(Jsoup.parseBodyFragment(format.render(html)).select("img").outerHtml().equals(
                    Jsoup.parseBodyFragment(html).select("img").outerHtml()), "独立宽高在重复渲染后保留");
        }
        expectFailure(400, () -> NoticeBody.input("text"));
        NoticeReminder day = NoticeReminder.input(request(data("reminderMode", "repeat", "repeatUnit", "day", "repeatEvery", "2")));
        check(!day.due(100, 172899, 200L) && day.due(100, 172900, 200L), "两天循环的周期边界");
        NoticeReminder hour = NoticeReminder.input(request(data("reminderMode", "repeat", "repeatUnit", "hour", "repeatEvery", "2")));
        check(!hour.due(100, 7299, 200L) && hour.due(100, 7300, 200L), "两小时循环的周期边界");
        expectFailure(400, () -> NoticeReminder.input(request(data("reminderMode", "repeat",
                "repeatUnit", "day", "repeatEvery", "366"))));
        expectFailure(400, () -> NoticeReminder.input(request(data("reminderMode", "repeat",
                "repeatUnit", "hour", "repeatEvery", "8761"))));
        expectFailure(400, () -> NoticeReminder.input(request(data("reminderMode", "repeat",
                "repeatUnit", "minute", "repeatEvery", "60"))));
    }

    private static void checkAttachmentRendering() {
        for (String context : Arrays.asList("", "/ecology")) {
            String source = context + "/weaver/weaver.file.FileDownload?fileid=123&docid=456";
            String view = context + "/docs/docs/DocDsp.jsp?id=456";
            String image = "<img src='" + source.replace("&", "&amp;") + "' width='320' height='180'>";
            String draft = NoticeBody.RICH_TEXT.render(image);
            String editor = NoticeHtml.editorHtml(draft);
            check(!draft.contains("data-notice-image") && Jsoup.parseBodyFragment(editor).select("img").first()
                    .attr("data-notice-image").equals(context + "/123/456"), "仅管理端编辑正文携带稳定的图片标识");
            // Ecology 的响应过滤器会改写 fileid；编辑器随后将该 HTML 原样提交。
            String reopened = editor.replace("fileid=123", "fileid=ab20f308b0fe2457e44137caeffe21e9d");
            check(NoticeBody.RICH_TEXT.render(reopened).equals(draft), "富文本草稿回显后再次保存，保留图片与宽高");
            String invalid = "<img data-notice-image='/../123/456' src='https://example.com/image.png'>"
                    + "<img data-notice-image='" + context + "/123/456' src='https://example.com/image.png' onerror='x()'>";
            Elements safe = Jsoup.parseBodyFragment(NoticeBody.RICH_TEXT.render(invalid)).select("img");
            check(safe.size() == 1 && source.equals(safe.first().attr("src")) && !safe.first().hasAttr("onerror")
                            && !safe.first().hasAttr("data-notice-image"),
                    "图片标识只能恢复合法的站内图片地址");
            for (NoticeBody format : NoticeBody.values()) {
                String links = format == NoticeBody.MARKDOWN
                        ? "[新附件](" + view + ") [旧附件](" + source + "&download=1)"
                        : "<a href='" + view + "'>新附件</a><a href='" + source.replace("&", "&amp;")
                        + "&amp;download=1' target='_self'>旧附件</a>";
                Elements rendered = Jsoup.parseBodyFragment(format.render(links)).select("a");
                check(rendered.size() == 2, "附件预览保留新旧两个链接");
                for (Element link : rendered) {
                    check(view.equals(link.attr("href")) && "_blank".equals(link.attr("target"))
                            && "noopener noreferrer".equals(link.attr("rel")), "新旧附件均在新窗口打开泛微文档页");
                }
            }
            check(!NoticeHtml.allowedLink(context + "/docs/docs/DocDsp.jsp?id=1&extra=2")
                    && !NoticeHtml.allowedImage(view), "文档预览仅接受合法文档 ID 且不是图片源");
        }
    }

    private static void checkNoticeTypeInput() {
        check(type(request(data()), false) == 0 && type(request(data("type", "1")), true) == 1
                && type(request(data("type", "4")), true) == 4
                && type(request(data("type", "2147483647")), true) == Integer.MAX_VALUE,
                "留空代表全部类型，自定义类型支持完整 OA 选项 ID 范围");
        for (String value : Arrays.asList("", "0", "-1", "-40001", "2147483648", "1a")) {
            expectFailure(400, () -> type(request(data("type", value)), true));
        }
    }

    private static void checkPublicationFilterInput() {
        ZoneId zone = ZoneId.of("America/New_York");
        NoticeStore.PublicationFilter filter = NoticeAdminAction.publicationFilter(request(data(
                "status", "paused", "publishedFrom", "2026-11-01", "publishedTo", "2026-11-01")), zone);
        check(filter.status == NoticeStore.Publication.PAUSED.code && filter.before - filter.from == 25 * 3600,
                "同一天范围按业务时区覆盖完整自然日（含夏令时切换）");
        for (Map<String, Object> invalid : Arrays.asList(data("status", "unknown"),
                data("publishedFrom", "2026-02-29"), data("publishedFrom", "0000-01-01"),
                data("publishedFrom", "2026-11-02", "publishedTo", "2026-11-01"))) {
            expectFailure(400, () -> NoticeAdminAction.publicationFilter(request(invalid), zone));
        }
    }

    private static void checkPageScopeInput() {
        NoticePageScope page = NoticePageScope.input(request(data("pageScope", "page", "reminderMode", "repeat",
                "pagePrefix", "#/main/workflow/listDoing", "repeatUnit", "ignored")), null);
        check(page.repeat && page.matches(new NoticePageScope.Context("/main/workflow/listDoing?type=1", null, null))
                && !page.matches(new NoticePageScope.Context("/other/main/workflow/listDoing", null, null)),
                "指定页面只匹配 # 后的前缀，不读取循环间隔");
        expectFailure(400, () -> NoticePageScope.input(request(data("pageScope", "page", "reminderMode", "once",
                "pagePrefix", "https://example.test/#/main/workflow")), null));
        expectFailure(400, () -> page.validateChannels(request(data("emailEnabled", "1")), true));
        expectFailure(400, () -> page.validateChannels(request(data("messageTypeId", "20")), true));
        expectFailure(400, () -> page.validateChannels(request(data()), false));
        page.validateChannels(request(data("emailEnabled", "0")), true);
    }

    private enum Dialect {
        ORACLE, MYSQL, SQLSERVER;

        static Dialect from(String product) throws SQLException {
            String name = product.toLowerCase(Locale.ROOT);
            if (name.contains("oracle")) { return ORACLE; }
            if (name.contains("mysql") || name.contains("mariadb")) { return MYSQL; }
            if (name.contains("sql server")) { return SQLSERVER; }
            throw new SQLException("通知模块不支持当前数据库产品 " + product);
        }
    }

    private static void checkDatabase(Connection db, Dialect dialect) throws Exception {
        initializeSchema(db, dialect);
        seedDirectory(db);
        SqlSessionFactory factory = mapperFactory(db, dialect);
        String product = db.getMetaData().getDatabaseProductName();
        try (SqlSession session = factory.openSession(db)) {
            NoticeStore store = new NoticeStore(session);
            checkQueries(db, store);
            checkChannels(store);
            checkChannelStatistics(store);
            checkLifecycle(store);
            checkNumberedLists(store);
            checkPublicationSearchAndUnread(store);
            checkNoticeTypes(db, store);
            checkPageScope(db, store, session);
            if ("H2".equals(product)) { checkTransactions(factory); }
        }
        System.out.println(dialect + " standalone initialization and MyBatis checks passed on " + product);
    }

    private static void checkPageScope(Connection db, NoticeStore store, SqlSession session) throws Exception {
        NoticePageScope all = NoticePageScope.input(request(data("pageScope", "workflow", "reminderMode", "repeat",
                "workflowId", "12", "workflowVersion", "all")), store.mapper);
        NoticePageScope pinned = NoticePageScope.input(request(data("pageScope", "workflow", "reminderMode", "once",
                "workflowId", "12", "workflowVersion", "current")), store.mapper);
        List<Map<String, Object>> options = NoticePageScope.options(store.mapper, "");
        check(options.size() == 3 && options.subList(0, 2).stream().allMatch(item ->
                        Integer.valueOf(12).equals(item.get("typeId")) && "财务".equals(item.get("typeName")))
                && options.get(2).get("typeId") == null && "".equals(options.get(2).get("typeName"))
                && options.get(2).get("versionNumber") == null, "选择器保留流程类型、未分类流程和未设置的版本号");
        List<Map<String, Object>> reimbursement = NoticePageScope.options(store.mapper, "报销");
        check(reimbursement.size() == 1 && "12".equals(reimbursement.get(0).get("id"))
                && Integer.valueOf(2).equals(reimbursement.get(0).get("versionNumber"))
                && reimbursement.equals(NoticePageScope.options(store.mapper, "12")), "流程选择按名称或 ID 查询启用版本");
        NoticePageScope.Context saved = NoticePageScope.Context.input(request(data("workflowRequestId", "101",
                "workflowCreateId", "12")), store.mapper);
        NoticePageScope.Context create = NoticePageScope.Context.input(request(data("workflowCreateId", "11")), store.mapper);
        check(!all.matches(saved) && !pinned.matches(saved) && all.matches(create) && pinned.matches(create),
                "已有单据不匹配指定流程，新建表单按流程当前启用版本匹配");
        try (Statement stmt = db.createStatement()) {
            stmt.executeUpdate("update workflow_base set activeversionid=14 where id in (11,12)");
            stmt.executeUpdate("insert into workflow_base values (14,14,'报销','1',12,3)");
        }
        session.clearCache(); // 使用下次请求新建会话时读取到的版本关系。
        NoticePageScope.Context future = NoticePageScope.Context.input(request(data("workflowCreateId", "14")), store.mapper);
        check(all.matches(future) && !pinned.matches(future), "所有版本覆盖流程升级后的版本，当前版本不自动切换");
        check(Integer.valueOf(2).equals(store.mapper.workflow(pinned.workflowId()).versionNumber)
                && Integer.valueOf(3).equals(future.workflow.versionNumber), "编辑已有通知时读取其绑定流程的版本号");

        long when = 10_000_000L;
        NoticeRangeUtil.Range audience = NoticeRangeUtil.Range.input(request(data("allSystem", "1")));
        long repeat = store.save(0, 0, "定向待提醒", "", 1, "正文", when, null, true, audience, 0, 2, when,
                NoticeBody.MARKDOWN, NoticeReminder.ONCE, NoticeDelivery.NONE, all);
        long once = store.save(0, 0, "定向待提醒", "", 1, "正文", when, null, true, audience, 0, 2, when,
                NoticeBody.MARKDOWN, NoticeReminder.ONCE, NoticeDelivery.NONE, pinned);
        for (long id : Arrays.asList(repeat, once)) {
            store.transition(store.find(id, 2), 1, "publish", 2, when);
        }
        UserNoticeAction action = new UserNoticeAction();
        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        NoticeRangeUtil.Subject subject = directory.subject(2);
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Map<String, Object> matchingPopup = requestDetail(action, store, directory, subject, when, zone, repeat,
                "popup", null, "14");
        check(matchingPopup.get("html").toString().contains("正文"), "未保存的新建表单可加载对应流程的弹窗详情");
        expectFailure(404, () -> requestDetail(action, store, directory, subject, when, zone, once, "popup", null, "14"));
        expectFailure(404, () -> requestDetail(action, store, directory, subject, when, zone, repeat, "popup", "102", null));
        check(requestDetail(action, store, directory, subject, when, zone, once, "history", null, null)
                .get("html").toString().contains("正文"), "定向范围不限制用户主动查看历史通知");
        check(store.candidates(2, true, null, when, "定向待提醒", 1, null, 10).isEmpty(),
                "未提交页面上下文时不选出定向弹窗");
        check(store.candidates(2, true, null, false, when, "定向待提醒", 1, null, 10, true, true).size() == 2,
                "按范围查询包含符合时间的单次与循环弹窗");
        for (long id : Arrays.asList(repeat, once)) {
            check(store.markRead(store.find(id, 2), 2, when, true), "定向弹窗成功记录查看");
        }
        List<NoticeStore.Candidate> pending = store.candidates(2, true, true, false, when,
                "定向待提醒", 1, null, 10, true, true);
        check(pending.size() == 1 && pending.get(0).id == repeat && store.find(repeat, 2).pageScope.repeat
                && !store.find(repeat, 2).reminder.recurring(), "定向循环可在下次进入时再显示，单次查看后停止");
        store.save(repeat, store.find(repeat, 2).version, "定向待提醒", "", 1, "正文", when, null, true,
                audience, 0, 2, when, NoticeBody.MARKDOWN, NoticeReminder.ONCE, NoticeDelivery.NONE);
        check(!store.find(repeat, 2).pageScope.scoped(), "切换全系统可清除定向范围和循环标记");
    }

    private static Map<String, Object> requestDetail(UserNoticeAction action, NoticeStore store,
            NoticeRangeUtil.Directory directory, NoticeRangeUtil.Subject subject, long when, ZoneId zone, long id,
            String source, String requestId, String createId) throws Exception {
        return action.detail(request(data("id", String.valueOf(id), "source", source, "workflowRequestId", requestId,
                "workflowCreateId", createId)), store, directory, subject, when, zone);
    }

    private static void checkNoticeTypes(Connection db, NoticeStore store) throws Exception {
        try (Statement stmt = db.createStatement()) {
            stmt.execute("create table mode_selectitempage(id int primary key)");
            stmt.execute("create table mode_selectitempagedetail(id int primary key, mainid int,"
                    + " name varchar(80), disorder decimal(15,2), pid int, statelev int, cancel int)");
            stmt.executeUpdate("insert into mode_selectitempage(id) values (40)");
            stmt.executeUpdate("insert into mode_selectitempage(id) values (41)");
            for (String values : Arrays.asList("(40006,40,'业务通知',20,0,1,0)", "(40001,40,'安全公告',10,0,1,null)",
                    "(40002,40,'停用分类',30,0,1,1)", "(40003,40,'二级选项',5,40006,2,0)",
                    "(40004,41,'其他选择框',5,0,1,0)", "(40005,40,' ',40,0,1,0)")) {
                stmt.executeUpdate("insert into mode_selectitempagedetail values " + values);
            }
        }
        NoticeTypes types = new NoticeTypes(store.mapper, "40", 7);
        List<Map<String, Object>> options = types.options();
        check(types.status().isEmpty() && options.size() == 4
                && options.get(0).equals(data("id", 40001, "name", "安全公告", "active", true))
                && options.get(1).equals(data("id", 40006, "name", "业务通知", "active", true))
                && options.get(2).equals(data("id", 40002, "name", "停用分类", "active", false)),
                "目录仅提供绑定的公共选择框一级选项");
        types.validate(40001);
        types.validate(40006);
        for (int value : new int[]{1, 40002, 40003, 40004, 40005}) {
            expectFailure(400, () -> types.validate(value));
        }
        for (String box : Arrays.asList("", "99", "bad")) {
            NoticeTypes unavailable = new NoticeTypes(store.mapper, box, 7);
            check(unavailable.options().isEmpty() && !unavailable.status().isEmpty(), "绑定不可用时类型目录为空");
            expectFailure(400, () -> unavailable.validate(40001));
        }

        long at = 1800000000L;
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        NoticeRangeUtil.Range target = range("2", "", "", "");
        long other = store.save(0, 0, "公共类型验证", "", 40006, "正文", at, null, true, target, 0, 2, at,
                NoticeBody.MARKDOWN, NoticeReminder.ONCE, NoticeDelivery.NONE);
        long custom = store.save(0, 0, "公共类型验证", "", 40001, "正文", at, null, true, target, 0, 2, at,
                NoticeBody.MARKDOWN, NoticeReminder.ONCE, NoticeDelivery.NONE);
        store.transition(store.find(other, 2), 1, "publish", 2, at);
        store.transition(store.find(custom, 2), 1, "publish", 2, at);
        check(store.find(custom, 2).type == 40001 && store.find(other, 2).type == 40006,
                "空表迁移后的字段可直接保存超过 SMALLINT 范围的选项 ID");
        check(checkPage(NoticeAdminAction.numberedList(store, zone, "公共类型验证", 40001,
                NoticeStore.PublicationFilter.NONE, 1), 1, 1, 1)
                .stream().anyMatch(item -> String.valueOf(custom).equals(((Map<?, ?>) item).get("id"))),
                "设置页按自定义类型筛选");
        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        check(checkPage(UserNoticeAction.numberedHistory(store, directory, directory.subject(2), at, zone,
                "公共类型验证", 40001, false, 1), 1, 1, 1).stream()
                .anyMatch(item -> String.valueOf(custom).equals(((Map<?, ?>) item).get("id"))),
                "员工页按自定义类型筛选");
        try (Statement stmt = db.createStatement()) {
            stmt.executeUpdate("update mode_selectitempagedetail set name='安全升级',cancel=1 where id=40001");
        }
        NoticeTypes changed = new NoticeTypes(store.mapper, "40", 7);
        check(changed.options().get(0).equals(data("id", 40001, "name", "安全升级", "active", false)),
                "重新读取泛微后台的改名和停用结果");
        expectFailure(400, () -> changed.validate(40001));
    }

    private static SqlSessionFactory mapperFactory(Connection db, Dialect dialect) throws Exception {
        Configuration config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        config.setDatabaseId(dialect.name().toLowerCase(Locale.ROOT));
        if ("H2".equals(db.getMetaData().getDatabaseProductName())) {
            UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", db.getMetaData().getURL(), "sa", "");
            config.setEnvironment(new Environment("test", new JdbcTransactionFactory(), dataSource));
        }
        String path = "../../WEB-INF/config/mapper/oaones/messagesend/NoticeMapper.xml";
        try (InputStream source = Files.newInputStream(Paths.get(path))) {
            new XMLMapperBuilder(source, config, path, config.getSqlFragments()).parse();
        }
        return new SqlSessionFactoryBuilder().build(config);
    }

    private static void checkQueries(Connection db, NoticeStore store) throws Exception {
        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        NoticeRangeUtil.Range range = range("2,2", "", "10", "20");
        check(range.encode().equals("2;;10;20"), "范围规范化与去重");
        directory.validate(range, 10, NoticeRecipientScope.ALL);
        check(directory.matches(directory.subject(2), range, 10), "范围并集及分权");
        check(directory.matches(directory.subject(2), range("", "", "10", ""), 10), "下级分部");
        check(directory.matches(directory.subject(2), range("", "", "", "20"), 10), "下级部门");
        check(directory.matches(directory.subject(2), range("", "31", "", ""), 10), "角色分部与安全级别");
        check(!directory.matches(directory.subject(3), range("", "31", "", ""), 0), "角色安全级别不匹配");
        check(!directory.matches(directory.subject(4), range, 10), "范围越界");
        check(directory.subject(5) == null, "过滤停用人员");
        check(directory.resolve(range, 10).equals(new java.util.LinkedHashSet<>(Arrays.asList(2, 3))), "分批解析用户全集");
        expectFailure(403, () -> directory.validate(range("4", "", "", ""), 10, NoticeRecipientScope.ALL));
        expectFailure(400, () -> directory.validate(range("500", "", "", ""), 10, NoticeRecipientScope.ALL));
        List<?> departments = (List<?>) directory.options(NoticeRangeUtil.Kind.DEPARTMENT, 0, 10, 0,
                "开发", NoticeRecipientScope.ALL).get("items");
        check(departments.size() == 1 && ((Map<?, ?>) departments.get(0)).get("organization").equals("总分部 / 子分部"),
                "部门平铺列表显示分部路径，按分部筛选可包含下级分部");
        List<?> people = (List<?>) directory.options(NoticeRangeUtil.Kind.USER, 0, 10, 21,
                "范围", NoticeRecipientScope.ALL).get("items");
        check(people.size() == 1 && ((Map<?, ?>) people.get(0)).get("organization").equals("开发部 / 总分部 / 子分部"),
                "人员列表按分部和部门筛选并显示所属部门、分部");
        checkRecipientPermissions(directory);

        NoticeRangeUtil.Range peopleAndRoles = range("3", "31", "", "");
        directory.validate(peopleAndRoles, 10, NoticeRecipientScope.ALL);
        expectFailure(403, () -> directory.validate(range("4", "31", "", ""), 10, NoticeRecipientScope.ALL));
        check(directory.resolve(peopleAndRoles, 10).equals(new java.util.LinkedHashSet<>(Arrays.asList(2, 3))),
                "并选人员和角色时，分别命中任一范围的员工均可收到通知");
        check(directory.resolve(range("2", "31", "", ""), 10).equals(Collections.singleton(2)),
                "同一员工同时命中人员和角色时只计算一次");

        char[] text = new char[33_000];
        Arrays.fill(text, '更');
        String body = new String(text);
        savePublished(store, 0, 0, "中文 [新增]", "100% 更新", 1, body, 100, 200, true, range, 10, 2, 90);
        savePublished(store, 0, 0, "第二条", "", 2, "正文", 100, 200, false, peopleAndRoles, 10, 2, 90);
        long combinedId = store.adminList(Collections.singleton(10L), "第二条", 2, null, 10).get(0).id;
        check(NoticeRangeUtil.range(store.find(combinedId, 2)).encode().equals("3;31;;"),
                "人员与角色并选后保存并读取两类范围");
        List<NoticeStore.Candidate> items = store.candidates(2, true, 100, "%", 1, null, 10);
        check(items.size() == 1, "生效包含边界且按文本匹配百分号");
        long id = items.get(0).id;
        check(id > 0, "初始化后能用序列或自增主键生成 ID");
        NoticeStore.Notice initial = store.find(id, 2);
        check(initial.popup && initial.delivery.messageTypeId.isEmpty() && !initial.delivery.emailEnabled,
                "首页弹窗可单独启用");
        check(store.candidates(2, true, 200, "", 0, null, 10).isEmpty(), "失效排除边界");
        check(store.candidates(2, true, 99, "", 0, null, 10).isEmpty(), "未生效提醒");
        List<NoticeStore.Candidate> history = store.candidates(2, false, 200, "", 0, null, 1);
        check(history.size() == 1 && history.get(0).id > id, "历史包含过期和关闭的通知，同时间按 ID 倒序");
        List<NoticeStore.Candidate> next = store.candidates(2, false, 200, "", 0, history.get(0).cursor(), 10);
        check(next.size() == 1 && next.get(0).id == id, "游标翻页");
        check(store.adminList(Collections.singleton(99L), "", 0, null, 10).isEmpty(), "管理分权 SQL");
        check(store.adminList(Collections.singleton(10L), "[", 0, null, 10).size() == 1, "搜索方括号");
        Map<Long, NoticeRangeUtil.Snapshot> snapshots = NoticeRangeUtil.snapshots(store, items);
        check(snapshots.get(id).notice.title.equals("中文 [新增]"), "查询候选元数据");
        NoticeStore.Notice notice = store.find(id, 2);
        check(store.body(notice).equals(body), "大文本完整且保留 Unicode");
        check(store.markRead(notice, 2, 110, true) && store.markRead(store.find(id, 2), 2, 120, true), "重复请求幂等");
        try (PreparedStatement statement = db.prepareStatement(
                "select read_at from uf_oaones_messagesend_read where notice_id=? and user_id=?")) {
            statement.setLong(1, id);
            statement.setInt(2, 2);
            try (ResultSet rows = statement.executeQuery()) {
                check(rows.next() && rows.getLong(1) == 110 && !rows.next(), "保留首次阅读时间");
            }
        }
        check(store.candidates(2, true, 130, "", 0, null, 10).isEmpty(), "已读不再提醒");
        check(store.candidates(3, true, 130, "", 0, null, 10).size() == 1, "已读按用户隔离");

        savePublished(store, id, 2, "修改后", "", 1, "正文", 100, 250, true, range, 10, 2, 130);
        expectFailure(409, () -> savePublished(store, id, 1, "过期编辑", "", 1, "正文", 100, 250,
                true, range, 10, 2, 130));
        List<NoticeStore.Candidate> edited = store.candidates(2, false, 200, "", 1, null, 10);
        check(edited.get(0).read && edited.get(0).version == 3 && NoticeRangeUtil.snapshots(store, edited)
                .get(id).notice.title.equals("修改后"), "编辑换版本并保留已读");
        check(store.candidates(2, true, 140, "", 0, null, 10).isEmpty(), "重新启用不影响已读");

        long future = 2_200_000_000L;
        savePublished(store, 0, 0, "null", "刘明的通知", 3, "正文", future, future + 60, true, range, 10, 2, future);
        List<NoticeStore.Notice> futureNotices = store.adminList(Collections.singleton(10L), "null", 3, null, 10);
        check(futureNotices.size() == 1 && futureNotices.get(0).title.equals("null")
                && futureNotices.get(0).effective == future, "保留字符串 null 和超出 32 位范围的时间参数");
        checkDelivery(db, store, directory);
    }

    private static void checkDelivery(Connection db, NoticeStore store, NoticeRangeUtil.Directory directory)
            throws Exception {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long effective = time("2026-11-24T09:00:00", zone);
        long expires = effective + 172800;
        NoticeRangeUtil.Range newEmployees = NoticeRangeUtil.Range.input(request(data("allSystem", "1",
                "newEmployeeScopes", "allSystem", "newEmployeeDays", "30")));
        check(newEmployees.encode().equals("v2;;;;;1;4;30"), "全系统新员工范围编码");
        expectFailure(400, () -> NoticeRangeUtil.Range.input(request(data("users", "2", "departments", "20",
                "newEmployeeScopes", "departments", "newEmployeeDays", "30"))));
        expectFailure(400, () -> NoticeRangeUtil.Range.input(request(data("allSystem", "1", "roles", "31"))));
        expectFailure(400, () -> NoticeRangeUtil.Range.input(request(data("companies", "10",
                "newEmployeeScopes", "departments", "newEmployeeDays", "30"))));
        NoticeRecipientScope limited = new NoticeRecipientScope(Collections.singleton("2"),
                Collections.emptySet(), Collections.emptySet());
        expectFailure(403, () -> directory.validate(newEmployees, 0, limited));
        directory.validate(newEmployees, 0, NoticeRecipientScope.ALL);

        NoticeRangeUtil.Range targets = NoticeRangeUtil.Range.input(request(data(
                "companies", "10,12", "newEmployeeScopes", "companies", "newEmployeeDays", "30")));
        NoticeReminder hour = NoticeReminder.input(request(data("reminderMode", "repeat", "repeatUnit", "hour", "repeatEvery", "1")));
        savePublished(store, 0, 0, "新员工提醒", "", 1, "<u>正文</u>", effective, expires, true, targets, 0, 1, effective,
                NoticeBody.RICH_TEXT, hour);
        long id = store.candidates(2, true, true, effective, "新员工", 0, null, 10).get(0).id;
        check(store.candidates(2, true, false, effective, "新员工", 0, null, 10).isEmpty(), "登录仅查单次通知");
        NoticeStore.Notice notice = store.find(id, 2);
        NoticeRangeUtil.Range stored = NoticeRangeUtil.range(notice);
        check(notice.bodyFormat == NoticeBody.RICH_TEXT && notice.reminder.every() == 1
                && stored.newEmployeeDays == 30, "保存循环、富文本及新员工范围");
        NoticeRangeUtil.HireWindow window = stored.hireWindow(notice, effective, zone);
        check(directory.matches(directory.subject(2), stored, 0, window), "生效前入职的新员工可收取通知");
        check(!directory.matches(directory.subject(3), stored, 0, window)
                && !directory.matches(directory.subject(4), stored, 0, window), "排除老员工及未入职人员");
        check(directory.matches(directory.subject(4), stored, 0,
                stored.hireWindow(notice, effective + 86400, zone)), "有效期内入职的新员工可收取通知");
        NoticeRangeUtil.Range mixed = NoticeRangeUtil.Range.input(request(data("companies", "12", "departments", "20",
                "newEmployeeScopes", "companies", "newEmployeeDays", "30")));
        check(directory.matches(directory.subject(3), mixed, 0, mixed.hireWindow(notice, effective, zone))
                && !directory.matches(directory.subject(4), mixed, 0, mixed.hireWindow(notice, effective, zone)),
                "只过滤勾选新员工的分部，不过滤未勾选的部门");
        NoticeRangeUtil.Range department = NoticeRangeUtil.Range.input(request(data("departments", "20",
                "newEmployeeScopes", "departments", "newEmployeeDays", "30")));
        check(directory.matches(directory.subject(2), department, 0, department.hireWindow(notice, effective, zone))
                && !directory.matches(directory.subject(3), department, 0, department.hireWindow(notice, effective, zone)),
                "仅所选部门的新员工入选");
        check(store.markRead(notice, 2, effective, true), "保存首次查看");
        check(store.candidates(2, true, true, effective + 3599, "新员工", 0, null, 10).isEmpty(),
                "同一周期已查看后不再提醒");
        check(store.candidates(2, true, true, effective + 3600, "新员工", 0, null, 10).size() == 1,
                "下一小时周期再次提示");
        notice = store.find(id, 2);
        check(notice.visibleAt(effective + 3600, true) && store.markRead(notice, 2, effective + 3600, true), "查看下一轮");
        check(!store.find(id, 2).visibleAt(effective + 3601, true), "详情接口与候选的周期一致");
        check(store.candidates(2, true, true, 100, "中文", 0, null, 10).isEmpty(), "轮询只查循环通知");

        try (PreparedStatement statement = db.prepareStatement(
                "update uf_oaones_messagesend_notice set repeat_unit=1,repeat_seconds=5400 where id=?")) {
            statement.setLong(1, id);
            statement.executeUpdate();
        }
        notice = store.find(id, 2);
        check(notice.reminder.unitName().equals("hour") && notice.reminder.every() == 2, "旧分钟配置向上取整为小时");
        check(!notice.visibleAt(effective + 7199, true) && notice.visibleAt(effective + 7200, true)
                && store.candidates(2, true, true, effective + 7199, "新员工", 0, null, 10).isEmpty()
                && store.candidates(2, true, true, effective + 7200, "新员工", 0, null, 10).size() == 1,
                "旧配置回显、详情及候选按同一小时周期计算");

        Map<String, Object> report = directory.channelReport(notice, NoticeRecipientScope.ALL,
                effective + 86400, zone, 0, 1, "", POPUP, ALL);
        check(report.get("total").equals(2) && report.get("viewed").equals(1)
                && report.get("percentage").equals(50.0) && report.get("nextUserId").equals(2), "统计比例和分页");
        Map<?, ?> viewed = (Map<?, ?>) ((List<?>) report.get("items")).get(0);
        check(viewed.get("firstViewedAt").equals("2026-11-24T09:00:00")
                && viewed.get("lastViewedAt").equals("2026-11-24T10:00:00"), "首次与最近查看时间");
        Map<String, Object> next = directory.channelReport(notice, NoticeRecipientScope.ALL,
                effective + 86400, zone, 2, 1, "", POPUP, ALL);
        Map<?, ?> unread = (Map<?, ?>) ((List<?>) next.get("items")).get(0);
        check(unread.get("userId").equals(4) && unread.get("firstViewedAt") == null && next.get("nextUserId") == null,
                "查看统计下一页返回未查看人员");
        check(directory.channelReport(notice, limited, effective + 86400, zone, 0, 10, "", POPUP, ALL).get("total").equals(1),
                "统计遵守人员分权");
        try (Statement statement = db.createStatement()) {
            statement.executeUpdate("update HrmResource set status=4 where id=2");
        }
        report = directory.channelReport(notice, NoticeRecipientScope.ALL, effective + 86400, zone,
                0, 10, "范围内", POPUP, VIEWED);
        viewed = (Map<?, ?>) ((List<?>) report.get("items")).get(0);
        check(report.get("total").equals(1) && report.get("viewed").equals(0) && viewed.get("inRange").equals(false)
                && viewed.get("lastViewedAt").equals("2026-11-24T10:00:00"), "已查看包含历史收件人，筛选不改变当前统计");
        try (Statement statement = db.createStatement()) {
            statement.executeUpdate("update HrmResource set status=1 where id=2");
        }
    }

    private static void checkChannels(NoticeStore store) throws Exception {
        check(NoticeDelivery.messageSources(store.mapper).equals(Collections.singletonMap("notice", "5001")),
                "只提供已启用并关联自定义来源的消息类型");
        expectFailure(400, () -> NoticeDelivery.input(request(data("messageTypeId", "disabled")), store.mapper,
                NoticeDelivery.NONE));
        long effective = 100;
        NoticeReminder repeat = NoticeReminder.input(request(data("reminderMode", "repeat", "repeatUnit", "hour",
                "repeatEvery", "1")));
        NoticeRangeUtil.Range targets = range("2,4", "", "", "");
        savePublished(store, 0, 0, "渠道测试", "", 1, "正文", effective, 7500, false, targets, 0, 1, 90,
                NoticeBody.MARKDOWN, repeat, new NoticeDelivery("notice", true));
        check(store.mapper.deliveryNotices(99, 0, 10).isEmpty(), "发送任务跳过未生效通知");
        NoticeStore.Notice notice = store.mapper.deliveryNotices(100, 0, 10).get(0);
        check(!notice.popup && notice.delivery.emailEnabled && notice.delivery.messageTypeId.equals("notice")
                && NoticeDelivery.cycle(notice, 3699) == 100 && NoticeDelivery.cycle(notice, 3700) == 3700,
                "通知渠道保存回显，发送周期从生效时间计算");
        check(store.mapper.deliveryNotices(7500, 0, 10).isEmpty(), "发送任务跳过已失效通知");
        List<NoticeRangeUtil.Recipient> email = store.mapper.deliveryRecipients(notice.id, 2, 100, 100, 0, 10);
        check(new NoticeRangeUtil.Directory(store).deliveryMatches(email, notice, 100, ZoneId.of("Asia/Shanghai"))
                .equals(Collections.singletonList(2)), "邮件候选同时满足人员范围和邮箱设置");

        Map<String, Object> fields = data("id", notice.id, "version", notice.version,
                "channel", 1, "cycle", 100L, "userId", 2, "now", 100L, "token", "first",
                "next", 700L, "maxAttempts", NoticeDeliveryJob.MAX_ATTEMPTS);
        check(store.mapper.claimDelivery(fields) == 0 && store.mapper.insertDelivery(fields) == 1
                && store.mapper.insertDelivery(fields) == 0 && store.mapper.claimDelivery(fields) == 0,
                "首次占用后，同渠道、收件人与周期内不能重复占用");
        fields.put("finished", 0);
        fields.put("next", 400L);
        check(store.mapper.finishDelivery(fields) == 1, "投递失败更新再次尝试的时间");
        fields.put("now", 400L);
        fields.put("next", 1000L);
        fields.put("token", "retry");
        check(store.mapper.claimDelivery(fields) == 1, "失败到期后可重试");
        fields.put("token", "first");
        check(store.mapper.finishDelivery(fields) == 0, "过期任务无法覆盖当前占用者");
        fields.put("token", "retry");
        fields.put("finished", 1);
        check(store.mapper.finishDelivery(fields) == 1
                && store.mapper.deliveryRecipients(notice.id, 1, 100, 1500, 0, 10)
                .stream().noneMatch(row -> row.user.id == 2)
                && store.mapper.deliveryRecipients(notice.id, 1, 3700, 3700, 0, 10)
                .stream().anyMatch(row -> row.user.id == 2), "本周期发送成功后排除，下周期可以再次投递");

        savePublished(store, notice.id, notice.version, notice.title, "", 1, "正文", effective, 7500, false, targets, 0, 1, 500);
        fields.put("channel", 2);
        check(store.mapper.insertDelivery(fields) == 0, "旧通知版本无法新增渠道占用");
    }

    private static void checkChannelStatistics(NoticeStore store) throws Exception {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        NoticeRecipientScope all = NoticeRecipientScope.ALL;
        NoticeRecipientScope limited = new NoticeRecipientScope(Collections.singleton("2"),
                Collections.emptySet(), Collections.emptySet());
        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        String title = "渠道独立统计";
        long at = 6700;
        savePublished(store, 0, 0, title, "", 1, "正文", at, at + 120, true,
                range("2,3,4", "", "", ""), 0, 1, at - 10, NoticeBody.MARKDOWN, NoticeReminder.ONCE,
                new NoticeDelivery("notice", true));
        NoticeStore.Notice notice = store.find(store.adminList(null, title, 0, null, 1).get(0).id, 2);
        long id = notice.id;
        check(store.markRead(store.find(id, 2), 2, at + 8, false)
                && store.find(id, 2).read && store.find(id, 2).visibleAt(at + 9, true), "历史已读不会取消首页弹窗");
        check(store.markRead(store.find(id, 2), 2, at + 8, true)
                && store.markRead(store.find(id, 3), 3, at + 8, true), "历史和弹窗同一秒也可分别登记");
        Map<String, Object> popup = directory.channelReport(notice, all, at + 9, zone, 0, 10, "", POPUP, ALL);
        check(popup.get("viewed").equals(2) && popup.get("total").equals(3), "首页弹窗独立统计");
        Map<String, Object> firstViewedPage = directory.channelReport(notice, all, at + 9, zone, 0, 1, "", POPUP, VIEWED);
        Map<String, Object> lastViewedPage = directory.channelReport(notice, all, at + 9, zone, 2, 1, "", POPUP, VIEWED);
        Map<?, ?> lastViewed = (Map<?, ?>) ((List<?>) lastViewedPage.get("items")).get(0);
        check(firstViewedPage.get("nextUserId").equals(2) && lastViewed.get("userId").equals(3)
                && lastViewedPage.get("nextUserId") == null, "已查看分页只计算匹配记录");
        Map<String, Object> unviewedPage = directory.channelReport(notice, all, at + 9, zone, 0, 1, "范围", POPUP, UNVIEWED);
        Map<?, ?> unviewed = (Map<?, ?>) ((List<?>) unviewedPage.get("items")).get(0);
        check(unviewed.get("userId").equals(4) && unviewed.get("firstViewedAt") == null
                && unviewedPage.get("nextUserId") == null && unviewedPage.get("viewed").equals(popup.get("viewed"))
                && unviewedPage.get("total").equals(popup.get("total")), "未查看可叠加姓名搜索，统计口径保持一致");
        check(((List<?>) directory.channelReport(notice, all, at + 9, zone, 0, 10, "2", POPUP, UNVIEWED)
                .get("items")).isEmpty(), "未查看筛选遵守人员 ID 搜索");

        Map<String, Object> message = data("id", id, "version", notice.version, "channel", 1, "cycle", 0L,
                "userId", 2, "now", at + 9, "next", at + 60, "token", "message", "finished", 1,
                "maxAttempts", NoticeDeliveryJob.MAX_ATTEMPTS);
        Map<String, Object> email = new java.util.LinkedHashMap<>(message);
        email.put("channel", 2);
        email.put("token", "email");
        check(store.mapper.insertDelivery(message) == 1 && store.mapper.finishDelivery(message) == 1
                && store.mapper.insertDelivery(email) == 1 && store.mapper.finishDelivery(email) == 1,
                "同一员工有独立系统消息和邮件记录");
        Map<?, ?> messageRow = reportRow(directory, notice, all, at + 10, zone, MESSAGE, "2");
        Map<?, ?> emailRow = reportRow(directory, notice, all, at + 10, zone, MAIL, "2");
        check("sent".equals(messageRow.get("status")) && Boolean.TRUE.equals(messageRow.get("canResend"))
                && "sent".equals(emailRow.get("status")), "渠道页独立显示发送结果");
        check("noEmail".equals(reportRow(directory, notice, all, at + 10, zone, MAIL, "4").get("status")),
                "邮件提醒清楚标明无邮箱人员");

        Set<Long> users = new java.util.LinkedHashSet<>(Arrays.asList(2L, 3L));
        expectFailure(403, () -> directory.clearPopupReads(notice, limited, users));
        check(!store.find(id, 2).visibleAt(at + 10, true), "批量删除分权拒绝时不会清理允许的部分");
        check(directory.clearPopupReads(notice, all, users) == 2
                && directory.clearPopupReads(notice, all, users) == 0, "批量只清除指定的两条弹窗记录");
        check(store.find(id, 2).read && store.find(id, 3).read
                && store.candidates(2, true, at + 10, title, 0, null, 10).size() == 1
                && store.candidates(3, true, at + 10, title, 0, null, 10).size() == 1
                && store.candidates(2, true, at + 120, title, 0, null, 10).isEmpty(),
                "重置后仍保留通用已读，并在有效期内重新进入登录候选");
        check(store.markRead(store.find(id, 2), 2, at + 12, false)
                && store.find(id, 2).visibleAt(at + 12, true)
                && store.markRead(store.find(id, 2), 2, at + 12, true)
                && !store.find(id, 2).visibleAt(at + 12, true), "删除后只有新的弹窗查看能重新确认");
        check("sent".equals(reportRow(directory, notice, all, at + 12, zone, MESSAGE, "2").get("status"))
                && "sent".equals(reportRow(directory, notice, all, at + 12, zone, MAIL, "2").get("status")),
                "清除弹窗不会变更系统消息和邮件结果");

        expectFailure(400, () -> directory.resend(notice, all, POPUP, 0, 2, at + 12, zone));
        expectFailure(403, () -> directory.resend(notice, limited, MAIL, 0, 3, at + 12, zone));
        expectFailure(403, () -> directory.resend(notice, all, MAIL, 0, 4, at + 12, zone));
        expectFailure(409, () -> directory.resend(notice, all, MAIL, at, 2, at + 12, zone));
        expectFailure(409, () -> directory.resend(notice, all, MAIL, 0, 2, at + 120, zone));
        directory.resend(notice, all, MESSAGE, 0, 2, at + 12, zone);
        expectFailure(409, () -> directory.resend(notice, all, MESSAGE, 0, 2, at + 12, zone));
        check("pending".equals(reportRow(directory, notice, all, at + 12, zone, MESSAGE, "2").get("status"))
                && "sent".equals(reportRow(directory, notice, all, at + 12, zone, MAIL, "2").get("status"))
                && !store.find(id, 2).visibleAt(at + 12, true), "只重排指定渠道，不动其他渠道或已查看状态");
        message.put("now", at + 13);
        check(store.mapper.claimDelivery(message) == 1, "计划任务可占用单独重新排队的系统消息");
        expectFailure(409, () -> directory.resend(notice, all, MESSAGE, 0, 2, at + 13, zone));
        directory.resend(notice, all, MAIL, 0, 2, at + 13, zone);
        email.put("now", at + 14);
        check("sending".equals(reportRow(directory, notice, all, at + 14, zone, MESSAGE, "2").get("status"))
                && store.mapper.claimDelivery(email) == 1, "邮件也可独立重排，发送中的记录不可重复重排");
    }

    private static Map<?, ?> reportRow(NoticeRangeUtil.Directory directory, NoticeStore.Notice notice,
                                      NoticeRecipientScope access, long at, ZoneId zone,
                                      NoticeDelivery.ReportChannel channel, String keyword) throws SQLException {
        Map<String, Object> report = directory.channelReport(notice, access, at, zone, 0, 10, keyword, channel, ALL);
        List<?> rows = (List<?>) report.get("items");
        check(rows.size() == 1, "按单个员工查询对应渠道");
        return (Map<?, ?>) rows.get(0);
    }

    private static void checkLifecycle(NoticeStore store) throws Exception {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long effective = 2_200_000_100L;
        NoticeRangeUtil.Range all = NoticeRangeUtil.Range.input(request(data("allSystem", "1")));
        String formatBody = "<p>发布正文</p><img src='/weaver/weaver.file.FileDownload?fileid=123&amp;docid=456'>"
                + "<a href='/weaver/weaver.file.FileDownload?fileid=987&amp;docid=654&amp;download=1'>附件</a>";
        NoticeBody format = NoticeBody.RICH_TEXT;
        NoticeDelivery delivery = new NoticeDelivery("notice", false);
        String canonical = format.render(formatBody);
        long id = store.save(0, 0, "生命周期", "", 1, canonical, effective, null, true, all, 0, 2, effective,
                format, NoticeReminder.ONCE, delivery);
        NoticeStore.Notice draft = store.find(id, 2);
        String editorBody = NoticeHtml.editorHtml(store.body(draft)).replace("fileid=123", "fileid=ab20f308b0fe2457");
        store.save(id, draft.version, draft.title, "", 1, format.render(editorBody), effective, null, true, all, 0, 2,
                effective, format, NoticeReminder.ONCE, delivery);
        NoticeStore.Notice savedAgain = store.find(id, 2);
        Element savedBody = Jsoup.parseBodyFragment(store.body(savedAgain)).body();
        check(savedAgain.version > draft.version && savedBody.select("img").size() == 1
                && "/weaver/weaver.file.FileDownload?fileid=123&docid=456".equals(savedBody.select("img").first().attr("src")),
                "草稿重新打开并保存后图片仍在数据库中");
        check(savedAgain.publication == NoticeStore.Publication.DRAFT && savedAgain.publishedAt == null
                && !savedAgain.visibleAt(effective, false)
                && store.candidates(2, false, effective, draft.title, 0, null, 10).isEmpty(), "草稿不对员工展示");
        store.transition(savedAgain, savedAgain.version, "publish", 2, effective);
        NoticeStore.Notice published = store.find(id, 2);
        Map<String, Object> summary = published.adminSummary(zone);
        long at = effective + 365 * 86400L;
        check(published.publishedAt == effective && "范围内".equals(summary.get("publisher"))
                && "".equals(summary.get("expiresAt")) && published.visibleAt(at, true)
                && store.mapper.deliveryNotices(at, id - 1, 10).stream().anyMatch(n -> n.id == id),
                "记录真实发布人和时间；永久通知不限期弹窗与投递");
        expectFailure(409, () -> store.transition(published, savedAgain.version, "pause", 2, at));
        check(store.markRead(published, 2, at, true), "发布后记录已读");
        store.transition(published, published.version, "pause", 3, at + 1);
        NoticeStore.Notice paused = store.find(id, 2);
        UserNoticeAction action = new UserNoticeAction();
        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        HttpServletRequest history = request(data("id", String.valueOf(id), "source", "history"));
        String employeeHtml = action.detail(history, store, directory, directory.subject(2), at, zone).get("html").toString();
        Element employeeBody = Jsoup.parseBodyFragment(employeeHtml).body();
        Elements employeeLinks = employeeBody.select("a");
        check(employeeBody.select("img").size() == 1 && employeeLinks.size() == 1
                && "/docs/docs/DocDsp.jsp?id=654".equals(employeeLinks.first().attr("href"))
                && "_blank".equals(employeeLinks.first().attr("target")),
                "员工详情保留草稿中的图片并在新窗口打开旧附件的文档预览：" + employeeHtml);
        check(store.candidates(2, false, at, draft.title, 0, null, 10).size() == 1
                && store.candidates(3, false, at, draft.title, 0, null, 10).isEmpty()
                && store.candidates(3, true, at, draft.title, 0, null, 10).isEmpty()
                && store.mapper.deliveryNotices(at + 1, id - 1, 10).stream().noneMatch(n -> n.id == id)
                && employeeHtml.contains("发布正文"), "暂停后仅已读员工仍能在历史中查看");
        expectFailure(404, () -> action.detail(history, store, directory, directory.subject(3), at, zone));
        store.transition(paused, paused.version, "resume", 3, at + 2);
        NoticeStore.Notice resumed = store.find(id, 2);
        check(resumed.publishedAt == effective && resumed.publishedBy == 2
                && store.candidates(3, true, at + 2, draft.title, 0, null, 10).size() == 1,
                "恢复提醒而不改写原发布人及时间");
        store.transition(resumed, resumed.version, "withdraw", 3, at + 3);
        NoticeStore.Notice withdrawn = store.find(id, 2);
        check(store.candidates(2, false, at + 3, draft.title, 0, null, 10).isEmpty(),
                "取消发布后已读列表也隐藏");
        expectFailure(404, () -> action.detail(history, store, directory, directory.subject(2), at + 3, zone));
        store.transition(withdrawn, withdrawn.version, "publish", 3, at + 4);
        NoticeStore.Notice republished = store.find(id, 2);
        check(republished.read && republished.publishedBy == 3 && republished.publishedAt == at + 4,
                "重新发布保留已读并刷新发布信息");
        store.transition(republished, republished.version, "delete", 3, at + 5);
        NoticeStore.Notice deleted = store.find(id, 2);
        Map<String, Object> tombstone = action.detail(history, store, directory, directory.subject(2), at + 5, zone);
        check(store.candidates(2, false, at + 5, draft.title, 0, null, 10).size() == 1
                && store.candidates(3, false, at + 5, draft.title, 0, null, 10).isEmpty()
                && Boolean.TRUE.equals(tombstone.get("deleted")) && !tombstone.containsKey("html"),
                "删除仅保留已读人员的标题，且不返回正文");
        expectFailure(404, () -> action.detail(history, store, directory, directory.subject(3), at + 5, zone));
        expectFailure(400, () -> store.transition(deleted, deleted.version, "publish", 2, at + 5));
        expectFailure(409, () -> store.save(id, deleted.version, "不可编辑", "", 1, "正文", effective, null,
                true, all, 0, 2, at + 5, NoticeBody.MARKDOWN, NoticeReminder.ONCE, NoticeDelivery.NONE));
    }

    private static void checkNumberedLists(NoticeStore store) throws Exception {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long effective = 2_200_010_000L;
        String keyword = "分页验收";
        NoticeRangeUtil.Range visible = range("2", "", "", "");
        NoticeRangeUtil.Range unavailable = range("3", "", "", "");
        for (int i = 1; i <= 11; i++) {
            savePublished(store, 0, 0, "可见通知-" + i, keyword, 1, "正文", effective,
                    effective + 100, false, visible, 0, 2, effective);
        }
        for (int i = 0; i < NoticeStore.SCAN_LIMIT; i++) {
            savePublished(store, 0, 0, "其他人员通知-" + i, keyword, 2, "正文", effective + 1,
                    effective + 100, false, unavailable, 0, 2, effective);
        }

        NoticeStore.PublicationFilter noFilter = NoticeStore.PublicationFilter.NONE;
        List<?> adminFirst = checkPage(NoticeAdminAction.numberedList(store, zone, keyword, 1, noFilter, 1), 1, 2, 10);
        List<?> adminLast = checkPage(NoticeAdminAction.numberedList(store, zone, keyword, 1, noFilter, 9), 2, 2, 1);
        check("可见通知-11".equals(((Map<?, ?>) adminFirst.get(0)).get("title"))
                && "可见通知-1".equals(((Map<?, ?>) adminLast.get(0)).get("title")),
                "管理列表按筛选结果统计，按时间和 ID 稳定分页");
        checkPage(NoticeAdminAction.numberedList(store, zone, keyword, 3, noFilter, 1), 0, 0, 0);

        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        NoticeRangeUtil.Subject subject = directory.subject(2);
        List<?> historyFirst = checkPage(UserNoticeAction.numberedHistory(
                store, directory, subject, effective + 1, zone, keyword, 0, false, 1), 1, 2, 10);
        List<?> historyLast = checkPage(UserNoticeAction.numberedHistory(
                store, directory, subject, effective + 1, zone, keyword, 0, false, 9), 2, 2, 1);
        check("可见通知-11".equals(((Map<?, ?>) historyFirst.get(0)).get("title"))
                && "可见通知-1".equals(((Map<?, ?>) historyLast.get(0)).get("title")),
                "员工历史跳过整批不可见候选，仍填满首屏且只统计可见通知");
        checkPage(UserNoticeAction.numberedHistory(store, directory, subject, effective + 1, zone,
                keyword, 2, false, 1), 0, 0, 0);
    }

    private static void checkPublicationSearchAndUnread(NoticeStore store) throws Exception {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long start = time("2026-11-25T00:00:00", zone);
        long nextDay = time("2026-11-26T00:00:00", zone);
        long at = nextDay + 60;
        String keyword = "发布条件验收";
        NoticeRangeUtil.Range visible = range("2", "", "", "");
        savePublished(store, 0, 0, "晚发", keyword, 1, "正文", start - 30, at + 100, true, visible, 0, 2, nextDay - 1);
        savePublished(store, 0, 0, "早发", keyword, 1, "正文", start, at + 100, true, visible, 0, 2, start);
        savePublished(store, 0, 0, "次日", keyword, 1, "正文", start - 60, at + 100, true, visible, 0, 2, nextDay);
        savePublished(store, 0, 0, "已暂停", keyword, 2, "正文", start, at + 100, true, visible, 0, 2, start + 30);
        savePublished(store, 0, 0, "其他员工", keyword, 1, "正文", start, at + 100, true,
                range("3", "", "", ""), 0, 2, nextDay - 1);
        store.save(0, 0, "草稿", keyword, 1, "正文", start, null, true, visible, 0, 2, start,
                NoticeBody.MARKDOWN, NoticeReminder.ONCE, NoticeDelivery.NONE);
        NoticeStore.Notice paused = store.adminList(null, keyword, 2, null, 1).get(0);
        check(store.markRead(paused, 2, at - 2, false), "先查看通知再暂停");
        store.transition(paused, paused.version, "pause", 2, at - 1);

        NoticeStore.PublicationFilter sameDay = NoticeAdminAction.publicationFilter(request(data(
                "status", "published", "publishedFrom", "2026-11-25", "publishedTo", "2026-11-25")), zone);
        checkPage(NoticeAdminAction.numberedList(store, zone, keyword, 1, sameDay, 1), 1, 1, 3);
        List<NoticeStore.Notice> first = store.adminList(null, keyword, 1, sameDay, null, 1);
        List<NoticeStore.Notice> rest = store.adminList(null, keyword, 1, sameDay, first.get(0).cursor(), 10);
        check(rest.size() == 2 && rest.stream().noneMatch(item -> item.id == first.get(0).id),
                "设置页游标与数字分页采用同样的组合筛选");
        NoticeStore.PublicationFilter pausedSince = NoticeAdminAction.publicationFilter(request(data(
                "status", "paused", "publishedFrom", "2026-11-25")), zone);
        checkPage(NoticeAdminAction.numberedList(store, zone, keyword, 2, pausedSince, 1), 1, 1, 1);
        NoticeStore.PublicationFilter through = NoticeAdminAction.publicationFilter(request(data(
                "publishedTo", "2026-11-25")), zone);
        checkPage(NoticeAdminAction.numberedList(store, zone, keyword, 0, through, 1), 1, 1, 4);
        NoticeStore.PublicationFilter neverPublished = NoticeAdminAction.publicationFilter(request(data("status", "draft")), zone);
        checkPage(NoticeAdminAction.numberedList(store, zone, keyword, 1, neverPublished, 1), 1, 1, 1);

        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        NoticeRangeUtil.Subject subject = directory.subject(2);
        List<?> history = checkPage(UserNoticeAction.numberedHistory(
                store, directory, subject, at, zone, keyword, 0, false, 1), 1, 1, 4);
        check("次日".equals(((Map<?, ?>) history.get(0)).get("title"))
                && "晚发".equals(((Map<?, ?>) history.get(1)).get("title"))
                && "2026-11-25T23:59:59".equals(((Map<?, ?>) history.get(1)).get("publishedAt"))
                && "早发".equals(((Map<?, ?>) history.get(3)).get("title")),
                "员工通知按发布日期及同日秒级时间倒序，不按生效时间或新增顺序");
        long lateId = Long.parseLong((String) ((Map<?, ?>) history.get(1)).get("id"));
        check(store.markRead(store.find(lateId, 2), 2, at, false), "已读切换");
        List<?> unread = checkPage(UserNoticeAction.numberedHistory(
                store, directory, subject, at, zone, keyword, 0, true, 1), 1, 1, 2);
        check("次日".equals(((Map<?, ?>) unread.get(0)).get("title"))
                && "早发".equals(((Map<?, ?>) unread.get(1)).get("title")),
                "未读筛选排除已读、不可见和草稿通知，并保留排序");
        List<NoticeStore.Candidate> head = store.candidates(2, false, null, true, at, keyword, 0, null, 1);
        List<NoticeStore.Candidate> tail = store.candidates(2, false, null, true, at, keyword, 0, head.get(0).cursor(), 20);
        check(head.get(0).cursor().time == nextDay && tail.size() == 2
                && tail.stream().allMatch(item -> !item.read && item.cursor().time < nextDay),
                "未读 SQL 游标依据发布时间续页");
    }

    private static List<?> checkPage(Map<String, Object> result, long page, long totalPages, int itemCount) {
        List<?> items = (List<?>) result.get("items");
        check(result.get("page").equals(page) && result.get("totalPages").equals(totalPages)
                && result.get("pageSize").equals(10) && items.size() == itemCount,
                "分页页码、总页数和每页条数");
        return items;
    }

    private static void savePublished(NoticeStore store, long id, long version, String title, String summary,
                                      int type, String body, long effective, long expires, boolean popup,
                                      NoticeRangeUtil.Range range, int scope, int user, long at) {
        savePublished(store, id, version, title, summary, type, body, effective, expires, popup, range, scope, user,
                at, NoticeBody.MARKDOWN, NoticeReminder.ONCE, NoticeDelivery.NONE);
    }

    private static void savePublished(NoticeStore store, long id, long version, String title, String summary,
                                      int type, String body, long effective, long expires, boolean popup,
                                      NoticeRangeUtil.Range range, int scope, int user, long at, NoticeBody format,
                                      NoticeReminder reminder) {
        savePublished(store, id, version, title, summary, type, body, effective, expires, popup, range, scope, user,
                at, format, reminder, NoticeDelivery.NONE);
    }

    private static void savePublished(NoticeStore store, long id, long version, String title, String summary,
                                      int type, String body, long effective, long expires, boolean popup,
                                      NoticeRangeUtil.Range range, int scope, int user, long at, NoticeBody format,
                                      NoticeReminder reminder, NoticeDelivery delivery) {
        long saved = store.save(id, version, title, summary, type, body, effective, expires, popup, range, scope,
                user, at, format, reminder, delivery);
        if (id == 0) { store.transition(store.find(saved, user), 1, "publish", user, at); }
    }

    private static void checkTransactions(SqlSessionFactory factory) throws Exception {
        NoticeRangeUtil.Range range = range("2", "", "", "");
        SQLException expected = new SQLException("simulate write failure");
        try {
            NoticeStore.open(factory, true, store -> {
                savePublished(store, 0, 0, "事务测试", "", 1, "正文", 100, 200, false, range, 0, 1, 90);
                throw expected;
            });
            throw new AssertionError("事务应回滚");
        } catch (SQLException e) {
            check(e == expected, "保留原始事务异常");
        }
        check(NoticeStore.open(factory, false, store -> store.adminList(null, "事务测试", 0, null, 10)).isEmpty(),
                "写会话失败后自动回滚");
        NoticeStore.open(factory, true, store -> {
            savePublished(store, 0, 0, "事务测试", "", 1, "正文", 100, 200, false, range, 0, 1, 90);
            return null;
        });
        check(NoticeStore.open(factory, false, store -> store.adminList(null, "事务测试", 0, null, 10)).size() == 1,
                "写会话成功后提交");
    }

    private static void initializeSchema(Connection db, Dialect dialect) throws Exception {
        String directory;
        switch (dialect) {
            case MYSQL: directory = "Mysql"; break;
            case ORACLE: directory = "Oracle"; break;
            case SQLSERVER: directory = "SQLServer"; break;
            default: throw new AssertionError(dialect);
        }
        String folder = "../../data/" + directory + "/oaones/messagesend/";
        String schema = new String(Files.readAllBytes(Paths.get(folder + "oaones_messagesend_v2026112502__init_notice.sql")),
                StandardCharsets.UTF_8).replaceAll("(?m)^--[^\\r\\n]*", "");
        String migration = new String(Files.readAllBytes(Paths.get(folder
                + "oaones_messagesend_v2026112504__publication_lifecycle.sql")), StandardCharsets.UTF_8);
        String popupMigration = new String(Files.readAllBytes(Paths.get(folder
                + "oaones_messagesend_v2026112505__popup_view_records.sql")), StandardCharsets.UTF_8);
        String typeMigration = new String(Files.readAllBytes(Paths.get(folder
                + "oaones_messagesend_v2026112509__public_notice_type_ids.sql")), StandardCharsets.UTF_8);
        String pageMigration = new String(Files.readAllBytes(Paths.get(folder
                + "oaones_messagesend_v2026112601__page_scope.sql")), StandardCharsets.UTF_8)
                .replaceAll("(?m)^--[^\\r\\n]*", "");
        boolean h2 = "H2".equals(db.getMetaData().getDatabaseProductName());
        if (h2) {
            // H2 对多列 ADD 统一使用括号，不支持 Oracle 的长度语义修饰。
            pageMigration = pageMigration.replace(", ADD scope_repeat", ", scope_repeat")
                    .replace("VARCHAR2(1024 CHAR)", "VARCHAR2(1024)");
            if (dialect != Dialect.ORACLE) {
                pageMigration = pageMigration.replace("ADD page_scope", "ADD (page_scope")
                        .replace("NOT NULL;", "NOT NULL);");
            }
        }
        if (dialect == Dialect.SQLSERVER && h2) {
            // H2 的序列本身就是 BIGINT，并使用自己的事务控制语法。
            schema = schema.replace(" AS BIGINT START WITH ", " START WITH ");
            migration = migration.replace("SET XACT_ABORT ON;", "").replace("BEGIN TRANSACTION;", "")
                    .replace("COMMIT TRANSACTION;", "COMMIT;");
        }
        if (dialect == Dialect.MYSQL && h2) {
            migration = migration.replace(" DROP CHECK ", " DROP CONSTRAINT ");
        }
        if (dialect == Dialect.ORACLE && h2) {
            migration = migration.replace("MODIFY (expires_at NULL)", "ALTER COLUMN expires_at DROP NOT NULL");
        }
        try (Statement statement = db.createStatement()) {
            executeScript(statement, schema);
            statement.executeUpdate("insert into uf_oaones_messagesend_notice "
                    + "(id,title,notice_type,body_md,effective_at,expires_at,popup_enabled,range_config,manage_scope_id,"
                    + "created_by,created_at,updated_by,updated_at) values "
                    + "(90000,'迁移测试',1,'正文',100,500,0,';31;;;30',0,2,90,3,95)");
            executeScript(statement, migration);
            try (ResultSet rows = statement.executeQuery("select publish_status,published_by,published_at from "
                    + "uf_oaones_messagesend_notice where id=90000")) {
                check(rows.next() && rows.getInt(1) == 1 && rows.getLong(2) == 2 && rows.getLong(3) == 90,
                        "既有通知保持已发布，并用创建人和时间回填发布信息");
            }
            statement.executeUpdate("insert into uf_oaones_messagesend_read (notice_id,user_id,read_at,last_read_at)"
                    + " values (90000,2,110,130)");
            statement.executeUpdate("insert into uf_oaones_messagesend_notice "
                    + "(id,title,notice_type,body_md,effective_at,expires_at,popup_enabled,range_config,manage_scope_id,"
                    + "created_by,created_at,updated_by,updated_at) values "
                    + "(90001,'旧弹窗',1,'正文',100,500,1,'2;;;',0,2,90,3,95)");
            statement.executeUpdate("insert into uf_oaones_messagesend_read (notice_id,user_id,read_at,last_read_at)"
                    + " values (90001,2,110,130)");
            executeScript(statement, popupMigration);
            try (ResultSet rows = statement.executeQuery("select read_at,popup_read_at,last_popup_read_at "
                    + "from uf_oaones_messagesend_read order by notice_id")) {
                check(rows.next() && rows.getLong(1) == 110 && rows.getObject(2) == null && rows.getObject(3) == null
                        && rows.next() && rows.getLong(1) == 110 && rows.getLong(2) == 110 && rows.getLong(3) == 130,
                        "独立迁移保留历史查看，并仅为旧弹窗回填查看时间");
            }
            statement.executeUpdate("delete from uf_oaones_messagesend_read where notice_id in (90000,90001)");
            statement.executeUpdate("delete from uf_oaones_messagesend_notice where id in (90000,90001)");
            executeTypeMigration(statement, typeMigration, dialect, h2);
            executeScript(statement, pageMigration);
        }
    }

    private static void executeTypeMigration(Statement statement, String script, Dialect dialect, boolean h2)
            throws SQLException {
        if (h2 && dialect == Dialect.SQLSERVER) {
            // H2 用等价语句删除现有约束，再执行字段变更和新约束。
            statement.execute("ALTER TABLE uf_oaones_messagesend_notice DROP CONSTRAINT IF EXISTS ck_oa_msgsend_type");
            statement.execute("ALTER TABLE uf_oaones_messagesend_notice DROP CONSTRAINT IF EXISTS ck_oa_msgsend_custom_type");
            script = script.substring(script.indexOf("\n\nALTER TABLE uf_oaones_messagesend_notice "))
                    .replace("COMMIT TRANSACTION;", "COMMIT;");
        } else if (h2 && dialect == Dialect.ORACLE) {
            script = script.replace("MODIFY (notice_type NUMBER(10))", "ALTER COLUMN notice_type NUMBER(10) NOT NULL");
        } else if (h2 && dialect == Dialect.MYSQL) {
            script = script.replace(" DROP CHECK ", " DROP CONSTRAINT ")
                    .replace("MODIFY COLUMN notice_type", "ALTER COLUMN notice_type");
        }
        executeScript(statement, script);
    }

    private static void executeScript(Statement statement, String script) throws SQLException {
        for (String sql : script.replaceAll("(?m)^--[^\\r\\n]*", "").split(";")) {
            if (!sql.trim().isEmpty()) { statement.execute(sql); }
        }
    }

    private static void seedDirectory(Connection db) throws SQLException {
        try (Statement stmt = db.createStatement()) {
            stmt.execute("create table workflow_base(id int, activeversionid int, workflowname varchar(100),"
                    + " isvalid char(1), workflowtype int, version int)");
            stmt.execute("create table workflow_type(id int, typename varchar(100))");
            stmt.execute("create table workflow_requestbase(requestid int, workflowid int)");
            stmt.execute("insert into workflow_type values (12,'财务')");
            stmt.execute("insert into workflow_base values (11,12,'报销旧版','3',12,1)");
            stmt.execute("insert into workflow_base values (12,12,'报销','1',12,2)");
            stmt.execute("insert into workflow_base values (13,null,'用印','1',999,null)");
            stmt.execute("insert into workflow_base values (15,15,'借款','1',12,1)");
            stmt.execute("insert into workflow_requestbase values (101,11)");
            stmt.execute("insert into workflow_requestbase values (102,12)");
            stmt.execute("insert into workflow_requestbase values (103,13)");
            stmt.execute("create table HrmSubCompany(id int, subcompanyname varchar(80), supsubcomid int, canceled char(1))");
            stmt.execute("create table HrmDepartment(id int, departmentname varchar(80), subcompanyid1 int,"
                    + " supdepid int, canceled char(1))");
            stmt.execute("create table HrmResource(id int, lastname varchar(80), subcompanyid1 int, departmentid int,"
                    + " status int, seclevel int, jobtitle int, companystartdate varchar(10), email varchar(120))");
            stmt.execute("create table HrmRoles(id int, rolesname varchar(80), subcompanyid int)");
            stmt.execute("create table HrmRoleMembers(roleid int, resourceid int, rolelevel char(1), resourcetype int,"
                    + " seclevelfrom int, seclevelto int, jobtitlelevel int, subdepid int)");
            stmt.execute("insert into HrmSubCompany values (10,'总分部',0,'0')");
            stmt.execute("insert into HrmSubCompany values (11,'子分部',10,'0')");
            stmt.execute("insert into HrmSubCompany values (12,'其他分部',0,'0')");
            stmt.execute("insert into HrmDepartment values (20,'产品部',10,0,'0')");
            stmt.execute("insert into HrmDepartment values (21,'开发部',11,20,'0')");
            stmt.execute("insert into HrmResource values (2,'范围内',11,21,1,10,6,'2026-11-23','a@example.test')");
            stmt.execute("insert into HrmResource values (3,'低安全级别',11,21,1,1,6,'2026-10-01','b@example.test')");
            stmt.execute("insert into HrmResource values (4,'范围外',12,0,1,10,6,'2026-11-25',null)");
            stmt.execute("insert into HrmResource values (5,'离职',11,21,4,10,6,null,null)");
            stmt.execute("insert into HrmRoles values (31,'发布角色',10)");
            stmt.execute("insert into HrmRoleMembers values (31,11,'1',2,5,20,null,null)");
            stmt.execute("create table ecology_message_type(id int, custom_id varchar(64), isdefault char(1))");
            stmt.execute("create table ecology_biz_mobile_config(id varchar(64), name varchar(80), messagetypeid varchar(80),"
                    + " isshow char(1), enable char(1), enablepc char(1), enableem char(1))");
            stmt.execute("insert into ecology_message_type values (1,null,'y')");
            stmt.execute("insert into ecology_message_type values (5001,'notice-source','n')");
            stmt.execute("insert into ecology_biz_mobile_config values ('notice','系统通知',',1,5001,','y','y','y','n')");
            stmt.execute("insert into ecology_biz_mobile_config values ('disabled','停用通知',',5001,','y','n','y','n')");
            stmt.execute("insert into ecology_biz_mobile_config values ('standard','标准类型',',1,','y','y','y','n')");
        }
    }

    private static void checkRecipientPermissions(NoticeRangeUtil.Directory directory) throws SQLException {
        directory.requireAdminRole(2, "30, 31");
        expectFailure(403, () -> directory.requireAdminRole(2, ""));
        expectFailure(403, () -> directory.requireAdminRole(3, "31"));

        NoticeRecipientScope department = new NoticeRecipientScope(Collections.singleton("4"),
                Collections.singleton("21"), Collections.emptySet());
        check(optionCount(directory, NoticeRangeUtil.Kind.USER, 0, "", department) == 3, "个人和部门分权取并集");
        check(optionCount(directory, NoticeRangeUtil.Kind.USER, 10, "", department) == 2, "推送分部进一步限定人员");
        check(optionCount(directory, NoticeRangeUtil.Kind.DEPARTMENT, 0, "", department) == 1, "上级部门不能作为推送目标");
        directory.validate(range("4", "", "", "21"), 0, department);
        expectFailure(403, () -> directory.validate(range("", "", "", "20"), 0, department));
        expectFailure(403, () -> directory.validate(range("", "31", "", ""), 0, department));

        NoticeRecipientScope company = new NoticeRecipientScope(Collections.emptySet(), Collections.emptySet(),
                Arrays.asList("10", "11"));
        check(optionCount(directory, NoticeRangeUtil.Kind.ROLE, 0, "", company) == 1, "完整分部范围允许归属角色");
        directory.validate(range("", "31", "10", ""), 0, company);
        expectFailure(403, () -> directory.validate(range("4", "", "", ""), 0, company));
    }

    private static int optionCount(NoticeRangeUtil.Directory directory, NoticeRangeUtil.Kind kind, int scope,
                                   String keyword, NoticeRecipientScope access) throws SQLException {
        return ((List<?>) directory.options(kind, scope, 0, 0, keyword, access).get("items")).size();
    }

    private static NoticeRangeUtil.Range range(String users, String roles, String companies, String departments) {
        return NoticeRangeUtil.Range.input(request(data("users", users, "roles", roles, "companies", companies,
                "departments", departments)));
    }

    private static HttpServletRequest request(Map<String, Object> params) {
        return (HttpServletRequest) Proxy.newProxyInstance(
                HttpServletRequest.class.getClassLoader(), new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> params.get(args[0]));
    }

    private interface Check { void run() throws Exception; }

    private static void expectFailure(int status, Check check) {
        try {
            check.run();
        } catch (NoticeSupport.Failure error) {
            check(error.status == status, "期望错误状态 " + status);
            return;
        } catch (Exception error) {
            throw new AssertionError(error);
        }
        throw new AssertionError("请求应该失败");
    }

    private static void check(boolean assertion, String description) {
        if (!assertion) { throw new AssertionError(description); }
    }
}
