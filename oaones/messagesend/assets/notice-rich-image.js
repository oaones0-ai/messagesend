(function (global) {
    "use strict";

    const directions = { top: [0, -1], right: [1, 0], bottom: [0, 1], left: [-1, 0] };

    function bind(mount, editor, outline) {
        const handles = outline.querySelectorAll("button[data-edge]");
        const observer = new ResizeObserver(refresh);
        let observedBody;
        let selected;
        let dragged;
        let resize;

        function refresh() {
            const body = editor.body;
            if (observedBody !== body) {
                if (observedBody) { observer.unobserve(observedBody); }
                observedBody = body;
                observer.observe(body);
            }
            if (!selected || !body.isContentEditable || !body.contains(selected)) {
                outline.hidden = true;
                return;
            }
            const image = selected.getBoundingClientRect();
            const viewport = body.getBoundingClientRect();
            const left = viewport.left + body.clientLeft;
            const top = viewport.top + body.clientTop;
            const right = left + body.clientWidth;
            const bottom = top + body.clientHeight;
            outline.hidden = !image.width || !image.height || image.right <= left || image.left >= right
                || image.bottom <= top || image.top >= bottom;
            if (outline.hidden) { return; }

            const root = mount.getBoundingClientRect();
            const clip = [top - image.top, image.right - right, image.bottom - bottom, left - image.left];
            Object.assign(outline.style, {
                left: `${image.left - root.left - mount.clientLeft}px`,
                top: `${image.top - root.top - mount.clientTop}px`,
                width: `${image.width}px`,
                height: `${image.height}px`,
                clipPath: `inset(${clip.map(size => `${Math.max(0, size)}px`).join(" ")})`
            });
            const middleX = (image.left + image.right) / 2;
            const middleY = (image.top + image.bottom) / 2;
            const positions = {
                top: [middleX, image.top], right: [image.right, middleY], bottom: [middleX, image.bottom],
                left: [image.left, middleY], corner: [image.right, image.bottom]
            };
            handles.forEach(handle => {
                const [x, y] = positions[handle.dataset.edge];
                handle.tabIndex = x >= left && x <= right && y >= top && y <= bottom ? 0 : -1;
            });
        }

        function select(image) {
            if (selected !== image) {
                if (selected) { observer.unobserve(selected); }
                selected = image;
                if (selected) { observer.observe(selected); }
            }
            refresh();
        }

        function bodyChanged() {
            editor.body.dispatchEvent(new Event("input", { bubbles: true }));
        }

        function widthLimit() {
            const body = editor.body;
            const style = global.getComputedStyle(body);
            const available = body.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
            return Math.max(1, Math.min(4096, Math.floor(available)));
        }

        function bounded(value, maximum) {
            return Math.max(Math.min(24, maximum), Math.min(maximum, Math.round(value)));
        }

        function storeSize(image, width, height) {
            if (width === null) { image.removeAttribute("width"); }
            else { image.setAttribute("width", width); }
            if (height === null) {
                image.removeAttribute("height");
                image.style.removeProperty("aspect-ratio");
                if (image.getAttribute("style") === "") { image.removeAttribute("style"); }
            } else {
                image.setAttribute("height", height);
                image.style.aspectRatio = `${width} / ${height}`;
            }
        }

        function applyResize(image, box, edge, dx, dy) {
            let width = Math.max(1, Math.round(box.width));
            let height = Math.max(1, Math.min(4096, Math.round(box.height)));
            const direction = directions[edge];
            const keepHeight = Boolean(direction) || image.hasAttribute("height");
            if (direction) {
                const [horizontal, vertical] = direction;
                if (horizontal) { width = bounded(box.width + dx * horizontal, widthLimit()); }
                else { height = bounded(box.height + dy * vertical, 4096); }
            } else {
                const scale = (dx * box.width + dy * box.height) / (box.width ** 2 + box.height ** 2);
                const maximum = keepHeight ? Math.min(widthLimit(), Math.floor(4096 * box.width / box.height)) : widthLimit();
                width = bounded(box.width * (1 + scale), Math.max(1, maximum));
                height = Math.max(1, Math.min(4096, Math.round(box.height * width / box.width)));
            }
            const current = image.getBoundingClientRect();
            if (width === Math.round(current.width) && (!keepHeight || height === Math.round(current.height))) { return false; }
            storeSize(image, width, keepHeight ? height : null);
            refresh();
            return true;
        }

        function finishResize(event) {
            if (resize?.pointerId !== event.pointerId) { return; }
            const { image, originalWidth, originalHeight } = resize;
            resize = null;
            if (image.getAttribute("width") === originalWidth && image.getAttribute("height") === originalHeight) { return; }
            if (event.type === "pointerup") { bodyChanged(); }
            else { storeSize(image, originalWidth, originalHeight); }
            refresh();
        }

        outline.addEventListener("pointerdown", event => {
            const handle = event.target.closest("button[data-edge]");
            if (!handle || event.button !== 0 || resize || !selected || outline.hidden) { return; }
            event.preventDefault();
            resize = {
                image: selected, box: selected.getBoundingClientRect(), edge: handle.dataset.edge,
                originalWidth: selected.getAttribute("width"), originalHeight: selected.getAttribute("height"),
                pointerId: event.pointerId, x: event.clientX, y: event.clientY
            };
            handle.setPointerCapture(event.pointerId);
        });
        outline.addEventListener("pointermove", event => {
            if (resize?.pointerId !== event.pointerId || resize.image !== selected || !editor.body.isContentEditable) { return; }
            const { image, box, edge, x, y } = resize;
            applyResize(image, box, edge, event.clientX - x, event.clientY - y);
        });
        outline.addEventListener("pointerup", finishResize);
        outline.addEventListener("pointercancel", finishResize);
        outline.addEventListener("lostpointercapture", finishResize);
        outline.addEventListener("keydown", event => {
            const handle = event.target.closest("button[data-edge]");
            if (!handle || !selected || outline.hidden) { return; }
            const delta = { ArrowLeft: [-10, 0], ArrowUp: [0, -10], ArrowRight: [10, 0], ArrowDown: [0, 10] }[event.key];
            if (!delta) { return; }
            const edge = handle.dataset.edge;
            const direction = directions[edge];
            const box = selected.getBoundingClientRect();
            let [x, y] = delta;
            if (direction && !(x * direction[0] || y * direction[1])) { return; }
            if (!direction) {
                x = x || y;
                y = x * box.height / box.width;
            }
            event.preventDefault();
            if (applyResize(selected, box, edge, x, y)) { bodyChanged(); }
        });

        mount.addEventListener("click", event => {
            if (!editor.body.isContentEditable || !editor.body.contains(event.target)) { return; }
            select(event.target.matches("img[src]") ? event.target : null);
        });
        mount.addEventListener("input", () => {
            if (selected && !editor.body.contains(selected)) { select(null); }
            else { refresh(); }
        });
        mount.addEventListener("scroll", refresh, true);
        mount.addEventListener("dragstart", event => {
            if (!editor.body.isContentEditable || !editor.body.contains(event.target) || !event.target.matches("img[src]")) { return; }
            dragged = event.target;
            event.dataTransfer.effectAllowed = "move";
        });
        mount.addEventListener("dragover", event => {
            if (!dragged || !editor.body.isContentEditable || !editor.body.contains(event.target)) { return; }
            event.preventDefault();
            event.dataTransfer.dropEffect = "move";
        });
        mount.addEventListener("drop", event => {
            const image = dragged;
            const body = editor.body;
            if (!image || !body.isContentEditable || !body.contains(image) || !body.contains(event.target)) { return; }
            event.preventDefault();
            dragged = null;
            const point = document.caretPositionFromPoint?.(event.clientX, event.clientY);
            const range = point ? document.createRange() : document.caretRangeFromPoint?.(event.clientX, event.clientY);
            if (point) { range.setStart(point.offsetNode, point.offset); }
            if (!range || range.startContainer === image || !body.contains(range.startContainer)) { return; }
            range.collapse(true);
            range.insertNode(image);
            select(image);
            bodyChanged();
        });
        mount.addEventListener("dragend", () => { dragged = null; });

        mount.append(outline);
        observer.observe(mount);
        return { select, refresh };
    }

    global.OaonesNoticeRichImage = { bind };
})(window);
