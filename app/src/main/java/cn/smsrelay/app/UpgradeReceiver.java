package cn.smsrelay.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class UpgradeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        PendingResult pending = goAsync();
        try {
            DeliveryWorker.recover(context).getResult().addListener(pending::finish, Runnable::run);
        } catch (RuntimeException failure) {
            pending.finish();
        }
    }
}
