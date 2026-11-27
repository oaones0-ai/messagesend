<%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" trimDirectiveWhitespaces="true" %>
<%@ page import="com.customization.oaones.messagesend.NoticeSupport" %>
<%
    response.setHeader("Cache-Control", "private, no-store");
    response.setHeader("Content-Security-Policy", "frame-ancestors 'self'");
    if (NoticeSupport.user(request, response) == null) { response.sendError(401, "请重新登录 OA"); return; }
    String ctx = request.getContextPath();
    String mode = "popup".equals(request.getParameter("mode")) ? "popup" : "history";
    String allNoticesHref = NoticeSupport.allNoticesUrl(ctx).replace("&", "&amp;").replace("\"", "&quot;");
%>
<!doctype html>
<html lang="zh-CN">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>系统更新说明</title>
    <link rel="stylesheet" href="<%=ctx%>/contractmanagement/layui/css/layui.css">
    <link rel="stylesheet" href="<%=ctx%>/oaones/scripts/css/style.css?v=2026112501">
    <link rel="stylesheet" href="assets/notice.css?v=2026112708">
    <link rel="stylesheet" href="assets/notice-image-viewer.css?v=2026112701" data-notice-image-viewer>
</head>
<body class="notice-popup-body">
<% if (application.getResource("/weaver/init.jsp") != null) { %>
    <jsp:include page="/weaver/init.jsp" flush="false" />
<% } %>
<main class="notice-popup" id="noticePopup" data-api="api.jsp" data-mode="<%=mode%>">
    <header class="notice-popup-header">
        <h1 id="noticeHeading">系统更新说明</h1>
        <a class="notice-view-all" href="<%=allNoticesHref%>" target="_blank" rel="noopener">查看所有</a>
        <button type="button" class="notice-icon-button" id="noticeCloseIcon" aria-label="关闭通知">
            <span aria-hidden="true">&times;</span>
        </button>
    </header>
    <div class="notice-popup-layout" id="noticeLayout">
        <aside class="notice-sidebar" id="noticeSidebar" aria-label="通知列表">
            <div class="notice-search-row">
                <label class="notice-search">
                    <span class="notice-sr-only">搜索通知标题或摘要</span>
                    <input type="search" id="noticeSearch" placeholder="搜索通知" maxlength="100">
                </label>
                <button type="button" class="notice-button" id="noticeUnreadToggle">仅显示未读</button>
            </div>
            <nav id="noticeTabs" class="notice-tabs" aria-label="通知类型">
                <button type="button" data-type="" aria-pressed="true">全部</button>
            </nav>
            <div class="notice-list-scroll" id="noticeListScroll">
                <ul id="noticeList" class="notice-list"></ul>
                <p id="listStatus" class="notice-state" role="status">正在加载通知…</p>
            </div>
            <nav id="noticePager" aria-label="通知列表分页" hidden></nav>
        </aside>
        <div class="notice-splitter" id="noticeSplitter" role="separator" tabindex="0"
             aria-label="调整通知列表大小" aria-controls="noticeSidebar" aria-orientation="vertical"
             title="拖动调整通知列表大小"></div>
        <article class="notice-detail" aria-label="通知详情" tabindex="0" id="noticeDetail">
            <div class="notice-detail-title" id="detailTitle" hidden>
                <h2 id="noticeTitle"></h2>
                <span id="detailTag" class="notice-chip"></span>
            </div>
            <p class="notice-state" id="detailStatus" role="status">请选择一条通知</p>
            <button type="button" class="notice-button" id="detailRetry" hidden>重试加载</button>
            <div class="notice-md" id="noticeBody"></div>
        </article>
    </div>
    <footer class="notice-popup-footer" id="noticeReadFooter">
        <p class="notice-state" id="readStatus" role="status" aria-live="polite"></p>
        <button type="button" class="notice-button notice-primary" id="noticeRetryRead" hidden>重试保存</button>
        <button type="button" class="notice-button" id="noticeDiscard" hidden>直接关闭</button>
    </footer>
</main>
<section class="notice-closed" id="noticeClosed" hidden>
    <button type="button" class="notice-button" id="noticeReopen">查看历史通知</button>
</section>
<script src="assets/notice-api.js?v=2026112510"></script>
<script src="assets/notice-list-pager.js?v=2026112511"></script>
<script src="assets/notice-splitter.js?v=2026112507"></script>
<script src="assets/notice-image-viewer.js?v=2026112702"></script>
<script src="assets/notice-popup.js?v=2026112701"></script>
</body>
</html>
