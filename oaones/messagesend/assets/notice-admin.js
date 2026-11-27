(function () {
    "use strict";

    const el = id => document.getElementById(id);
    const root = el("noticeAdmin");
    const header = el("noticeAdminHeader");
    const api = OaonesNoticeApi.create(root.dataset.api);
    const editor = el("noticeEditor");
    const fields = editor.elements;
    const fieldset = el("editorFields");
    const editorTabList = el("noticeEditorTabs");
    const editorTabButtons = Array.from(editorTabList.querySelectorAll("[role=tab]"));
    const previewButton = el("previewNotice");
    const saveButton = el("saveNotice");
    const filter = el("adminFilter");
    const list = el("adminList");
    const editorStatus = el("editorStatus");
    const editorTooltip = el("noticeEditorTooltip");
    const listStatus = el("adminListStatus");
    const previewDialog = el("noticePreviewDialog");
    const previewType = el("noticePreviewType");
    const previewImages = OaonesNoticeImageViewer.bind(el("noticePreviewBody"));
    const attachmentFile = el("noticeAttachmentFile");
    const attachmentTools = el("noticeAttachmentTools");
    const attachmentButtons = { image: el("noticeAttachmentImage"), file: el("noticeAttachmentLink") };
    const attachments = OaonesNoticeAttachments;
    const richEditor = el("noticeRichEditor");
    const rich = OaonesRichText.init({
        mount: richEditor,
        input: "noticeRichHtml",
        placeholder: "请输入通知正文",
        toolbar: "standard"
    });
    rich.body.setAttribute("aria-labelledby", "noticeRichLabel");
    const richToolbar = richEditor.querySelector(".rt-tool");
    const richImages = OaonesNoticeRichImage.bind(richEditor, rich, el("noticeImageSelection"));
    const date = window.OaonesDate;
    const dates = ["effectiveAt", "expiresAt"];
    date.init(editor);
    const report = OaonesNoticeReport.create(api);
    const reportButton = el("noticeReadReport");
    const kinds = { users: "人员", roles: "角色", companies: "分部", departments: "部门" };
    const hireKinds = ["companies", "departments", "allSystem"];
    const publications = {
        draft: "草稿", published: "已发布", paused: "已暂停", withdrawn: "已取消发布", deleted: "已删除"
    };
    const transitions = {
        draft: ["publish", "delete"], published: ["pause", "withdraw", "delete"],
        paused: ["resume", "withdraw", "delete"], withdrawn: ["publish", "delete"], deleted: []
    };
    const transitionPrompts = {
        publish: "发布后，通知在有效期内按已保存的推送范围和渠道生效。",
        resume: "恢复后，通知在有效期内继续提醒。",
        pause: "暂停后，未读人员看不到此通知；已读人员仍可在历史通知中查看正文。",
        withdraw: "取消发布后，所有人都无法在通知中查看此通知，包括已读人员。",
        delete: "删除后，未读人员看不到此通知；已读人员点开历史标题时仅显示“已删除”。此操作不可恢复。"
    };
    const publicationActions = el("noticePublicationActions");
    const systemMessage = el("noticeSystemMessage");
    let delivery = { messageTypes: [], emailAvailable: false };
    let noticeTypes = OaonesNoticeApi.typeCatalog([]);
    let current;
    let range;
    let allSystem;
    let hireScopes;
    let savedValues;
    let drafts;
    let format;
    let editorRequest = 0;
    let previewRequest = 0;
    let applied = {};
    let saving = false;
    let uploading = false;
    let attachmentTarget;
    let feedbackAnchor;
    let previousDescription;
    const editorTabs = OaonesTabs.bind({
        root: editor,
        buttons: editorTabButtons,
        initial: "settings",
        onChange(key) {
            editorTabButtons.forEach(tab => { tab.tabIndex = tab.dataset.tab === key ? 0 : -1; });
            date.close();
            previewRequest++;
            clearEditorFeedback();
        }
    });
    const adminPager = OaonesNoticeListPager.create({
        el: el("adminPager"),
        load: page => api.get("admin.list", { page, ...applied }),
        onLoading() { listStatus.textContent = "正在加载通知…"; },
        onData(page) {
            list.replaceChildren(...page.items.map(listItem));
            listStatus.textContent = page.items.length ? "" : "未找到通知";
        },
        onError(error) { listStatus.textContent = error.message; }
    });
    setEditingDisabled(true);

    function positionEditorTooltip() {
        if (editorTooltip.hidden) { return; }
        const gap = 8;
        const { clientWidth, clientHeight } = document.documentElement;
        const { width, height } = editorTooltip.getBoundingClientRect();
        const anchor = feedbackAnchor.getBoundingClientRect();
        const headerBottom = header.getBoundingClientRect().bottom;
        const visible = anchor.width && anchor.height && anchor.top < clientHeight
            && (header.contains(feedbackAnchor) || anchor.bottom > headerBottom)
            && anchor.right > 0 && anchor.left < clientWidth;
        const left = visible ? anchor.left : clientWidth - width - gap;
        // 发布成功后原按钮可能隐藏，提示也要留在操作栏下方。
        const minTop = headerBottom + gap;
        let top = minTop;
        if (visible) {
            const below = anchor.bottom + gap;
            top = below + height <= clientHeight - gap ? below : anchor.top - height - gap;
        }
        editorTooltip.style.left = Math.max(gap, Math.min(left, clientWidth - width - gap)) + "px";
        editorTooltip.style.top = Math.max(minTop, top) + "px";
    }

    function clearEditorFeedback() {
        if (!feedbackAnchor) { return; }
        if (previousDescription === null) { feedbackAnchor.removeAttribute("aria-describedby"); }
        else { feedbackAnchor.setAttribute("aria-describedby", previousDescription); }
        feedbackAnchor = null;
        editorTooltip.hidden = true;
        editorTooltip.textContent = "";
        editorStatus.textContent = "";
    }

    function showEditorFeedback(anchor, message) {
        clearEditorFeedback();
        feedbackAnchor = anchor;
        previousDescription = anchor.getAttribute("aria-describedby");
        editorTooltip.textContent = message;
        editorTooltip.hidden = false;
        positionEditorTooltip();
        anchor.setAttribute("aria-describedby", [previousDescription, editorTooltip.id].filter(Boolean).join(" "));
        editorStatus.textContent = message;
    }

    function revealEditorField(control) {
        const panel = control.closest("[data-tab-panel]");
        if (panel && panel.dataset.tabPanel !== editorTabs.active()) {
            editorTabs.switchTo(panel.dataset.tabPanel);
        }
    }

    function showFieldFeedback(control, message) {
        revealEditorField(control);
        control.focus();
        showEditorFeedback(control, message);
    }

    function focusRange(kind, selector) {
        const group = el("noticeRange").querySelector('[data-scope="' + kind + '"]');
        (group?.querySelector(selector) || el("noticeRange").querySelector("button:not(:disabled)"))?.focus();
    }

    function hireCheckbox(kind) {
        const label = document.createElement("label");
        const input = document.createElement("input");
        const caption = document.createElement("span");
        label.className = "notice-check";
        input.type = "checkbox";
        input.dataset.hire = kind;
        input.checked = hireScopes.has(kind);
        input.disabled = kind === "allSystem" ? !allSystem || !delivery.allSystemAllowed
            : !range[kind].length || (Boolean(range.users.length) && !input.checked);
        input.setAttribute("aria-label", (kinds[kind] || "全系统") + "：仅新员工");
        caption.textContent = "新员工";
        input.addEventListener("change", () => {
            if (input.checked) { hireScopes.add(kind); }
            else { hireScopes.delete(kind); }
            renderRange();
            focusRange(kind, "input[data-hire]");
        });
        label.append(input, caption);
        return label;
    }

    function renderRange() {
        const target = el("noticeRange");
        target.replaceChildren();
        Object.keys(kinds).forEach(kind => {
            const group = document.createElement("div");
            group.className = "notice-range-group";
            group.dataset.scope = kind;
            const row = document.createElement("div");
            row.className = "notice-range-row";
            const trigger = document.createElement("button");
            trigger.type = "button";
            trigger.className = "notice-button";
            trigger.textContent = "选择" + kinds[kind];
            trigger.disabled = allSystem || (kind === "users" && hireScopes.size > 0);
            trigger.setAttribute("aria-haspopup", "dialog");
            trigger.addEventListener("click", () => openPicker(kind, trigger));
            row.append(trigger);
            if (hireKinds.includes(kind)) { row.append(hireCheckbox(kind)); }
            group.append(row);
            if (range[kind].length) {
                const selected = document.createElement("div");
                selected.className = "notice-range-selected";
                range[kind].forEach(item => {
                    const chip = document.createElement("button");
                    chip.type = "button";
                    chip.className = "notice-chip notice-remove";
                    chip.textContent = item.name + (item.organization ? " · " + item.organization : "") + " ×";
                    chip.setAttribute("aria-label", "移除" + kinds[kind] + " " + item.name);
                    chip.addEventListener("click", () => {
                        const index = range[kind].indexOf(item);
                        range[kind].splice(index, 1);
                        if (!range[kind].length) { hireScopes.delete(kind); }
                        renderRange();
                        focusRange(kind, "button:not(:disabled)");
                    });
                    selected.append(chip);
                });
                group.append(selected);
            }
            target.append(group);
        });
        const allGroup = document.createElement("div");
        allGroup.className = "notice-range-group";
        allGroup.dataset.scope = "allSystem";
        const allRow = document.createElement("div");
        allRow.className = "notice-range-row";
        const label = document.createElement("label");
        label.className = "notice-check";
        const input = document.createElement("input");
        const caption = document.createElement("span");
        input.type = "checkbox";
        input.id = "noticeAllSystem";
        input.checked = allSystem;
        input.disabled = !allSystem && (!delivery.allSystemAllowed || Object.values(range).some(items => items.length));
        input.setAttribute("aria-describedby", "noticeScopeHint");
        input.addEventListener("change", () => {
            allSystem = input.checked;
            if (!allSystem) { hireScopes.delete("allSystem"); }
            renderRange();
            focusRange("allSystem", "#noticeAllSystem:not(:disabled)");
        });
        caption.textContent = "全系统";
        label.append(input, caption);
        allRow.append(label, hireCheckbox("allSystem"));
        allGroup.append(allRow);
        target.append(allGroup);
        el("noticeScopeHint").textContent = (delivery.allSystemAllowed
            ? "全系统与其他范围互斥。"
            : "当前人员分权不允许选择全系统。") + "人员可以和角色同时选择，但不能和新员工同时选择。";
        showHireOptions();
    }

    function organizationFilters(kind) {
        let organizations;
        let company;
        let department;

        function select(container, name) {
            const control = document.createElement("select");
            control.setAttribute("aria-label", name);
            container.append(control);
            return control;
        }

        function fill(control, rows, label) {
            const previous = control.value;
            control.replaceChildren(new Option(label, ""), ...rows.map(row =>
                new Option("\u00a0\u00a0".repeat(row.depth) + row.name, row.id)));
            if (rows.some(row => String(row.id) === previous)) { control.value = previous; }
        }

        function fillDepartments() {
            const rows = organizations.departments.filter(row => !company.value
                || row.companyPath.some(id => String(id) === company.value));
            fill(department, rows, "全部部门");
        }

        return {
            tree: false,
            parentOf: () => null,
            labels: { search: "输入名称或 ID 缩小范围", truncated: "仅显示前 200 项，可按组织、名称或 ID 缩小范围" },
            mountFilters(container, refresh) {
                container.className = "notice-picker-organizations";
                company = select(container, "按分部筛选");
                company.addEventListener("change", () => {
                    if (department) { fillDepartments(); }
                    refresh();
                });
                if (kind === "users") {
                    department = select(container, "按部门筛选");
                    department.addEventListener("change", refresh);
                }
            },
            async loadRows({ keyword }) {
                if (!organizations) {
                    organizations = await api.get("admin.organizations", { kind });
                    fill(company, organizations.companies, "全部分部");
                    if (department) { fillDepartments(); }
                }
                return api.get("admin.options", {
                    kind, keyword, companyId: company.value, departmentId: department?.value
                });
            },
            optionHtml(row) {
                const escape = OaonesPicker.esc;
                return '<span class="notice-picker-item"><span class="oa-picker-name">' + escape(row.name)
                    + '</span><span class="oa-picker-path">' + escape(row.detail) + '</span></span>';
            }
        };
    }

    function openPicker(kind, trigger) {
        const otherTargets = Object.keys(kinds).filter(key => key !== kind)
            .reduce((total, key) => total + range[key].length, 0);
        const maxSelected = 100 - otherTargets;
        if (maxSelected === 0) {
            showEditorFeedback(trigger, "推送范围最多可选 100 项");
            return;
        }
        const editorVersion = editorRequest;
        window.OaonesPicker.open({
            key: "notice-" + kind,
            title: "选择" + kinds[kind],
            multiple: true,
            maxSelected,
            pageSize: 15,
            remoteSearch: true,
            initialSelected: range[kind],
            labels: { search: "输入名称或 ID 缩小范围" },
            loadRows(context) {
                return api.get("admin.options", { kind, keyword: context.keyword }).then(data => data.items);
            },
            ...(kind === "users" || kind === "departments" ? organizationFilters(kind) : {}),
            onConfirm(selection) {
                if (editorVersion !== editorRequest) { return; }
                range[kind] = selection.items.map(item => ({
                    id: item.id, name: item.name, detail: item.detail, parentId: item.raw?.parentId,
                    organization: item.raw?.organization
                }));
                if (!range[kind].length) { hireScopes.delete(kind); }
                renderRange();
                requestAnimationFrame(() => focusRange(kind, "button:not(:disabled)"));
            }
        });
    }

    function setEditingDisabled(disabled) {
        fieldset.disabled = disabled;
        previewButton.disabled = saveButton.disabled = disabled;
        rich.setDisabled(disabled);
        richImages.refresh();
        Object.values(attachmentButtons).forEach(button => { button.disabled = disabled; });
        publicationActions.querySelectorAll("button").forEach(button => { button.disabled = disabled; });
        if (disabled) { date.close(); }
    }

    function renderBody() {
        const visual = format === "richtext";
        richImages.select(null);
        el("noticeSourceField").hidden = visual;
        fields.body.disabled = visual;
        el("noticeRichField").hidden = !visual;
        const toolbar = visual ? richToolbar : attachmentTools;
        Object.values(attachmentButtons).forEach(button => {
            button.classList.toggle("rt-btn", visual);
            button.classList.toggle("notice-button", !visual);
            if (button.parentElement !== toolbar) { toolbar.append(button); }
        });
        attachmentTools.hidden = visual;
        if (!visual) { fields.body.value = drafts[format] || ""; }
    }

    function body() {
        return format === "richtext" ? attachments.richTextHtml(rich) : fields.body.value;
    }

    function selectAttachment(kind, trigger) {
        if (fieldset.disabled || uploading) { return; }
        if (!root.dataset[kind + "Category"]) {
            showEditorFeedback(trigger, `请在 oaones.messagesend.properties 中配置${kind === "image" ? "图片" : "文件"}目录`);
            return;
        }
        const selection = window.getSelection();
        const range = selection.rangeCount ? selection.getRangeAt(0) : null;
        const caret = format === "richtext" && range && rich.body.contains(range.commonAncestorContainer)
            ? range.cloneRange() : null;
        caret?.collapse(false);
        attachmentTarget = { kind, trigger, caret, offset: fields.body.selectionEnd, format, version: editorRequest };
        attachmentFile.value = "";
        attachmentFile.accept = kind === "image" ? attachments.imageAccept : "";
        attachmentFile.click();
    }

    async function insertAttachment() {
        const target = attachmentTarget;
        const file = attachmentFile.files[0];
        attachmentTarget = null;
        if (!file || !target || target.version !== editorRequest || target.format !== format || fieldset.disabled) { return; }

        const label = target.kind === "image" ? "图片" : "文件";
        uploading = true;
        previewRequest++;
        setEditingDisabled(true);
        editorTabButtons.forEach(button => { button.disabled = true; });
        showEditorFeedback(target.trigger, "正在上传" + label + "…");
        try {
            const result = await attachments.upload(api, root.dataset, target.kind, file);
            const markup = attachments.markup(result, format);
            if (body().length + markup.length > fields.body.maxLength) { throw new Error("正文过长，无法插入" + label); }

            setEditingDisabled(false);
            if (format === "richtext") {
                if (!attachments.insertRichText(rich, target.caret, markup)) { throw new Error("无法在正文插入" + label); }
                if (result.kind === "image") {
                    richImages.select(Array.from(rich.body.querySelectorAll("img[src]"))
                        .find(image => image.getAttribute("src") === result.url));
                }
            } else {
                fields.body.setRangeText(markup, target.offset, target.offset, "end");
                fields.body.focus();
            }
            clearEditorFeedback();
        } catch (error) {
            showEditorFeedback(target.trigger, error.message);
        } finally {
            uploading = false;
            editorTabButtons.forEach(button => { button.disabled = false; });
            setEditingDisabled(false);
        }
    }

    function showHireOptions() {
        const enabled = hireScopes.size > 0;
        fields.newEmployeeDays.disabled = !enabled;
        el("noticeHireOptions").hidden = !enabled;
    }

    const workflowButton = el("noticeWorkflowPicker");
    const currentWorkflowVersion = fields.workflowVersion.querySelector('option[value="current"]');
    let workflowName = "";
    let workflowVersionNumber = null;

    function isTargeted() { return fields.pageScope.value !== "system"; }

    function workflowVersionLabel(number) { return "V" + (number ?? 1); }

    function showPageScope() {
        const page = fields.pageScope.value === "page";
        const workflow = fields.pageScope.value === "workflow";
        const targeted = isTargeted();
        el("noticePageTarget").hidden = !page;
        fields.pagePrefix.disabled = !page;
        el("noticeWorkflowTarget").hidden = !workflow;
        fields.workflowId.disabled = fields.workflowVersion.disabled = !workflow;
        workflowButton.disabled = !workflow;
        workflowButton.textContent = workflowName || "选择流程";
        workflowButton.title = workflowName;
        currentWorkflowVersion.textContent = fields.workflowId.value && fields.workflowVersion.value === "current"
            ? "仅当前版本（" + workflowVersionLabel(workflowVersionNumber) + "）"
            : "仅当前版本";
        const hint = el("noticePageScopeHint");
        hint.hidden = !targeted;
        hint.textContent = (page ? "从 # 后第一个字符起匹配前缀。"
            : fields.workflowVersion.value === "all" ? "匹配同一流程的各个版本。"
                : "仅匹配此处选中的版本，流程发布新版后不会自动切换。")
            + (workflow ? " 打开尚未保存的新建表单时触发。" : "")
            + " 仅支持强制弹窗；循环显示在每次重新进入匹配页面时触发。";
        fields.popupEnabled.disabled = targeted;
        if (targeted) {
            fields.popupEnabled.checked = true;
            systemMessage.checked = fields.emailEnabled.checked = false;
        }
        systemMessage.disabled = targeted || (!delivery.messageTypes.length && !systemMessage.checked);
        fields.emailEnabled.disabled = targeted || (!delivery.emailAvailable && !fields.emailEnabled.checked);
        el("noticeEmailStatus").hidden = targeted || delivery.emailAvailable;
        showRepeatOptions();
        showDeliveryOptions();
    }

    function openWorkflowPicker() {
        const version = editorRequest;
        const showVersion = fields.workflowVersion.value === "current";
        window.OaonesPicker.open({
            key: "notice-workflow",
            title: "选择流程",
            multiple: false,
            singleSelectionViews: true,
            tree: true,
            mode: "tree",
            remoteSearch: true,
            initialSelected: fields.workflowId.value ? [{
                id: fields.workflowId.value, name: workflowName, versionNumber: workflowVersionNumber
            }] : [],
            labels: { search: "输入流程名称或 ID" },
            async loadRows({ keyword }) {
                const { items } = await api.get("admin.options", { kind: "workflows", keyword });
                const types = new Map();
                const workflows = items.map(item => {
                    const parentId = "workflow-type-" + (item.typeName ? item.typeId : "uncategorized");
                    if (!types.has(parentId)) {
                        types.set(parentId, {
                            id: parentId, name: item.typeName || "未分类", selectable: false, groupOnly: true
                        });
                    }
                    return { ...item, parentId, badge: showVersion ? workflowVersionLabel(item.versionNumber) : "" };
                });
                return [...types.values(), ...workflows];
            },
            onConfirm(selection) {
                if (version !== editorRequest || fields.pageScope.value !== "workflow") { return; }
                const item = selection.items[0];
                fields.workflowId.value = item?.id || "";
                workflowName = item?.name || "";
                workflowVersionNumber = item?.raw?.versionNumber ?? null;
                clearEditorFeedback();
                showPageScope();
            }
        });
    }

    function showRepeatOptions() {
        const enabled = !isTargeted() && fields.reminderMode.value === "repeat";
        el("noticeRepeatOptions").hidden = !enabled;
        fields.repeatUnit.disabled = !enabled;
        fields.repeatEvery.disabled = !enabled;
        fields.repeatEvery.max = fields.repeatUnit.value === "day" ? 365 : 8760;
    }

    function showDeliveryOptions() {
        const enabled = !isTargeted() && systemMessage.checked;
        el("noticeMessageTypeField").hidden = !enabled;
        fields.messageTypeId.disabled = !enabled;
        el("noticeMessageStatus").hidden = isTargeted() || Boolean(delivery.messageTypes.length);
    }

    function setTypeOptions(record) {
        const currentType = String(record?.type ?? "");
        fields.type.replaceChildren(new Option("请选择", ""), ...noticeTypes.active.map(
            item => new Option(item.name, item.id)));
        fields.type.value = noticeTypes.active.some(item => String(item.id) === currentType) ? currentType : "";
    }

    function setDeliveryOptions(record) {
        const type = record?.messageTypeId || "";
        fields.messageTypeId.replaceChildren(new Option("请选择消息类型", ""), ...delivery.messageTypes.map(
            item => new Option(item.name, item.id)));
        if (type && !delivery.messageTypes.some(item => item.id === type)) {
            const unavailable = new Option("已停用或不可用的消息类型（" + type + "）", type);
            unavailable.disabled = true;
            fields.messageTypeId.add(unavailable);
        }
        fields.messageTypeId.value = type;
        systemMessage.checked = Boolean(type);
        fields.emailEnabled.checked = Boolean(record?.emailEnabled);
        el("noticeMessageStatus").textContent = "请先在 OA 消息中心启用关联了自定义消息来源的消息类型。";
    }

    function publicationText(notice) {
        return (publications[notice.publication] || "未知状态") + (notice.publishedAt
            ? " · 发布人：" + (notice.publisher || "—") + " · 发布日期：" + notice.publishedAt.replace("T", " ")
            : "");
    }

    function showPublication(record) {
        const meta = el("noticePublicationMeta");
        meta.hidden = !record;
        meta.textContent = record ? publicationText(record) : "";
        const available = transitions[record?.publication] || [];
        publicationActions.hidden = !available.length;
        publicationActions.querySelectorAll("button").forEach(button => {
            button.hidden = !available.includes(button.dataset.transition);
        });
    }

    function resetEditor(record) {
        editorRequest++;
        previewRequest++;
        current = record;
        editor.reset();
        fields.pageScope.value = record?.pageScope || "system";
        fields.pagePrefix.value = record?.pagePrefix || "";
        fields.workflowId.value = record?.workflowId || "";
        fields.workflowVersion.value = record?.workflowId ? record.workflowVersion : "all";
        workflowName = record?.workflowName || "";
        workflowVersionNumber = record?.workflowVersionNumber ?? null;
        date.close();
        dates.forEach(key => date.set(fields[key], record?.[key] || ""));
        clearEditorFeedback();
        range = Object.fromEntries(Object.keys(kinds).map(kind => [kind, record?.range?.[kind] || []]));
        allSystem = Boolean(record?.allSystem);
        hireScopes = new Set(record?.newEmployeeScopes || []);
        el("adminEditorTitle").textContent = record?.publication === "deleted" ? "已删除的通知" : record ? "编辑通知" : "新增通知";
        if (record) {
            ["title", "summary", "bodyFormat", "reminderMode",
                "repeatUnit", "repeatEvery"].forEach(key => {
                fields[key].value = record[key];
            });
            fields.popupEnabled.checked = record.popupEnabled;
            if (record.newEmployeeDays) { fields.newEmployeeDays.value = record.newEmployeeDays; }
        }
        el("noticeLegacyScope").hidden = !record?.legacyScope;
        el("noticeLegacyHireScope").hidden = !record?.legacyHireScope;
        saveButton.textContent = !record || record.publication === "draft" ? "保存草稿" : "保存修改";
        format = fields.bodyFormat.value;
        drafts = format === "richtext" ? {} : { [format]: record?.body || "" };
        rich.setHtml(format === "richtext" ? record.body : "");
        renderBody();
        setTypeOptions(record);
        setDeliveryOptions(record);
        showPageScope();
        report.close();
        reportButton.hidden = !record || record.publication === "draft";
        reportButton.disabled = false;
        showPublication(record);
        setEditingDisabled(false);
        renderRange();
        savedValues = JSON.stringify(editorValues());
        setEditingDisabled(record ? record.publication === "deleted" : !noticeTypes.active.length);
    }

    function listItem(notice) {
        const row = document.createElement("li");
        const button = document.createElement("button");
        const title = document.createElement("strong");
        const tag = document.createElement("span");
        const meta = document.createElement("span");
        button.type = "button";
        button.dataset.id = notice.id;
        button.className = "notice-admin-item";
        title.textContent = notice.title;
        tag.className = "notice-chip";
        tag.textContent = noticeTypes.label(notice.type);
        meta.className = "notice-admin-meta";
        const mode = notice.reminderMode === "repeat" ? "循环显示" : "单次提醒";
        const channels = [notice.popupEnabled && "强制弹窗", notice.messageTypeId && "系统消息",
            notice.emailEnabled && "邮件提醒"].filter(Boolean);
        meta.textContent = publicationText(notice) + "；生效：" + notice.effectiveAt.replace("T", " ") + " · "
            + (channels.length ? channels.join("、") + " · " + mode : "未启用提醒");
        button.append(tag, title, meta);
        row.append(button);
        return row;
    }

    function resetList() {
        adminPager.reset();
        list.replaceChildren();
        adminPager.reload();
    }

    async function edit(button) {
        if (saving || uploading) { return; }
        const request = ++editorRequest;
        setEditingDisabled(true);
        report.close();
        reportButton.disabled = true;
        showEditorFeedback(button, "正在加载通知详情…");
        try {
            const notice = await api.get("admin.detail", { id: button.dataset.id });
            if (request !== editorRequest) { return; }
            resetEditor(notice);
            editorTabs.switchTo("settings");
            fields.title.focus();
        } catch (error) {
            if (request !== editorRequest) { return; }
            showEditorFeedback(button, error.message);
            setEditingDisabled(current?.publication === "deleted");
            reportButton.disabled = false;
        }
    }

    function editorValues() {
        const values = Object.fromEntries(new FormData(editor));
        // 公共控件以空格显示日期与时间；接口仍按业务时区接收 ISO 本地时间。
        for (const key of dates) { values[key] = date.value(fields[key]).replace(" ", "T"); }
        values.body = body();
        values.popupEnabled = fields.popupEnabled.checked ? 1 : 0;
        values.messageTypeId = systemMessage.checked ? fields.messageTypeId.value : "";
        values.emailEnabled = fields.emailEnabled.checked ? 1 : 0;
        for (const kind of Object.keys(kinds)) { values[kind] = range[kind].map(item => item.id).join(","); }
        values.allSystem = allSystem ? 1 : 0;
        values.newEmployeeScopes = hireKinds.filter(kind => hireScopes.has(kind)).join(",");
        return values;
    }

    async function save(event) {
        event.preventDefault();
        if (saving || fieldset.disabled) { return; }
        const button = event.submitter || saveButton;
        const values = editorValues();
        if (values.pageScope === "workflow" && !values.workflowId) {
            showFieldFeedback(workflowButton, "请先选择流程");
            return;
        }
        const comparable = value => /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value) ? value + ":00" : value;
        if (values.effectiveAt && values.expiresAt && comparable(values.expiresAt) < comparable(values.effectiveAt)) {
            showFieldFeedback(fields.expiresAt, "失效时间不能早于生效时间");
            return;
        }
        if (current?.legacyHireScope && !el("noticeConfirmLegacyHire").checked) {
            showFieldFeedback(el("noticeConfirmLegacyHire"), "请先核对并确认旧通知的推送范围");
            return;
        }
        if (current) {
            values.id = current.id;
            values.rowVersion = current.rowVersion;
        }
        saving = true;
        const isDraft = !current || current.publication === "draft";
        previewRequest++;
        setEditingDisabled(true);
        showEditorFeedback(button, "正在保存通知…");
        try {
            const result = await api.post("admin.save", values);
            await refreshSaved(result.id, isDraft ? "草稿已保存，可以发布" : "通知修改已保存", button);
        } catch (error) {
            showEditorFeedback(button, error.message);
        } finally {
            setEditingDisabled(current?.publication === "deleted");
            saving = false;
        }
    }

    async function refreshSaved(id, message, button) {
        resetList();
        try {
            const record = await api.get("admin.detail", { id });
            resetEditor(record);
            showEditorFeedback(button, message);
        } catch (error) {
            resetEditor(null);
            editorTabs.switchTo("settings");
            showEditorFeedback(button, message + "。无法重新加载详情：" + error.message);
        }
    }

    function requestTransition(button) {
        if (!current || saving || fieldset.disabled) { return; }
        const action = button.dataset.transition;
        const record = current;
        const request = editorRequest;
        const dirty = savedValues !== JSON.stringify(editorValues());
        if (dirty && (action === "publish" || action === "resume")) {
            showEditorFeedback(button, "请先保存修改，再" + button.textContent);
            return;
        }
        clearEditorFeedback();
        const message = transitionPrompts[action] + (dirty ? "本次未保存的编辑不会保留。" : "");
        OaonesToast.confirm(message, async () => {
            if (request !== editorRequest || saving || uploading) { return; }
            saving = true;
            previewRequest++;
            setEditingDisabled(true);
            showEditorFeedback(button, "正在" + button.textContent + "…");
            try {
                await api.post("admin.transition", { id: record.id, rowVersion: record.rowVersion, transition: action });
                const done = action === "resume" ? "已恢复发布"
                    : "已" + button.textContent;
                await refreshSaved(record.id, done, button);
            } catch (error) {
                showEditorFeedback(button, error.message);
            } finally {
                saving = false;
                setEditingDisabled(current?.publication === "deleted");
            }
        }, { title: button.textContent, okText: button.textContent, danger: action === "delete" });
    }

    async function showPreview(event) {
        const button = event.currentTarget;
        const request = ++previewRequest;
        const editing = editorRequest;
        const title = fields.title.value.trim() || "未填写标题";
        const type = noticeTypes.label(fields.type.value);
        showEditorFeedback(button, "正在渲染预览…");
        try {
            const result = await api.post("admin.preview", { body: body(), bodyFormat: format });
            if (request !== previewRequest || editing !== editorRequest) { return; }
            el("noticePreviewTitle").textContent = title;
            previewType.textContent = type;
            previewType.hidden = !type;
            previewImages.render(result.html);
            previewDialog.showModal();
            clearEditorFeedback();
        } catch (error) {
            if (request === previewRequest && editing === editorRequest) { showEditorFeedback(button, error.message); }
        }
    }

    async function initialize() {
        try {
            await api.session();
            const context = await api.get("admin.context");
            delivery = { ...delivery, ...context };
            noticeTypes = OaonesNoticeApi.typeCatalog(context.noticeTypes);
            filter.elements.type.replaceChildren(new Option("全部类型", ""), ...noticeTypes.active.map(
                item => new Option(item.name, item.id)));
            el("noticeTimezone").textContent = "业务时区 " + context.timezone;
            el("adminStatus").textContent = context.noticeTypeStatus || "";
            el("newNotice").disabled = !noticeTypes.active.length;
            resetEditor(null);
            resetList();
        } catch (error) {
            el("adminStatus").textContent = error.message;
        }
    }

    // 顶栏换行后也为字段聚焦和表单校验留出空间，避免控件被遮住。
    new ResizeObserver(() => {
        document.documentElement.style.scrollPaddingTop = (header.offsetHeight + 8) + "px";
        positionEditorTooltip();
    }).observe(header);
    window.addEventListener("resize", positionEditorTooltip);
    window.addEventListener("scroll", positionEditorTooltip, true);
    document.addEventListener("click", event => {
        if (feedbackAnchor && !feedbackAnchor.contains(event.target) && !editorTooltip.contains(event.target)) {
            clearEditorFeedback();
        }
    }, true);
    document.addEventListener("keydown", event => {
        if (event.key === "Escape" && feedbackAnchor) { clearEditorFeedback(); }
    });
    editorTabList.addEventListener("keydown", event => {
        const index = editorTabButtons.indexOf(event.target);
        const count = editorTabButtons.length;
        const next = editorTabButtons[{
            ArrowLeft: (index + count - 1) % count,
            ArrowRight: (index + 1) % count,
            Home: 0,
            End: count - 1
        }[event.key]];
        if (!next) { return; }
        event.preventDefault();
        editorTabs.switchTo(next.dataset.tab);
        next.focus();
    });
    editor.addEventListener("input", clearEditorFeedback);
    editor.addEventListener("invalid", event => {
        // 原生校验聚焦前，先显示第一个校验失败的字段。
        if (event.target === editor.querySelector("input:invalid, select:invalid, textarea:invalid")) {
            revealEditorField(event.target);
        }
    }, true);
    editor.addEventListener("submit", save);
    fields.bodyFormat.addEventListener("change", () => {
        if (format !== "richtext") { drafts[format] = fields.body.value; }
        format = fields.bodyFormat.value;
        previewRequest++;
        clearEditorFeedback();
        renderBody();
    });
    Object.entries(attachmentButtons).forEach(([kind, button]) => {
        button.addEventListener("mousedown", event => {
            if (format === "richtext") { event.preventDefault(); }
        });
        button.addEventListener("click", () => selectAttachment(kind, button));
    });
    attachmentFile.addEventListener("change", insertAttachment);
    publicationActions.addEventListener("click", event => {
        const button = event.target.closest("button[data-transition]");
        if (button) { requestTransition(button); }
    });
    fields.pageScope.addEventListener("change", showPageScope);
    fields.workflowVersion.addEventListener("change", showPageScope);
    workflowButton.addEventListener("click", openWorkflowPicker);
    fields.reminderMode.addEventListener("change", showRepeatOptions);
    fields.repeatUnit.addEventListener("change", showRepeatOptions);
    systemMessage.addEventListener("change", showDeliveryOptions);
    reportButton.addEventListener("click", () => { if (current && !saving) { report.open(current); } });
    previewButton.addEventListener("click", showPreview);
    el("newNotice").addEventListener("click", () => {
        if (!saving && !uploading) {
            resetEditor(null);
            editorTabs.switchTo("settings");
            fields.title.focus();
        }
    });
    list.addEventListener("click", event => {
        const button = event.target.closest("button[data-id]");
        if (button) { edit(button); }
    });
    filter.addEventListener("submit", event => {
        event.preventDefault();
        applied = Object.fromEntries(new FormData(filter));
        resetList();
    });
    filter.addEventListener("reset", () => {
        applied = {};
        resetList();
    });
    OaonesNoticeSplitter.init(el("noticeAdminLayout"), el("noticeAdminSplitter"), el("noticeAdminListPane"),
        { ratio: 0.34, minList: 220, minContent: 320 });
    initialize();
})();
