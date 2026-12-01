package cn.smsrelay.app;

import android.annotation.SuppressLint;

import androidx.work.BackoffPolicy;
import androidx.work.NetworkType;
import androidx.work.OutOfQuotaPolicy;
import androidx.work.impl.model.WorkSpec;

import org.junit.Test;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@SuppressLint("RestrictedApi") // WorkSpec exposes the options captured by the actual builder.
public class DeliveryRequestTest {
    @Test public void requestsImmediateNetworkDeliveryWithQuotaFallback() {
        WorkSpec spec = DeliveryWorker.buildRequest("queue-id").getWorkSpec();

        assertEquals(DeliveryWorker.class.getName(), spec.workerClassName);
        assertTrue(spec.expedited);
        assertEquals(0, spec.initialDelay);
        assertEquals(NetworkType.CONNECTED, spec.constraints.getRequiredNetworkType());
        assertEquals(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST, spec.outOfQuotaPolicy);
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy);
        assertEquals(TimeUnit.SECONDS.toMillis(30), spec.backoffDelayDuration);
        assertEquals(Collections.singletonMap("delivery_id", "queue-id"), spec.input.getKeyValueMap());
    }
}
