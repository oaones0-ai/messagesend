(function (global) {
    "use strict";

    const imageAccept = ".png,.jpg,.jpeg,.gif,.bmp,.webp";
    const isImage = name => /\.(?:png|jpe?g|gif|bmp|webp)$/i.test(name);
    const isId = value => /^[1-9][0-9]{0,9}$/.test(value);

    async function upload(api, config, kind, file) {
        if (!file.size) { throw new Error("请选择非空文件"); }
        if (kind === "image" && !isImage(file.name)) {
            throw new Error("请选择 PNG、JPG、GIF、BMP 或 WebP 图片");
        }

        const tokens = await api.session();
        const url = new URL(config.uploadUrl, global.location.href);
        const category = config[kind + "Category"];
        url.searchParams.set("category", category);
        url.searchParams.set("listType", kind === "image" ? "img" : "list");
        const body = new FormData();
        body.set("category", category);
        body.set(tokens.oaCsrfName, tokens.oaCsrf);
        body.set("file", file);

        const controller = new AbortController();
        const timeout = global.setTimeout(() => controller.abort(), 120000);
        try {
            const response = await fetch(url, {
                method: "POST", credentials: "same-origin", signal: controller.signal, body,
                // Ecology 的上传接口以 text/plain 返回 JSON。
                headers: { Accept: "text/plain, application/json", "X-Requested-With": "XMLHttpRequest" }
            });
            if (response.status === 401 || response.redirected) { throw new Error("请重新登录 OA 后再上传"); }
            if (response.status === 403) { throw new Error("OA 拒绝上传，请检查目录权限或重新登录"); }
            if (response.status === 413) { throw new Error("文件超过 OA 或网关的上传大小限制（HTTP 413）"); }
            const payload = await response.json().catch(error => {
                if (error.name !== "SyntaxError") { throw error; }
                throw new Error(`OA 上传接口返回了非 JSON 响应（HTTP ${response.status}）`);
            });
            const item = payload?.data;
            if (!response.ok || [false, 0, "0", "false"].includes(payload?.status)
                    || !isId(item?.fileid) || (kind === "image" && !isId(item?.imagefileid))) {
                const message = payload?.msg || payload?.error;
                if (typeof message === "string" && message.trim()) { throw new Error(message); }
                if (!response.ok) { throw new Error(`OA 上传请求失败（HTTP ${response.status}）`); }
                throw new Error("OA 未返回有效的附件信息，请检查目标目录、文件类型和大小限制");
            }

            // 图片内嵌，文件链接打开泛微文档详情；访问权限仍由 OA 校验。
            const attachmentUrl = kind === "image"
                ? config.downloadUrl + "?" + new URLSearchParams({ fileid: item.imagefileid, docid: item.fileid })
                : config.documentUrl + "?" + new URLSearchParams({ id: item.fileid });
            return {
                kind,
                url: attachmentUrl,
                name: (item.filename || file.name).replace(/[\u0000-\u001f\u007f]/g, " ").trim() || file.name
            };
        } catch (error) {
            if (error.name === "AbortError") { throw new Error("上传超时，请检查 OA 目录中的上传结果"); }
            if (error instanceof TypeError) { throw new Error("连接 OA 上传接口失败，请稍后重试"); }
            throw error;
        } finally {
            global.clearTimeout(timeout);
        }
    }

    function markup(attachment, format) {
        const { kind, url, name } = attachment;
        const image = kind === "image";
        if (format === "markdown") {
            const label = name.replace(/[\\`*_{}\[\]()#+\-.!|<>&]/g, "\\$&");
            return `${image ? "!" : ""}[${label}](${url})`;
        }
        const node = document.createElement(image ? "img" : "a");
        if (image) {
            node.setAttribute("src", url);
            node.alt = name;
        } else {
            node.setAttribute("href", url);
            node.textContent = name;
        }
        return node.outerHTML;
    }

    function richTextHtml(editor) {
        // 旧版富文本组件会把只有图片的正文判为空。
        return editor.getHtml() || (editor.body.querySelector("img[src]") ? editor.body.innerHTML : "");
    }

    function insertRichText(editor, caret, html) {
        const body = editor.body;
        if (!caret || !body.contains(caret.commonAncestorContainer)) {
            caret = document.createRange();
            caret.selectNodeContents(body);
            caret.collapse(false);
        }
        body.focus();
        const selection = global.getSelection();
        selection.removeAllRanges();
        selection.addRange(caret);
        if (typeof editor.insertHtml === "function") { return editor.insertHtml(html); }

        // 旧版编辑器的格式工具也使用 execCommand，插入附件可以沿用浏览器的撤销历史。
        const inserted = document.execCommand("insertHTML", false, html);
        if (inserted) { body.dispatchEvent(new Event("input", { bubbles: true })); }
        return inserted;
    }

    global.OaonesNoticeAttachments = { imageAccept, upload, markup, richTextHtml, insertRichText };
})(window);
