package cn.smsrelay.app;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class FeishuClientTest {
    private static final String WEBHOOK = "https://open.feishu.cn/open-apis/bot/v2/hook/sample-token";

    @Test public void webhookRequiresCanonicalHostPathAndTransport() {
        assertEquals(WEBHOOK, FeishuClient.normalizeWebhook(WEBHOOK));
        String[] invalid = {
                null, "", WEBHOOK.replace("https:", "http:"),
                WEBHOOK.replace("open.feishu.cn", "open.feishu.cn.example.org"),
                WEBHOOK.replace("open.feishu.cn", "open.feishu.cn@evil.example"),
                WEBHOOK.replace("open.feishu.cn", "name@open.feishu.cn"),
                WEBHOOK.replace("open.feishu.cn", "open.feishu.cn:444"),
                WEBHOOK.replace("sample-token", "%2E%2E"),
                WEBHOOK.replace("sample-token", ""), WEBHOOK + "/../../other",
                WEBHOOK + "?token=1", WEBHOOK + "#fragment"
        };
        for (String value : invalid) {
            assertThrows(IllegalArgumentException.class, () -> FeishuClient.normalizeWebhook(value));
        }
    }

    @Test public void normalizesCommonPastedLinksWithoutChangingTheRobotId() {
        String pasted = "\ufeff　Webhook 地址：\u00a0" + WEBHOOK.replace("open.feishu.cn",
                "OPEN.FEISHU.CN:443") + "/\u200b\r\n";
        assertEquals(WEBHOOK, FeishuClient.normalizeWebhook(pasted));
        String lark = WEBHOOK.replace("open.feishu.cn", "open.larksuite.com");
        assertEquals(lark, FeishuClient.normalizeWebhook(lark));
        String office = WEBHOOK.replace("open.feishu.cn", "open.larkoffice.com");
        assertEquals(office, FeishuClient.normalizeWebhook(office));
        String old = WEBHOOK.replace("/v2/", "/");
        assertEquals(old, FeishuClient.normalizeWebhook(old));
    }

    @Test public void incompleteLinksExplainTheFieldWithoutEchoingCredentials() {
        IllegalArgumentException token = assertThrows(IllegalArgumentException.class,
                () -> FeishuClient.normalizeWebhook("private-token"));
        assertTrue(token.getMessage().contains("https://"));
        assertFalse(token.getMessage().contains("private-token"));
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> FeishuClient.normalizeWebhook(WEBHOOK.replace("sample-token", "")));
        assertTrue(missing.getMessage().contains("标识"));
        assertThrows(IllegalArgumentException.class, () -> FeishuClient.normalizeWebhook(
                WEBHOOK + "\nhttps://open.larksuite.com/open-apis/bot/v2/hook/another"));
    }

    @Test public void legacyWebhooksUseTopLevelTextAndRejectSigning() throws Exception {
        JSONObject payload = new JSONObject(new String(FeishuClient.buildPayload(true, "", "样例", 1),
                StandardCharsets.UTF_8));
        assertEquals("样例", payload.getString("text"));
        assertEquals(1, payload.length());
        assertFalse(assertThrows(FeishuClient.SendException.class,
                () -> FeishuClient.buildPayload(true, "secret", "样例", 1)).retryable);
    }

    @Test public void signatureUsesTimestampAndSecretAsTheKey() throws Exception {
        String text = "告警\n主机 \"1\" 断开";
        byte[] bytes = FeishuClient.buildPayload(false, "示例secret", text, 1599360473L);
        JSONObject payload = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        assertEquals("1599360473", payload.getString("timestamp"));
        assertEquals("ronA2OkARWZGDhVoKmdzVRJAzYEWwaJCmDpVU8IDyrA=", payload.getString("sign"));
        assertEquals("text", payload.getString("msg_type"));
        assertEquals(text, payload.getJSONObject("content").getString("text"));
    }

    @Test public void unsignedMessagesOmitSignatureFields() throws Exception {
        byte[] bytes = FeishuClient.buildPayload(false, "", "样例", 1);
        JSONObject payload = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        assertFalse(payload.has("timestamp"));
        assertFalse(payload.has("sign"));
    }

    @Test public void serializedBytesRespectFeishuSizeLimit() {
        assertFalse(assertThrows(FeishuClient.SendException.class,
                () -> FeishuClient.buildPayload(false, "", "文".repeat(7000), 1)).retryable);
    }

    @Test public void acceptsSuccessAndDistinguishesRateLimitFromConfigErrors() throws Exception {
        FeishuClient.checkResponse("{\"code\":0}");
        FeishuClient.checkResponse("{\"StatusCode\":\"0\"}");
        assertTrue(assertThrows(FeishuClient.SendException.class,
                () -> FeishuClient.checkResponse("{\"code\":11232}")).retryable);
        FeishuClient.SendException denied = assertThrows(FeishuClient.SendException.class,
                () -> FeishuClient.checkResponse("{\"code\":19021,\"StatusCode\":0,\"msg\":\"secret\"}"));
        assertFalse(denied.retryable);
        assertTrue(denied.getMessage().contains("19021"));
        assertFalse(denied.getMessage().contains("secret"));
    }

    @Test public void ambiguousResponseIsNeverSuccess() {
        for (String value : new String[]{"{}", "html", "{\"code\":false}", "{\"code\":0.5}"}) {
            assertThrows(FeishuClient.SendException.class, () -> FeishuClient.checkResponse(value));
        }
    }
}
