package cn.smsrelay.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.util.Base64;

import com.google.common.util.concurrent.ListenableFuture;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SmsReceiver extends BroadcastReceiver {
    private static final ExecutorService INTAKE = Executors.newSingleThreadExecutor();

    @Override public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;
        Context app = context.getApplicationContext();
        PendingResult result = goAsync();
        long receivedAt = System.currentTimeMillis();
        INTAKE.execute(() -> receive(app, intent, result, receivedAt));
    }

    private static void receive(Context context, Intent intent, PendingResult broadcast, long receivedAt) {
        String revision = null;
        boolean stored = false;
        boolean waitingForScheduler = false;
        try {
            Settings settings = Settings.load(context);
            if (!settings.enabled || !DeliveryWorker.hasPermission(context)) return;
            revision = settings.revision;
            SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (parts == null || parts.length == 0 || parts[0] == null) return;
            String sender = parts[0].getOriginatingAddress();
            if (sender == null) sender = "";
            long timestamp = parts[0].getTimestampMillis();
            StringBuilder text = new StringBuilder();
            for (SmsMessage part : parts) {
                if (part == null || part.getMessageBody() == null) return;
                text.append(part.getMessageBody());
            }
            String body = text.toString();
            boolean matched = Rules.matches(settings.keywords, settings.senders, sender, body);
            Settings.received(context, revision, receivedAt, matched);
            if (!matched) return;

            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            String identity = revision + "\n" + intent.getIntExtra("slot", -1) + "\n" +
                    timestamp + "\n" + sender + "\n" + body;
            String id = Base64.encodeToString(hash.digest(identity.getBytes(StandardCharsets.UTF_8)),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            byte[] payload = Vault.encrypt(Rules.format(sender, timestamp, body));
            DeliveryQueue queue = DeliveryQueue.get(context);
            synchronized (Settings.class) {
                Settings current = Settings.load(context);
                if (!current.enabled || !revision.equals(current.revision) ||
                        !DeliveryWorker.hasPermission(context)) return;
                boolean created = queue.add(id, revision, payload, receivedAt);
                stored = true;
                if (created) Settings.record(context, revision, "已匹配短信，等待网络和系统调度");
            }
            // Keep the receiver alive until WorkManager has persisted the request.
            ListenableFuture<?> scheduled = DeliveryWorker.schedule(context, id).getResult();
            scheduled.addListener(() -> {
                try {
                    scheduled.get();
                } catch (Exception failure) {
                    Settings.record(context, settings.revision, "已保存待发短信，等待队列补排");
                } finally {
                    broadcast.finish();
                }
            }, Runnable::run);
            waitingForScheduler = true;
        } catch (Exception failure) {
            if (revision != null) Settings.record(context, revision, stored
                    ? "已保存待发短信，等待队列补排" : "短信接收处理失败，请检查设备存储");
        } finally {
            if (!waitingForScheduler) broadcast.finish();
        }
    }
}
