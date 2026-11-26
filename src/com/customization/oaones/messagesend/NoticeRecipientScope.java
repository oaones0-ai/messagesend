package com.customization.oaones.messagesend;

import weaver.hrm.User;
import weaver.hrm.appdetach.AppDetachComInfo;
import weaver.hrm.moduledetach.ManageDetachComInfo;
import weaver.systeminfo.systemright.CheckSubCompanyRight;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

final class NoticeRecipientScope {
    private static final String RESOURCE_RIGHT = "Resources:decentralization";
    static final NoticeRecipientScope ALL = new NoticeRecipientScope();

    final Set<Long> users;
    final Set<Long> departments;
    final Set<Long> companies;

    private NoticeRecipientScope() {
        users = departments = companies = Collections.emptySet();
    }

    NoticeRecipientScope(Collection<String> users, Collection<String> departments, Collection<String> companies) {
        this.users = positiveIds(users);
        this.departments = positiveIds(departments);
        this.companies = positiveIds(companies);
    }

    static NoticeRecipientScope forUser(User user) {
        if (NoticeRangeUtil.isSystemAdministrator(user)) { return ALL; }
        // 沿用 OA 人员选择器的应用分权及管理分权，限制当前登录人的可选推送对象。
        AppDetachComInfo app = new AppDetachComInfo();
        if (app.isUseAppDetach()) {
            app.loadUserAppDetach(user);
            if (!app.isNotCheckUserAppDetach()) {
                if (app.isCustomManager() && !app.isUseApp("1")) { return ALL; }
                return new NoticeRecipientScope(app.getAlllowresource(), app.getAlllowdepartment(),
                        app.getAlllowsubcompany());
            }
        }
        CheckSubCompanyRight right = new CheckSubCompanyRight();
        if (!"1".equals(new ManageDetachComInfo().getDetachable()) && !right.getDetachableByRight(RESOURCE_RIGHT)) {
            return ALL;
        }
        right.setDetachable(1);
        right.setIsbill(1);
        boolean byDepartment = right.getDecentralizationAttr(user.getUID(), RESOURCE_RIGHT, -1, -1, 1);
        if (right.getIsall()) { return ALL; }
        Collection<String> ids = Arrays.asList(NoticeSupport.clean(byDepartment
                ? right.getDepartmentids() : right.getSubcompanyids()).split("[,;\\s]+"));
        Collection<String> empty = Collections.emptySet();
        return byDepartment ? new NoticeRecipientScope(empty, ids, empty)
                : new NoticeRecipientScope(empty, empty, ids);
    }

    boolean allowsUser(long id, long department, long company) {
        return this == ALL || users.contains(id) || departments.contains(department) || companies.contains(company);
    }

    private static Set<Long> positiveIds(Collection<String> values) {
        Set<Long> result = new LinkedHashSet<>();
        if (values != null) {
            for (String value : values) {
                String id = NoticeSupport.clean(value);
                if (id.matches("[0-9]{1,10}")) {
                    long number = Long.parseLong(id);
                    if (number > 0 && number <= Integer.MAX_VALUE) { result.add(number); }
                }
            }
        }
        return result;
    }
}
