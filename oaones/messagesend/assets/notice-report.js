(function () {
    "use strict";

    const el = id => document.getElementById(id);
    const limit = 30;
    const statusNames = {
        sent: "已处理", sending: "发送中", pending: "待发送", retry: "待重试", failed: "发送失败", noEmail: "无可用邮箱"
    };
    const dateText = value => value?.replace("T", " ");

    function create(api) {
        const dialog = el("readReport");
        const content = el("readReportContent");
        const pagerElement = el("readReportPager");
        const confirm = el("readReportConfirm");
        const filter = el("readReportFilter");
        const tabs = el("readReportChannels");
        const viewFilters = el("readReportViewFilters");
        const checkAll = el("readReportCheckAll");
        const batch = el("readReportDelete");
        const clear = el("readReportClear");
        const status = el("readReportStatus");
        const feedback = el("readReportFeedback");
        const closeButton = el("readReportClose");
        const progress = el("readReportProgress");
        const selected = new Set();
        let notice, channel, keyword, viewStatus, page, pending, mutating;

        const pager = OaonesTable.cursorPager({
            el: pagerElement,
            pageSizes: [10, 20],
            async load(afterUserId, { pageSize }) {
                const data = await api.get("admin.reads", {
                    id: notice.id, channel, afterUserId, keyword, pageSize,
                    viewStatus: channel === "popup" ? viewStatus : undefined
                });
                if (!Array.isArray(data?.items)) { throw new Error("查看统计数据不完整"); }
                return { ...data, nextCursor: data.nextUserId };
            },
            onLoading() {
                page = null;
                content.scrollTop = 0;
                status.textContent = "正在加载查看统计…";
                progress.hidden = el("readReportTable").hidden = el("readReportEmpty").hidden = true;
                syncSelection();
            },
            onData: render,
            onError(error) { status.textContent = error.message; }
        });

        function syncSelection() {
            const boxes = page && channel === "popup" ? [...el("readReportRows").querySelectorAll("input[data-user-id]")] : [];
            boxes.forEach(box => { box.checked = selected.has(box.dataset.userId); });
            OaonesTable.syncCheckAll(checkAll, boxes.filter(box => box.checked).length, boxes.length);
            batch.disabled = !page || !selected.size;
            batch.textContent = selected.size ? `批量删除（${selected.size}）` : "批量删除";
            clear.disabled = !selected.size;
            el("readReportSelected").textContent = selected.size ? `已选 ${selected.size} / ${limit} 条` : "";
        }

        function row(item) {
            const result = document.createElement("tr");
            const id = String(item.userId);
            const name = `${item.name}（${id}）${item.inRange ? "" : " · 历史收件人"}`;
            const popup = channel === "popup";
            if (popup) {
                const select = result.insertCell();
                if (item.firstViewedAt) {
                    const box = document.createElement("input");
                    box.type = "checkbox";
                    box.setAttribute("aria-label", "选择" + name + "的弹窗记录");
                    box.dataset.userId = id;
                    select.append(box);
                }
            }
            const state = item.status === "sent" && channel === "email" ? "已发送" : statusNames[item.status];
            const values = popup ? [name, dateText(item.firstViewedAt) || "未查看", dateText(item.lastViewedAt) || "—"]
                : [name, state || "—", item.attempts || "—"];
            values.forEach(value => { result.insertCell().textContent = value; });
            const actions = result.insertCell();
            if (item.firstViewedAt || item.canResend) {
                const button = document.createElement("button");
                button.type = "button";
                button.className = "notice-button" + (popup ? " notice-danger" : "");
                button.textContent = popup ? "删除" : "重新发送";
                button.setAttribute("aria-label", popup ? "删除" + name + "的弹窗记录" : "重新发送给" + name);
                button.addEventListener("click", () => ask(popup ? "delete" : "resend", [id]));
                actions.append(button);
            } else {
                actions.textContent = "—";
            }
            return result;
        }

        function render(data) {
            page = data;
            const popup = channel === "popup";
            const grid = el(popup ? "readReportGrid" : "deliveryReportGrid");
            const summary = [];
            if (!data.effective) { summary.push("通知尚未生效"); }
            else if (!data.enabled) { summary.push("此通知未启用该渠道"); }
            else {
                summary.push(`当前范围已${popup ? "查看弹窗" : channel === "email" ? "发送" : "处理"} ${data.viewed} / ${data.total} 人（${data.percentage}%）`);
                if (data.cycleAt) { summary.push(`统计周期起点：${dateText(data.cycleAt)}`); }
            }
            if (!data.available && data.effective && data.enabled && !popup) { summary.push("当前不可重新发送"); }
            if (channel === "message" && data.enabled) { summary.push("实际接收以 OA 消息中心设置为准"); }
            status.textContent = summary.join("；");
            progress.value = data.percentage;
            progress.hidden = !data.effective || !data.enabled;
            el("readReportGrid").hidden = !popup;
            el("deliveryReportGrid").hidden = popup;
            grid.tBodies[0].replaceChildren(...data.items.map(row));
            el("readReportTable").hidden = !data.items.length;
            el("readReportEmpty").hidden = !data.effective || !data.enabled || Boolean(data.items.length);
            if (data.items.length) { OaonesTable.resizable(grid, { min: 68 }); }
            syncSelection();
        }

        function ask(action, users) {
            if (!page || mutating || !users.length) { return; }
            const deleting = action === "delete";
            const label = deleting ? "删除" : "重新发送";
            const params = { id: notice.id, rowVersion: page.rowVersion };
            const after = deleting ? { ...params, userIds: users.join(",") }
                : { ...params, channel, cycle: page.cycle, userId: users[0] };
            pending = { deleting, after, users };
            el("readReportConfirmTitle").textContent = label;
            el("readReportConfirmAction").textContent = label;
            el("readReportConfirmText").textContent = deleting
                ? `删除 ${users.length} 条强制弹窗查看记录？通知仍有效且员工仍在推送范围时，下一次符合页面范围的检查可再次弹出。不会重发系统消息或邮件。`
                : `将为该员工重新排队发送${channel === "email" ? "邮件提醒" : "系统消息"}，由 OA 计划任务处理。确定继续？`;
            confirm.returnValue = "cancel";
            confirm.showModal();
        }

        async function apply({ deleting, after, users }) {
            mutating = true;
            closeButton.disabled = true;
            content.inert = pagerElement.inert = true;
            feedback.textContent = deleting ? "正在删除记录…" : "正在提交重新发送…";
            try {
                const result = await api.post(deleting ? "admin.clearPopupReads" : "admin.resend", after);
                if (deleting) {
                    users.forEach(id => selected.delete(id));
                    feedback.textContent = result.removed ? `已删除 ${result.removed} 条强制弹窗记录。`
                        : "没有需要删除的强制弹窗记录。";
                    pager.reset();
                } else {
                    feedback.textContent = "已提交重新发送，由 OA 计划任务处理。";
                }
                await pager.reload();
            } catch (error) {
                feedback.textContent = error.message;
            } finally {
                mutating = false;
                closeButton.disabled = false;
                content.inert = pagerElement.inert = false;
                closeButton.focus();
            }
        }

        function select(id, checked) {
            if (!checked) { selected.delete(id); }
            else if (selected.has(id) || selected.size < limit) { selected.add(id); }
            else { feedback.textContent = `每次最多批量删除 ${limit} 条记录。`; }
        }

        function loadChannel(next) {
            channel = next;
            selected.clear();
            feedback.textContent = "";
            viewFilters.hidden = el("readReportBatch").hidden = channel !== "popup";
            tabs.querySelectorAll("button").forEach(button => {
                button.setAttribute("aria-pressed", String(button.dataset.channel === channel));
            });
            pager.reset();
            pager.reload();
        }

        function setViewStatus(next) {
            viewStatus = next;
            viewFilters.querySelectorAll("button").forEach(button => {
                button.setAttribute("aria-pressed", String(button.dataset.viewStatus === viewStatus));
            });
        }

        function searchReport() {
            keyword = filter.elements.keyword.value.trim();
            feedback.textContent = "";
            pager.reset();
            pager.reload();
        }

        tabs.addEventListener("click", event => {
            const next = event.target.closest("button[data-channel]")?.dataset.channel;
            if (next && next !== channel) { loadChannel(next); }
        });
        viewFilters.addEventListener("click", event => {
            const next = event.target.closest("button[data-view-status]")?.dataset.viewStatus;
            if (!next || next === viewStatus) { return; }
            setViewStatus(next);
            selected.clear();
            searchReport();
        });
        el("readReportRows").addEventListener("change", event => {
            const box = event.target;
            if (!box.dataset.userId) { return; }
            feedback.textContent = "";
            select(box.dataset.userId, box.checked);
            syncSelection();
        });
        checkAll.title = "全选或取消全选当前页的可删除记录";
        checkAll.addEventListener("change", () => {
            feedback.textContent = "";
            el("readReportRows").querySelectorAll("input[data-user-id]").forEach(box => {
                select(box.dataset.userId, checkAll.checked);
            });
            syncSelection();
        });
        batch.addEventListener("click", () => ask("delete", [...selected]));
        clear.addEventListener("click", () => {
            selected.clear();
            feedback.textContent = "";
            syncSelection();
        });
        filter.addEventListener("submit", event => {
            event.preventDefault();
            searchReport();
        });
        el("readReportRefresh").addEventListener("click", () => {
            feedback.textContent = "";
            pager.reload();
        });
        confirm.addEventListener("close", () => {
            const operation = pending;
            pending = null;
            if (operation && confirm.returnValue === "apply" && dialog.open) { apply(operation); }
        });
        dialog.addEventListener("cancel", event => { if (mutating) { event.preventDefault(); } });
        dialog.addEventListener("close", () => { if (!dialog.open) { pager.reset(); } });
        closeButton.addEventListener("click", () => dialog.close());

        return {
            open(record) {
                if (dialog.open) { return; }
                notice = record;
                el("readReportTitle").textContent = "查看统计 · " + record.title;
                filter.reset();
                keyword = "";
                setViewStatus("all");
                dialog.showModal();
                loadChannel("popup");
            },
            close() { if (dialog.open && !mutating) { dialog.close(); } }
        };
    }

    window.OaonesNoticeReport = { create };
})();
