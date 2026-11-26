(function () {
    "use strict";

    function init(layout, splitter, sidebar, { ratio = 0.32, compact = false, minList = 220, minContent = 240 } = {}) {
        const narrow = window.matchMedia("(max-width: 640px)");
        const proportions = { width: ratio, height: 0.42 };
        let drag;

        function bounds() {
            if (compact && narrow.matches) {
                const size = Math.max(0, layout.clientHeight - splitter.offsetHeight);
                return { axis: "height", size, min: Math.min(130, Math.floor(size * 0.42)),
                    max: size - Math.min(140, Math.ceil(size * 0.45)) };
            }
            const size = Math.max(0, layout.clientWidth - splitter.offsetWidth);
            return { axis: "width", size, min: Math.min(minList, Math.floor(size / 2)),
                max: size - Math.min(minContent, Math.ceil(size / 2)) };
        }

        function resize(range, requested, remember) {
            if (!range.size) { return; }
            const size = Math.round(Math.max(range.min, Math.min(range.max, requested)));
            if (remember) { proportions[range.axis] = size / range.size; }
            layout.style.setProperty("--notice-list-size", size + "px");
            splitter.setAttribute("aria-orientation", range.axis === "width" ? "vertical" : "horizontal");
            splitter.setAttribute("aria-valuemin", String(range.min));
            splitter.setAttribute("aria-valuemax", String(range.max));
            splitter.setAttribute("aria-valuenow", String(size));
        }

        function syncSize() {
            if (!splitter.getClientRects().length) { return; }
            const range = bounds();
            resize(range, range.size * proportions[range.axis], false);
        }

        function move(event) {
            if (!drag || event.pointerId !== drag.pointer) { return; }
            const range = bounds();
            if (range.axis === drag.axis) {
                resize(range, drag.size + event[drag.position] - drag.start, true);
            }
        }

        function finish(event) {
            if (!drag || event?.pointerId != null && event.pointerId !== drag.pointer) { return; }
            const pointer = drag.pointer;
            drag = null;
            layout.classList.remove("notice-resizing");
            window.removeEventListener("pointermove", move, true);
            window.removeEventListener("pointerup", finish, true);
            window.removeEventListener("pointercancel", finish, true);
            window.removeEventListener("blur", finish);
            if (splitter.hasPointerCapture(pointer)) { splitter.releasePointerCapture(pointer); }
        }

        splitter.addEventListener("pointerdown", event => {
            if (drag || !event.isPrimary || event.button !== 0) { return; }
            event.preventDefault();
            splitter.focus({ preventScroll: true });
            const { axis } = bounds();
            const position = axis === "height" ? "clientY" : "clientX";
            drag = { axis, position, start: event[position], size: sidebar.getBoundingClientRect()[axis],
                pointer: event.pointerId };
            layout.classList.add("notice-resizing");
            window.addEventListener("pointermove", move, true);
            window.addEventListener("pointerup", finish, true);
            window.addEventListener("pointercancel", finish, true);
            window.addEventListener("blur", finish);
            try { splitter.setPointerCapture(event.pointerId); } catch (error) {
                if (error.name !== "NotFoundError") { throw error; }
            }
        });
        splitter.addEventListener("lostpointercapture", finish);
        splitter.addEventListener("keydown", event => {
            const range = bounds();
            const horizontal = range.axis === "width";
            const current = sidebar.getBoundingClientRect()[range.axis];
            let size;
            if (event.key === (horizontal ? "ArrowLeft" : "ArrowUp")) { size = current - 16; }
            else if (event.key === (horizontal ? "ArrowRight" : "ArrowDown")) { size = current + 16; }
            else if (event.key === "Home") { size = range.min; }
            else if (event.key === "End") { size = range.max; }
            else { return; }
            event.preventDefault();
            resize(range, size, true);
        });
        narrow.addEventListener("change", () => { finish(); syncSize(); });
        new ResizeObserver(syncSize).observe(layout);
        syncSize();
    }

    window.OaonesNoticeSplitter = { init };
})();
