package cn.smsrelay.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.ForegroundInfo;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.Operation;
import androidx.work.OutOfQuotaPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

public final class DeliveryWorker extends Worker {
    private static final String ID = "delivery_id";
    private static final int MAX_ATTEMPTS = 5;
    private static final String RECOVERY = "relay-periodic-recovery";
    private static final String NOTIFICATION_CHANNEL = "sending";

    public DeliveryWorker(Context context, WorkerParameters parameters) {
        super(context, parameters);
    }

    static boolean hasPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) ==
                PackageManager.PERMISSION_GRANTED;
    }

    static OneTimeWorkRequest buildRequest(String id) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED).build();
        return new OneTimeWorkRequest.Builder(DeliveryWorker.class)
                .setConstraints(constraints)
                .setInputData(new Data.Builder().putString(ID, id).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build();
    }

    static Operation schedule(Context context, String id) {
        return WorkManager.getInstance(context).enqueueUniqueWork(
                "relay-" + id, ExistingWorkPolicy.KEEP, buildRequest(id));
    }

    @Override public ForegroundInfo getForegroundInfo() {
        // WorkManager uses a short foreground service for expedited jobs before Android 12.
        Context app = getApplicationContext();
        NotificationChannel channel = new NotificationChannel(
                NOTIFICATION_CHANNEL, "后台转发", NotificationManager.IMPORTANCE_LOW);
        app.getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(app, NOTIFICATION_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("正在转发短信")
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build();
        return new ForegroundInfo(getId().hashCode() | 1, notification);
    }

    static void configurationChanged(Context context, String currentRevision) {
        DeliveryQueue.get(context).removeOlderConfigurations(currentRevision);
    }

    static Operation ensureRecovery(Context context, boolean enabled) {
        WorkManager manager = WorkManager.getInstance(context);
        if (!enabled) return manager.cancelUniqueWork(RECOVERY);
        PeriodicWorkRequest check = new PeriodicWorkRequest.Builder(
                QueueRecoveryWorker.class, 15, TimeUnit.MINUTES)
                .setConstraints(new Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build();
        return manager.enqueueUniquePeriodicWork(RECOVERY, ExistingPeriodicWorkPolicy.KEEP, check);
    }

    static Operation recover(Context context) {
        OneTimeWorkRequest check = new OneTimeWorkRequest.Builder(QueueRecoveryWorker.class)
                .setInputData(new Data.Builder().putBoolean(QueueRecoveryWorker.CHECK_REGISTRATION, true).build())
                .build();
        return WorkManager.getInstance(context).enqueueUniqueWork("relay-recovery-now",
                ExistingWorkPolicy.KEEP, check);
    }

    @Override public Result doWork() {
        Context app = getApplicationContext();
        String id = getInputData().getString(ID);
        if (id == null) return Result.failure();
        DeliveryQueue queue = DeliveryQueue.get(app);
        Settings settings = Settings.load(app);
        String timings = "";
        try {
            // An unreadable configuration is not a user request to discard queued messages.
            if (settings.revision.isEmpty()) return Result.retry();
            if (!settings.enabled || !hasPermission(app)) {
                queue.finish(id);
                return Result.success();
            }
            DeliveryQueue.Entry entry = queue.read(id, settings.revision);
            if (entry == null) return Result.success();
            String text = Vault.decrypt(entry.payload);
            Settings current = Settings.load(app);
            if (current.revision.isEmpty()) return Result.retry();
            if (!current.enabled || !settings.revision.equals(current.revision) || !hasPermission(app)) {
                queue.finish(id);
                return Result.success();
            }
            if (isStopped()) return Result.retry();
            timings = "\n收件 " + Settings.time(entry.receivedAt)
                    + "  ·  开始发送 " + Settings.time(System.currentTimeMillis());
            Settings.record(app, settings.revision, "正在发送（第 " + (getRunAttemptCount() + 1) + " 次）" + timings);
            FeishuClient.send(current.webhook, current.secret, text);
            queue.finish(id);
            Settings.record(app, settings.revision, "短信已转发到飞书" + timings);
            return Result.success();
        } catch (FeishuClient.SendException failure) {
            if (failure.retryable && getRunAttemptCount() + 1 < MAX_ATTEMPTS) {
                Settings.record(app, settings.revision, "发送失败，将重试：" + failure.getMessage() + timings);
                return Result.retry();
            }
            queue.finish(id);
            Settings.record(app, settings.revision, "转发失败：" + failure.getMessage() + timings);
            return Result.failure();
        } catch (Exception failure) {
            if (getRunAttemptCount() + 1 < MAX_ATTEMPTS) return Result.retry();
            queue.finish(id);
            Settings.record(app, settings.revision, "待发短信读取失败，请检查设备存储");
            return Result.failure();
        }
    }
}
