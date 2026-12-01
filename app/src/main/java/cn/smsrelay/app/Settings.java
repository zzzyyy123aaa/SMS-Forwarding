package cn.smsrelay.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import org.json.JSONObject;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

final class Settings {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.ROOT);
    final boolean enabled;
    final String revision, webhook, secret, keywords, senders, status;

    private Settings(boolean enabled, String revision, String webhook, String secret,
                     String keywords, String senders, String status) {
        this.enabled = enabled;
        this.revision = revision;
        this.webhook = webhook;
        this.secret = secret;
        this.keywords = keywords;
        this.senders = senders;
        this.status = status;
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("relay_settings", Context.MODE_PRIVATE);
    }

    static synchronized Settings load(Context context) {
        SharedPreferences prefs = preferences(context);
        String encoded = prefs.getString("configuration", "");
        if (encoded.isEmpty()) return new Settings(false, "", "", "", "", "", "");
        try {
            JSONObject json = new JSONObject(Vault.decrypt(Base64.decode(encoded, Base64.NO_WRAP)));
            return new Settings(json.getBoolean("enabled"), json.getString("revision"),
                    json.getString("webhook"), json.getString("secret"), json.getString("keywords"),
                    json.getString("senders"), prefs.getString("status", ""));
        } catch (Exception error) {
            return new Settings(false, "", "", "", "", "", "无法读取本机配置，请重新保存。");
        }
    }

    static synchronized void save(Context context, boolean enabled, String webhook, String secret,
                                  String keywords, String senders) throws Exception {
        if (enabled || !webhook.isEmpty()) webhook = FeishuClient.normalizeWebhook(webhook);
        if (enabled && keywords.trim().isEmpty()) throw new IllegalArgumentException("请填写至少一个关键词");
        Settings previous = load(context);
        if (previous.enabled == enabled && previous.webhook.equals(webhook)
                && previous.secret.equals(secret) && previous.keywords.equals(keywords)
                && previous.senders.equals(senders) && !previous.revision.isEmpty()) return;
        String revision = UUID.randomUUID().toString();
        JSONObject json = new JSONObject().put("enabled", enabled).put("revision", revision)
                .put("webhook", webhook).put("secret", secret)
                .put("keywords", keywords).put("senders", senders);
        String encoded = Base64.encodeToString(Vault.encrypt(json.toString()), Base64.NO_WRAP);
        if (!preferences(context).edit().putString("configuration", encoded)
                .remove("status").remove("lastSms").commit())
            throw new IOException("配置保存失败");
        DeliveryWorker.ensureRecovery(context, enabled);
        DeliveryWorker.configurationChanged(context, revision);
    }

    static String time(long millis) {
        return millis == 0 ? "未知" : CLOCK.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    static synchronized void received(Context context, String revision, long receivedAt, boolean matched) {
        if (revision.equals(load(context).revision))
            preferences(context).edit().putString("lastSms", time(receivedAt)
                    + (matched ? "　已命中" : "　未命中当前规则")).apply();
    }

    static synchronized void record(Context context, String revision, String status) {
        if (revision.equals(load(context).revision))
            preferences(context).edit().putString("status", time(System.currentTimeMillis())
                    + "　" + status).apply();
    }
}
