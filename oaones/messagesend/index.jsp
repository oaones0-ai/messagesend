<%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" trimDirectiveWhitespaces="true" %>
<%@ page import="com.customization.oaones.messagesend.NoticeAdminAction,com.customization.oaones.messagesend.NoticeSupport,weaver.hrm.User,weaver.general.BaseBean,weaver.general.Util" %>
<%
    response.setHeader("Cache-Control", "private, no-store");
    response.setHeader("Content-Security-Policy", "frame-ancestors 'self'");
    User noticeUser = NoticeSupport.user(request, response);
    if (noticeUser == null) { response.sendError(401, "请重新登录 OA"); return; }
    boolean noticeAdmin;
    try {
        noticeAdmin = NoticeAdminAction.canOpen(noticeUser);
    } catch (Exception error) {
        new BaseBean().writeLog("OAonesMessagesend", error);
        response.sendError(503, "通知维护暂时不可用");
        return;
    }
    if (!noticeAdmin) { response.sendError(403, "没有通知维护权限"); return; }
    String ctx = request.getContextPath();
    BaseBean noticeConfig = new BaseBean();
    int imageCategoryId = Util.getIntValue(noticeConfig.getPropValue("oaones.messagesend", "notice.image.category.id"), 0);
    int fileCategoryId = Util.getIntValue(noticeConfig.getPropValue("oaones.messagesend", "notice.file.category.id"), 0);
    String imageCategory = imageCategoryId > 0 ? String.valueOf(imageCategoryId) : "";
    String fileCategory = fileCategoryId > 0 ? String.valueOf(fileCategoryId) : "";
%>
<!doctype html>
<html lang="zh-CN">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>系统通知维护</title>
    <link rel="stylesheet" href="<%=ctx%>/contractmanagement/layui/css/layui.css">
    <link rel="stylesheet" href="<%=ctx%>/oaones/scripts/css/style.css?v=2026112501">
    <link rel="stylesheet" href="assets/notice.css?v=2026112708">
    <link rel="stylesheet" href="assets/notice-image-viewer.css?v=2026112701" data-notice-image-viewer>
</head>
<body class="notice-admin">
<% if (application.getResource("/weaver/init.jsp") != null) { %>
    <jsp:include page="/weaver/init.jsp" flush="false" />
<% } %>
<main id="noticeAdmin" class="notice-admin-shell" data-api="api.jsp"
      data-upload-url="<%=ctx%>/api/doc/upload/uploadFile2Doc"
      data-download-url="<%=ctx%>/weaver/weaver.file.FileDownload"
      data-document-url="<%=ctx%>/docs/docs/DocDsp.jsp"
      data-image-category="<%=imageCategory%>" data-file-category="<%=fileCategory%>">
    <header class="notice-admin-header" id="noticeAdminHeader">
        <div class="notice-admin-heading">
            <h1>系统通知维护</h1>
            <button class="notice-button notice-primary" type="button" id="newNotice" disabled>新增通知</button>
        </div>
        <div class="notice-actions notice-admin-toolbar" role="group" aria-label="通知操作">
            <button class="notice-button notice-primary" type="submit" id="saveNotice" form="noticeEditor" disabled>保存草稿</button>
            <div class="notice-actions notice-publication-actions" id="noticePublicationActions" role="group"
                 aria-label="发布操作" hidden>
                <button class="notice-button notice-primary" type="button" data-transition="publish">发布</button>
                <button class="notice-button notice-primary" type="button" data-transition="resume">恢复发布</button>
                <button class="notice-button" type="button" data-transition="pause">暂停发布</button>
                <button class="notice-button" type="button" data-transition="withdraw">取消发布</button>
                <button class="notice-button notice-danger" type="button" data-transition="delete">删除</button>
            </div>
            <button class="notice-button" type="button" id="noticeReadReport" aria-controls="readReport"
                    aria-haspopup="dialog" hidden>查看统计</button>
        </div>
    </header>
    <p class="notice-state" id="adminStatus" role="status" aria-live="polite">正在加载通知管理…</p>
    <div class="notice-admin-layout" id="noticeAdminLayout">
        <section class="notice-card" id="noticeAdminListPane" aria-label="通知列表">
            <form id="adminFilter" class="notice-admin-search">
                <input type="search" name="keyword" aria-label="搜索标题或摘要" placeholder="搜索标题或摘要" maxlength="100">
                <div class="notice-filter-fields">
                    <select name="type" aria-label="通知类型">
                        <option value="">全部类型</option>
                    </select>
                    <select name="status" aria-label="发布状态">
                        <option value="">全部状态</option>
                        <option value="draft">草稿</option>
                        <option value="published">已发布</option>
                        <option value="paused">已暂停</option>
                        <option value="withdrawn">已取消发布</option>
                        <option value="deleted">已删除</option>
                    </select>
                </div>
                <fieldset class="notice-search-dates">
                    <legend>发布日期</legend>
                    <div class="notice-filter-fields">
                        <label>开始日期<input type="date" name="publishedFrom" max="9999-12-31"></label>
                        <label>结束日期<input type="date" name="publishedTo" max="9999-12-31"></label>
                    </div>
                </fieldset>
                <div class="notice-actions">
                    <button class="notice-button" type="submit">搜索</button>
                    <button class="notice-button" type="reset">重置</button>
                </div>
            </form>
            <p class="notice-state" id="adminListStatus" role="status"></p>
            <ul class="notice-admin-list" id="adminList"></ul>
            <nav id="adminPager" aria-label="通知列表分页" hidden></nav>
        </section>
        <div class="notice-splitter" id="noticeAdminSplitter" role="separator" tabindex="0"
             aria-label="调整通知列表宽度" aria-controls="noticeAdminListPane" aria-orientation="vertical"></div>
        <section class="notice-card notice-admin-editor" aria-labelledby="adminEditorTitle">
            <h2 id="adminEditorTitle">新增通知</h2>
            <p class="notice-state notice-publication-meta" id="noticePublicationMeta" hidden></p>
            <form id="noticeEditor">
                <div class="notice-tabs notice-editor-tabs" id="noticeEditorTabs" role="tablist" aria-label="编辑通知">
                    <button id="noticeSettingsTab" type="button" role="tab" data-tab="settings"
                            aria-selected="true" aria-controls="noticeSettingsPanel">设置</button>
                    <button id="noticeBodyTab" type="button" role="tab" data-tab="body" tabindex="-1"
                            aria-selected="false" aria-controls="noticeBodyPanel">正文</button>
                </div>
                <fieldset id="editorFields" disabled>
                    <div id="noticeSettingsPanel" role="tabpanel" data-tab-panel="settings"
                         aria-labelledby="noticeSettingsTab">
                        <label class="notice-field">标题<input name="title" maxlength="200" required></label>
                        <label class="notice-field">摘要(不会显示给user)<textarea name="summary" maxlength="500" rows="2"></textarea></label>
                        <fieldset class="notice-scope">
                            <legend>页面范围</legend>
                            <div class="notice-field-grid notice-page-scope-grid">
                                <label class="notice-field">适用页面
                                    <select name="pageScope">
                                        <option value="system">全系统</option>
                                        <option value="page">指定页面</option>
                                        <option value="workflow">指定流程</option>
                                    </select>
                                </label>
                                <label class="notice-field notice-page-prefix" id="noticePageTarget" hidden>页面 URL 前缀（# 后）可精确到URL参数
                                    <input name="pagePrefix" placeholder="/main/workflow/listDoing" maxlength="1001" required disabled>
                                </label>
                                <div id="noticeWorkflowTarget" class="notice-workflow-target" hidden>
                                    <div class="notice-field">
                                        <span>流程</span>
                                        <button class="notice-button" id="noticeWorkflowPicker" type="button">选择流程</button>
                                        <input name="workflowId" type="hidden" disabled>
                                    </div>
                                    <label class="notice-field">流程版本
                                        <select name="workflowVersion" disabled>
                                            <option value="all">所有版本</option>
                                            <option value="current">仅当前版本</option>
                                        </select>
                                    </label>
                                </div>
                            </div>
                            <p class="notice-state" id="noticePageScopeHint" hidden></p>
                        </fieldset>
                        <div class="notice-field-grid notice-type-mode">
                            <label class="notice-field">通知类型
                                <select name="type" required>
                                    <option value="">请选择</option>
                                </select>
                            </label>
                            <label class="notice-field">提醒频率
                                <select id="noticeReminderMode" name="reminderMode">
                                    <option value="once">单次提醒</option>
                                    <option value="repeat">循环显示</option>
                                </select>
                            </label>
                            <div class="notice-field" id="noticeRepeatOptions" hidden>
                                <label for="noticeRepeatEvery">循环间隔</label>
                                <div class="notice-repeat-inline">
                                    <input id="noticeRepeatEvery" name="repeatEvery" type="number" min="1" max="8760" value="1" required disabled>
                                    <select name="repeatUnit" aria-label="循环单位" disabled>
                                        <option value="hour">小时</option>
                                        <option value="day">天</option>
                                    </select>
                                </div>
                            </div>
                        </div>
                        <div class="notice-field-grid notice-time-grid">
                            <div class="notice-field">
                                <label for="noticeEffectiveAt">生效时间</label>
                                <input id="noticeEffectiveAt" name="effectiveAt" type="text" data-oaones-date="datetime" required>
                            </div>
                            <div class="notice-field">
                                <label for="noticeExpiresAt">失效时间（留空表示永久有效）</label>
                                <input id="noticeExpiresAt" name="expiresAt" type="text" data-oaones-date="datetime"
                                       aria-describedby="noticeExpiryHint">
                            </div>
                        </div>
                        <p class="notice-state" id="noticeTimezone"></p>
                        <fieldset class="notice-scope">
                            <legend>通知模式</legend>
                            <label class="notice-check"><input type="checkbox" name="popupEnabled"> 强制弹窗</label>
                            <label class="notice-check"><input type="checkbox" id="noticeSystemMessage"> 系统消息</label>
                            <label class="notice-field" id="noticeMessageTypeField" hidden>推送消息类型
                                <select name="messageTypeId" disabled required></select>
                            </label>
                            <p class="notice-state" id="noticeMessageStatus" hidden></p>
                            <label class="notice-check"><input type="checkbox" name="emailEnabled"> 邮件提醒</label>
                            <p class="notice-state" id="noticeEmailStatus" hidden>请先在 OA 后台「邮件设置 → 群发邮件设置」启用并配置系统群发邮箱。</p>
                        </fieldset>
                        <p class="notice-state notice-legacy" id="noticeLegacyScope" hidden>再次保存后，原有分部限制将解除。请核对下方推送范围。</p>
                        <fieldset class="notice-scope">
                            <legend>推送范围</legend>
                            <div class="notice-range" id="noticeRange"></div>
                            <p class="notice-state" id="noticeScopeHint"></p>
                            <label class="notice-check notice-legacy" id="noticeLegacyHireScope" hidden>
                                <input type="checkbox" id="noticeConfirmLegacyHire"> 我已重新核对推送范围。此通知原先对人员或角色也应用了入职筛选。
                            </label>
                            <div id="noticeHireOptions" hidden>
                                <label class="notice-field">新员工入职天数
                                    <input name="newEmployeeDays" type="number" min="1" max="365" value="30" required disabled>
                                </label>
                                <p class="notice-state">以生效日为基准，只筛选已勾选“新员工”的范围。未勾选的范围按原条件推送。</p>
                            </div>
                        </fieldset>
                    </div>
                    <div id="noticeBodyPanel" role="tabpanel" data-tab-panel="body"
                         aria-labelledby="noticeBodyTab" aria-hidden="true">
                        <div class="notice-body-toolbar">
                            <label class="notice-field">正文格式
                                <select name="bodyFormat">
                                    <option value="markdown">Markdown</option>
                                    <option value="html">HTML</option>
                                    <option value="richtext">富文本</option>
                                </select>
                            </label>
                            <div class="notice-actions">
                                <div id="noticeAttachmentTools" class="notice-actions" role="group" aria-label="正文附件">
                                    <button class="notice-button" id="noticeAttachmentImage" type="button" title="上传并插入图片">图片</button>
                                    <button class="notice-button" id="noticeAttachmentLink" type="button" title="上传并插入文件链接">文件</button>
                                </div>
                                <button class="notice-button" type="button" id="previewNotice" aria-haspopup="dialog"
                                        aria-controls="noticePreviewDialog" disabled>预览</button>
                            </div>
                        </div>
                        <label class="notice-field" id="noticeSourceField">通知正文
                            <textarea name="body" rows="12" maxlength="64000" required></textarea>
                        </label>
                        <div class="notice-field" id="noticeRichField" hidden>
                            <span id="noticeRichLabel">通知正文</span>
                            <div id="noticeRichEditor"></div>
                            <div id="noticeImageSelection" class="notice-image-selection" hidden>
                                <button class="notice-image-resize" type="button" data-edge="top" aria-label="从上边调整图片高度"></button>
                                <button class="notice-image-resize" type="button" data-edge="right" aria-label="从右边调整图片宽度"></button>
                                <button class="notice-image-resize" type="button" data-edge="bottom" aria-label="从下边调整图片高度"></button>
                                <button class="notice-image-resize" type="button" data-edge="left" aria-label="从左边调整图片宽度"></button>
                                <button class="notice-image-resize" type="button" data-edge="corner" aria-label="等比调整图片大小"
                                        title="拖动或使用方向键调整图片大小"></button>
                            </div>
                            <input type="hidden" id="noticeRichHtml">
                        </div>
                    </div>
                </fieldset>
            </form>
        </section>
    </div>
    <dialog id="readReport" class="notice-preview-dialog notice-report" aria-labelledby="readReportTitle">
        <header class="notice-popup-header">
            <h2 id="readReportTitle">查看统计</h2>
            <button class="notice-icon-button" type="button" id="readReportClose" aria-label="关闭查看统计">
                <span aria-hidden="true">&times;</span>
            </button>
        </header>
        <div id="readReportContent" class="notice-report-content">
            <nav class="notice-tabs" id="readReportChannels" aria-label="统计渠道">
                <button type="button" data-channel="popup" aria-pressed="true">强制弹窗</button>
                <button type="button" data-channel="message" aria-pressed="false">系统消息</button>
                <button type="button" data-channel="email" aria-pressed="false">邮件提醒</button>
            </nav>
            <form id="readReportFilter" class="notice-filters">
                <input type="search" name="keyword" aria-label="按姓名或人员 ID 搜索"
                       placeholder="输入姓名或人员 ID" maxlength="100" autofocus>
                <button class="notice-button" type="submit">搜索</button>
                <button class="notice-button" type="button" id="readReportRefresh">刷新</button>
            </form>
            <div class="notice-tabs" id="readReportViewFilters" role="group" aria-label="强制弹窗查看状态">
                <button type="button" data-view-status="all" aria-pressed="true">全部</button>
                <button type="button" data-view-status="viewed" aria-pressed="false">已查看</button>
                <button type="button" data-view-status="unviewed" aria-pressed="false">未查看</button>
            </div>
            <p class="notice-state" id="readReportStatus" role="status"></p>
            <progress id="readReportProgress" max="100" value="0" aria-label="完成比例" hidden></progress>
            <div id="readReportBatch" class="notice-filters">
                <button class="notice-button notice-danger" type="button" id="readReportDelete" disabled>批量删除</button>
                <button class="notice-button" type="button" id="readReportClear" disabled>清空选择</button>
                <span id="readReportSelected" class="notice-state"></span>
            </div>
            <p class="notice-state" id="readReportFeedback" role="status"></p>
            <p class="notice-state" id="readReportEmpty" hidden>没有符合条件的人员</p>
            <div class="table-wrap notice-report-scroll" id="readReportTable" hidden>
                <table class="grid" id="readReportGrid" aria-label="强制弹窗查看记录">
                    <thead>
                        <tr>
                            <th class="notice-report-check" scope="col">
                                <input id="readReportCheckAll" type="checkbox" aria-label="全选当前页的可删除记录">
                            </th>
                            <th scope="col">人员</th>
                            <th scope="col">首次查看</th>
                            <th scope="col">最近查看</th>
                            <th scope="col">操作</th>
                        </tr>
                    </thead>
                    <tbody id="readReportRows"></tbody>
                </table>
                <table class="grid" id="deliveryReportGrid" aria-label="渠道发送记录" hidden>
                    <thead><tr><th scope="col">人员</th><th scope="col">发送状态</th>
                        <th scope="col">尝试次数</th><th scope="col">操作</th></tr></thead>
                    <tbody id="deliveryReportRows"></tbody>
                </table>
            </div>
        </div>
        <nav id="readReportPager" class="notice-report-pager" aria-label="查看统计分页"
             aria-controls="readReportTable" hidden></nav>
    </dialog>
    <dialog id="readReportConfirm" class="notice-preview-dialog notice-report-confirm" aria-labelledby="readReportConfirmTitle"
            aria-describedby="readReportConfirmText">
        <header class="notice-popup-header"><h2 id="readReportConfirmTitle">确认操作</h2></header>
        <form method="dialog" class="notice-report-content">
            <p id="readReportConfirmText"></p>
            <div class="notice-actions">
                <button class="notice-button" value="cancel" autofocus>取消</button>
                <button class="notice-button notice-primary" id="readReportConfirmAction" value="apply">确定</button>
            </div>
        </form>
    </dialog>
    <dialog class="notice-preview-dialog" id="noticePreviewDialog" aria-labelledby="noticePreviewHeading">
        <header class="notice-popup-header">
            <h2 id="noticePreviewHeading">通知预览</h2>
            <form method="dialog">
                <button class="notice-icon-button" type="submit" aria-label="关闭预览" autofocus>
                    <span aria-hidden="true">&times;</span>
                </button>
            </form>
        </header>
        <article class="notice-detail" aria-label="通知预览内容" tabindex="0">
            <div class="notice-detail-title">
                <h2 id="noticePreviewTitle"></h2>
                <span class="notice-chip" id="noticePreviewType" hidden></span>
            </div>
            <div class="notice-md" id="noticePreviewBody"></div>
        </article>
    </dialog>
    <input id="noticeAttachmentFile" type="file" hidden>
    <div class="notice-editor-tooltip" id="noticeEditorTooltip" role="tooltip" hidden></div>
    <p class="notice-sr-only" id="editorStatus" role="status" aria-live="polite"></p>
</main>
<script src="<%=ctx%>/oaones/scripts/js/modal.js?v=2026112301"></script>
<script src="<%=ctx%>/oaones/scripts/js/tree.js?v=2026112301"></script>
<script src="<%=ctx%>/oaones/scripts/js/table.js?v=2026112502"></script>
<script src="<%=ctx%>/oaones/scripts/js/picker.js?v=2026112601"></script>
<script src="<%=ctx%>/oaones/scripts/js/toast.js?v=2026112501"></script>
<script src="<%=ctx%>/oaones/scripts/js/datetime.js?v=2026112501"></script>
<script src="<%=ctx%>/oaones/scripts/js/richtext.js?v=2026112702"></script>
<script src="<%=ctx%>/oaones/scripts/js/tabs.js?v=2026112601"></script>
<script src="assets/notice-api.js?v=2026112701"></script>
<script src="assets/notice-list-pager.js?v=2026112511"></script>
<script src="assets/notice-splitter.js?v=2026112507"></script>
<script src="assets/notice-report.js?v=2026112603"></script>
<script src="assets/notice-attachments.js?v=2026112704"></script>
<script src="assets/notice-rich-image.js?v=2026112702"></script>
<script src="assets/notice-image-viewer.js?v=2026112702"></script>
<script src="assets/notice-admin.js?v=2026112706"></script>
</body>
</html>
