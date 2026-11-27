(function (global) {
    "use strict";

    function overlayDocument() {
        if (!global.top || global.top === global) { return document; }
        try {
            const host = global.top.document;
            const stylesheet = document.querySelector("link[data-notice-image-viewer]");
            if (!host.body || !stylesheet) { return document; }
            if (!host.querySelector("link[data-notice-image-viewer]")) {
                const link = host.createElement("link");
                link.rel = "stylesheet";
                link.href = stylesheet.href;
                link.setAttribute("data-notice-image-viewer", "");
                host.head.append(link);
            }
            return host;
        } catch (ignore) {
            return document;
        }
    }

    function bind(content) {
        const host = overlayDocument();
        let dialog, enlarged, opener;

        function close() {
            if (!dialog?.open) { return false; }
            dialog.close();
            enlarged.removeAttribute("src");
            if (opener?.isConnected) { opener.focus({ preventScroll: true }); }
            opener = null;
            return true;
        }

        function create() {
            dialog = host.createElement("dialog");
            dialog.className = "notice-image-viewer";
            dialog.setAttribute("aria-label", "图片预览");
            enlarged = host.createElement("img");
            const closeButton = host.createElement("button");
            closeButton.type = "button";
            closeButton.className = "notice-image-close";
            closeButton.textContent = "关闭图片";
            closeButton.autofocus = true;
            dialog.append(enlarged, closeButton);
            host.body.append(dialog);

            dialog.addEventListener("click", event => {
                event.stopPropagation();
                close();
            });
            dialog.addEventListener("keydown", event => {
                if (event.key !== "Escape") { return; }
                event.preventDefault();
                event.stopPropagation();
                close();
            });
            dialog.addEventListener("cancel", event => {
                event.preventDefault();
                close();
            });
        }

        function open(image) {
            if (!dialog) { create(); }
            if (dialog.open) { return; }
            opener = image;
            enlarged.src = image.currentSrc || image.src;
            enlarged.alt = image.alt;
            dialog.showModal();
        }

        if (host !== document) {
            global.addEventListener("pagehide", () => {
                opener = null;
                close();
                dialog?.remove();
                dialog = null;
            });
        }

        function activate(event) {
            if (!event.target.matches("img[src]")) { return; }
            event.preventDefault();
            open(event.target);
        }

        content.addEventListener("click", activate);
        content.addEventListener("keydown", event => {
            if (event.key === "Enter" || event.key === " ") { activate(event); }
        });

        function render(html) {
            close();
            content.innerHTML = html;
            for (const image of content.querySelectorAll("img[src]")) {
                image.tabIndex = 0;
                image.setAttribute("role", "button");
                image.setAttribute("aria-label", image.alt ? `放大查看图片：${image.alt}` : "放大查看图片");
                image.title = image.title || "点击放大查看";
            }
        }

        return { render, close, isOpen: () => Boolean(dialog?.open) };
    }

    global.OaonesNoticeImageViewer = { bind };
})(window);
