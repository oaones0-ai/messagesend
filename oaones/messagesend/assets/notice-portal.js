(function (global) {
    "use strict";

    if (global.OaonesNoticePortal) { return; }
    const base = new URL("../", document.currentScript.src).pathname.replace(/\/$/, "");
    const context = base.slice(0, -"/oaones/messagesend".length);
    const loginStorageKey = "oaones:system-notice:" + context;
    const loginRetryDelays = [1000, 3000, 6000];
    const loginRetryCodes = new Set(["LOGIN_REQUIRED", "SESSION_CHANGED", "TIMEOUT", "CONNECTION_FAILED",
        "SERVICE_ERROR", "RESOURCE_LOAD_FAILED"]);
    let apiRequest;
    let layerRequest;
    let loginCheck;
    let loginStarted = false;
    let useSessionMarker = true;
    let pollIntervalMs = 0;
    let loginSignaled = false;
    let loginPending = false;
    let nextCheckTimer;
    let loginRetries = 0;
    let shownMarker;
    let active;
    let visit;
    let generation = 0;

    function resourceError(message) {
        return Object.assign(new Error(message), { code: "RESOURCE_LOAD_FAILED" });
    }

    function loadScript(source) {
        return new Promise((resolve, reject) => {
            const script = document.createElement("script");
            const timeout = global.setTimeout(() => {
                script.remove();
                reject(resourceError("通知资源加载超时"));
            }, 6500);
            script.src = source;
            script.onload = () => { global.clearTimeout(timeout); resolve(); };
            script.onerror = () => {
                global.clearTimeout(timeout);
                script.remove();
                reject(resourceError("通知资源加载失败"));
            };
            document.head.append(script);
        });
    }

    function apiReady() {
        if (global.OaonesNoticeApi) { return Promise.resolve(); }
        if (!apiRequest) {
            apiRequest = loadScript(base + "/assets/notice-api.js?v=2026112404")
                .catch(error => { apiRequest = null; throw error; });
        }
        return apiRequest;
    }

    function layerReady() {
        if (global.layui?.layer) { return Promise.resolve(global.layui.layer); }
        if (!layerRequest) {
            layerRequest = loadScript(context + "/contractmanagement/layui/layui.all.js")
                .then(() => {
                    if (!global.layui?.layer) { throw resourceError("OA 弹窗组件不可用"); }
                    return global.layui.layer;
                }).catch(error => { layerRequest = null; throw error; });
        }
        return layerRequest;
    }

    function size() {
        return [Math.min(1020, Math.max(1, global.innerWidth - 36)) + "px",
            Math.min(690, Math.max(1, global.innerHeight - 36)) + "px"];
    }

    function guardRefresh(layer) {
        let frameDocument;
        let messageIndex;
        const navigation = global.navigation;
        const capture = { capture: true };

        function showMessage() {
            if (messageIndex !== undefined) { return; }
            messageIndex = layer.msg('<span role="status">请关闭页面内的提醒说明</span>', {
                type: 1,
                isOutAnim: false
            }, () => { messageIndex = undefined; });
        }

        function onKeydown(event) {
            if (!event.cancelable || event.altKey) { return; }
            const reload = event.key === "F5" || ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "r");
            if (!reload) { return; }
            event.preventDefault();
            event.stopImmediatePropagation();
            showMessage();
        }

        function onNavigate(event) {
            if (event.navigationType !== "reload" || !event.cancelable) { return; }
            event.preventDefault();
            showMessage();
        }

        function onBeforeUnload(event) {
            // 浏览器工具栏刷新由浏览器确认，页面只能请求显示通用提示。
            event.preventDefault();
            event.returnValue = true;
        }

        global.addEventListener("keydown", onKeydown, capture);
        global.addEventListener("beforeunload", onBeforeUnload);
        navigation?.addEventListener("navigate", onNavigate);
        return {
            bindFrame(frame) {
                // iframe 内的键盘事件不会传到门户窗口。
                frameDocument?.removeEventListener("keydown", onKeydown, capture);
                frameDocument = frame?.contentDocument;
                frameDocument?.addEventListener("keydown", onKeydown, capture);
            },
            dispose() {
                global.removeEventListener("keydown", onKeydown, capture);
                global.removeEventListener("beforeunload", onBeforeUnload);
                navigation?.removeEventListener("navigate", onNavigate);
                frameDocument?.removeEventListener("keydown", onKeydown, capture);
                if (messageIndex !== undefined) { layer.close(messageIndex); }
            }
        };
    }

    async function open(mode, run, noticeId, targetVisit, scoped = false) {
        if (active) { return false; }
        const layer = await layerReady();
        if (run !== generation || active || (mode === "popup" && (!pageVisible() || !sameVisit(targetVisit)))) {
            return false;
        }
        const previous = document.activeElement;
        const state = { layer, frame: null, index: null, scoped, visit: targetVisit };
        active = state;
        const refreshGuard = guardRefresh(layer);
        const escape = event => {
            if (event.key !== "Escape") { return; }
            event.preventDefault();
            event.stopImmediatePropagation();
            const content = frameController(state);
            if (content) { content.requestClose(); }
            else { layer.close(state.index); }
        };
        const resize = () => {
            const area = size();
            if (active === state && state.index !== null) {
                layer.style(state.index, {
                    width: area[0], height: area[1],
                    left: Math.floor((global.innerWidth - parseInt(area[0], 10)) / 2) + "px",
                    top: Math.floor((global.innerHeight - parseInt(area[1], 10)) / 2) + "px"
                });
            }
        };
        try {
            state.index = layer.open({
                type: 2,
                title: false,
                closeBtn: 1,
                shadeClose: false,
                resize: false,
                scrollbar: false,
                anim: -1,
                isOutAnim: false,
                area: size(),
                shade: 0.42,
                content: base + "/noticePopup.jsp?layer=1&mode=" + mode
                    + (noticeId ? "&id=" + encodeURIComponent(noticeId) : ""),
                cancel() {
                    const content = frameController(state);
                    if (!content) { return true; }
                    content.requestClose();
                    return false;
                },
                success(layerNode) {
                    if (active !== state) { return; }
                    const element = layerNode[0];
                    element.setAttribute("role", "dialog");
                    element.setAttribute("aria-modal", "true");
                    element.setAttribute("aria-label", "系统更新说明");
                    state.frame = element.querySelector("iframe");
                    if (state.frame) { state.frame.title = "系统更新说明"; }
                    refreshGuard.bindFrame(state.frame);
                    const close = element.querySelector(".layui-layer-close");
                    if (close) { close.setAttribute("aria-label", "关闭通知"); }
                },
                end() {
                    if (active === state) { active = null; }
                    refreshGuard.dispose();
                    global.removeEventListener("resize", resize);
                    document.removeEventListener("keydown", escape, true);
                    if (previous?.isConnected) { previous.focus(); }
                    if (mode === "popup" && run === generation && sameVisit(targetVisit)) {
                        if (!scoped) { targetVisit.scopedFollowup = true; }
                        loginPending = true;
                    }
                    resumeLogin();
                }
            });
        } catch (error) {
            active = null;
            refreshGuard.dispose();
            throw error;
        }
        global.addEventListener("resize", resize);
        document.addEventListener("keydown", escape, true);
        return true;
    }

    function frameController(state) {
        try { return state.frame?.contentWindow?.OaonesNoticeFrame; }
        catch (ignore) { return null; }
    }

    function checked() {
        try { return global.localStorage.getItem(loginStorageKey) || shownMarker; }
        catch (ignore) { return shownMarker; }
    }

    function remember(marker) {
        if (!useSessionMarker) { return; }
        shownMarker = marker;
        try { global.localStorage.setItem(loginStorageKey, marker); }
        catch (ignore) { /* 禁用本地存储时仍在当前页面防重。 */ }
    }

    function pageVisible() {
        return Boolean(document.body) && document.visibilityState === "visible";
    }

    function currentLocation() {
        const location = global.location;
        const hash = location.hash || "";
        const search = location.search || "";
        return { key: location.pathname + search + hash, path: location.pathname, search, hash };
    }

    function scopeParams(location) {
        const route = location.hash.slice(1);
        const question = route.indexOf("?");
        const routePath = question < 0 ? route : route.slice(0, question);
        const spaForm = routePath === "/main/workflow/req";
        const legacyCreate = /\/workflow\/request\/(?:AddRequest|CreateRequestForward)\.jsp$/i.test(location.path);
        const rawQuery = spaForm && question >= 0 ? route.slice(question + 1)
            : legacyCreate ? location.search : "";
        const params = new Map();
        for (const [key, value] of new URLSearchParams(rawQuery)) {
            const lower = key.toLowerCase();
            if (!params.has(lower)) { params.set(lower, value); }
        }
        const requestId = params.get("requestid");
        const unsaved = !requestId || requestId === "0" || requestId === "-1";
        const creating = legacyCreate || (spaForm && params.get("iscreate") === "1");
        const workflowId = params.get("workflowid");
        return { pageRoute: route.startsWith("/") ? route.slice(0, 1000) : undefined,
            workflowCreateId: creating && unsaved && /^[1-9][0-9]{0,9}$/.test(workflowId || "")
                ? workflowId : undefined };
    }

    function sameVisit(target) {
        return target && visit === target && target.key === currentLocation().key;
    }

    async function check(run, targetVisit) {
        const available = () => run === generation && sameVisit(targetVisit) && pageVisible() && !active;
        if (!available()) { return false; }
        await apiReady();
        if (!available()) { return false; }
        if (targetVisit.scopedFollowup && !Object.values(targetVisit.params).some(Boolean)) {
            targetVisit.scopedFollowup = false;
            return true;
        }
        const api = global.OaonesNoticeApi.create(base + "/api.jsp");
        const marker = (await api.session()).sessionMarker;
        async function scan() {
            if (!available()) { return false; }
            const scopedOnly = targetVisit.scopedFollowup || (useSessionMarker && checked() === marker);
            if (scopedOnly && !Object.values(targetVisit.params).some(Boolean)) { return true; }
            let cursor;
            do {
                const page = await api.get("user.pending", { cursor, pageSize: 30,
                    ...targetVisit.params, scopedOnly: scopedOnly ? 1 : undefined });
                if (!available()) { return false; }
                const item = page.items.find(row => (!scopedOnly || row.scopedPopup)
                    && (!row.scopedPopup || !targetVisit.shown.has(row.id)));
                if (item) {
                    const opened = await open("popup", run, item.id, targetVisit, Boolean(item.scopedPopup));
                    if (opened && sameVisit(targetVisit)) {
                        if (item.scopedPopup) { targetVisit.shown.add(item.id); }
                        else { remember(marker); }
                    }
                    return opened;
                }
                cursor = page.nextCursor;
                if (cursor) { await global.OaonesNoticeApi.sleep(150); }
                if (!available()) { return false; }
            } while (cursor);
            // 本次进入表单的提醒已检查完毕，定时复查只保留其他范围。
            delete targetVisit.params.workflowCreateId;
            targetVisit.scopedFollowup = false;
            if (!scopedOnly) { remember(marker); }
            return true;
        }
        if (global.navigator.locks) {
            return global.navigator.locks.request(loginStorageKey, scan);
        }
        return scan();
    }

    function reportFailure(stage, error) {
        // 只记录失败阶段和错误码，不输出会话标识、请求参数或通知内容。
        global.console.warn("[系统通知] " + stage + "失败：" + (error.code || "UNKNOWN"));
    }

    function scheduleCheck(delay) {
        nextCheckTimer = global.setTimeout(() => {
            nextCheckTimer = undefined;
            resumeLogin();
        }, delay);
    }

    function resumeLogin() {
        if (loginCheck) { return loginCheck; }
        if (nextCheckTimer !== undefined || active) { return Promise.resolve(); }
        if (!loginPending) {
            if (loginStarted && pollIntervalMs > 0) {
                loginPending = true;
                loginRetries = 0;
                scheduleCheck(pollIntervalMs);
            }
            return Promise.resolve();
        }
        if (!pageVisible()) { return Promise.resolve(); }
        const run = generation;
        const targetVisit = visit;
        if (!sameVisit(targetVisit)) { return Promise.resolve(); }
        const task = check(run, targetVisit).then(completed => {
            if (run === generation && sameVisit(targetVisit) && completed) {
                loginPending = false;
                if (pollIntervalMs > 0) { loginSignaled = false; }
            }
        }).catch(error => {
            if (run !== generation || !sameVisit(targetVisit)) { return; }
            if (error.code === "LOGIN_REQUIRED" && !loginSignaled) {
                // 全局扩展也会在登录页运行，等登录事件或页面切换后重新确认会话。
                loginStarted = false;
                loginPending = false;
                return;
            }
            const retryable = loginRetryCodes.has(error.code);
            if (retryable && loginRetries < loginRetryDelays.length) {
                // 限制重试次数，并在页面可见时发起请求。
                scheduleCheck(loginRetryDelays[loginRetries++]);
            } else {
                loginPending = false;
                if (pollIntervalMs > 0 && (!retryable || error.code === "LOGIN_REQUIRED")) {
                    loginStarted = false;
                    loginSignaled = false;
                }
                reportFailure("登录提醒检查", error);
            }
        }).finally(() => {
            if (loginCheck !== task) { return; }
            loginCheck = null;
            resumeLogin();
        });
        loginCheck = task;
        return task;
    }

    function start(afterLogin = true, { oncePerSession = true, pollIntervalMs: interval = 0 } = {}) {
        if (afterLogin) { loginSignaled = true; }
        const location = currentLocation();
        if (loginStarted && visit?.key === location.key) { return loginCheck || Promise.resolve(); }
        const newVisit = visit?.key !== location.key;
        if (newVisit) {
            visit = { key: location.key, params: scopeParams(location), shown: new Set() };
            global.clearTimeout(nextCheckTimer);
            nextCheckTimer = undefined;
        }
        loginStarted = true;
        useSessionMarker = oncePerSession;
        pollIntervalMs = interval;
        loginRetries = 0;
        loginPending = true;
        document.addEventListener("DOMContentLoaded", resumeLogin, { once: true });
        document.addEventListener("visibilitychange", resumeLogin);
        if (newVisit && active?.scoped) { active.layer.close(active.index); }
        return resumeLogin();
    }

    global.OaonesNoticePortal = {
        start,
        history: () => open("history", generation),
        popupContext() {
            return active?.visit && { params: active.visit.params, scoped: active.scoped };
        },
        closeFrame(frame) {
            if (!active || active.frame?.contentWindow !== frame) { return false; }
            active.layer.close(active.index);
            return true;
        },
        reset() {
            generation++;
            global.clearTimeout(nextCheckTimer);
            nextCheckTimer = undefined;
            document.removeEventListener("DOMContentLoaded", resumeLogin);
            document.removeEventListener("visibilitychange", resumeLogin);
            shownMarker = null;
            visit = null;
            loginCheck = null;
            loginStarted = false;
            loginSignaled = false;
            loginPending = false;
            if (active) { active.layer.close(active.index); }
            if (useSessionMarker) {
                try { global.localStorage.removeItem(loginStorageKey); }
                catch (ignore) { /* 当前页面状态已清除。 */ }
            }
        }
    };
})(window);
