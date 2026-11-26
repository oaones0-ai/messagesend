package com.customization.oaones.messagesend;

import javax.servlet.http.HttpServletRequest;

import static com.customization.oaones.messagesend.NoticeSupport.*;

final class NoticeReminder {
    static final int SECONDS_PER_HOUR = 3600;
    private static final int SECONDS_PER_DAY = 86400;
    static final int LEGACY_MINUTES = 1;
    private static final int DAYS = 2;
    private static final int HOURS = 3;
    static final NoticeReminder ONCE = new NoticeReminder(0, 0);

    final int unit;
    final int seconds;

    NoticeReminder(int unit, int seconds) {
        // 历史分钟配置向上取整为小时，加载、预览和候选查询采用同一周期。
        this.unit = unit == LEGACY_MINUTES ? HOURS : unit;
        this.seconds = unit == LEGACY_MINUTES && seconds > 0
                ? (1 + (seconds - 1) / SECONDS_PER_HOUR) * SECONDS_PER_HOUR : seconds;
    }

    static NoticeReminder input(HttpServletRequest request) {
        String mode = request.getParameter("reminderMode");
        if (mode == null || "once".equals(mode)) { return ONCE; }
        if (!"repeat".equals(mode)) { throw bad("推送模式无效"); }
        String unit = request.getParameter("repeatUnit");
        if ("hour".equals(unit)) {
            int every = (int) number(request.getParameter("repeatEvery"), 1, 8760, "循环间隔");
            return new NoticeReminder(HOURS, SECONDS_PER_HOUR * every);
        }
        if ("day".equals(unit)) {
            int every = (int) number(request.getParameter("repeatEvery"), 1, 365, "循环间隔");
            return new NoticeReminder(DAYS, SECONDS_PER_DAY * every);
        }
        throw bad("请选择按小时或按天循环");
    }

    boolean recurring() { return seconds > 0; }

    boolean due(long effective, long currentTime, Long lastViewed) {
        return lastViewed == null || recurring() && lastViewed < currentTime - (currentTime - effective) % seconds;
    }

    String unitName() { return unit == DAYS ? "day" : "hour"; }

    int every() { return recurring() ? seconds / (unit == DAYS ? SECONDS_PER_DAY : SECONDS_PER_HOUR) : 1; }
}
