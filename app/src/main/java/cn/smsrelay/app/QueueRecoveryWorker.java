package cn.smsrelay.app;

import android.content.Context;

import androidx.work.Operation;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Reconciles durable SMS payloads with the job scheduler after a crash or package upgrade. */
public final class QueueRecoveryWorker extends Worker {
    static final String CHECK_REGISTRATION = "check_periodic_registration";
    private static final AtomicBoolean SCANNING = new AtomicBoolean();

    public QueueRecoveryWorker(Context context, WorkerParameters parameters) {
        super(context, parameters);
    }

    @Override public Result doWork() {
        Context app = getApplicationContext();
        DeliveryQueue queue = DeliveryQueue.get(app);
        try {
            Settings settings;
            Operation registration = null;
            List<String> pending;
            synchronized (Settings.class) {
                settings = Settings.load(app);
                if (settings.revision.isEmpty()) {
                    // First launch has no queue. A temporarily unreadable configuration can recover.
                    return settings.status.isEmpty() ? Result.success() : Result.retry();
                }
                if (getInputData().getBoolean(CHECK_REGISTRATION, false)) {
                    registration = DeliveryWorker.ensureRecovery(app, settings.enabled);
                }
                queue.removeOlderConfigurations(settings.revision);
                pending = queue.pending(settings.revision);
            }
            if (registration != null) registration.getResult().get();
            // A periodic check and a startup check can overlap. Leave worker threads available for sending.
            if (!SCANNING.compareAndSet(false, true)) return Result.success();
            try {
                for (String id : pending) {
                    if (isStopped()) return Result.retry();
                    if (!settings.enabled || !DeliveryWorker.hasPermission(app)) {
                        queue.finish(id);
                    } else {
                        // KEEP leaves jobs already running or backing off untouched. Wait for the durable enqueue.
                        DeliveryWorker.schedule(app, id).getResult().get();
                    }
                }
                return Result.success();
            } finally {
                SCANNING.set(false);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Result.retry();
        } catch (ExecutionException | RuntimeException failure) {
            return Result.retry();
        }
    }
}
