package cn.smsrelay.app;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;

public final class FeishuClient {
    private static final String LEGACY_PATH = "/open-apis/bot/hook/";
    private static final Pattern HOOK_PATH = Pattern.compile("/open-apis/bot/(?:v2/)?hook/[A-Za-z0-9_-]+/?");
    private static final String PASTE_SPACE = "[\\s\\p{Z}\\u200B\\uFEFF]";
    private static final Pattern EDGE_SPACE = Pattern.compile("^" + PASTE_SPACE + "+|" + PASTE_SPACE + "+$");
    private static final Pattern LABEL = Pattern.compile("(?i)^webhook" + PASTE_SPACE
            + "*(?:地址" + PASTE_SPACE + "*)?[:：]" + PASTE_SPACE + "*");
    private static final int PAYLOAD_LIMIT = 20 * 1024;
    private static final int RESPONSE_LIMIT = 8 * 1024;

    private FeishuClient() {}

    public static final class SendException extends Exception {
        public final boolean retryable;

        SendException(String message, boolean retryable) {
            super(message);
            this.retryable = retryable;
        }
    }

    public static String normalizeWebhook(String raw) {
        String value = EDGE_SPACE.matcher(raw == null ? "" : raw).replaceAll("");
        value = LABEL.matcher(value).replaceFirst("");
        if (value.isEmpty()) throw new IllegalArgumentException("请从群内自定义机器人设置中复制 Webhook 地址");
        if (!value.regionMatches(true, 0, "https://", 0, 8))
            throw new IllegalArgumentException("请粘贴以 https:// 开头的完整地址。签名密钥请填在下一栏");
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("地址中有空格、换行或无效字符，请重新复制整条链接");
        }
        String host = uri.getHost();
        if (!"open.feishu.cn".equalsIgnoreCase(host) && !"open.larkoffice.com".equalsIgnoreCase(host)
                && !"open.larksuite.com".equalsIgnoreCase(host))
            throw new IllegalArgumentException("请从飞书或 Lark 群的「自定义机器人」设置复制 Webhook");
        if (!host.equalsIgnoreCase(uri.getRawAuthority()) && !(host + ":443").equalsIgnoreCase(uri.getRawAuthority()))
            throw new IllegalArgumentException("机器人地址的域名中含有多余内容，请重新复制");
        if (uri.getRawQuery() != null || uri.getRawFragment() != null)
            throw new IllegalArgumentException("群机器人 Webhook 不带查询参数或页面片段，请从机器人设置复制");
        String path = uri.getRawPath();
        if (!HOOK_PATH.matcher(path).matches()) {
            if (path.endsWith("/hook/") || path.endsWith("/hook"))
                throw new IllegalArgumentException("链接缺少 /hook/ 后的机器人标识，请复制完整地址");
            throw new IllegalArgumentException("地址路径与群机器人格式不符，请在「群机器人 → 自定义机器人」里复制");
        }
        if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        return "https://" + host.toLowerCase(Locale.ROOT) + path;
    }

    public static void send(String webhook, String secret, String text) throws SendException {
        URI endpoint;
        try {
            endpoint = URI.create(normalizeWebhook(webhook));
        } catch (IllegalArgumentException e) {
            throw new SendException(e.getMessage(), false);
        }
        byte[] payload = buildPayload(endpoint.getPath().startsWith(LEGACY_PATH), secret, text,
                System.currentTimeMillis() / 1000);
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) endpoint.toURL().openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setInstanceFollowRedirects(false);
            connection.setDoOutput(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload);
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                boolean retryable = status == 408 || status == 429 || status >= 500;
                throw new SendException("飞书 HTTP 错误 " + status, retryable);
            }
            try (InputStream input = connection.getInputStream()) {
                checkResponse(readResponse(input));
            }
        } catch (IOException e) {
            // The system exception may contain the complete webhook address.
            throw new SendException("网络连接失败或超时", true);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    static byte[] buildPayload(boolean legacy, String secret, String text, long timestamp) throws SendException {
        if (text == null || text.isEmpty()) {
            throw new SendException("消息正文为空", false);
        }
        try {
            JSONObject payload = new JSONObject();
            if (legacy) {
                if (secret != null && !secret.isEmpty())
                    throw new SendException("旧版机器人地址不支持签名。请复制启用签名的 V2 机器人地址", false);
                payload.put("text", text);
            } else {
                payload.put("msg_type", "text");
                payload.put("content", new JSONObject().put("text", text));
            }
            if (secret != null && !secret.isEmpty()) {
                payload.put("timestamp", String.valueOf(timestamp));
                Mac mac = Mac.getInstance("HmacSHA256");
                byte[] key = (timestamp + "\n" + secret).getBytes(StandardCharsets.UTF_8);
                mac.init(new SecretKeySpec(key, "HmacSHA256"));
                payload.put("sign", Base64.getEncoder().encodeToString(mac.doFinal()));
            }
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > PAYLOAD_LIMIT) {
                throw new SendException("消息超过飞书 20 KB 限制", false);
            }
            return bytes;
        } catch (JSONException | GeneralSecurityException e) {
            throw new SendException("无法生成机器人消息", false);
        }
    }

    private static String readResponse(InputStream input) throws IOException, SendException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (result.size() + count > RESPONSE_LIMIT) {
                throw new SendException("飞书响应过长，无法确认送达", false);
            }
            result.write(buffer, 0, count);
        }
        return new String(result.toByteArray(), StandardCharsets.UTF_8);
    }

    static void checkResponse(String response) throws SendException {
        int code;
        try {
            JSONObject object = new JSONObject(response);
            Object value = object.get(object.has("code") ? "code" : "StatusCode");
            code = Integer.parseInt(value.toString());
        } catch (JSONException | NumberFormatException e) {
            throw new SendException("飞书响应格式异常，无法确认送达", false);
        }
        if (code == 0) {
            return;
        }
        String detail;
        switch (code) {
            case 11232: throw new SendException("飞书请求过于频繁（11232）", true);
            case 19001: detail = "机器人地址已失效或标识有误，请从群设置重新复制"; break;
            case 19021: detail = "请检查签名密钥和手机时间"; break;
            case 19022: detail = "请检查机器人 IP 白名单"; break;
            case 19024: detail = "消息未包含机器人要求的关键词"; break;
            default: detail = "请检查机器人的配置";
        }
        throw new SendException("飞书拒收（" + code + "），" + detail, false);
    }
}
