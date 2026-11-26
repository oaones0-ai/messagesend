/* 仅用于自定义登录或 SSO 已有自己的成功/退出回调时；先加载 ecode/register.js。 */
function oaonesNoticeAfterLogin() {
    if (window.OaonesNoticeLoginEvent) { window.OaonesNoticeLoginEvent.afterLogin(); }
}

function oaonesNoticeAfterLogout() {
    if (window.OaonesNoticeLoginEvent) { window.OaonesNoticeLoginEvent.afterLogout(); }
}
