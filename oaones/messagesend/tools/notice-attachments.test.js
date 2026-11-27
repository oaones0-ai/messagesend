"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const test = require("node:test");
const vm = require("node:vm");

const script = fs.readFileSync(require.resolve("../assets/notice-attachments.js"), "utf8");
const config = {
    uploadUrl: "/ecology/api/doc/upload/uploadFile2Doc",
    downloadUrl: "/ecology/weaver/weaver.file.FileDownload",
    documentUrl: "/ecology/docs/docs/DocDsp.jsp",
    imageCategory: "99",
    fileCategory: "99"
};

function upload(fetch, kind, fileName) {
    const window = { location: { href: "https://oa.example/oaones/messagesend/index.jsp" }, setTimeout, clearTimeout };
    vm.runInNewContext(script, { window, fetch, URL, URLSearchParams, FormData, AbortController });
    const api = { session: async () => ({ oaCsrfName: "csrf", oaCsrf: "test-token" }) };
    return window.OaonesNoticeAttachments.upload(api, config, kind, new File(["test"], fileName));
}

test("图片和文件上传均接受泛微 text/plain 响应并解析其中的 JSON", async () => {
    for (const [kind, fileName, listType] of [["image", "test.png", "img"], ["file", "test.pdf", "list"]]) {
        const result = await upload(async (url, request) => {
            if (!request.headers.Accept.split(/\s*,\s*/).includes("text/plain")) {
                return new Response("Not Acceptable", { status: 406 });
            }
            assert.equal(url.pathname, config.uploadUrl);
            assert.equal(url.searchParams.get("listType"), listType);
            assert.equal(request.body.get("category"), "99");
            assert.equal(request.body.get("csrf"), "test-token");
            assert.equal(request.body.get("file").name, fileName);
            const data = { fileid: "82", filename: fileName };
            if (kind === "image") { data.imagefileid = "36"; }
            return new Response(JSON.stringify({ data }), {
                headers: { "Content-Type": "text/plain;charset=UTF-8" }
            });
        }, kind, fileName);
        assert.equal(result.url, kind === "image" ? `${config.downloadUrl}?fileid=36&docid=82`
            : `${config.documentUrl}?id=82`);
        assert.equal(result.name, fileName);
    }
});

test("图片仍须返回有效的 imagefileid，不能误用文档 ID 作为图片文件 ID", async () => {
    await assert.rejects(upload(async () => new Response('{"data":{"fileid":"82"}}'), "image", "test.png"),
        /未返回有效的附件信息/);
});

test("上传失败时区分非 JSON 响应、请求体过大和 OA 业务错误", async () => {
    const uploadFile = response => upload(async () => response, "file", "test.pdf");
    await assert.rejects(uploadFile(new Response("<html></html>", { status: 406 })), /非 JSON 响应（HTTP 406）/);
    await assert.rejects(uploadFile(new Response(null, { status: 413 })), /上传大小限制（HTTP 413）/);
    await assert.rejects(uploadFile(new Response('{"status":false,"msg":"目录无创建权限"}')), /目录无创建权限/);
});

test("富文本附件在旧版编辑器中插入到原光标位置，在新版中使用组件方法", () => {
    const calls = [];
    const body = {
        contains: node => node === body,
        focus: () => calls.push("focus"),
        dispatchEvent: event => calls.push([event.type, event.bubbles])
    };
    const caret = { commonAncestorContainer: body };
    const end = {
        selectNodeContents: node => assert.equal(node, body),
        collapse: toStart => assert.equal(toStart, false)
    };
    const selection = {
        removeAllRanges: () => calls.push("clear selection"),
        addRange: range => calls.push(range)
    };
    const document = {
        createRange: () => end,
        execCommand: (...args) => { calls.push(args); return true; }
    };
    const window = { getSelection: () => selection };
    vm.runInNewContext(script, { window, document, Event });
    const { insertRichText } = window.OaonesNoticeAttachments;
    const image = '<img src="/image.png" alt="附件">';
    assert.equal(insertRichText({ body }, caret, image), true);
    assert.deepEqual(calls.splice(0), ["focus", "clear selection", caret, ["insertHTML", false, image], ["input", true]]);

    const editor = { body, insertHtml(html) { assert.equal(this, editor); calls.push(html); return true; } };
    const link = '<a href="/file.pdf">附件</a>';
    assert.equal(insertRichText(editor, { commonAncestorContainer: {} }, link), true);
    assert.deepEqual(calls, ["focus", "clear selection", end, link]);
});

test("旧版富文本编辑器可保存仅包含图片的正文", () => {
    const window = {};
    vm.runInNewContext(script, { window });
    const { richTextHtml } = window.OaonesNoticeAttachments;
    const image = '<img src="/image.png" alt="附件">';
    const body = { innerHTML: image, querySelector: selector => selector === "img[src]" ? {} : null };
    assert.equal(richTextHtml({ getHtml: () => "", body }), image);
    assert.equal(richTextHtml({ getHtml: () => "<p>正文</p>", body }), "<p>正文</p>");
    assert.equal(richTextHtml({ getHtml: () => "", body: { querySelector: () => null } }), "");
});
