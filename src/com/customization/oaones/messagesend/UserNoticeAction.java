package com.customization.oaones.messagesend;

import weaver.formmode.interfaces.action.BaseAction;
import weaver.hrm.User;

import javax.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static com.customization.oaones.messagesend.NoticeSupport.*;

public final class UserNoticeAction extends BaseAction {
    Map<String, Object> handle(String operation, HttpServletRequest request, User user) throws Exception {
        if ("read".equals(operation)) { return markRead(request, user); }
        return NoticeStore.open(false, store -> {
            NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
            NoticeRangeUtil.Subject subject = directory.subject(user.getUID());
            if (subject == null) { throw denied(); }
            long currentTime = now();
            switch (operation) {
                case "context":
                    return data("noticeTypes", NoticeTypes.load(store.mapper, user.getLanguage()).options());
                case "pending":
                    return list(request, user, store, directory, subject, currentTime, true);
                case "history":
                    return list(request, user, store, directory, subject, currentTime, false);
                case "detail":
                    return detail(request, store, directory, subject, currentTime, zone());
                default:
                    throw bad("未知的通知操作");
            }
        });
    }

    private Map<String, Object> list(HttpServletRequest request, User user, NoticeStore store,
                                     NoticeRangeUtil.Directory directory, NoticeRangeUtil.Subject subject,
                                     long currentTime, boolean reminder) throws Exception {
        String keyword = keyword(request);
        int type = type(request, false);
        String unread = reminder ? "" : input(request, "unreadOnly", 1);
        boolean unreadOnly = !unread.isEmpty() && number(unread, 0, 1, "未读筛选") == 1;
        String page = request.getParameter("page");
        if (!reminder && page != null) {
            return numberedHistory(store, directory, subject, currentTime, zone(), keyword, type, unreadOnly,
                    noticePage(page));
        }
        int pageSize = pageSize(request);
        String key = sessionKey(request, user);
        Boolean recurring = null;
        if (reminder) {
            String requestedMode = request.getParameter("recurring");
            if ("0".equals(requestedMode)) { recurring = false; }
            if ("1".equals(requestedMode)) { recurring = true; }
        }
        NoticePageScope.Context context = reminder ? NoticePageScope.Context.input(request, store.mapper) : null;
        boolean scopedOnly = reminder && "1".equals(request.getParameter("scopedOnly"));
        if (scopedOnly && !context.hasTarget()) { return data("items", new ArrayList<>(), "nextCursor", null); }
        String filter = subject.id + "\n" + (reminder ? "pending" : "history") + "\n" + type + "\n" + keyword
                + "\n" + recurring + "\npublished-v1\n" + unreadOnly
                + (reminder ? "\n" + scopedOnly + "\n" + context.cursorKey() : "");
        Cursor position = Cursor.parse(input(request, "cursor", 128), key, filter);
        List<NoticeStore.Candidate> candidates = store.candidates(subject.id, reminder, recurring, unreadOnly, currentTime,
                keyword, type, position, NoticeStore.SCAN_LIMIT + 1, reminder && context.hasTarget(), scopedOnly);
        Map<Long, NoticeRangeUtil.Snapshot> snapshots = NoticeRangeUtil.snapshots(store, candidates);
        ZoneId zone = zone();
        List<Map<String, Object>> items = new ArrayList<>();
        int scanned = 0;
        // 登录提醒先按有效期、开关和当前提醒周期查询，再分批确认人员范围。
        while (scanned < Math.min(NoticeStore.SCAN_LIMIT, candidates.size()) && items.size() < pageSize) {
            NoticeStore.Candidate candidate = candidates.get(scanned++);
            NoticeRangeUtil.Snapshot snapshot = snapshots.get(candidate.id);
            if (inList(directory, subject, candidate, snapshot, currentTime, zone, reminder)) {
                if (reminder && !snapshot.notice.pageScope.matches(context)) { continue; }
                Map<String, Object> item = snapshot.notice.summary(zone, candidate.read);
                if (reminder && snapshot.notice.pageScope.scoped()) { item.put("scopedPopup", true); }
                items.add(item);
            }
        }
        // 即使本批全被过滤，仍从最后一条已扫描候选继续查询。
        String next = scanned > 0 && scanned < candidates.size()
                ? candidates.get(scanned - 1).cursor().token(key, filter) : null;
        return data("items", items, "nextCursor", next);
    }

    static Map<String, Object> numberedHistory(NoticeStore store, NoticeRangeUtil.Directory directory,
            NoticeRangeUtil.Subject subject, long currentTime, ZoneId zone, String keyword, int type,
            boolean unreadOnly, int requested) throws SQLException {
        long end = (long) requested * NOTICE_PAGE_SIZE;
        List<Map<String, Object>> items = new ArrayList<>(NOTICE_PAGE_SIZE);
        long total = 0;
        Cursor cursor = null;
        // 可见性由实际人员范围决定，不能直接用候选 SQL 的行数作为总条数。
        List<NoticeStore.Candidate> candidates;
        do {
            candidates = store.candidates(subject.id, false, null, unreadOnly, currentTime, keyword, type, cursor,
                    NoticeStore.SCAN_LIMIT);
            Map<Long, NoticeRangeUtil.Snapshot> snapshots = NoticeRangeUtil.snapshots(store, candidates);
            for (NoticeStore.Candidate candidate : candidates) {
                NoticeRangeUtil.Snapshot snapshot = snapshots.get(candidate.id);
                if (!inList(directory, subject, candidate, snapshot, currentTime, zone, false)) { continue; }
                if (total < end) {
                    // 请求页超出范围时保留最后一个有效页，避免返回空白的越界页。
                    if (total % NOTICE_PAGE_SIZE == 0) { items.clear(); }
                    items.add(snapshot.notice.summary(zone, candidate.read));
                }
                total++;
            }
            if (candidates.size() == NoticeStore.SCAN_LIMIT) {
                cursor = candidates.get(candidates.size() - 1).cursor();
            }
        } while (candidates.size() == NoticeStore.SCAN_LIMIT);
        return noticePage(items, requested, total);
    }

    private static boolean inList(NoticeRangeUtil.Directory directory, NoticeRangeUtil.Subject subject,
            NoticeStore.Candidate candidate, NoticeRangeUtil.Snapshot snapshot, long currentTime, ZoneId zone,
            boolean reminder) throws SQLException {
        return snapshot != null && (snapshot.notice.publication.historyOnlyForReaders() ? !reminder && candidate.read
                : directory.matches(subject, snapshot.range, candidate.scope,
                        snapshot.range.hireWindow(snapshot.notice, currentTime, zone)));
    }

    Map<String, Object> detail(HttpServletRequest request, NoticeStore store,
                               NoticeRangeUtil.Directory directory, NoticeRangeUtil.Subject subject,
                               long currentTime, ZoneId zone) throws Exception {
        String source = request.getParameter("source");
        if (!"popup".equals(source) && !"history".equals(source)) { throw bad("通知入口无效"); }
        NoticeStore.Notice notice = store.find(id(request), subject.id);
        boolean popup = "popup".equals(source);
        if (!visible(directory, subject, notice, currentTime, zone, popup)
                || popup && notice.pageScope.scoped()
                   && !notice.pageScope.matches(NoticePageScope.Context.input(request, store.mapper))) { throw missing(); }
        Map<String, Object> result = notice.summary(zone, notice.read);
        if (notice.publication != NoticeStore.Publication.DELETED) {
            result.put("html", notice.bodyFormat.render(store.body(notice)));
        }
        return result;
    }

    private Map<String, Object> markRead(HttpServletRequest request, User user) throws Exception {
        String source = request.getParameter("source");
        if (source != null && !"popup".equals(source) && !"history".equals(source)) { throw bad("通知入口无效"); }
        boolean fromPopup = "popup".equals(source);
        Set<Long> ids = new TreeSet<>(ids(input(request, "noticeIds", 600), MAX_READ_BATCH,
                Long.MAX_VALUE, "通知 ID"));
        if (ids.isEmpty()) { throw bad("请选择已打开的通知"); }
        for (int attempt = 0; ; attempt++) {
            try {
                return NoticeStore.open(true, store -> {
                    NoticeRangeUtil.Directory directory = new NoticeRangeUtil.Directory(store);
                    NoticeRangeUtil.Subject subject = directory.subject(user.getUID());
                    if (subject == null) { throw denied(); }
                    long currentTime = now();
                    ZoneId zone = zone();
                    NoticePageScope.Context context = fromPopup ? NoticePageScope.Context.input(request, store.mapper) : null;
                    List<String> saved = new ArrayList<>();
                    List<String> unavailable = new ArrayList<>();
                    for (long id : ids) {
                        NoticeStore.Notice notice = store.find(id, subject.id);
                        // 已暂停的通知只保留已有查看记录，不再为未读人员登记。
                        if (!canRecordView(directory, subject, notice, currentTime, zone)) {
                            unavailable.add(String.valueOf(id));
                            continue;
                        }
                        boolean popupView = fromPopup && notice.pageScope.matches(context);
                        if (!store.markRead(notice, subject.id, currentTime, popupView)) {
                            NoticeStore.Notice updated = store.find(id, subject.id);
                            if (!canRecordView(directory, subject, updated, currentTime, zone)) {
                                unavailable.add(String.valueOf(id));
                                continue;
                            }
                            if (!store.markRead(updated, subject.id, currentTime, fromPopup && updated.pageScope.matches(context))) {
                                throw conflict();
                            }
                        }
                        saved.add(String.valueOf(id));
                    }
                    return data("savedIds", saved, "unavailableIds", unavailable);
                });
            } catch (SQLException e) {
                // 两个节点同时首次写入时，回滚当前批次并重新验证，保留数据库中首次已读时间。
                if (attempt >= 2 || !NoticeStore.retryRead(e)) { throw e; }
            }
        }
    }

    private boolean canRecordView(NoticeRangeUtil.Directory directory, NoticeRangeUtil.Subject subject,
                                  NoticeStore.Notice notice, long currentTime, ZoneId zone) throws Exception {
        return notice != null && notice.publication != NoticeStore.Publication.DELETED
                && visible(directory, subject, notice, currentTime, zone, false);
    }

    private boolean visible(NoticeRangeUtil.Directory directory, NoticeRangeUtil.Subject subject,
                            NoticeStore.Notice notice, long currentTime, ZoneId zone, boolean reminder) throws Exception {
        if (notice == null || !notice.visibleAt(currentTime, reminder)) { return false; }
        if (notice.publication.historyOnlyForReaders()) { return true; }
        NoticeRangeUtil.Range range = NoticeRangeUtil.range(notice);
        return directory.matches(subject, range, notice.scope, range.hireWindow(notice, currentTime, zone));
    }
}
