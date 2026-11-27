package com.customization.oaones.messagesend;

import com.customization.oaones.messagesend.NoticeDelivery.ReportChannel;
import com.customization.oaones.messagesend.NoticeRangeUtil.PopupViewFilter;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import weaver.formmode.interfaces.action.BaseAction;
import weaver.hrm.User;

import javax.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.customization.oaones.messagesend.NoticeSupport.*;

public final class NoticeAdminAction extends BaseAction {
    public static boolean canOpen(User user) throws Exception {
        if (NoticeRangeUtil.isSystemAdministrator(user)) { return true; }
        try {
            return NoticeStore.open(false, store -> {
                new NoticeRangeUtil.Directory(store).requireAdmin(user);
                return true;
            });
        } catch (Failure e) {
            if (e.status == 403) { return false; }
            throw e;
        }
    }

    Map<String, Object> handle(String operation, HttpServletRequest request, User user) throws Exception {
        if ("save".equals(operation)) {
            long saved = NoticeStore.open(true, store -> save(request, user, store));
            NoticeRangeUtil.invalidate(saved);
            return data("id", String.valueOf(saved));
        }
        if ("transition".equals(operation)) {
            long changed = NoticeStore.open(true, store -> transition(request, user, store));
            NoticeRangeUtil.invalidate(changed);
            return data("saved", true);
        }
        if ("clearPopupReads".equals(operation) || "resend".equals(operation)) {
            return NoticeStore.open(true, store -> updateReport(operation, request, user, store));
        }
        return NoticeStore.open(false, store -> {
            NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
            directory.requireAdmin(user);
            ZoneId zone = zone();
            switch (operation) {
                case "context": {
                    NoticeTypes types = NoticeTypes.load(store.mapper, user.getLanguage());
                    return data("timezone", zone.getId(), "allSystemAllowed",
                            NoticeRecipientScope.forUser(user) == NoticeRecipientScope.ALL,
                            "emailAvailable", NoticeDelivery.emailAvailable(),
                            "messageTypes", NoticeDelivery.messageTypes(store.mapper, user.getLanguage()),
                            "noticeTypes", types.options(), "noticeTypeStatus", types.status());
                }
                case "list":
                    return list(request, user, store, zone);
                case "detail": {
                    NoticeStore.Notice notice = managed(store, id(request), user);
                    Map<String, Object> data = notice.adminSummary(zone);
                    String body = store.body(notice);
                    if (notice.bodyFormat == NoticeBody.RICH_TEXT) {
                        data.put("body", NoticeHtml.editorHtml(body));
                    } else {
                        data.put("body", body);
                        // 源码只填入 textarea。保留原文字节，不让 OA 的显示链接签名改变可编辑源码。
                        data.put("bodySource", Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8)));
                    }
                    NoticeRangeUtil.Range range = NoticeRangeUtil.range(notice);
                    data.put("range", directory.describe(range, 0, NoticeRecipientScope.forUser(user)));
                    data.put("newEmployeeDays", range.newEmployeeDays);
                    data.put("allSystem", range.allSystem);
                    data.put("newEmployeeScopes", range.hireScopes());
                    data.put("legacyHireScope", range.needsHireReview());
                    Integer workflowId = notice.pageScope.workflowId();
                    if (workflowId != null) {
                        NoticePageScope.Workflow workflow = store.mapper.workflow(workflowId);
                        data.put("workflowName", workflow == null ? "流程 ID " + workflowId : workflow.name);
                        data.put("workflowVersionNumber", workflow == null ? null : workflow.versionNumber);
                    }
                    return data;
                }
                case "options":
                    if ("workflows".equals(request.getParameter("kind"))) {
                        return data("items", NoticePageScope.options(store.mapper, keyword(request)));
                    }
                    return directory.options(NoticeRangeUtil.Kind.of(request.getParameter("kind")), 0,
                            organizationId(request, "companyId"), organizationId(request, "departmentId"),
                            keyword(request), NoticeRecipientScope.forUser(user));
                case "organizations":
                    return directory.organizations(NoticeRangeUtil.Kind.of(request.getParameter("kind")),
                            NoticeRecipientScope.forUser(user));
                case "preview": {
                    NoticeBody format = NoticeBody.input(request.getParameter("bodyFormat"));
                    return data("html", format.render(input(request, "body", NoticeMarkdown.MAX_LENGTH)));
                }
                case "reads": {
                    NoticeStore.Notice notice = managed(store, id(request), user);
                    String after = request.getParameter("afterUserId");
                    int afterUserId = after == null ? 0 : (int) number(after, 0, Integer.MAX_VALUE, "人员 ID");
                    ReportChannel channel = ReportChannel.input(input(request, "channel", 16));
                    PopupViewFilter viewFilter = channel == ReportChannel.POPUP
                            ? PopupViewFilter.input(input(request, "viewStatus", 16)) : PopupViewFilter.ALL;
                    return directory.channelReport(notice, NoticeRecipientScope.forUser(user), now(), zone,
                            afterUserId, pageSize(request), keyword(request), channel, viewFilter);
                }
                default:
                    throw bad("未知的管理操作");
            }
        });
    }

    private Map<String, Object> updateReport(String operation, HttpServletRequest request, User user,
                                             NoticeStore store) throws Exception {
        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        directory.requireAdmin(user);
        NoticeStore.Notice notice = managed(store, id(request), user);
        if (notice.version != number(request.getParameter("rowVersion"), 1, Long.MAX_VALUE, "通知版本")) {
            throw conflict();
        }
        NoticeRecipientScope access = NoticeRecipientScope.forUser(user);
        if ("clearPopupReads".equals(operation)) {
            Set<Long> users = ids(input(request, "userIds", 330), 30, Integer.MAX_VALUE, "人员 ID");
            return data("removed", directory.clearPopupReads(notice, access, users));
        }
        ReportChannel channel = ReportChannel.input(input(request, "channel", 16));
        long cycle = number(request.getParameter("cycle"), 0, Long.MAX_VALUE, "提醒周期");
        long target = number(request.getParameter("userId"), 1, Integer.MAX_VALUE, "人员 ID");
        directory.resend(notice, access, channel, cycle, target, now(), zone());
        return data("queued", true);
    }

    private Map<String, Object> list(HttpServletRequest request, User user, NoticeStore store,
                                     ZoneId zone) throws Exception {
        String keyword = keyword(request);
        int type = type(request, false);
        NoticeStore.PublicationFilter publication = publicationFilter(request, zone);
        String page = request.getParameter("page");
        if (page != null) { return numberedList(store, zone, keyword, type, publication, noticePage(page)); }
        int pageSize = pageSize(request);
        String key = sessionKey(request, user);
        String filter = user.getUID() + "\nadmin-v2\n" + type + "\n" + publication.cursorKey() + "\n" + keyword;
        Cursor position = Cursor.parse(input(request, "cursor", 128), key, filter);
        List<NoticeStore.Notice> rows = store.adminList(null,
                keyword, type, publication, position, pageSize + 1);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < Math.min(pageSize, rows.size()); i++) { items.add(rows.get(i).adminSummary(zone)); }
        return data("items", items, "nextCursor",
                rows.size() > pageSize ? rows.get(pageSize - 1).cursor().token(key, filter) : null);
    }

    static NoticeStore.PublicationFilter publicationFilter(HttpServletRequest request, ZoneId zone) {
        String status = clean(input(request, "status", 16));
        Integer code = null;
        if (!status.isEmpty()) {
            for (NoticeStore.Publication value : NoticeStore.Publication.values()) {
                if (value.key.equals(status)) { code = value.code; break; }
            }
            if (code == null) { throw bad("发布状态无效"); }
        }
        LocalDate from = publicationDate(request, "publishedFrom");
        LocalDate through = publicationDate(request, "publishedTo");
        if (from != null && through != null && through.isBefore(from)) {
            throw bad("发布日期结束日期不能早于开始日期");
        }
        // 结束日按业务时区取下一天零点，包含结束日全天。
        return new NoticeStore.PublicationFilter(code, from == null ? null : from.atStartOfDay(zone).toEpochSecond(),
                through == null ? null : through.plusDays(1).atStartOfDay(zone).toEpochSecond());
    }

    private static LocalDate publicationDate(HttpServletRequest request, String field) {
        String value = clean(input(request, field, 10));
        if (value.isEmpty()) { return null; }
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() > 0) { return date; }
        } catch (DateTimeParseException ignored) {
            // 无效或不完整的日期返回统一字段错误。
        }
        throw bad("请输入有效的发布日期（YYYY-MM-DD）");
    }

    static Map<String, Object> numberedList(NoticeStore store, ZoneId zone, String keyword, int type,
                                            NoticeStore.PublicationFilter publication, int requested) {
        String pattern = keyword.isEmpty() ? null : like(keyword);
        long total = store.mapper.adminCount(pattern, type, publication);
        long page = Math.min(requested, noticePageCount(total));
        List<Map<String, Object>> items = new ArrayList<>();
        if (page > 0) {
            for (NoticeStore.Notice row : store.mapper.adminPage(pattern, type, publication,
                    (page - 1) * NOTICE_PAGE_SIZE, NOTICE_PAGE_SIZE)) {
                items.add(row.adminSummary(zone));
            }
        }
        return noticePage(items, requested, total);
    }

    private long transition(HttpServletRequest request, User user, NoticeStore store) throws Exception {
        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        directory.requireAdmin(user);
        NoticeStore.Notice notice = managed(store, id(request), user);
        long version = number(request.getParameter("rowVersion"), 1, Long.MAX_VALUE - 1, "通知版本");
        if (notice.version != version) { throw conflict(); }
        String action = input(request, "transition", 16);
        NoticeStore.Publication target = notice.publication.target(action);
        if (target == NoticeStore.Publication.PUBLISHED) {
            directory.validate(NoticeRangeUtil.range(notice), notice.scope, NoticeRecipientScope.forUser(user));
        }
        store.transition(notice, version, action, user.getUID(), now());
        return notice.id;
    }

    private long save(HttpServletRequest request, User user, NoticeStore store) throws Exception {
        NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
        directory.requireAdmin(user);
        long id = request.getParameter("id") == null || request.getParameter("id").isEmpty() ? 0 : id(request);
        long version = 0;
        NoticeDelivery existingDelivery = NoticeDelivery.NONE;
        if (id != 0) {
            NoticeStore.Notice existing = managed(store, id, user);
            version = number(request.getParameter("rowVersion"), 1, Long.MAX_VALUE - 1, "通知版本");
            if (existing.version != version) { throw conflict(); }
            if (existing.publication == NoticeStore.Publication.DELETED) { throw bad("已删除的通知不能编辑"); }
            existingDelivery = existing.delivery;
        }
        String title = clean(input(request, "title", 200));
        String summary = clean(input(request, "summary", 500));
        String body = input(request, "body", NoticeMarkdown.MAX_LENGTH);
        int type = type(request, true);
        NoticeTypes.load(store.mapper, user.getLanguage()).validate(type);
        if (title.isEmpty() || body.trim().isEmpty()) { throw bad("请输入通知标题和正文"); }
        NoticeBody format = NoticeBody.input(request.getParameter("bodyFormat"));
        String html = format.render(body);
        if (html.trim().isEmpty()) { throw bad("请输入可显示的通知正文"); }
        if (format == NoticeBody.RICH_TEXT) {
            Element content = Jsoup.parseBodyFragment(html).body();
            if (!content.hasText() && content.getElementsByTag("img").isEmpty()) { throw bad("请输入富文本正文"); }
            if (html.length() > NoticeMarkdown.MAX_LENGTH) { throw bad("富文本正文过长"); }
            body = html;
        }
        NoticePageScope pageScope = NoticePageScope.input(request, store.mapper);
        NoticeReminder reminder = pageScope.scoped() ? NoticeReminder.ONCE : NoticeReminder.input(request);
        ZoneId zone = zone();
        long effective = time(input(request, "effectiveAt", 25), zone);
        Long expires = expiration(input(request, "expiresAt", 25), effective, zone);
        boolean popup = number(request.getParameter("popupEnabled"), 0, 1, "弹窗开关") == 1;
        pageScope.validateChannels(request, popup);
        NoticeDelivery delivery = pageScope.scoped() ? NoticeDelivery.NONE
                : NoticeDelivery.input(request, store.mapper, existingDelivery);
        NoticeRangeUtil.Range range = NoticeRangeUtil.Range.input(request);
        directory.validate(range, 0, NoticeRecipientScope.forUser(user));
        return store.save(id, version, title, summary, type, body, effective, expires, popup, range, 0, user.getUID(), now(),
                format, reminder, delivery, pageScope);
    }

    static Long expiration(String value, long effective, ZoneId zone) {
        if (value.isEmpty()) { return null; }
        long expires = time(value, zone);
        if (expires < effective) { throw bad("失效时间不能早于生效时间"); }
        return expires;
    }

    private long organizationId(HttpServletRequest request, String field) {
        String value = input(request, field, 10);
        return value.isEmpty() ? 0 : number(value, 1, Integer.MAX_VALUE, field);
    }

    private NoticeStore.Notice managed(NoticeStore store, long id, User user) throws Exception {
        NoticeStore.Notice notice = store.find(id, user.getUID());
        if (notice == null) { throw missing(); }
        return notice;
    }

}
