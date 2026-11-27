"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const test = require("node:test");
const vm = require("node:vm");

const apiScript = fs.readFileSync(require.resolve("../assets/notice-api.js"), "utf8");
const pagerScript = fs.readFileSync(require.resolve("../assets/notice-list-pager.js"), "utf8");
const popupScript = fs.readFileSync(require.resolve("../assets/notice-popup.js"), "utf8");
const imageViewerScript = fs.readFileSync(require.resolve("../assets/notice-image-viewer.js"), "utf8");
const popupJsp = fs.readFileSync(require.resolve("../noticePopup.jsp"), "utf8");
const settle = () => new Promise(resolve => setImmediate(resolve));
const payload = (page, totalPages, items = []) => ({ page, totalPages, items, pageSize: 10 });

class Element extends EventTarget {
    constructor() {
        super();
        this.children = [];
        this.dataset = {};
        this.classList = new Set();
    }
    append(...nodes) { this.children.push(...nodes); nodes.forEach(node => { node.parentElement = this; }); }
    prepend(...nodes) { this.children.unshift(...nodes); nodes.forEach(node => { node.parentElement = this; }); }
    replaceChildren(...nodes) { this.children = []; this.append(...nodes); }
    get firstElementChild() { return this.children[0]; }
    contains(node) { return node === this || this.children.some(child => child.contains(node)); }
    remove() {
        const parent = this.parentElement;
        parent.children = parent.children.filter(child => child !== this);
        this.parentElement = null;
    }
    setAttribute(name, value) { this[name] = value; }
    querySelector(selector) {
        const id = /^button\[data-id="(.+)"\]$/.exec(selector)?.[1];
        for (const child of this.children) {
            if ((id && child.dataset.id === id) || (selector === ".notice-unread" && child.className === "notice-unread")) {
                return child;
            }
            const nested = child.querySelector(selector);
            if (nested) { return nested; }
        }
        return null;
    }
    querySelectorAll(selector) { return selector === "button" ? this.children : []; }
    focus() {}
    click() { this.dispatchEvent(new Event("click")); }
}

function fixture() {
    const elements = new Map();
    const document = Object.assign(new EventTarget(), {
        createElement: () => new Element(),
        getElementById(id) {
            if (!elements.has(id)) { elements.set(id, new Element()); }
            return elements.get(id);
        },
        visibilityState: "hidden"
    });
    const window = { clearTimeout, setTimeout };
    window.parent = window;
    const context = vm.createContext({ document, window, URLSearchParams, location: { search: "" } });
    vm.runInContext(pagerScript, context);
    vm.runInContext(imageViewerScript, context);
    context.OaonesNoticeListPager = window.OaonesNoticeListPager;
    context.OaonesNoticeImageViewer = window.OaonesNoticeImageViewer;
    return { context, document, window };
}

test("通知图片可用键盘放大，点击大图、空白区或按 Esc 都能退出", () => {
    const { document, window } = fixture();
    document.body = new Element();
    document.createElement = tag => Object.assign(new Element(), {
        matches: selector => tag === "img" && selector === "img[src]",
        removeAttribute(name) { delete this[name]; },
        showModal() { this.open = true; },
        close() { this.open = false; }
    });
    const content = document.createElement("article");
    const inline = document.createElement("img");
    const link = document.createElement("a");
    inline.src = "/signed-image";
    inline.alt = "截图";
    content.querySelectorAll = selector => selector === "img[src]" ? [inline] : [];
    const viewer = window.OaonesNoticeImageViewer.bind(content);
    viewer.render("<img src='/signed-image'><a>附件</a>");
    assert.equal(inline.tabIndex, 0);
    assert.equal(inline["aria-label"], "放大查看图片：截图");

    const dispatch = (element, type, target, key) => {
        const event = new Event(type, { cancelable: true, bubbles: true });
        Object.defineProperties(event, { target: { value: target }, key: { value: key } });
        element.dispatchEvent(event);
        return event;
    };
    assert.equal(dispatch(content, "click", link).defaultPrevented, false);
    assert.equal(viewer.isOpen(), false);
    assert.equal(dispatch(content, "keydown", inline, "Enter").defaultPrevented, true);
    const dialog = document.body.firstElementChild;
    const [enlarged, button] = dialog.children;
    assert.equal(viewer.isOpen(), true);
    assert.equal(enlarged.src, "/signed-image");
    assert.equal(dispatch(dialog, "keydown", button, "Escape").defaultPrevented, true);
    assert.equal(viewer.isOpen(), false);
    assert.equal(enlarged.src, undefined);
    for (const target of [enlarged, dialog, button]) {
        dispatch(content, "click", inline);
        assert.equal(viewer.isOpen(), true);
        dispatch(dialog, "click", target);
        assert.equal(viewer.isOpen(), false);
    }
});

test("固定分页显示页码和总页数，支持边界、重试和空列表", async () => {
    const { window } = fixture();
    const requests = [];
    const results = [];
    const errors = [];
    const nav = new Element();
    let fail = true;
    let empty = false;
    const pager = window.OaonesNoticeListPager.create({
        el: nav,
        async load(page) {
            requests.push(page);
            if (page === 2 && fail) { throw new Error("列表加载失败"); }
            return empty ? payload(0, 0) : payload(page, 2);
        },
        onLoading() {},
        onData(data) { results.push(data.page); },
        onError(error) { errors.push(error.message); }
    });
    const [label, controls] = nav.children;
    const [previous, next, retry] = controls.children;
    assert.equal(nav.hidden, true);
    await pager.reload();
    assert.equal(label.textContent, "第1/2页，每页10条");
    assert.equal(previous.disabled, true);
    assert.equal(next.disabled, false);

    next.click();
    assert.equal(next.disabled, true);
    await settle();
    assert.deepEqual(errors, ["列表加载失败"]);
    assert.equal(retry.hidden, false);
    fail = false;
    retry.click();
    await settle();
    assert.equal(label.textContent, "第2/2页，每页10条");
    assert.equal(next.disabled, true);
    previous.click();
    await settle();
    assert.deepEqual(requests, [1, 2, 2, 1]);
    assert.deepEqual(results, [1, 2, 1]);

    empty = true;
    pager.reset();
    await pager.reload();
    assert.equal(label.textContent, "第0/0页，每页10条");
    assert.equal(previous.disabled, true);
    assert.equal(next.disabled, true);
});

test("筛选重置为第 1 页，旧请求返回时不覆盖新结果", async () => {
    const { window } = fixture();
    const nav = new Element();
    const requests = [];
    const pager = window.OaonesNoticeListPager.create({
        el: nav,
        load(page) { return new Promise(resolve => requests.push({ page, resolve })); },
        onLoading() {},
        onData() {},
        onError(error) { throw error; }
    });
    const first = pager.reload();
    requests[0].resolve(payload(1, 3));
    await first;
    nav.children[1].children[1].click();
    pager.reset();
    const filtered = pager.reload();
    requests[2].resolve(payload(1, 1));
    await filtered;
    requests[1].resolve(payload(2, 3));
    await settle();
    assert.deepEqual(requests.map(request => request.page), [1, 2, 1]);
    assert.equal(nav.children[0].textContent, "第1/1页，每页10条");
});

test("翻页请求进行中，刷新仍请求用户选择的目标页", async () => {
    const { window } = fixture();
    const nav = new Element();
    const requests = [];
    const pager = window.OaonesNoticeListPager.create({
        el: nav,
        load(page) { return new Promise(resolve => requests.push({ page, resolve })); },
        onLoading() {},
        onData() {},
        onError(error) { throw error; }
    });
    const initial = pager.reload();
    requests[0].resolve(payload(1, 3));
    await initial;
    nav.children[1].children[1].click();
    const refreshed = pager.reload();
    requests[2].resolve(payload(2, 2));
    await refreshed;
    requests[1].resolve(payload(2, 3));
    await settle();
    assert.deepEqual(requests.map(request => request.page), [1, 2, 2]);
    assert.equal(nav.children[0].textContent, "第2/2页，每页10条");
});

for (const mode of ["popup", "history"]) {
    test(`员工通知 ${mode} 各页替换左侧消息，不自动请求后续页`, async () => {
        const { context, document } = fixture();
        const el = id => document.getElementById(id);
        el("noticePopup").dataset.mode = mode;
        el("noticeSearch").value = "";
        const listRequests = [];
        const detailRequests = [];
        let contextRequests = 0;
        const all = new Element();
        all.dataset.type = "";
        el("noticeTabs").append(all);
        vm.runInContext(apiScript, context);
        context.OaonesNoticeSplitter = { init() {} };
        context.OaonesNoticeApi = {
            ...context.window.OaonesNoticeApi,
            create() {
                return {
                    async session() {},
                    async get(action, params) {
                        if (action === "user.context") {
                            contextRequests++;
                            return { noticeTypes: [
                                { id: 40001, name: "业务通知", active: true },
                                { id: 7, name: "已停用类型", active: false }
                            ] };
                        }
                        if (action === "user.detail") {
                            detailRequests.push(params.id);
                            return { title: "详情", type: 40001, html: "<p>正文</p>" };
                        }
                        assert.equal(action, "user.history");
                        listRequests.push({ ...params });
                        const items = Array.from({ length: params.page === 1 ? 10 : 1 }, (_, index) => ({
                            id: String((params.page - 1) * 10 + index + 1), type: 40001,
                            effectiveAt: "2026-11-25", publishedAt: "2026-11-24T10:15:29", title: "通知", read: true
                        }));
                        return payload(params.page, 2, items);
                    }
                };
            }
        };
        vm.runInContext(popupScript, context);
        await settle();
        const list = el("noticeList");
        const [label, controls] = el("noticePager").children;
        assert.equal(list.children.length, 10);
        const [allTab, customTab] = el("noticeTabs").children;
        assert.equal(el("noticeTabs").children.length, 2, "停用和旧类型不生成筛选标签");
        assert.equal(customTab.textContent, "业务通知");
        assert.equal(el("detailTag").textContent, "业务通知");
        assert.equal(list.children[0].children[0].children[0].children[1].textContent, "业务通知");
        assert.equal(list.children[0].children[0].children[0].children[0].textContent, "2026-11-24 10:15:29");
        assert.equal(label.textContent, "第1/2页，每页10条");
        assert.equal(listRequests.length, 1);
        el("noticeListScroll").scrollTop = 200;
        controls.children[1].click();
        await settle();
        assert.equal(list.children.length, 1);
        assert.equal(list.children[0].children[0].dataset.id, "11");
        assert.equal(label.textContent, "第2/2页，每页10条");
        assert.equal(el("noticeListScroll").scrollTop, 0);
        assert.deepEqual(detailRequests, ["1"], "翻页不会自动把下一页首条登记为查看");
        assert.deepEqual(listRequests, [{ page: 1, keyword: "", type: "" }, { page: 2, keyword: "", type: "" }]);
        const event = new Event("click");
        Object.defineProperty(event, "target", { value: { closest: () => customTab } });
        el("noticeTabs").dispatchEvent(event);
        await settle();
        assert.equal(allTab["aria-pressed"], "false");
        assert.equal(customTab["aria-pressed"], "true");
        assert.deepEqual(listRequests[2], { page: 1, keyword: "", type: "40001" });
        assert.equal(contextRequests, 1, "同一次页面打开不重复加载目录");
    });
}

test("未读切换回到首页，打开一条后只移除该条并保留正文", async () => {
    const { context, document } = fixture();
    const el = id => document.getElementById(id);
    el("noticePopup").dataset.mode = "popup";
    el("noticeSearch").value = "发布";
    const calls = [];
    const readIds = new Set(["1"]);
    vm.runInContext(apiScript, context);
    context.OaonesNoticeSplitter = { init() {} };
    context.OaonesNoticeApi = {
        ...context.window.OaonesNoticeApi,
        create: () => ({
            async session() {},
            async get(action, params) {
                if (action === "user.context") { return { noticeTypes: [] }; }
                calls.push([action, { ...params }]);
                if (action === "user.detail") { return { title: "正文" + params.id, type: 1, html: "<p>详情</p>" }; }
                const items = ["1", "2", "3"].filter(id => !params.unreadOnly || !readIds.has(id))
                    .map(id => ({ id, type: 1, effectiveAt: "2026-11-25", title: "通知" + id, read: readIds.has(id) }));
                return payload(1, 1, items);
            },
            async post(action, data) {
                assert.equal(action, "user.read");
                readIds.add(data.noticeIds);
                return { savedIds: [data.noticeIds], unavailableIds: [] };
            }
        })
    };
    vm.runInContext(popupScript, context);
    await settle();
    const toggle = el("noticeUnreadToggle");
    const list = el("noticeList");
    document.visibilityState = "visible";
    toggle.click();
    await settle();
    assert.equal(toggle.textContent, "显示全部");
    assert.deepEqual(calls.at(-1), ["user.history", { page: 1, keyword: "发布", type: "", unreadOnly: 1 }]);
    assert.deepEqual(list.children.map(row => row.firstElementChild.dataset.id), ["2", "3"]);
    assert.equal(calls.filter(([action]) => action === "user.detail").length, 1, "切换未读时不自动打开首条");
    const event = new Event("click");
    Object.defineProperty(event, "target", { value: { closest: () => list.children[0].firstElementChild } });
    list.dispatchEvent(event);
    await settle();
    assert.equal(el("noticeTitle").textContent, "正文2");
    assert.deepEqual(list.children.map(row => row.firstElementChild.dataset.id), ["3"]);
    assert.equal(calls.filter(([action]) => action === "user.detail").length, 2, "刷新未读列表不自动打开下一条");
    document.visibilityState = "hidden";
    toggle.click();
    await settle();
    assert.equal(toggle.textContent, "仅显示未读");
    assert.deepEqual(list.children.map(row => row.firstElementChild.dataset.id), ["1", "2", "3"]);
});

test("通知页面保留标题栏关闭图标，底部没有常驻关闭按钮", () => {
    const header = popupJsp.match(/<header\b[\s\S]*?<\/header>/)[0];
    const footer = popupJsp.match(/<footer\b[\s\S]*?<\/footer>/)[0];
    assert.match(header, /id="noticeCloseIcon"[^>]*>[\s\S]*?&times;/);
    assert.doesNotMatch(footer, />关闭<\/button>/);
    assert.equal((footer.match(/<button\b[^>]*>/g) || []).length, 2);
    assert.match(footer, /id="noticeRetryRead" hidden>重试保存/);
    assert.match(footer, /id="noticeDiscard" hidden>直接关闭/);
});

for (const action of ["重试保存", "直接关闭"]) {
    test(`右上角关闭时保存失败，可${action}`, async () => {
        const { context, document } = fixture();
        const el = id => document.getElementById(id);
        el("noticePopup").dataset.mode = "popup";
        el("noticeSearch").value = "";
        document.visibilityState = "visible";
        let saves = 0;
        vm.runInContext(apiScript, context);
        context.OaonesNoticeSplitter = { init() {} };
        context.OaonesNoticeApi = {
            ...context.window.OaonesNoticeApi,
            create: () => ({
                async session() {},
                async get(action) {
                    if (action === "user.context") { return { noticeTypes: [] }; }
                    if (action === "user.detail") { return { title: "正文", type: 1, html: "<p>详情</p>" }; }
                    return payload(1, 1, [{ id: "1", type: 1, effectiveAt: "2026-11-25", title: "通知" }]);
                },
                async post(action, data) {
                    assert.equal(action, "user.read");
                    assert.equal(data.noticeIds, "1");
                    if (++saves < 3) { throw new Error("保存失败"); }
                    return { savedIds: ["1"], unavailableIds: [] };
                }
            })
        };
        const retry = el("noticeRetryRead");
        const discard = el("noticeDiscard");
        retry.hidden = discard.hidden = true;
        vm.runInContext(popupScript, context);
        await settle();
        assert.equal(el("readStatus").textContent, "保存失败，关闭时将重试");
        assert.equal(retry.hidden, true);
        assert.equal(discard.hidden, true);

        const close = el("noticeCloseIcon");
        assert.equal(close.hidden, false);
        close.click();
        await settle();
        assert.equal(el("noticePopup").hidden, undefined);
        assert.equal(el("noticeReadFooter").dataset.active, "true");
        assert.equal(el("readStatus").textContent, "保存失败");
        assert.equal(retry.hidden, false);
        assert.equal(discard.hidden, false);

        (action === "重试保存" ? retry : discard).click();
        await settle();
        assert.equal(saves, action === "重试保存" ? 3 : 2);
        assert.equal(el("noticePopup").hidden, true);
        assert.equal(el("noticeClosed").hidden, false);

        el("noticeReopen").click();
        assert.equal(el("noticeReadFooter").dataset.active, "false");
        assert.equal(retry.hidden, true);
        assert.equal(discard.hidden, true);
        await settle();
    });
}
