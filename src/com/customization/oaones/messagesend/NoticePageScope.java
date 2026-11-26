package com.customization.oaones.messagesend;

import javax.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.customization.oaones.messagesend.NoticeSupport.*;

final class NoticePageScope {
    static final int MAX_ROUTE = 1000;
    static final NoticePageScope SYSTEM = new NoticePageScope(null, false);

    final String value;
    final boolean repeat;

    NoticePageScope(String value, boolean repeat) {
        this.value = value;
        this.repeat = repeat;
    }

    static NoticePageScope input(HttpServletRequest request, NoticeMapper mapper) {
        String kind = NoticeSupport.input(request, "pageScope", 10);
        if (kind.isEmpty() || "system".equals(kind)) { return SYSTEM; }
        String mode = NoticeSupport.input(request, "reminderMode", 6);
        if (!"once".equals(mode) && !"repeat".equals(mode)) { throw bad("请选择提醒频率"); }
        boolean repeat = "repeat".equals(mode);
        if ("page".equals(kind)) {
            String prefix = clean(NoticeSupport.input(request, "pagePrefix", MAX_ROUTE + 1));
            if (prefix.startsWith("#")) { prefix = prefix.substring(1); }
            if (prefix.length() < 2 || prefix.length() > MAX_ROUTE || !prefix.startsWith("/")
                    || prefix.startsWith("//") || prefix.indexOf('#') >= 0
                    || prefix.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
                throw bad("请输入 # 后的页面路径前缀，例如 /main/workflow/listDoing");
            }
            return new NoticePageScope("p:" + prefix, repeat);
        }
        if ("workflow".equals(kind)) {
            String version = NoticeSupport.input(request, "workflowVersion", 7);
            if (!"all".equals(version) && !"current".equals(version)) { throw bad("请选择流程版本范围"); }
            int id = (int) number(request.getParameter("workflowId"), 1, Integer.MAX_VALUE, "流程 ID");
            if (mapper.workflow(id) == null) { throw bad("所选流程不存在，请重新选择"); }
            return new NoticePageScope(("all".equals(version) ? "a:" : "w:") + id, repeat);
        }
        throw bad("页面范围无效");
    }

    void validateChannels(HttpServletRequest request, boolean popup) {
        if (scoped() && (!popup || !clean(request.getParameter("messageTypeId")).isEmpty()
                || request.getParameter("emailEnabled") != null && !"0".equals(request.getParameter("emailEnabled")))) {
            throw bad("指定页面或流程只能启用强制弹窗");
        }
    }

    static List<Map<String, Object>> options(NoticeMapper mapper, String search) {
        Integer id = positiveId(search);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Workflow workflow : mapper.workflows(search.isEmpty() ? null : like(search), id)) {
            items.add(data("id", String.valueOf(workflow.id), "name", workflow.name,
                    "detail", "流程 ID：" + workflow.id, "typeId", workflow.typeId,
                    "typeName", clean(workflow.typeName), "versionNumber", workflow.versionNumber));
        }
        return items;
    }

    boolean scoped() { return value != null; }
    boolean page() { return scoped() && value.startsWith("p:"); }
    boolean allVersions() { return scoped() && value.startsWith("a:"); }
    String kind() { return !scoped() ? "system" : page() ? "page" : "workflow"; }
    String prefix() { return page() ? value.substring(2) : ""; }
    Integer workflowId() { return scoped() && !page() ? positiveId(value.substring(2)) : null; }

    boolean matches(Context context) {
        if (!scoped()) { return true; }
        if (page()) { return context.route.startsWith(prefix()); }
        Integer id = workflowId();
        if (id == null || context.workflow == null) { return false; }
        if (!allVersions()) { return context.workflow.id == id; }
        Workflow target = context.workflow(id);
        return target != null && context.workflow.family == target.family;
    }

    static final class Workflow {
        final int id;
        final int family;
        final String name;
        final Integer versionNumber;
        Integer typeId;
        String typeName;

        Workflow(int id, Integer activeId, String name, Integer versionNumber) {
            this.id = id;
            this.family = activeId != null && activeId > 0 ? activeId : id;
            this.name = name;
            this.versionNumber = versionNumber;
        }
    }

    static final class Context {
        final String route;
        final Workflow workflow;
        private final NoticeMapper mapper;
        private final Map<Integer, Workflow> versions = new HashMap<>();

        Context(String route, Workflow workflow, NoticeMapper mapper) {
            this.route = route;
            this.workflow = workflow;
            this.mapper = mapper;
            if (workflow != null) { versions.put(workflow.id, workflow); }
        }

        static Context input(HttpServletRequest request, NoticeMapper mapper) {
            String route = NoticeSupport.input(request, "pageRoute", MAX_ROUTE);
            String requestId = clean(request.getParameter("workflowRequestId"));
            Integer createId = positiveId(request.getParameter("workflowCreateId"));
            Workflow workflow = null;
            if (createId != null && requestId.isEmpty()) {
                Workflow requested = mapper.workflow(createId);
                if (requested != null) {
                    workflow = requested.family == requested.id ? requested : mapper.workflow(requested.family);
                }
            }
            return new Context(route, workflow, mapper);
        }

        Workflow workflow(int id) {
            if (!versions.containsKey(id)) { versions.put(id, mapper.workflow(id)); }
            return versions.get(id);
        }

        boolean hasTarget() { return !route.isEmpty() || workflow != null; }

        String cursorKey() { return route + "\n" + (workflow == null ? "" : workflow.id); }
    }

    private static Integer positiveId(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,9}")) { return null; }
        long id = Long.parseLong(value);
        return id <= Integer.MAX_VALUE ? (int) id : null;
    }
}
