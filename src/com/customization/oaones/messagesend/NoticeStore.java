package com.customization.oaones.messagesend;

import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import weaver.conn.mybatis.MyBatisFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.customization.oaones.messagesend.NoticeSupport.*;

final class NoticeStore {
    enum Publication {
        DRAFT(0, "draft"), PUBLISHED(1, "published"), PAUSED(2, "paused"),
        WITHDRAWN(3, "withdrawn"), DELETED(4, "deleted");

        final int code;
        final String key;

        Publication(int code, String key) { this.code = code; this.key = key; }

        static Publication stored(int code) {
            for (Publication value : values()) { if (value.code == code) { return value; } }
            throw new IllegalStateException("未知的通知发布状态");
        }

        Publication target(String action) {
            if ("publish".equals(action) && (this == DRAFT || this == WITHDRAWN)) { return PUBLISHED; }
            if ("resume".equals(action) && this == PAUSED) { return PUBLISHED; }
            if ("pause".equals(action) && this == PUBLISHED) { return PAUSED; }
            if ("withdraw".equals(action) && (this == PUBLISHED || this == PAUSED)) { return WITHDRAWN; }
            if ("delete".equals(action) && this != DELETED) { return DELETED; }
            throw bad("当前状态不支持此操作");
        }

        boolean historyOnlyForReaders() { return this == PAUSED || this == DELETED; }
    }

    static final class PublicationFilter {
        static final PublicationFilter NONE = new PublicationFilter(null, null, null);

        final Integer status;
        final Long from;
        final Long before;

        PublicationFilter(Integer status, Long from, Long before) {
            this.status = status;
            this.from = from;
            this.before = before;
        }

        String cursorKey() {
            return status + ":" + from + ":" + before;
        }
    }

    static final int SCAN_LIMIT = 120;
    final NoticeMapper mapper;
    private final String databaseId;

    NoticeStore(SqlSession session) {
        mapper = session.getMapper(NoticeMapper.class);
        databaseId = session.getConfiguration().getDatabaseId();
    }

    interface Work<T> { T run(NoticeStore store) throws Exception; }

    static <T> T open(boolean transaction, Work<T> work) throws Exception {
        SqlSessionFactory factory = MyBatisFactory.sqlSessionFactory;
        if (factory == null || !factory.getConfiguration().hasMapper(NoticeMapper.class)) {
            throw new IllegalStateException("通知 MyBatis 未初始化，请检查 WEB-INF/config/mapper/oaones/messagesend/NoticeMapper.xml");
        }
        String databaseId = factory.getConfiguration().getDatabaseId();
        if (!"oracle".equals(databaseId) && !"mysql".equals(databaseId) && !"sqlserver".equals(databaseId)) {
            throw new SQLException("通知模块不支持当前 MyBatis 数据库类型 " + databaseId);
        }
        return open(factory, transaction, work);
    }

    static <T> T open(SqlSessionFactory factory, boolean transaction, Work<T> work) throws Exception {
        try (SqlSession session = factory.openSession(!transaction)) {
            NoticeStore store = new NoticeStore(session);
            if (!transaction) { return work.run(store); }
            return write(session, store, work);
        } catch (PersistenceException e) {
            // 恢复 JDBC 异常类型，已读并发冲突沿用原有 SQL 错误码重试规则。
            for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException) {
                    SQLException sql = (SQLException) cause;
                    SQLException failure = new SQLException(e.getMessage(), sql.getSQLState(), sql.getErrorCode(), e);
                    failure.setNextException(sql.getNextException());
                    throw failure;
                }
            }
            throw e;
        }
    }

    private static <T> T write(SqlSession session, NoticeStore store, Work<T> work) throws Exception {
        Connection connection = session.getConnection();
        int previous = connection.getTransactionIsolation();
        boolean restore = previous != Connection.TRANSACTION_READ_COMMITTED;
        if (restore) { connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED); }
        Throwable failure = null;
        try {
            T value = work.run(store);
            session.commit(true);
            return value;
        } catch (Exception | Error e) {
            failure = e;
            try {
                session.rollback(true);
            } catch (RuntimeException rollback) {
                restore = false;
                e.addSuppressed(rollback);
                // 回滚失败的连接先归还给数据源处理，避免 MyBatis 关闭会话时重新开启自动提交。
                try {
                    connection.close();
                } catch (SQLException close) {
                    e.addSuppressed(close);
                }
            }
            throw e;
        } finally {
            if (restore) {
                try {
                    connection.setTransactionIsolation(previous);
                } catch (SQLException e) {
                    if (failure == null) { throw e; }
                    failure.addSuppressed(e);
                }
            }
        }
    }

    static List<Set<Long>> batches(Set<Long> ids) {
        if (ids.isEmpty()) { return Collections.singletonList(Collections.emptySet()); }
        List<Long> values = new ArrayList<>(ids);
        List<Set<Long>> batches = new ArrayList<>();
        for (int start = 0; start < values.size(); start += 400) {
            batches.add(new LinkedHashSet<>(values.subList(start, Math.min(values.size(), start + 400))));
        }
        return batches;
    }

    static class Candidate {
        final long id;
        final long sortAt;
        final int scope;
        final long version;
        final boolean read;
        final Long lastViewed;

        Candidate(long id, long sortAt, int scope, long version, Long lastViewed) {
            this.id = id;
            this.sortAt = sortAt;
            this.scope = scope;
            this.version = version;
            this.lastViewed = lastViewed;
            read = lastViewed != null;
        }

        Cursor cursor() { return new Cursor(sortAt, id); }
    }

    static final class Notice extends Candidate {
        final long effective;
        final String title;
        final String summary;
        final int type;
        final Long expires;
        final boolean popup;
        final String range;
        final NoticeBody bodyFormat;
        final NoticeReminder reminder;
        final NoticePageScope pageScope;
        final NoticeDelivery delivery;
        final Publication publication;
        final Long publishedAt;
        final Long publishedBy;
        final String publisherName;
        final Long lastPopupViewed;

        Notice(long id, long effective, int scope, long version, Long lastViewed, Long lastPopupViewed,
               String title, String summary,
               int type, Long expires, int popup, String range, int bodyFormat, int repeatUnit, int repeatSeconds,
               String messageTypeId, int emailEnabled, int publishStatus, Long publishedAt, Long publishedBy,
               String publisherName, String storedPageScope, int scopeRepeat) {
            super(id, effective, scope, version, lastViewed);
            this.effective = effective;
            this.lastPopupViewed = lastPopupViewed;
            this.title = title;
            this.summary = summary == null ? "" : summary;
            this.type = type;
            this.expires = expires;
            this.popup = popup == 1;
            this.range = range;
            this.bodyFormat = NoticeBody.stored(bodyFormat);
            reminder = new NoticeReminder(repeatUnit, repeatSeconds);
            pageScope = new NoticePageScope(storedPageScope, scopeRepeat == 1);
            delivery = new NoticeDelivery(messageTypeId, emailEnabled == 1);
            publication = Publication.stored(publishStatus);
            this.publishedAt = publishedAt;
            this.publishedBy = publishedBy;
            this.publisherName = publisherName;
        }

        Map<String, Object> summary(ZoneId zone, boolean read) {
            return data("id", String.valueOf(id), "title", title, "summary", summary, "type", type,
                    "effectiveAt", time(effective, zone), "publishedAt", publishedAt == null ? null : time(publishedAt, zone),
                    "read", read, "deleted", publication == Publication.DELETED);
        }

        Map<String, Object> adminSummary(ZoneId zone) {
            return data("id", String.valueOf(id), "title", title, "summary", summary, "type", type,
                    "effectiveAt", time(effective, zone), "expiresAt", expires == null ? "" : time(expires, zone),
                    "publication", publication.key, "publishedAt", publishedAt == null ? null : time(publishedAt, zone),
                    "publisher", publishedBy == null ? null : publishedBy == 1 ? "sysadmin"
                            : clean(publisherName).isEmpty() ? "人员 ID " + publishedBy : publisherName,
                    "popupEnabled", popup, "legacyScope", scope != 0, "rowVersion", String.valueOf(version),
                    "messageTypeId", delivery.messageTypeId, "emailEnabled", delivery.emailEnabled,
                    "bodyFormat", bodyFormat.key, "reminderMode", reminder.recurring() || pageScope.repeat ? "repeat" : "once",
                    "pageScope", pageScope.kind(), "pagePrefix", pageScope.prefix(),
                    "workflowId", pageScope.workflowId(), "workflowVersion", pageScope.allVersions() ? "all" : "current",
                    "repeatUnit", reminder.unitName(), "repeatEvery", reminder.every());
        }

        boolean unexpired(long currentTime) { return expires == null || currentTime < expires; }

        boolean visibleAt(long currentTime, boolean reminder) {
            if (publication.historyOnlyForReaders()) { return !reminder && read; }
            return publication == Publication.PUBLISHED && effective <= currentTime && (!reminder
                    || popup && unexpired(currentTime) && (pageScope.repeat || this.reminder.due(effective, currentTime, lastPopupViewed)));
        }
    }

    List<Notice> adminList(Set<Long> scopes, String keyword, int type, Cursor cursor, int limit) {
        return adminList(scopes, keyword, type, PublicationFilter.NONE, cursor, limit);
    }

    List<Notice> adminList(Set<Long> scopes, String keyword, int type, PublicationFilter publication,
                           Cursor cursor, int limit) {
        String pattern = keyword.isEmpty() ? null : like(keyword);
        if (scopes == null) { return mapper.adminList(null, pattern, type, publication, cursor, limit); }
        if (scopes.isEmpty()) { return Collections.emptyList(); }
        if (scopes.size() <= 400) { return mapper.adminList(scopes, pattern, type, publication, cursor, limit); }
        List<Notice> rows = new ArrayList<>();
        for (Set<Long> group : batches(scopes)) {
            rows.addAll(mapper.adminList(group, pattern, type, publication, cursor, limit));
        }
        rows.sort(Comparator.comparingLong((Notice row) -> row.effective).thenComparingLong(row -> row.id).reversed());
        return rows.subList(0, Math.min(rows.size(), limit));
    }

    List<Candidate> candidates(int userId, boolean reminder, long currentTime, String keyword,
                               int type, Cursor cursor, int limit) {
        return candidates(userId, reminder, null, currentTime, keyword, type, cursor, limit);
    }

    List<Candidate> candidates(int userId, boolean reminder, Boolean recurring, long currentTime, String keyword,
                               int type, Cursor cursor, int limit) {
        return candidates(userId, reminder, recurring, false, currentTime, keyword, type, cursor, limit);
    }

    List<Candidate> candidates(int userId, boolean reminder, Boolean recurring, boolean unreadOnly, long currentTime,
                               String keyword, int type, Cursor cursor, int limit) {
        return candidates(userId, reminder, recurring, unreadOnly, currentTime, keyword, type, cursor, limit, false, false);
    }

    List<Candidate> candidates(int userId, boolean reminder, Boolean recurring, boolean unreadOnly, long currentTime,
                               String keyword, int type, Cursor cursor, int limit, boolean scopeAvailable, boolean scopedOnly) {
        String pattern = keyword.isEmpty() ? null : like(keyword);
        return mapper.candidates(userId, reminder, recurring, unreadOnly, currentTime, pattern, type, cursor, limit,
                scopeAvailable, scopedOnly);
    }

    List<Notice> metadata(Set<Long> ids) {
        if (ids.isEmpty()) { return Collections.emptyList(); }
        if (ids.size() <= 400) { return mapper.metadata(ids); }
        List<Notice> rows = new ArrayList<>();
        for (Set<Long> group : batches(ids)) { rows.addAll(mapper.metadata(group)); }
        return rows;
    }

    Notice find(long id, int userId) {
        return mapper.find(id, userId);
    }

    String body(Notice notice) {
        String body = mapper.body(notice.id, notice.version);
        if (body == null) { throw conflict(); }
        return body;
    }

    long save(long id, long version, String title, String summary, int type, String body,
              long effective, Long expires, boolean popup, NoticeRangeUtil.Range range, int scope,
              int user, long currentTime, NoticeBody format, NoticeReminder reminder, NoticeDelivery delivery) {
        return save(id, version, title, summary, type, body, effective, expires, popup, range, scope, user,
                currentTime, format, reminder, delivery, NoticePageScope.SYSTEM);
    }

    long save(long id, long version, String title, String summary, int type, String body,
              long effective, Long expires, boolean popup, NoticeRangeUtil.Range range, int scope,
              int user, long currentTime, NoticeBody format, NoticeReminder reminder, NoticeDelivery delivery,
              NoticePageScope pageScope) {
        Map<String, Object> fields = data("id", id, "version", version, "title", title, "summary", summary,
                "type", type, "body", body, "effective", effective, "expires", expires, "popup", popup ? 1 : 0,
                "range", range.encode(), "scope", scope, "userId", user, "now", currentTime,
                "format", format.code, "repeatUnit", reminder.unit, "repeatSeconds", reminder.seconds,
                "messageTypeId", delivery.messageTypeId.isEmpty() ? null : delivery.messageTypeId,
                "emailEnabled", delivery.emailEnabled ? 1 : 0,
                "pageScope", pageScope.value, "scopeRepeat", pageScope.repeat ? 1 : 0);
        if (id == 0) {
            if (!"mysql".equals(databaseId)) { fields.put("id", mapper.allocateNoticeId()); }
            if (mapper.insertNotice(fields) != 1 || ((Number) fields.get("id")).longValue() <= 0) {
                throw new IllegalStateException("通知主键生成失败");
            }
            return ((Number) fields.get("id")).longValue();
        } else if (mapper.updateNotice(fields) != 1) {
            throw conflict();
        }
        return id;
    }

    void transition(Notice notice, long version, String action, int user, long currentTime) {
        if (notice.version != version) { throw conflict(); }
        Publication target = notice.publication.target(action);
        if (mapper.transitionNotice(data("id", notice.id, "version", version, "currentStatus", notice.publication.code,
                "targetStatus", target.code, "newPublication", "publish".equals(action), "userId", user,
                "now", currentTime)) != 1) { throw conflict(); }
    }

    boolean markRead(Notice notice, int user, long currentTime, boolean fromPopup) {
        // 首页弹窗另外登记确认时间；历史详情只更新通用已读，不会取消待弹窗提醒。
        boolean popup = fromPopup && notice.popup && notice.publication == Publication.PUBLISHED;
        if (notice.read) {
            return notice.lastViewed >= currentTime && (!popup
                    || notice.lastPopupViewed != null && notice.lastPopupViewed >= currentTime)
                    || mapper.updateRead(notice.id, notice.version, user, currentTime, popup) == 1;
        }
        return mapper.insertRead(notice.id, notice.version, user, currentTime, popup) == 1;
    }

    static boolean retryRead(SQLException e) {
        for (SQLException error = e; error != null; error = error.getNextException()) {
            int code = error.getErrorCode();
            if (code == 1 || code == 1062 || code == 2601 || code == 2627 || "40001".equals(error.getSQLState())
                    || code == 60 || code == 1205 || code == 1213) { return true; }
        }
        return false;
    }
}
