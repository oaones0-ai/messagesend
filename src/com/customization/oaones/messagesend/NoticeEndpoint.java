package com.customization.oaones.messagesend;

import com.alibaba.fastjson.JSON;
import weaver.general.BaseBean;
import weaver.hrm.User;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;

import static com.customization.oaones.messagesend.NoticeSupport.*;

public final class NoticeEndpoint {
    private NoticeEndpoint() {}

    public static void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        request.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        String action = null;
        Map<String, Object> result;
        try {
            User user = user(request, response);
            if (user == null) { throw new Failure(401, "LOGIN_REQUIRED", "请重新登录 OA"); }
            verifySession(request, user);
            if (request.getContentLength() > 1_200_000) { throw bad("请求内容过长"); }
            action = request.getParameter("action");
            boolean write = "admin.save".equals(action) || "admin.transition".equals(action)
                    || "admin.preview".equals(action) || "admin.clearPopupReads".equals(action)
                    || "admin.resend".equals(action) || "user.read".equals(action);
            if (write) {
                verifyWrite(request, user);
            } else if (!"GET".equals(request.getMethod())) {
                throw new Failure(405, "METHOD_NOT_ALLOWED", "请使用 GET 请求");
            }
            Map<String, Object> payload;
            if ("session".equals(action)) {
                payload = sessionData(request, user);
            } else if (action != null && action.startsWith("admin.")) {
                payload = new NoticeAdminAction().handle(action.substring(6), request, user);
            } else if (action != null && action.startsWith("user.")) {
                payload = new UserNoticeAction().handle(action.substring(5), request, user);
            } else {
                throw bad("未知的通知操作");
            }
            result = data("ok", true, "data", payload);
        } catch (Failure e) {
            response.setStatus(e.status);
            result = data("ok", false, "code", e.code, "message", e.getMessage());
        } catch (Exception | LinkageError e) {
            new BaseBean().writeLog("OAonesMessagesend",
                    e instanceof Exception ? e : new IllegalStateException("通知接口依赖加载失败", e));
            response.setStatus(500);
            result = data("ok", false, "code", "SERVICE_ERROR", "message", "通知服务暂时不可用，请稍后重试");
        }
        response.getWriter().write(JSON.toJSONString(result));
    }
}
