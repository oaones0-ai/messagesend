(function () {
    "use strict";

    function create({ el, load, onLoading, onData, onError }) {
        let page;
        let failedPage;
        let pending = false;
        let requestedPage;
        let request = 0;
        el.classList.add("notice-list-pager");
        const info = document.createElement("span");
        info.setAttribute("aria-live", "polite");
        const controls = document.createElement("span");
        controls.className = "notice-list-pager-controls";

        function button(text, target) {
            const control = document.createElement("button");
            control.type = "button";
            control.className = "notice-button";
            control.textContent = text;
            control.addEventListener("click", () => {
                if (!control.disabled && !control.hidden) { go(target()); }
            });
            controls.append(control);
            return control;
        }

        const prev = button("上一页", () => page.page - 1);
        const next = button("下一页", () => page.page + 1);
        const retry = button("重试加载", () => failedPage);
        el.append(info, controls);

        function render() {
            el.hidden = !page && !failedPage;
            el.setAttribute("aria-busy", String(pending));
            info.hidden = !page;
            info.textContent = page ? `第${page.page}/${page.totalPages}页，每页${page.pageSize}条` : "";
            prev.hidden = next.hidden = !page || !!failedPage;
            prev.disabled = pending || !page || page.page <= 1;
            next.disabled = pending || !page || page.page >= page.totalPages;
            retry.hidden = !failedPage;
            retry.disabled = pending;
        }

        async function go(target) {
            const version = ++request;
            const isCurrent = () => version === request;
            requestedPage = target;
            pending = true;
            render();
            onLoading();
            let data;
            try {
                data = await load(target, isCurrent);
                if (!isCurrent()) { return; }
                if (!Array.isArray(data?.items) || !Number.isInteger(data.page)
                        || !Number.isInteger(data.totalPages) || data.pageSize !== 10) {
                    throw new Error("通知列表分页数据不完整");
                }
            } catch (error) {
                if (!isCurrent()) { return; }
                pending = false;
                failedPage = target;
                render();
                onError(error);
                return;
            }
            page = { page: data.page, totalPages: data.totalPages, pageSize: data.pageSize };
            pending = false;
            failedPage = null;
            render();
            onData(data);
        }

        render();
        return {
            reset() {
                request++;
                page = failedPage = null;
                pending = false;
                render();
            },
            reload() { return go(pending ? requestedPage : page?.page || 1); }
        };
    }

    window.OaonesNoticeListPager = { create };
})();
