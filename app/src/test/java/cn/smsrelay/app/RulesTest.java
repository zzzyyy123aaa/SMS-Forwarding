package cn.smsrelay.app;

import org.junit.Test;

import static org.junit.Assert.*;

public class RulesTest {
    @Test public void matchesAnyNonblankLiteralKeyword() {
        assertTrue(Rules.matches(" 入账 \r\n DOWN \n\n", "", null, "Server down"));
        assertTrue(Rules.matches("入账\nDOWN", " \r\n", "10086", "入账 15 元"));
        assertFalse(Rules.matches(".*", "", "10086", "普通消息"));
        assertFalse(Rules.matches("\n  \r\n", "", "10086", "普通消息"));
        assertFalse(Rules.matches("告警", "", "10086", null));
    }

    @Test public void senderAndBodyMustBothPassWhenAllowlistIsSet() {
        String senders = "10086\r\n +86123 \n";
        assertTrue(Rules.matches("告警", senders, "+86123", "告警 A"));
        assertFalse(Rules.matches("告警", senders, "123", "告警 A"));
        assertFalse(Rules.matches("告警", senders, null, "告警 A"));
        assertFalse(Rules.matches("告警", senders, "10086", "消息 B"));
    }

    @Test public void formattedMessagePreservesSenderAndMultilineBody() {
        String text = Rules.format("10086", 1690000000000L, "设备告警\n机房 A");
        assertTrue(text.contains("发件人：10086"));
        assertTrue(text.contains("2023-07"));
        assertTrue(text.endsWith("设备告警\n机房 A"));
    }
}
