/* 在 PC 全局自定义 JS 扩展中执行，登录后持续检查待提醒通知。 */
(function (sourceWindow) {
    "use strict";

    let host;
    try {
        host = sourceWindow.top;
        if (host.location.origin !== sourceWindow.location.origin) { return; }
    } catch (ignore) {
        return;
    }
    if (host.OaonesNoticeLoginEvent) { return; }
    const context = (host.ecologyContentPath || sourceWindow.ecologyContentPath || "").replace(/\/+$/, "");
    let loadRequest;
    let generation = 0;

    function loadPortal() {
        if (host.OaonesNoticePortal) { return Promise.resolve(); }
        if (loadRequest) { return loadRequest; }
        loadRequest = new Promise((resolve, reject) => {
            const script = host.document.createElement("script");
            const fail = () => {
                host.clearTimeout(timeout);
                script.remove();
                reject(new Error("通知弹窗资源不可用"));
            };
            const timeout = host.setTimeout(fail, 6500);
            script.src = context + "/oaones/messagesend/assets/notice-portal.js?v=2026112604";
            script.onload = () => {
                if (!host.OaonesNoticePortal) { fail(); return; }
                host.clearTimeout(timeout);
                resolve();
            };
            script.onerror = fail;
            host.document.head.append(script);
        }).finally(() => { loadRequest = null; });
        return loadRequest;
    }

    function start(afterLogin) {
        const run = generation;
        loadPortal().then(() => {
            if (run === generation) {
                return host.OaonesNoticePortal.start(afterLogin, { oncePerSession: false, pollIntervalMs: 600000 });
            }
        }).catch(() => {
            if (run === generation) {
                host.console.warn("[系统通知] 页面提醒无法启动，请检查 notice-portal.js 是否已部署");
            }
        });
    }

    function checkCurrentPage() {
        start(false);
    }

    function afterLogin() {
        start(true);
    }

    function afterLogout() {
        generation++;
        if (host.OaonesNoticePortal) { host.OaonesNoticePortal.reset(); }
    }

    function register() {
        const events = host.eventRegister;
        if (!events || typeof events.registerList !== "function") { return false; }
        events.registerList("afterLogin", { fn: afterLogin });
        events.registerList("afterLogout", { fn: afterLogout });
        return true;
    }

    host.OaonesNoticeLoginEvent = { afterLogin, afterLogout };
    if (!register() && host.document.readyState === "loading") {
        host.document.addEventListener("DOMContentLoaded", register, { once: true });
    }
    host.addEventListener("hashchange", checkCurrentPage);
    host.addEventListener("popstate", checkCurrentPage);
    const navigation = host.navigation;
    if (navigation && typeof navigation.addEventListener === "function") {
        navigation.addEventListener("currententrychange", checkCurrentPage);
    }
    checkCurrentPage();
})(window);
