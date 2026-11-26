package com.customization.oaones.messagesend;

import com.cloudstore.dev.api.bean.MessageType;
import com.cloudstore.dev.api.util.Util_Message;
import weaver.general.BaseBean;
import weaver.interfaces.schedule.BaseCronJob;

import java.sql.SQLException;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.customization.oaones.messagesend.NoticeSupport.*;

public final class NoticeDeliveryJob extends BaseCronJob {
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final int LEASE_SECONDS = 600;
    private static final int RETRY_SECONDS = 300;
    static final int MAX_ATTEMPTS = 5;

    @Override public void execute() {
        if (!RUNNING.compareAndSet(false, true)) { return; }
        try {
            run();
        } catch (Exception | LinkageError error) {
            log("通知发送任务异常", error);
        } finally {
            RUNNING.set(false);
        }
    }

    private void run() throws Exception {
        long at = now();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        ZoneId zone = zone();
        Map<String, String> sources = Util_Message.isEnable()
                ? NoticeStore.open(false, store -> NoticeDelivery.messageSources(store.mapper))
                : Collections.emptyMap();
        String emailUrl = emailUrl();
        if (sources.isEmpty() && emailUrl == null) { return; }

        long after = 0;
        while (System.nanoTime() < deadline) {
            long start = after;
            List<NoticeStore.Notice> notices = NoticeStore.open(false,
                    store -> store.mapper.deliveryNotices(at, start, 50));
            if (notices.isEmpty()) { return; }
            for (NoticeStore.Notice notice : notices) {
                if (System.nanoTime() >= deadline) { return; }
                after = notice.id;
                try {
                    String sourceId = sources.get(notice.delivery.messageTypeId);
                    MessageType source = sourceId == null ? null : MessageType.newInstanceById(sourceId);
                    if (source != null) {
                        dispatch(notice, NoticeDelivery.SYSTEM_MESSAGE, at, zone, deadline,
                                user -> NoticeDelivery.sendMessage(notice, source, user));
                    }
                    if (emailUrl != null && notice.delivery.emailEnabled) {
                        dispatch(notice, NoticeDelivery.EMAIL, at, zone, deadline,
                                user -> NoticeDelivery.sendEmail(notice, user, emailUrl));
                    }
                } catch (Exception error) {
                    log("通知发送异常，通知 ID " + notice.id, error);
                }
            }
        }
    }

    private String emailUrl() {
        try {
            return NoticeDelivery.emailAvailable() ? NoticeDelivery.emailBaseUrl() : null;
        } catch (Exception error) {
            log("通知邮件配置不可用", error);
            return null;
        }
    }

    private void dispatch(NoticeStore.Notice notice, int channel, long at, ZoneId zone, long deadline, Send send)
            throws Exception {
        long cycle = NoticeDelivery.cycle(notice, at);
        int after = 0;
        while (System.nanoTime() < deadline && notice.unexpired(now())) {
            int start = after;
            DeliveryPage page = NoticeStore.open(false, store -> {
                List<NoticeRangeUtil.Recipient> rows =
                        store.mapper.deliveryRecipients(notice.id, channel, cycle, at, start, 200);
                int last = rows.isEmpty() ? start : rows.get(rows.size() - 1).user.id;
                List<Integer> users = new NoticeRangeUtil.Directory(store).deliveryMatches(rows, notice, at, zone);
                return new DeliveryPage(last, users);
            });
            if (page.last == after) { return; }
            after = page.last;
            for (int user : page.users) {
                if (System.nanoTime() >= deadline) { return; }
                sendOne(notice, channel, cycle, user, send);
            }
        }
    }

    private void sendOne(NoticeStore.Notice notice, int channel, long cycle, int user, Send send) throws Exception {
        long time = now();
        if (cycle != NoticeDelivery.cycle(notice, time) || !notice.unexpired(time)) { return; }
        Map<String, Object> fields = data("id", notice.id, "version", notice.version,
                "channel", channel, "cycle", cycle, "userId", user, "now", time, "maxAttempts", MAX_ATTEMPTS,
                "next", time + LEASE_SECONDS, "token", UUID.randomUUID().toString());
        if (!claim(fields)) { return; }

        boolean delivered = false;
        try {
            // 占用投递记录后复核状态，避免继续投递已暂停、取消或删除的通知。
            NoticeStore.Notice latest = NoticeStore.open(false, store -> store.find(notice.id, user));
            if (latest == null || latest.version != notice.version
                    || latest.publication != NoticeStore.Publication.PUBLISHED || !latest.unexpired(now())) { return; }
            delivered = send.to(user);
            if (!delivered) { log("通知发送未成功，通知 ID " + notice.id + "，渠道 " + channel + "，人员 ID " + user, null); }
        } catch (Exception error) {
            log("通知发送失败，通知 ID " + notice.id + "，渠道 " + channel + "，人员 ID " + user, error);
        } finally {
            fields.put("finished", delivered ? 1 : 0);
            fields.put("next", now() + RETRY_SECONDS);
            NoticeStore.open(true, store -> store.mapper.finishDelivery(fields));
        }
    }

    private boolean claim(Map<String, Object> fields) throws Exception {
        try {
            // 按通知、渠道、周期和人员占用同一条发送记录，以支持集群与失败重试。
            return NoticeStore.open(true, store ->
                    store.mapper.claimDelivery(fields) == 1 || store.mapper.insertDelivery(fields) == 1);
        } catch (SQLException error) {
            int code = error.getErrorCode();
            if (code == 1 || code == 1062 || code == 2601 || code == 2627 || "23505".equals(error.getSQLState())) {
                return false;
            }
            throw error;
        }
    }

    private static void log(String message, Throwable error) {
        BaseBean logger = new BaseBean();
        if (error == null) { logger.writeLog("OAonesMessagesend " + message); }
        else { logger.writeLog("OAonesMessagesend", new IllegalStateException(message, error)); }
    }

    private interface Send { boolean to(int user) throws Exception; }

    private static final class DeliveryPage {
        final int last;
        final List<Integer> users;

        DeliveryPage(int last, List<Integer> users) {
            this.last = last;
            this.users = users;
        }
    }
}
