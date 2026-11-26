package com.customization.oaones.messagesend;

import weaver.hrm.User;

import javax.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

import com.customization.oaones.messagesend.NoticeDelivery.ReportChannel;
import static com.customization.oaones.messagesend.NoticeSupport.*;

public final class NoticeRangeUtil {
    private static final int CHOICE_LIMIT = 200;
    private static final int CACHE_CAPACITY = 512;
    private static final long CACHE_TTL_NANOS = 60_000_000_000L;
    private static final Map<Version, Snapshot> CACHE = new LinkedHashMap<>(64, 0.75f, true);

    private NoticeRangeUtil() {}

    static boolean isSystemAdministrator(User user) {
        return user != null && user.getUID() == 1 && "1".equals(user.getLogintype())
                && "sysadmin".equalsIgnoreCase(user.getLoginid());
    }

    /**
     * 为有权维护该通知的管理员计算当前推送用户全集。门户在线查询只检查当前登录人。
     */
    public static Set<Integer> resolve(User administrator, long noticeId) throws Exception {
        return NoticeStore.open(false, store -> {
            Directory directory = new Directory(store);
            directory.requireAdmin(administrator);
            NoticeStore.Notice notice = store.find(noticeId, administrator.getUID());
            if (notice == null) { throw missing(); }
            Set<Integer> users = new LinkedHashSet<>();
            Range range = range(notice);
            HireWindow hires = range.hireWindow(notice, Math.max(now(), notice.effective), zone());
            directory.scanRecipients(range, notice.scope, hires, NoticeRecipientScope.ALL, 0, ReportChannel.POPUP, 0, true,
                    (row, inRange) -> users.add(row.user.id));
            return users;
        });
    }

    enum Kind {
        USER("users"), ROLE("roles"), COMPANY("companies"), DEPARTMENT("departments");

        final String key;

        Kind(String key) { this.key = key; }

        static Kind of(String key) {
            for (Kind kind : values()) { if (kind.key.equals(key)) { return kind; } }
            throw bad("未知的推送范围类型");
        }
    }

    enum PopupViewFilter {
        ALL, VIEWED, UNVIEWED;

        static PopupViewFilter input(String key) {
            switch (key) {
                case "":
                case "all": return ALL;
                case "viewed": return VIEWED;
                case "unviewed": return UNVIEWED;
                default: throw bad("弹窗查看状态无效");
            }
        }

        boolean matches(boolean viewed) {
            return this == ALL || viewed == (this == VIEWED);
        }
    }

    static final class Range {
        private enum HireScope {
            COMPANY("companies", 1), DEPARTMENT("departments", 2), ALL("allSystem", 4);

            final String key;
            final int bit;

            HireScope(String key, int bit) { this.key = key; this.bit = bit; }
        }

        private final Map<Kind, Set<Long>> values = new EnumMap<>(Kind.class);
        private final Set<HireScope> hire = EnumSet.noneOf(HireScope.class);
        private boolean legacyHire;
        boolean allSystem;
        int newEmployeeDays;

        static Range input(HttpServletRequest request) {
            Range range = new Range();
            int total = 0;
            for (Kind kind : Kind.values()) {
                Set<Long> selected = ids(NoticeSupport.input(request, kind.key, 1100),
                        MAX_TARGETS, Integer.MAX_VALUE, kind.key);
                total += selected.size();
                range.values.put(kind, selected);
            }
            String all = NoticeSupport.input(request, "allSystem", 1);
            range.allSystem = !all.isEmpty() && number(all, 0, 1, "全系统") == 1;
            String scopes = NoticeSupport.input(request, "newEmployeeScopes", 32);
            if (!scopes.isEmpty()) {
                for (String key : scopes.split(",", -1)) {
                    boolean found = false;
                    for (HireScope scope : HireScope.values()) {
                        if (scope.key.equals(key)) { found = range.hire.add(scope); break; }
                    }
                    if (!found) { throw bad("新员工推送范围无效"); }
                }
            }
            String days = clean(NoticeSupport.input(request, "newEmployeeDays", 3));
            if (!days.isEmpty() && !range.hire.isEmpty()) {
                range.newEmployeeDays = (int) number(days, 1, 365, "新员工入职天数");
            } else if (!days.isEmpty() && !"0".equals(days)) {
                throw bad("请在分部、部门或全系统下勾选新员工");
            }
            if (total > MAX_TARGETS || total == 0 && !range.allSystem) {
                throw bad("请选择推送范围，人员、角色、分部和部门合计最多 100 项");
            }
            if (range.allSystem && total != 0) { throw bad("全系统不能和其他推送范围同时选择"); }
            if (!range.get(Kind.USER).isEmpty() && !range.hire.isEmpty()) {
                throw bad("选择人员不能和新员工同时选择");
            }
            if (!range.hire.isEmpty() && (range.newEmployeeDays == 0
                    || range.hire.contains(HireScope.ALL) && !range.allSystem
                    || range.hire.contains(HireScope.COMPANY) && range.get(Kind.COMPANY).isEmpty()
                    || range.hire.contains(HireScope.DEPARTMENT) && range.get(Kind.DEPARTMENT).isEmpty())) {
                throw bad("请先选择对应的分部、部门或全系统，并填写新员工入职天数");
            }
            return range;
        }

        private static Range decode(String stored) {
            String[] groups = stored == null ? new String[0] : stored.split(";", -1);
            int kinds = Kind.values().length;
            boolean current = groups.length == kinds + 4 && "v2".equals(groups[0]);
            if (!current && groups.length != kinds && groups.length != kinds + 1) {
                throw new IllegalStateException("通知范围格式无效");
            }
            Range range = new Range();
            for (Kind kind : Kind.values()) {
                range.values.put(kind, ids(groups[kind.ordinal() + (current ? 1 : 0)],
                        MAX_TARGETS, Integer.MAX_VALUE, kind.key));
            }
            if (current) {
                range.allSystem = number(groups[kinds + 1], 0, 1, "全系统") == 1;
                long mask = number(groups[kinds + 2], 0, 7, "新员工范围");
                for (HireScope scope : HireScope.values()) { if ((mask & scope.bit) != 0) { range.hire.add(scope); } }
                range.newEmployeeDays = (int) number(groups[kinds + 3], 0, 365, "新员工入职天数");
            } else if (groups.length > kinds) {
                // 老数据的入职条件作用于所有范围，不能把旧角色或人员自动放宽。
                range.newEmployeeDays = (int) number(groups[kinds], 1, 365, "新员工入职天数");
                range.legacyHire = true;
                range.allSystem = !range.hasTargets();
                if (range.allSystem) { range.hire.add(HireScope.ALL); }
                if (!range.get(Kind.COMPANY).isEmpty()) { range.hire.add(HireScope.COMPANY); }
                if (!range.get(Kind.DEPARTMENT).isEmpty()) { range.hire.add(HireScope.DEPARTMENT); }
            }
            return range;
        }

        String encode() {
            List<String> groups = new ArrayList<>();
            if (allSystem || !hire.isEmpty()) { groups.add("v2"); }
            for (Kind kind : Kind.values()) {
                List<String> selected = new ArrayList<>();
                for (long id : values.get(kind)) { selected.add(String.valueOf(id)); }
                groups.add(String.join(",", selected));
            }
            if (allSystem || !hire.isEmpty()) {
                groups.add(allSystem ? "1" : "0");
                groups.add(String.valueOf(hire.stream().mapToInt(scope -> scope.bit).sum()));
                groups.add(String.valueOf(newEmployeeDays));
            }
            return String.join(";", groups);
        }

        List<String> hireScopes() {
            List<String> keys = new ArrayList<>();
            for (HireScope scope : hire) { keys.add(scope.key); }
            return keys;
        }

        boolean needsHireReview() {
            return legacyHire && (!get(Kind.USER).isEmpty() || !get(Kind.ROLE).isEmpty());
        }

        Set<Long> get(Kind kind) { return values.get(kind); }

        private boolean hasTargets() {
            return values.values().stream().anyMatch(selected -> !selected.isEmpty());
        }

        HireWindow hireWindow(NoticeStore.Notice notice, long currentTime, ZoneId zone) {
            if (newEmployeeDays == 0) { return null; }
            LocalDate start = Instant.ofEpochSecond(notice.effective).atZone(zone).toLocalDate();
            long last = notice.expires == null ? currentTime : Math.min(currentTime, notice.expires - 1);
            LocalDate end = Instant.ofEpochSecond(last).atZone(zone).toLocalDate();
            return new HireWindow(start.minusDays(newEmployeeDays - 1), end);
        }
    }

    static final class HireWindow {
        private final LocalDate first;
        private final LocalDate last;

        HireWindow(LocalDate first, LocalDate last) {
            this.first = first;
            this.last = last;
        }

        boolean contains(LocalDate date) {
            return date != null && !date.isBefore(first) && !date.isAfter(last);
        }
    }

    private static final class Version {
        final long id;
        final long version;
        final int scope;

        Version(NoticeStore.Candidate notice) {
            id = notice.id;
            version = notice.version;
            scope = notice.scope;
        }

        @Override public int hashCode() { return Objects.hash(id, version, scope); }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Version)) { return false; }
            Version key = (Version) other;
            return id == key.id && version == key.version && scope == key.scope;
        }
    }

    static final class Snapshot {
        final NoticeStore.Notice notice;
        final Range range;
        final long addedAt;

        Snapshot(NoticeStore.Notice notice) {
            this.notice = notice;
            range = Range.decode(notice.range);
            addedAt = System.nanoTime();
        }
    }

    private static synchronized Snapshot cached(NoticeStore.Candidate notice) {
        Snapshot hit = CACHE.get(new Version(notice));
        return hit != null && System.nanoTime() - hit.addedAt < CACHE_TTL_NANOS ? hit : null;
    }

    private static synchronized Snapshot cache(NoticeStore.Notice notice) {
        Snapshot result = new Snapshot(notice);
        CACHE.put(new Version(notice), result);
        if (CACHE.size() > CACHE_CAPACITY) { CACHE.remove(CACHE.keySet().iterator().next()); }
        return result;
    }

    static Range range(NoticeStore.Notice notice) {
        Snapshot hit = cached(notice);
        return (hit == null ? cache(notice) : hit).range;
    }

    static Map<Long, Snapshot> snapshots(NoticeStore store, List<NoticeStore.Candidate> candidates) throws SQLException {
        Map<Long, Snapshot> result = new HashMap<>();
        Map<Long, Version> misses = new LinkedHashMap<>();
        for (NoticeStore.Candidate candidate : candidates) {
            Snapshot hit = cached(candidate);
            if (hit == null) { misses.put(candidate.id, new Version(candidate)); }
            else { result.put(candidate.id, hit); }
        }
        // 只回填候选 SQL 看到的版本。分权和组织成员关系依然在当前请求里重新判断。
        for (NoticeStore.Notice row : store.metadata(misses.keySet())) {
            if (new Version(row).equals(misses.get(row.id))) { result.put(row.id, cache(row)); }
        }
        return result;
    }

    static synchronized void invalidate(long id) {
        CACHE.keySet().removeIf(key -> key.id == id);
    }

    static final class Subject {
        final int id;
        final int company;
        final int department;
        final int security;
        final int job;

        final String name;
        final LocalDate hired;

        Subject(int id, Integer company, Integer department, Integer security, Integer job, String name, String hired) {
            this.id = id;
            this.company = company == null ? 0 : company;
            this.department = department == null ? 0 : department;
            this.security = security == null ? 0 : security;
            this.job = job == null ? 0 : job;
            this.name = clean(name).isEmpty() ? String.valueOf(id) : name;
            this.hired = hireDate(hired);
        }

        private static LocalDate hireDate(String value) {
            try { return LocalDate.parse(clean(value)); }
            catch (DateTimeParseException e) { return null; }
        }
    }

    static final class Recipient {
        final Subject user;
        final Long firstViewed;
        final Long lastViewed;
        final boolean active;
        final Integer attempts;
        final boolean sent;
        final Long nextAttempt;
        final boolean leased;
        final boolean hasEmail;

        Recipient(int id, Integer company, Integer department, Integer security, Integer job, String name,
                  String hired, Long firstViewed, Long lastViewed, Integer status, Integer attempts,
                  Integer finished, Long nextAttempt, String leaseToken, int hasEmail) {
            user = new Subject(id, company, department, security, job, name, hired);
            this.firstViewed = firstViewed;
            this.lastViewed = lastViewed;
            active = status != null && status >= 0 && status < 4;
            this.attempts = attempts;
            sent = Integer.valueOf(1).equals(finished);
            this.nextAttempt = nextAttempt;
            leased = leaseToken != null;
            this.hasEmail = hasEmail == 1;
        }

        boolean sending(long now) { return leased && nextAttempt != null && nextAttempt > now; }

        String deliveryState(long now) {
            if (sent) { return "sent"; }
            if (attempts == null || attempts == 0) { return "pending"; }
            if (sending(now)) { return "sending"; }
            return attempts >= NoticeDeliveryJob.MAX_ATTEMPTS ? "failed" : "retry";
        }
    }

    static final class RoleGrant {
        final int userId;
        final long roleId;
        final long companyId;
        final int level;

        RoleGrant(int userId, long roleId, Long companyId, Integer level) {
            this.userId = userId;
            this.roleId = roleId;
            this.companyId = companyId == null ? 0 : companyId;
            this.level = level == null ? 0 : level;
        }
    }

    static final class Choice {
        final long id;
        final String name;
        final long company;
        final long parent;
        final long department;

        Choice(long id, String name, Long company, Long parent, Long department) {
            this.id = id;
            this.name = name == null || name.trim().isEmpty() ? String.valueOf(id) : name;
            this.company = company == null ? 0 : company;
            this.parent = parent == null ? 0 : parent;
            this.department = department == null ? 0 : department;
        }

        Map<String, Object> display() {
            return data("id", id, "name", name, "detail", "ID " + id, "parentId", parent);
        }
    }

    static final class Directory {
        private final NoticeMapper mapper;
        private final Map<Kind, Map<Long, Choice>> units = new EnumMap<>(Kind.class);
        private final Map<Kind, Map<Long, Set<Long>>> paths = new EnumMap<>(Kind.class);
        private final Map<Integer, Map<Long, Integer>> roleLevels = new HashMap<>();
        private final Map<NoticeRecipientScope, Map<Kind, Set<Long>>> wholeBranches = new HashMap<>();

        Directory(NoticeStore store) { mapper = store.mapper; }

        Subject subject(int id) { return mapper.subject(id); }

        private Map<Long, Integer> roles(Subject user) throws SQLException {
            if (!roleLevels.containsKey(user.id)) { loadRoles(Collections.singletonList(user), null); }
            return roleLevels.get(user.id);
        }

        private void loadRoles(List<Subject> users, Set<Long> roleFilter) throws SQLException {
            Map<Integer, Subject> subjects = new HashMap<>();
            Set<Long> ids = new LinkedHashSet<>();
            for (Subject user : users) {
                subjects.put(user.id, user);
                ids.add((long) user.id);
                roleLevels.put(user.id, new HashMap<>());
            }
            for (RoleGrant grant : mapper.roles(ids, roleFilter)) {
                Subject user = subjects.get(grant.userId);
                if (grant.companyId == 0 || ancestors(Kind.COMPANY, user.company).contains(grant.companyId)) {
                    roleLevels.get(user.id).merge(grant.roleId, grant.level, Math::max);
                }
            }
        }

        Set<Integer> resolve(Range range, long scope) throws SQLException {
            Set<Integer> result = new LinkedHashSet<>();
            scanRecipients(range, scope, null, NoticeRecipientScope.ALL, 0, ReportChannel.POPUP, 0, true,
                    (row, inRange) -> result.add(row.user.id));
            return result;
        }

        List<Integer> deliveryMatches(List<Recipient> page, NoticeStore.Notice notice, long at, ZoneId zone)
                throws SQLException {
            Range range = range(notice);
            List<Subject> subjects = new ArrayList<>();
            for (Recipient row : page) { subjects.add(row.user); }
            if (!range.get(Kind.ROLE).isEmpty()) { loadRoles(subjects, range.get(Kind.ROLE)); }
            HireWindow hires = range.hireWindow(notice, at, zone);
            List<Integer> matched = new ArrayList<>();
            for (Subject user : subjects) {
                if (matches(user, range, notice.scope, hires)) { matched.add(user.id); }
            }
            return matched;
        }

        private void scanRecipients(Range range, long scope, HireWindow hires, NoticeRecipientScope access,
                                    long noticeId, ReportChannel channel, long cycle, boolean enabled,
                                    BiConsumer<Recipient, Boolean> visit) throws SQLException {
            int lastId = 0;
            while (true) {
                List<Recipient> page = mapper.reportRecipients(noticeId, channel.code, cycle, lastId, 200, null);
                if (page.isEmpty()) { return; }
                if (enabled && !range.get(Kind.ROLE).isEmpty()) {
                    List<Subject> subjects = new ArrayList<>();
                    for (Recipient row : page) { subjects.add(row.user); }
                    loadRoles(subjects, range.get(Kind.ROLE));
                }
                for (Recipient row : page) {
                    Subject user = row.user;
                    if (access.allowsUser(user.id, user.department, user.company)) {
                        boolean inRange = enabled && row.active && matches(user, range, scope, hires);
                        boolean recorded = channel == ReportChannel.POPUP ? row.firstViewed != null : row.attempts != null;
                        if (inRange || recorded) { visit.accept(row, inRange); }
                    }
                    roleLevels.remove(user.id);
                }
                lastId = page.get(page.size() - 1).user.id;
            }
        }

        Map<String, Object> channelReport(NoticeStore.Notice notice, NoticeRecipientScope access, long currentTime,
                                          ZoneId zone, int after, int pageSize, String keyword,
                                          ReportChannel channel, PopupViewFilter viewFilter) throws SQLException {
            boolean effective = notice.publication != NoticeStore.Publication.DRAFT && currentTime >= notice.effective;
            boolean enabled = channel.enabled(notice);
            boolean available = effective && enabled && notice.publication == NoticeStore.Publication.PUBLISHED
                    && notice.unexpired(currentTime);
            long cycleTime = notice.expires == null ? currentTime : Math.min(currentTime, notice.expires - 1);
            long cycle = effective && channel != ReportChannel.POPUP
                    ? NoticeDelivery.cycle(notice, Math.max(notice.effective, cycleTime)) : 0;
            ChannelReport report = new ChannelReport(after, pageSize, zone, keyword, channel, currentTime, available,
                    viewFilter);
            if (effective) {
                Range range = range(notice);
                scanRecipients(range, notice.scope, range.hireWindow(notice, currentTime, zone), access, notice.id,
                        channel, cycle, enabled, report::add);
            }
            return data("effective", effective, "enabled", enabled, "available", available,
                    "cycle", String.valueOf(cycle), "cycleAt", cycle == 0 ? null : time(cycle, zone),
                    "rowVersion", String.valueOf(notice.version), "total", report.total, "viewed", report.completed,
                    "percentage", report.total == 0 ? 0 : Math.round(10000.0 * report.completed / report.total) / 100.0,
                    "items", report.items, "nextUserId", report.more ? report.lastId : null);
        }

        int clearPopupReads(NoticeStore.Notice notice, NoticeRecipientScope access, Set<Long> users) {
            requireReportTargets(notice, access, ReportChannel.POPUP, 0, users);
            return mapper.clearPopupReads(notice.id, notice.version, users);
        }

        void resend(NoticeStore.Notice notice, NoticeRecipientScope access, ReportChannel channel, long cycle,
                    long user, long at, ZoneId zone) throws SQLException {
            if (channel == ReportChannel.POPUP) { throw bad("首页弹窗不支持重新发送"); }
            if (!channel.enabled(notice) || notice.publication != NoticeStore.Publication.PUBLISHED
                    || at < notice.effective || !notice.unexpired(at) || cycle != NoticeDelivery.cycle(notice, at)) {
                throw new Failure(409, "DELIVERY_CHANGED", "渠道不可发送或提醒周期已变化，请刷新统计");
            }
            Recipient row = requireReportTargets(notice, access, channel, cycle, Collections.singleton(user)).get(0);
            if (!row.active || channel == ReportChannel.MAIL && !row.hasEmail
                    || deliveryMatches(Collections.singletonList(row), notice, at, zone).isEmpty()) { throw denied(); }
            if (mapper.requeueDelivery(data("id", notice.id, "version", notice.version, "channel", channel.code,
                    "cycle", cycle, "userId", user, "now", at)) != 1) {
                throw new Failure(409, "DELIVERY_CHANGED", "记录未投递、正在发送或已排队，请刷新统计");
            }
        }

        private List<Recipient> requireReportTargets(NoticeStore.Notice notice, NoticeRecipientScope access,
                                                     ReportChannel channel, long cycle, Set<Long> users) {
            if (users.isEmpty()) { throw bad("请选择记录"); }
            List<Recipient> rows = mapper.reportRecipients(notice.id, channel.code, cycle, 0, users.size(), users);
            if (rows.size() != users.size()) { throw denied(); }
            for (Recipient row : rows) {
                Subject user = row.user;
                if (!access.allowsUser(user.id, user.department, user.company)) { throw denied(); }
            }
            return rows;
        }

        private static final class ChannelReport {
            final List<Map<String, Object>> items = new ArrayList<>();
            final int after;
            final int limit;
            final ZoneId zone;
            final String keyword;
            final ReportChannel channel;
            final long at;
            final boolean available;
            final PopupViewFilter viewFilter;
            int total;
            int completed;
            int lastId;
            boolean more;

            ChannelReport(int after, int limit, ZoneId zone, String keyword, ReportChannel channel, long at,
                          boolean available, PopupViewFilter viewFilter) {
                this.after = after;
                this.limit = limit;
                this.zone = zone;
                this.keyword = keyword.toLowerCase(Locale.ROOT);
                this.channel = channel;
                this.at = at;
                this.available = available;
                this.viewFilter = viewFilter;
            }

            void add(Recipient row, boolean inRange) {
                // 统计当前范围；明细保留本渠道曾有记录、但已经不在范围内的人员。
                boolean popup = channel == ReportChannel.POPUP;
                boolean eligible = channel != ReportChannel.MAIL || row.hasEmail;
                boolean completedRow = popup ? row.firstViewed != null : row.sent;
                if (inRange) {
                    total++;
                    if (completedRow) { completed++; }
                }
                if (popup && !viewFilter.matches(completedRow)) { return; }
                if (row.user.id <= after || !row.user.name.toLowerCase(Locale.ROOT).contains(keyword)
                        && !String.valueOf(row.user.id).equals(keyword)) { return; }
                if (items.size() == limit) { more = true; return; }
                lastId = row.user.id;
                Map<String, Object> item = data("userId", lastId, "name", row.user.name, "inRange", inRange);
                if (popup) {
                    item.put("firstViewedAt", row.firstViewed == null ? null : time(row.firstViewed, zone));
                    item.put("lastViewedAt", row.lastViewed == null ? null : time(row.lastViewed, zone));
                } else {
                    item.put("status", row.attempts != null ? row.deliveryState(at)
                            : eligible ? "pending" : "noEmail");
                    item.put("attempts", row.attempts == null ? 0 : row.attempts);
                    item.put("canResend", available && inRange && eligible && row.attempts != null
                            && row.attempts > 0 && !row.sending(at));
                }
                items.add(item);
            }
        }

        void requireAdmin(User user) throws SQLException {
            if (isSystemAdministrator(user)) { return; }
            if (user == null || !"1".equals(user.getLogintype())) { throw denied(); }
            requireAdminRole(user.getUID(), property("role.ids"));
        }

        void requireAdminRole(int userId, String configuredRoles) throws SQLException {
            Set<Long> adminRoles = ids(configuredRoles, MAX_TARGETS, Integer.MAX_VALUE, "通知维护角色");
            if (adminRoles.isEmpty()) { throw denied(); }
            Subject subject = subject(userId);
            if (subject == null || Collections.disjoint(adminRoles, roles(subject).keySet())) { throw denied(); }
        }

        private Map<Long, Choice> org(Kind kind) throws SQLException {
            Map<Long, Choice> existing = units.get(kind);
            if (existing != null) { return existing; }
            Map<Long, Choice> result = new LinkedHashMap<>();
            for (Choice row : mapper.organizations(kind.key)) { result.put(row.id, row); }
            units.put(kind, result);
            return result;
        }

        private Set<Long> ancestors(Kind kind, long id) throws SQLException {
            if (id <= 0) { return Collections.emptySet(); }
            Map<Long, Set<Long>> byId = paths.computeIfAbsent(kind, key -> new HashMap<>());
            Set<Long> existing = byId.get(id);
            if (existing != null) { return existing; }
            Map<Long, Choice> org = org(kind);
            Set<Long> path = new HashSet<>();
            Choice unit = org.get(id);
            while (unit != null && path.add(unit.id)) { unit = org.get(unit.parent); }
            byId.put(id, path);
            return path;
        }

        boolean matches(Subject user, Range range, long scope, HireWindow hires) throws SQLException {
            if (user == null || scope != 0 && !ancestors(Kind.COMPANY, user.company).contains(scope)) {
                return false;
            }
            boolean newHire = hires != null && hires.contains(user.hired);
            if (range.legacyHire && !newHire) { return false; }
            if (range.allSystem) { return !range.hire.contains(Range.HireScope.ALL) || newHire; }
            // 每个二级勾选只过滤自己的组织范围，各有效分支的收件人取并集。
            return range.get(Kind.USER).contains((long) user.id)
                    || (newHire || !range.hire.contains(Range.HireScope.COMPANY))
                        && !range.get(Kind.COMPANY).isEmpty()
                        && !Collections.disjoint(range.get(Kind.COMPANY), ancestors(Kind.COMPANY, user.company))
                    || (newHire || !range.hire.contains(Range.HireScope.DEPARTMENT))
                        && !range.get(Kind.DEPARTMENT).isEmpty()
                        && !Collections.disjoint(range.get(Kind.DEPARTMENT), ancestors(Kind.DEPARTMENT, user.department))
                    || !range.get(Kind.ROLE).isEmpty()
                        && !Collections.disjoint(range.get(Kind.ROLE), roles(user).keySet());
        }

        boolean matches(Subject user, Range range, long scope) throws SQLException {
            return matches(user, range, scope, null);
        }

        private boolean within(Choice choice, long scope) throws SQLException {
            return scope == 0 || ancestors(Kind.COMPANY, choice.company).contains(scope);
        }

        private Set<Long> wholeBranches(Kind kind, NoticeRecipientScope access) throws SQLException {
            Map<Kind, Set<Long>> branches = wholeBranches.computeIfAbsent(access, key -> new EnumMap<>(Kind.class));
            Set<Long> cached = branches.get(kind);
            if (cached != null) { return cached; }

            // 整组选中会推送给下级，因此仅允许全部有效下级都在人员分权范围内的组织。
            Set<Long> allowed = new LinkedHashSet<>();
            Set<Long> incomplete = new HashSet<>();
            for (Choice row : org(kind).values()) {
                if (access.companies.contains(row.company)
                        || kind == Kind.DEPARTMENT && access.departments.contains(row.id)) {
                    allowed.add(row.id);
                } else {
                    incomplete.addAll(ancestors(kind, row.id));
                }
            }
            allowed.removeAll(incomplete);
            branches.put(kind, allowed);
            return allowed;
        }

        private boolean selectable(Kind kind, Choice row, long scope, NoticeRecipientScope access) throws SQLException {
            if (!within(row, scope)) { return false; }
            if (access == NoticeRecipientScope.ALL) { return true; }
            switch (kind) {
                case USER: return access.allowsUser(row.id, row.department, row.company);
                case ROLE: return wholeBranches(Kind.COMPANY, access).contains(row.company);
                default: return wholeBranches(kind, access).contains(row.id);
            }
        }

        void validate(Range range, long scope, NoticeRecipientScope access) throws SQLException {
            if (scope != 0 && !org(Kind.COMPANY).containsKey(scope)) { throw denied(); }
            if (range.allSystem && (access != NoticeRecipientScope.ALL || scope != 0)) { throw denied(); }
            for (Kind kind : Kind.values()) {
                Set<Long> selected = range.get(kind);
                List<Choice> rows = selected(kind, selected);
                if (rows.size() != selected.size()) { throw bad("推送范围含不存在或已停用的项目，请重新选择"); }
                for (Choice row : rows) { if (!selectable(kind, row, scope, access)) { throw denied(); } }
            }
        }

        Map<String, Object> describe(Range range, long scope, NoticeRecipientScope access) throws SQLException {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Kind kind : Kind.values()) {
                Map<Long, Choice> rows = new HashMap<>();
                for (Choice row : selected(kind, range.get(kind))) {
                    if (selectable(kind, row, scope, access)) { rows.put(row.id, row); }
                }
                List<Map<String, Object>> values = new ArrayList<>();
                for (long id : range.get(kind)) {
                    Choice row = rows.get(id);
                    values.add(row == null ? data("id", id, "name", "不可选项目 " + id)
                            : display(kind, row));
                }
                result.put(kind.key, values);
            }
            return result;
        }

        private List<Choice> selected(Kind kind, Set<Long> ids) {
            return ids.isEmpty() ? Collections.emptyList() : mapper.selected(kind.key, ids);
        }

        private List<Choice> lineage(Kind kind, long id) throws SQLException {
            Map<Long, Choice> available = org(kind);
            List<Choice> path = new ArrayList<>();
            Set<Long> visited = new HashSet<>();
            for (Choice row = available.get(id); row != null && visited.add(row.id); row = available.get(row.parent)) {
                path.add(row);
            }
            Collections.reverse(path);
            return path;
        }

        private Map<String, Object> display(Kind kind, Choice row) throws SQLException {
            if (kind != Kind.USER && kind != Kind.DEPARTMENT) { return row.display(); }
            List<String> names = new ArrayList<>();
            if (kind == Kind.USER) {
                Choice department = org(Kind.DEPARTMENT).get(row.department);
                if (department != null) { names.add(department.name); }
            }
            for (Choice company : lineage(Kind.COMPANY, row.company)) { names.add(company.name); }
            String organization = String.join(" / ", names);
            return data("id", row.id, "name", row.name, "detail",
                    organization.isEmpty() ? "ID " + row.id : organization + " · ID " + row.id,
                    "organization", organization, "companyId", row.company, "departmentId", row.department);
        }

        Map<String, Object> organizations(Kind kind, NoticeRecipientScope access) throws SQLException {
            if (kind != Kind.USER && kind != Kind.DEPARTMENT) { throw bad("组织筛选类型无效"); }
            Set<Long> companies = new LinkedHashSet<>();
            Set<Long> departments = new LinkedHashSet<>();
            if (kind == Kind.USER) {
                for (Set<Long> ids : NoticeStore.batches(access.users)) {
                    for (Choice row : selected(Kind.USER, ids)) {
                        companies.add(row.company);
                        departments.add(row.department);
                    }
                }
                companies.addAll(access.companies);
            }
            for (Choice row : org(Kind.DEPARTMENT).values()) {
                boolean allowed = kind == Kind.USER
                        ? access == NoticeRecipientScope.ALL || access.departments.contains(row.id)
                            || access.companies.contains(row.company) || departments.contains(row.id)
                        : selectable(kind, row, 0, access);
                if (allowed) {
                    companies.add(row.company);
                    departments.add(row.id);
                }
            }
            Set<Long> companyTree = new HashSet<>();
            if (kind == Kind.USER && access == NoticeRecipientScope.ALL) {
                companyTree.addAll(org(Kind.COMPANY).keySet());
            }
            for (long id : companies) { companyTree.addAll(ancestors(Kind.COMPANY, id)); }
            return data("companies", filters(Kind.COMPANY, companyTree),
                    "departments", kind == Kind.USER ? filters(Kind.DEPARTMENT, departments) : Collections.emptyList());
        }

        private List<Map<String, Object>> filters(Kind kind, Set<Long> ids) throws SQLException {
            Map<Long, String> sortPaths = new HashMap<>();
            List<Map<String, Object>> result = new ArrayList<>();
            for (Choice row : org(kind).values()) {
                if (!ids.contains(row.id)) { continue; }
                List<Choice> path = lineage(kind, row.id);
                List<String> sortPath = new ArrayList<>();
                int depth = 0;
                for (Choice unit : path) {
                    sortPath.add(unit.name + ":" + unit.id);
                    if (unit.id != row.id && ids.contains(unit.id)) { depth++; }
                }
                sortPaths.put(row.id, String.join("/", sortPath));
                result.add(data("id", row.id, "name", row.name, "depth", depth,
                        "companyPath", ancestors(Kind.COMPANY, row.company)));
            }
            result.sort(Comparator.comparing(row -> sortPaths.get(row.get("id"))));
            return result;
        }

        Map<String, Object> options(Kind kind, long scope, long company, long department, String keyword,
                                    NoticeRecipientScope access) throws SQLException {
            List<Choice> found = new ArrayList<>();
            if (kind == Kind.COMPANY || kind == Kind.DEPARTMENT) {
                for (Choice row : org(kind).values()) {
                    if (selectable(kind, row, scope, access) && within(row, company)
                            && (row.name.toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT))
                                || String.valueOf(row.id).equals(keyword))) {
                        found.add(row);
                        if (found.size() > CHOICE_LIMIT) { break; }
                    }
                }
            } else {
                found = searchChoices(kind, scope, company, department, keyword, access);
            }
            Map<Long, Map<String, Object>> results = new LinkedHashMap<>();
            for (Choice row : found.subList(0, Math.min(found.size(), CHOICE_LIMIT))) {
                if (kind == Kind.COMPANY && row.parent > 0) {
                    Set<Choice> parents = new LinkedHashSet<>();
                    Choice parent = org(kind).get(row.parent);
                    while (parent != null && parent.id != row.id && selectable(kind, parent, scope, access)
                            && parents.add(parent)) {
                        parent = org(kind).get(parent.parent);
                    }
                    for (Choice ancestor : parents) {
                        results.putIfAbsent(ancestor.id, ancestor.display());
                    }
                }
                results.put(row.id, display(kind, row));
            }
            return data("items", new ArrayList<>(results.values()), "truncated", found.size() > CHOICE_LIMIT);
        }

        private List<Choice> searchChoices(Kind kind, long scope, long company, long department, String keyword,
                                          NoticeRecipientScope access)
                throws SQLException {
            Set<Long> companies = new LinkedHashSet<>();
            boolean companyFilter = scope != 0 || company != 0 || kind == Kind.ROLE && access != NoticeRecipientScope.ALL;
            if (companyFilter) {
                for (Choice row : org(Kind.COMPANY).values()) {
                    if (within(row, scope) && within(row, company) && (kind != Kind.ROLE || access == NoticeRecipientScope.ALL
                            || wholeBranches(Kind.COMPANY, access).contains(row.id))) {
                        companies.add(row.id);
                    }
                }
                if (companies.isEmpty()) { return Collections.emptyList(); }
            }

            Map<Long, Choice> matches = new LinkedHashMap<>();
            for (Set<Long> group : NoticeStore.batches(companies)) {
                if (kind == Kind.USER && access != NoticeRecipientScope.ALL) {
                    searchGrants(matches, kind, group, department, keyword, "id", access.users);
                    searchGrants(matches, kind, group, department, keyword, "departmentid", access.departments);
                    searchGrants(matches, kind, group, department, keyword, "subcompanyid1", access.companies);
                } else {
                    for (Choice row : search(kind, group, department, keyword, null, Collections.emptySet())) {
                        matches.put(row.id, row);
                    }
                }
            }
            List<Choice> result = new ArrayList<>(matches.values());
            result.sort(Comparator.comparing((Choice row) -> row.name).thenComparingLong(row -> row.id));
            return result;
        }

        private void searchGrants(Map<Long, Choice> matches, Kind kind, Set<Long> companies, long department, String keyword,
                                  String column, Set<Long> grants) throws SQLException {
            if (grants.isEmpty()) { return; }
            for (Set<Long> group : NoticeStore.batches(grants)) {
                for (Choice row : search(kind, companies, department, keyword, column, group)) { matches.put(row.id, row); }
            }
        }

        private List<Choice> search(Kind kind, Set<Long> companies, long department, String keyword, String grantColumn,
                                    Set<Long> grants) {
            String pattern = keyword.isEmpty() ? null : like(keyword);
            Long keywordId = keyword.matches("[0-9]{1,9}") ? Long.valueOf(keyword) : null;
            return mapper.searchChoices(kind.key, companies, department, pattern, keywordId, grantColumn, grants,
                    CHOICE_LIMIT + 1);
        }
    }
}
