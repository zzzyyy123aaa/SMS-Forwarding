package cn.smsrelay.app;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class Rules {
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX", Locale.ROOT);

    private Rules() {}

    public static boolean matches(String keywords, String senders, String sender, String body) {
        if (keywords == null || body == null || body.isEmpty()) {
            return false;
        }
        if (senders != null && !senders.trim().isEmpty()) {
            boolean allowed = false;
            for (String line : senders.split("[\\r\\n]+")) {
                String address = line.trim();
                if (!address.isEmpty() && address.equals(sender)) {
                    allowed = true;
                    break;
                }
            }
            if (!allowed) {
                return false;
            }
        }
        String searchable = body.toLowerCase(Locale.ROOT);
        for (String line : keywords.split("[\\r\\n]+")) {
            String keyword = line.trim().toLowerCase(Locale.ROOT);
            if (!keyword.isEmpty() && searchable.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    public static String format(String sender, long time, String body) {
        String date = DATE_TIME.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()));
        String address = sender == null || sender.isEmpty() ? "未知" : sender;
        return "短信转发\n发件人：" + address + "\n时间：" + date + "\n正文：\n" + body;
    }
}
