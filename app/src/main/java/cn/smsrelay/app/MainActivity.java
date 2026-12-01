package cn.smsrelay.app;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.text.method.SingleLineTransformationMethod;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

public final class MainActivity extends Activity {
    private static final int SMS_PERMISSION = 1;
    private static final int PAPER = 0xfff6f8f7;
    private static final int INK = 0xff173330;
    private static final int MUTED = 0xff4b6460;
    private static final int ACCENT = 0xff006b64;
    private static final int GAP = 12;
    private static final String TEST_TEXT = "短信转发\n这是一条飞书机器人连通性测试消息。";

    private LinearLayout page;
    private EditText webhook, secret, keywords, senders, exampleSender, exampleBody;
    private TextView state, lastSms, lastResult, backgroundStatus, testResult, preview;
    private Button toggle, systemSettings, test;
    private final SharedPreferences.OnSharedPreferenceChangeListener onRelayUpdate =
            (preferences, key) -> refreshStatus();
    private boolean awaitingPermission;
    private boolean deniedHere;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        scroll.setFillViewport(true);
        applyInsets(scroll);
        page = column();
        page.setPadding(dp(20), dp(22), dp(20), dp(28));
        page.setFocusableInTouchMode(true);
        scroll.addView(page);
        setContentView(scroll);
        line(page, "短信转发", 30, INK, true, 0);

        LinearLayout summary = panel();
        state = line(summary, "", 21, INK, true, 0);
        line(summary, "开启后，符合规则的新短信将发送到指定飞书群，包含发件号码、短信时间和完整正文。", 15, MUTED, false, 6);
        toggle = button(summary, "", true, this::toggleMonitoring);
        lastSms = line(summary, "", 15, INK, false, GAP);
        lastResult = line(summary, "", 15, INK, false, 4);
        lastResult.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        line(summary, "最近收信显示应用收到短信的时间和匹配情况。命中后可以查看发送进度，系统可能延后调度。", 14, MUTED, false, 4);
        backgroundStatus = line(summary, "", 14, MUTED, false, GAP);
        line(summary, "后台转发延迟时，可在手机设置中检查本应用的自启动、后台运行和电池选项。", 14, MUTED, false, 4);
        systemSettings = button(summary, "应用系统设置", false, this::openSystemSettings);
        button(summary, "刷新状态", false, this::refreshStatus);

        LinearLayout rules = section("匹配规则");
        keywords = field(rules, "正文关键词（开启时必填）", "每行一个，例如 到货通知", true, false);
        line(rules, "正文包含任意一个关键词即命中，英文字母忽略大小写。", 14, MUTED, false, 4);
        senders = field(rules, "限定发件号码（选填）", "每行一个号码或发件标识", true, false);
        line(rules, "留空接受所有发件人。填写时须与来信号码完全一致，包括国家或地区代码。", 14, MUTED, false, 4);

        LinearLayout robot = section("飞书机器人");
        webhook = field(robot, "Webhook 地址", "粘贴群机器人的 HTTPS 地址", false, true);
        webhook.setTextDirection(View.TEXT_DIRECTION_LTR);
        webhook.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        line(robot, "例如 https://open.feishu.cn/open-apis/bot/v2/hook/机器人标识", 14, MUTED, false, 4);
        CheckBox revealWebhook = new CheckBox(this);
        revealWebhook.setText("显示 Webhook 地址");
        revealWebhook.setTextColor(INK);
        revealWebhook.setSaveEnabled(false);
        revealWebhook.setOnCheckedChangeListener((button, visible) -> {
            int start = webhook.getSelectionStart();
            int end = webhook.getSelectionEnd();
            webhook.setTransformationMethod(visible ? SingleLineTransformationMethod.getInstance()
                    : PasswordTransformationMethod.getInstance());
            if (start >= 0 && end >= 0) webhook.setSelection(start, end);
        });
        append(robot, revealWebhook, 0);
        secret = field(robot, "签名密钥（选填）", "机器人启用签名校验时填写", false, true);
        line(robot, "暂停转发或修改已保存配置会清除待发短信。", 14, MUTED, false, GAP);
        button(robot, "保存配置", true, () -> {
            boolean enabled = Settings.load(this).enabled && hasSmsPermission();
            if (enabled && !validConfiguration()) return;
            if (!enabled && !value(webhook).trim().isEmpty() && !validWebhook()) return;
            save(enabled);
        });
        test = button(robot, "发送测试消息", false, this::testRobot);
        line(robot, "测试只向当前地址发送含「短信转发」的固定样例。", 14, MUTED, false, 4);
        testResult = feedback(robot);

        LinearLayout sample = section("本地规则预览");
        exampleSender = field(sample, "模拟发件号码", "例如 10690000", false, false);
        exampleBody = field(sample, "模拟短信", "输入一段样例正文", true, false);
        button(sample, "检查是否命中", false, this::previewRule);
        preview = feedback(sample);

        Settings current = Settings.load(this);
        webhook.setText(current.webhook);
        secret.setText(current.secret);
        keywords.setText(current.keywords);
        senders.setText(current.senders);
        // Keep unsaved credentials in memory across rotation, outside the saved-state bundle.
        String[] draft = (String[]) getLastNonConfigurationInstance();
        if (draft != null) {
            webhook.setText(draft[0]);
            secret.setText(draft[1]);
            keywords.setText(draft[2]);
            senders.setText(draft[3]);
            exampleSender.setText(draft[4]);
            exampleBody.setText(draft[5]);
            awaitingPermission = Boolean.parseBoolean(draft[6]);
            deniedHere = Boolean.parseBoolean(draft[7]);
        }
        DeliveryWorker.recover(getApplicationContext());
    }

    @Override public Object onRetainNonConfigurationInstance() {
        return new String[]{value(webhook), value(secret), value(keywords), value(senders),
                value(exampleSender), value(exampleBody), Boolean.toString(awaitingPermission),
                Boolean.toString(deniedHere)};
    }

    @Override protected void onStart() {
        super.onStart();
        Settings.preferences(this).registerOnSharedPreferenceChangeListener(onRelayUpdate);
    }

    @Override protected void onStop() {
        Settings.preferences(this).unregisterOnSharedPreferenceChangeListener(onRelayUpdate);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private boolean hasSmsPermission() {
        return checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshStatus() {
        Settings current = Settings.load(this);
        boolean permitted = hasSmsPermission();
        String label = !current.enabled ? "转发已暂停" : permitted ? "转发已开启" : "短信权限未授予";
        state.setText(label);
        state.setTextColor(current.enabled && permitted ? ACCENT : INK);
        toggle.setText(current.enabled ? "暂停转发" : "保存并开启转发");
        systemSettings.setText(!permitted && (current.enabled || deniedHere)
                ? "应用系统设置（短信权限）" : "应用系统设置");
        String received = Settings.preferences(this).getString("lastSms", getString(R.string.no_result));
        lastSms.setText(String.join("　", "最近收信", received));
        lastResult.setText(getString(R.string.last_result,
                current.status.isEmpty() ? getString(R.string.no_result) : current.status));
        backgroundStatus.setText(backgroundConditions());
    }

    private String backgroundConditions() {
        ArrayList<String> conditions = new ArrayList<>(3);
        ActivityManager activity = getSystemService(ActivityManager.class);
        if (Build.VERSION.SDK_INT >= 28 && activity != null) {
            conditions.add(activity.isBackgroundRestricted() ? "系统已限制后台运行" : "系统后台限制未开启");
        }
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null) {
            conditions.add(power.isPowerSaveMode() ? "省电模式已开启" : "省电模式已关闭");
            if (power.isDeviceIdleMode()) conditions.add("设备处于空闲模式");
        }
        return String.join(" · ", conditions);
    }

    private void openSystemSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException unavailable) {
            toast("请从手机设置进入应用管理，打开「短信转飞书」");
        }
    }

    private void toggleMonitoring() {
        Settings current = Settings.load(this);
        if (current.enabled) {
            // Pausing is always available, including while the form has incomplete edits.
            persist(false, current.webhook, current.secret, current.keywords, current.senders,
                    "转发已暂停");
        } else if (validConfiguration()) {
            if (hasSmsPermission()) {
                save(true);
            } else {
                awaitingPermission = true;
                requestPermissions(new String[]{Manifest.permission.RECEIVE_SMS}, SMS_PERMISSION);
            }
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != SMS_PERMISSION || !awaitingPermission) return;
        awaitingPermission = false;
        if (hasSmsPermission()) {
            deniedHere = false;
            if (validConfiguration()) save(true);
        } else {
            deniedHere = true;
            toast("请在系统中允许接收短信后再开启转发。");
            refreshStatus();
        }
    }

    private boolean validConfiguration() {
        if (value(keywords).trim().isEmpty()) {
            fieldError(keywords, "请至少填写一个正文关键词");
            return false;
        }
        return validWebhook();
    }

    private boolean validWebhook() {
        try {
            FeishuClient.normalizeWebhook(value(webhook));
            webhook.setError(null);
            return true;
        } catch (IllegalArgumentException invalid) {
            fieldError(webhook, invalid.getMessage());
            return false;
        }
    }

    private void save(boolean enabled) {
        persist(enabled, value(webhook).trim(), value(secret).trim(), value(keywords), value(senders),
                enabled ? "配置已保存，转发已开启" : "配置已保存，转发已暂停");
    }

    private void persist(boolean enabled, String url, String key, String words, String numbers,
                         String successMessage) {
        try {
            Settings.save(this, enabled, url, key, words, numbers);
            toast(successMessage);
        } catch (Exception e) {
            toast("保存失败，请检查设备存储后重试");
        }
        refreshStatus();
    }

    private void testRobot() {
        if (!validWebhook()) return;
        String url = value(webhook).trim();
        String key = value(secret).trim();
        test.setEnabled(false);
        show(testResult, "正在发送固定样例…");
        new Thread(() -> {
            String message;
            try {
                FeishuClient.send(url, key, TEST_TEXT);
                message = "飞书已接收测试消息";
            } catch (FeishuClient.SendException e) {
                message = "发送失败 · " + e.getMessage();
            } catch (RuntimeException e) {
                message = "发送失败，请检查配置";
            }
            String result = message;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                test.setEnabled(true);
                show(testResult, result);
            });
        }, "robot-test").start();
    }

    private void previewRule() {
        String sender = value(exampleSender).trim();
        String body = value(exampleBody);
        if (body.trim().isEmpty()) {
            fieldError(exampleBody, "请输入用于预览的短信正文");
            return;
        }
        if (Rules.matches(value(keywords), value(senders), sender, body)) {
            show(preview, "命中 · 消息预览\n\n" + Rules.format(sender, System.currentTimeMillis(), body));
        } else {
            show(preview, "未命中当前规则");
        }
    }

    private void applyInsets(ScrollView scroll) {
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets edges = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
    }

    private LinearLayout section(String title) {
        LinearLayout card = panel();
        line(card, title, 21, INK, true, 0);
        return card;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout panel() {
        LinearLayout card = column();
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), 0xffd8e3e0);
        card.setBackground(background);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        append(page, card, 16);
        return card;
    }

    private TextView line(LinearLayout parent, String content, int size, int color,
                          boolean bold, int top) {
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        append(parent, view, top);
        return view;
    }

    private EditText field(LinearLayout parent, String label, String hint,
                           boolean multiline, boolean sensitive) {
        TextView caption = line(parent, label, 15, INK, true, 16);
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        caption.setLabelFor(field.getId());
        field.setHint(hint);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setTextSize(16);
        field.setSingleLine(!multiline);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (sensitive ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                : multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        if (multiline) field.setMinLines(2);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        append(parent, field, 2);
        return field;
    }

    private Button button(LinearLayout parent, String caption, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(caption);
        button.setTextSize(16);
        button.setTextColor(primary ? Color.WHITE : ACCENT);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(primary ? ACCENT : 0xffe9f2ef));
        button.setOnClickListener(v -> action.run());
        append(parent, button, GAP);
        return button;
    }

    private TextView feedback(LinearLayout parent) {
        TextView view = line(parent, "", 15, INK, false, GAP);
        view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        view.setTextIsSelectable(true);
        view.setVisibility(View.GONE);
        return view;
    }

    private void append(LinearLayout parent, View view, int top) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(top);
        parent.addView(view, layout);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private int dp(int pixels) {
        return Math.round(pixels * getResources().getDisplayMetrics().density);
    }

    private static void show(TextView view, String message) {
        view.setText(message);
        view.setVisibility(View.VISIBLE);
    }

    private static void fieldError(EditText field, String message) {
        field.requestFocus();
        field.setError(message);
    }

    private static String value(EditText input) {
        return input.getText().toString();
    }
}
