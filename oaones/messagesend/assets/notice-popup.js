(function () {
    "use strict";

    const el = id => document.getElementById(id);
    const root = el("noticePopup");
    const api = OaonesNoticeApi.create(root.dataset.api);
    let noticeTypes = OaonesNoticeApi.typeCatalog([]);
    let typesRequest;
    const tabs = el("noticeTabs");
    const seen = new Map();
    const viewed = new Set();
    const layout = el("noticeLayout");
    const list = el("noticeList");
    const search = el("noticeSearch");
    const unreadToggle = el("noticeUnreadToggle");
    const closeIcon = el("noticeCloseIcon");
    const readFooter = el("noticeReadFooter");
    const readStatus = el("readStatus");
    const retryRead = el("noticeRetryRead");
    const discard = el("noticeDiscard");
    const listStatus = el("listStatus");
    const detailImages = OaonesNoticeImageViewer.bind(el("noticeBody"));
    const query = new URLSearchParams(location.search);
    const layerFrame = query.get("layer") === "1" && window.parent !== window;
    let portalContext;
    if (layerFrame && root.dataset.mode === "popup") {
        try { portalContext = window.parent.OaonesNoticePortal?.popupContext(); }
        catch (ignore) { /* 非同源父窗口不提供触发上下文。 */ }
    }
    closeIcon.hidden = layerFrame;
    let mode = root.dataset.mode;
    let type = "";
    let keyword = "";
    let unreadOnly = false;
    let detailVersion = 0;
    let selected = null;
    let nextSearch;
    let saving = false;
    let closed = false;
    let readRequest;
    let rendered;
    let displayedPage;
    const pager = OaonesNoticeListPager.create({
        el: el("noticePager"),
        load: loadPage,
        onLoading() { listStatus.textContent = "正在加载通知…"; },
        onData(page) {
            const oldRows = Array.from(list.children);
            const focusedIndex = oldRows.findIndex(row => row.contains(document.activeElement));
            const focusedId = oldRows[focusedIndex]?.firstElementChild.dataset.id;
            list.replaceChildren(...page.items.map(listItem));
            if (focusedId) {
                (list.querySelector(`button[data-id="${focusedId}"]`)
                    || list.children[Math.min(focusedIndex, list.children.length - 1)]?.firstElementChild
                    || unreadToggle).focus({ preventScroll: true });
            }
            if (displayedPage !== page.page) { el("noticeListScroll").scrollTop = 0; }
            displayedPage = page.page;
            listStatus.textContent = page.items.length ? "" : unreadOnly ? "没有符合条件的未读通知" : "没有符合条件的通知";
            // 切到未读筛选只浏览标题，避免未主动打开的通知被连续标为已读。
            if (!unreadOnly && !selected && page.items.length) { showDetail(page.items[0].id); }
        },
        onError(error) { listStatus.textContent = error.message; }
    });

    function loadTypes() {
        if (!typesRequest) {
            typesRequest = api.get("user.context").then(data => {
                noticeTypes = OaonesNoticeApi.typeCatalog(data.noticeTypes);
                for (const item of noticeTypes.active) {
                    const button = document.createElement("button");
                    button.type = "button";
                    button.dataset.type = String(item.id);
                    button.setAttribute("aria-pressed", String(type === button.dataset.type));
                    button.textContent = item.name;
                    tabs.append(button);
                }
            }).catch(error => {
                typesRequest = null;
                throw error;
            });
        }
        return typesRequest;
    }

    function clearDetail(message) {
        detailVersion++;
        selected = null;
        rendered = null;
        el("detailTitle").hidden = true;
        el("detailRetry").hidden = true;
        detailImages.close();
        el("noticeBody").replaceChildren();
        el("detailStatus").textContent = message;
        el("noticeDetail").scrollTop = 0;
    }

    async function showDetail(id, initialPopup = false) {
        if (saving || closed) { return; }
        list.querySelector('[aria-current="true"]')?.setAttribute("aria-current", "false");
        clearDetail("正在加载通知详情…");
        selected = id;
        const version = detailVersion;
        list.querySelector(`button[data-id="${id}"]`)?.setAttribute("aria-current", "true");
        try {
            const [notice] = await Promise.all([
                api.get("user.detail", initialPopup && portalContext?.scoped
                    ? { id, source: "popup", ...portalContext.params }
                    : { id, source: "history" }),
                loadTypes().catch(() => {}) // 字典暂不可用不影响直接打开通知正文。
            ]);
            if (version !== detailVersion || closed || saving) { return; }
            el("noticeTitle").textContent = notice.title;
            el("detailTag").textContent = noticeTypes.label(notice.type);
            el("detailTitle").hidden = false;
            if (notice.deleted) {
                el("detailStatus").textContent = "已删除";
                return;
            }
            detailImages.render(notice.html);
            el("detailStatus").textContent = "";
            rendered = { id, version };
            recordVisible();
        } catch (error) {
            if (version !== detailVersion || closed || saving) { return; }
            el("detailStatus").textContent = error.message;
            if (error.code === "NOT_AVAILABLE") {
                list.querySelector(`button[data-id="${id}"]`)?.closest("li").remove();
            } else {
                el("detailRetry").hidden = false;
            }
        }
    }

    function flushReads() {
        if (readRequest) { return readRequest; }
        readRequest = (async () => {
            while (seen.size) {
                const entries = Array.from(seen.entries()).slice(0, 30);
                const versions = new Map(entries);
                const result = await api.post("user.read", {
                    source: mode, noticeIds: entries.map(([id]) => id).join(","),
                    ...(mode === "popup" ? portalContext?.params : {})
                });
                for (const id of result.savedIds.concat(result.unavailableIds)) {
                    if (seen.get(id) === versions.get(id)) { seen.delete(id); }
                }
                for (const id of result.savedIds) {
                    viewed.add(id);
                    const button = list.querySelector(`button[data-id="${id}"]`);
                    if (unreadOnly && button) {
                        const row = button.parentElement;
                        if (document.activeElement === button) {
                            (row.nextElementSibling?.firstElementChild
                                || row.previousElementSibling?.firstElementChild || unreadToggle).focus();
                        }
                        row.remove();
                    } else {
                        button?.querySelector(".notice-unread")?.remove();
                    }
                }
                if (unreadOnly && !saving && !closed && result.savedIds.length) { pager.reload(); }
            }
        })().finally(() => { readRequest = null; });
        return readRequest;
    }

    function recordVisible() {
        // 仅登记当前可见详情，后台标签等待切回前台。
        if (!rendered || closed || saving || document.visibilityState !== "visible") { return; }
        const { id, version } = rendered;
        rendered = null;
        seen.set(id, version);
        flushReads().then(() => {
            if (!saving && !closed) { setReadStatus(""); }
        }).catch(error => {
            if (!saving && !closed) { setReadStatus(error.message + "，关闭时将重试"); }
        });
    }

    function setReadStatus(message) {
        readFooter.dataset.active = String(Boolean(message));
        readStatus.textContent = message;
    }

    function listItem(notice) {
        const row = document.createElement("li");
        const button = document.createElement("button");
        const meta = document.createElement("span");
        const time = document.createElement("time");
        const tag = document.createElement("span");
        const title = document.createElement("strong");
        button.type = "button";
        button.className = "notice-list-item";
        button.dataset.id = notice.id;
        button.setAttribute("aria-current", String(notice.id === selected));
        meta.className = "notice-item-meta";
        time.dateTime = notice.publishedAt || notice.effectiveAt;
        time.textContent = time.dateTime.replace("T", " ");
        tag.className = "notice-chip";
        tag.textContent = noticeTypes.label(notice.type);
        title.textContent = notice.title;
        if (!notice.read && !viewed.has(notice.id)) {
            const unread = document.createElement("span");
            const label = document.createElement("span");
            unread.className = "notice-unread";
            label.className = "notice-sr-only";
            label.textContent = "未读";
            unread.append(label);
            meta.append(unread);
        }
        meta.prepend(time, tag);
        button.append(meta, title);
        row.append(button);
        return row;
    }

    async function loadPage(page, isCurrent) {
        const params = { page, keyword, type, ...(unreadOnly ? { unreadOnly: 1 } : {}) };
        if (page === 1) { await api.session(); }
        await loadTypes();
        if (isCurrent()) { return api.get("user.history", params); }
    }

    function resetList(initialId) {
        if (saving || closed) { return; }
        pager.reset();
        keyword = search.value.trim();
        displayedPage = null;
        list.replaceChildren();
        clearDetail("请选择一条通知");
        if (initialId) { showDetail(initialId, mode === "popup"); }
        pager.reload();
    }

    function historyMode(initialId) {
        window.clearTimeout(nextSearch);
        mode = "history";
        el("noticeHeading").textContent = "历史通知";
        search.value = "";
        type = "";
        setUnreadOnly(false);
        tabs.querySelectorAll("button").forEach(button => {
            button.setAttribute("aria-pressed", String(button.dataset.type === ""));
        });
        resetList(initialId);
        search.focus();
    }

    function setUnreadOnly(enabled) {
        unreadOnly = enabled;
        unreadToggle.textContent = enabled ? "显示全部" : "仅显示未读";
    }

    function finish() {
        window.clearTimeout(nextSearch);
        closed = true;
        pager.reset();
        detailVersion++;
        if (layerFrame && window.parent.OaonesNoticePortal?.closeFrame(window)) { return; }
        root.hidden = true;
        el("noticeClosed").hidden = false;
        el("noticeReopen").focus();
    }

    async function requestClose() {
        if (detailImages.close()) { return; }
        if (saving || closed) { return; }
        if (!seen.size && !readRequest) { finish(); return; }
        saving = true;
        const pendingDetail = selected && el("detailStatus").textContent === "正在加载通知详情…" ? selected : null;
        detailVersion++;
        closeIcon.disabled = true;
        layout.inert = true;
        retryRead.hidden = true;
        discard.hidden = true;
        setReadStatus("正在保存查看记录…");
        try {
            await flushReads();
            finish();
        } catch (error) {
            setReadStatus(error.message);
            retryRead.hidden = false;
            discard.hidden = false;
            if (pendingDetail) {
                el("detailStatus").textContent = "详情加载已中断";
                el("detailRetry").hidden = false;
            }
        } finally {
            saving = false;
            closeIcon.disabled = false;
            layout.inert = false;
            if (!closed) { retryRead.focus(); }
        }
    }

    list.addEventListener("click", event => {
        const button = event.target.closest("button[data-id]");
        if (button) { showDetail(button.dataset.id); }
    });
    tabs.addEventListener("click", event => {
        const button = event.target.closest("button[data-type]");
        if (!button || type === button.dataset.type) { return; }
        type = button.dataset.type;
        tabs.querySelectorAll("button").forEach(option => {
            option.setAttribute("aria-pressed", String(option === button));
        });
        window.clearTimeout(nextSearch);
        resetList();
    });
    search.addEventListener("input", () => {
        window.clearTimeout(nextSearch);
        nextSearch = window.setTimeout(resetList, 250);
    });
    unreadToggle.addEventListener("click", () => {
        window.clearTimeout(nextSearch);
        setUnreadOnly(!unreadOnly);
        resetList();
    });
    el("detailRetry").addEventListener("click", () => showDetail(selected));
    closeIcon.addEventListener("click", requestClose);
    retryRead.addEventListener("click", requestClose);
    discard.addEventListener("click", finish);
    el("noticeReopen").addEventListener("click", () => {
        closed = false;
        seen.clear();
        setReadStatus("");
        retryRead.hidden = true;
        discard.hidden = true;
        root.hidden = false;
        el("noticeClosed").hidden = true;
        historyMode();
    });
    document.addEventListener("visibilitychange", recordVisible);
    document.addEventListener("keydown", event => {
        if (closed || detailImages.isOpen()) { return; }
        if (event.key === "Escape") {
            event.preventDefault();
            event.stopPropagation();
            requestClose();
        } else if (event.key === "Tab" && layerFrame) {
            const focusable = Array.from(root.querySelectorAll("button:not(:disabled),input,a[href],[tabindex='0']"))
                .filter(node => node.getClientRects().length);
            if (!focusable.length) { return; }
            const edge = event.shiftKey ? focusable[0] : focusable[focusable.length - 1];
            if (document.activeElement === edge) {
                event.preventDefault();
                (event.shiftKey ? focusable[focusable.length - 1] : focusable[0]).focus();
            }
        }
    });
    window.OaonesNoticeFrame = { requestClose };
    OaonesNoticeSplitter.init(layout, el("noticeSplitter"), el("noticeSidebar"), { compact: true });
    const requestedId = query.get("id");
    const initialId = /^[1-9][0-9]{0,18}$/.test(requestedId || "") ? requestedId : null;
    if (mode === "history") {
        historyMode(initialId);
    } else {
        resetList(initialId);
    }
    if (layerFrame) { search.focus(); }
})();
