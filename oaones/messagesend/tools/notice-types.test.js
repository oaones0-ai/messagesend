"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");

const apiSource = fs.readFileSync(path.join(__dirname, "../assets/notice-api.js"), "utf8");
const window = {};
vm.runInNewContext(apiSource, { window });
const { typeCatalog } = window.OaonesNoticeApi;

test("两页共享的类型目录保持 OA 排序，仅启用项进入选择和筛选", () => {
    const catalog = typeCatalog([
        { id: 40001, name: "安全公告", active: true },
        { id: 40006, name: "业务通知", active: true },
        { id: 40002, name: "停用分类", active: false }
    ]);
    assert.deepEqual(Array.from(catalog.active, item => item.id), [40001, 40006]);
    assert.equal(catalog.label("40001"), "安全公告");
    assert.equal(catalog.label(40006), "业务通知");
    assert.equal(catalog.label(40002), "停用分类");
    assert.equal(catalog.label(900), "通知类型已不可用");
    assert.equal(catalog.label(""), "");
});

test("公共选择框为空时没有可选类型", () => {
    const catalog = typeCatalog([]);
    assert.equal(catalog.active.length, 0);
    assert.equal(catalog.label(1), "通知类型已不可用");
});

test("管理端源码草稿用 UTF-8 原文覆盖 OA 改写后的图片地址，富文本仍使用正常响应", async () => {
    const browser = { atob, setTimeout, clearTimeout };
    const source = '中文通知\n![图](/weaver/weaver.file.FileDownload?fileid=123&docid=456)';
    let data = { body: source.replace("fileid=123", "fileid=ab20f308"), bodySource: Buffer.from(source).toString("base64") };
    const fetch = async () => Response.json({ ok: true, data });
    vm.runInNewContext(apiSource, { window: browser, fetch, URLSearchParams, AbortController, TextDecoder });
    const api = browser.OaonesNoticeApi.create("api.jsp");
    assert.equal((await api.get("admin.detail")).body, source);
    data = { body: '<img src="/weaver/weaver.file.FileDownload?fileid=ab20f308&amp;docid=456">' };
    assert.equal((await api.get("admin.detail")).body, data.body);
});
