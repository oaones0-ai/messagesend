(function (global) {
    "use strict";

    function typeCatalog(options) {
        const names = new Map(options.map(item => [String(item.id), item.name]));
        return {
            active: options.filter(item => item.active),
            label: value => value === "" ? "" : names.get(String(value)) || "通知类型已不可用"
        };
    }
    const sleep = milliseconds => new Promise(resolve => global.setTimeout(resolve, milliseconds));

    function error(message, code) {
        const result = new Error(message);
        result.code = code;
        return result;
    }

    function unexpectedResponse(response) {
        const path = response.redirected && response.url ? new URL(response.url).pathname : "";
        if (response.status === 401 || /\/(?:login|wui\/theme\/ecology8\/page)\/login\.jsp$/i.test(path)
                || /\/login\/nouserlogout\.jsp$/i.test(path)) {
            return error("请重新登录 OA", "LOGIN_REQUIRED");
        }
        if (response.status === 403) {
            return error("通知请求被拒绝（HTTP 403），请联系 OA 管理员", "REQUEST_DENIED");
        }
        if (/\/security\/error\d+\.jsp$/i.test(path)) {
            return error("OA 安全组件返回错误页，请联系 OA 管理员查看服务端日志", "OA_SECURITY_ERROR");
        }
        const message = response.redirected ? "通知接口被重定向" : "通知接口返回异常";
        return error(`${message}（HTTP ${response.status}），请联系 OA 管理员`, "INVALID_RESPONSE");
    }

    function create(url) {
        let sessionRequest;
        let marker;

        async function request(action, values, tokens) {
            const method = tokens ? "POST" : "GET";
            const query = new URLSearchParams();
            query.set("action", action);
            Object.keys(values || {}).forEach(key => {
                if (values[key] !== undefined && values[key] !== null) { query.set(key, values[key]); }
            });
            const controller = new AbortController();
            const timeout = global.setTimeout(() => controller.abort(), 6500);
            const headers = { Accept: "application/json", "X-Requested-With": "XMLHttpRequest" };
            if (marker) { headers["X-Notice-Session"] = marker; }
            try {
                const options = { method, headers, signal: controller.signal, credentials: "same-origin", cache: "no-store" };
                if (tokens) {
                    headers["Content-Type"] = "application/x-www-form-urlencoded;charset=UTF-8";
                    headers["X-Notice-CSRF"] = tokens.csrf;
                    query.set(tokens.oaCsrfName, tokens.oaCsrf);
                    options.body = query.toString();
                }
                const response = await fetch(tokens ? url : url + "?" + query.toString(), options);
                if (!response.headers.get("Content-Type")?.toLowerCase().includes("application/json")) {
                    throw unexpectedResponse(response);
                }
                let payload;
                try {
                    payload = await response.json();
                } catch (cause) {
                    if (cause.name !== "SyntaxError") { throw cause; }
                    throw unexpectedResponse(response);
                }
                if (typeof payload?.ok !== "boolean") { throw unexpectedResponse(response); }
                if (!response.ok || !payload.ok) { throw error(payload.message || "通知请求失败", payload.code); }
                const data = payload.data;
                if (action === "admin.detail" && typeof data?.bodySource === "string") {
                    const bytes = Uint8Array.from(global.atob(data.bodySource), char => char.charCodeAt(0));
                    data.body = new TextDecoder().decode(bytes);
                }
                return data;
            } catch (cause) {
                if (cause.name === "AbortError") { throw error("请求超时，请稍后重试", "TIMEOUT"); }
                if (cause instanceof TypeError) { throw error("连接失败，请稍后重试", "CONNECTION_FAILED"); }
                throw cause;
            } finally {
                global.clearTimeout(timeout);
            }
        }

        async function loadSession() {
            const current = await request("session");
            if (marker && marker !== current.sessionMarker) {
                throw error("登录账号已变化，请重新打开通知页面", "SESSION_CHANGED");
            }
            marker = current.sessionMarker;
            return current;
        }

        function getSession() {
            // 建立登录标识后，每次写请求单独获取新的 OA CSRF 令牌。
            if (marker) { return loadSession(); }
            if (!sessionRequest) {
                sessionRequest = loadSession().finally(() => { sessionRequest = null; });
            }
            return sessionRequest;
        }

        return {
            get: (action, values) => request(action, values),
            session: getSession,
            async post(action, values) {
                const tokens = await getSession();
                try {
                    return await request(action, values, tokens);
                } catch (cause) {
                    if (cause.code !== "CSRF_REJECTED") { throw cause; }
                    return request(action, values, await getSession());
                }
            }
        };
    }

    global.OaonesNoticeApi = { create, typeCatalog, sleep };
})(window);
