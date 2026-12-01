# 短信转飞书

在有短信接收能力的 Android 8.0 及以上手机上，将符合规则的新短信发送到指定飞书群。应用初始为暂停状态，开启时会请求系统的接收短信权限。它不读取收件箱历史记录。

当前版本为 **1.2**。应用使用 Java 和 AndroidX WorkManager，可直接用 Android Studio 打开仓库根目录。

## 手机配置

1. 在目标飞书群中添加「自定义机器人」，复制 Webhook。如果启用了签名校验，同时复制签名密钥。如果机器人要求消息包含安全关键词，可将「短信转发」设为其中一个关键词，实际转发和测试消息都会包含这四个字。[飞书自定义机器人指南](https://open.feishu.cn/document/client-docs/bot-v3/add-custom-bot)
2. 安装 APK 并打开「短信转飞书」，在「正文关键词」中每行填写一项，例如「库存预警」和「到货通知」。正文包含任一项即命中，英文忽略大小写。如需限制来源，在「限定发件号码」中逐行填写完整号码或发件标识。号码按原样匹配，区号也参与匹配。
3. 在「Webhook 地址」粘贴从群机器人复制的整条 HTTPS 链接。可以点「显示 Webhook 地址」在本机核对。支持 `open.feishu.cn`、`open.larkoffice.com` 和 `open.larksuite.com`。V2 地址的路径为 `/open-apis/bot/v2/hook/机器人标识`，启用了签名校验就将密钥填入下一栏。旧版 `/open-apis/bot/hook/机器人标识` 使用无签名文本消息。点「发送测试消息」，确认目标群收到固定样例。[飞书新旧版说明](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/im-v1/guide/faq) · [飞书域名示例](https://docs.volcengine.com/docs/cm/createwebhook?lang=zh) · [Lark 机器人指南](https://open.larksuite.com/document/uAjLw4CM/ukTMukTMukTM/bot-v3/use-custom-bots-in-a-group)
4. 在「本地规则预览」输入模拟号码和正文，点「检查是否命中」查看转发效果。预览仅在手机上运行。
5. 点「保存并开启转发」，允许接收短信。用另一部手机发送一条带关键词的短信，再发送一条未命中的短信，检查群内是否只收到第一条。

例如，关键词填「库存预警」、发件号码留空后，收到“库存预警：A 仓剩余 3 件”时，飞书群里会显示发件号码、短信时间和完整正文。机器人启用了 IP 白名单时，手机当前的公网出口地址也需要符合规则。

## 发送与暂停

- 接收没有轮询间隔。Android 交付新短信广播时，应用拼接分段、匹配规则，对命中的短信立即提交需要联网的加急任务。系统决定开始执行的时间，配额不足时转为普通任务。Android 8 至 11 可能在发送期间短暂显示通知。遇到临时网络错误或飞书限流，从 30 秒起指数退避，每条最多尝试 5 次。[Android 后台任务调度](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)
- 开启转发后，应用还会向系统登记间隔为 15 分钟的队列检查。它只补排此前已匹配、已加密保存的待发短信，系统可以延后这次检查。正常来信会立即提交，首次发送无需等待这次检查。
- 暂停转发或保存有变更的配置会清除旧配置下尚未发出的短信。已经发出的网络请求可能仍会送达。飞书接收成功但手机未收到确认时，重试可能产生重复消息。
- Webhook、签名密钥、规则和待发正文使用 Android Keystore 密钥加密保存在应用私有存储中。任务结束后清除队列中的正文，仅保留用于短期去重的摘要。消息送达后，该群成员可阅读完整正文。
- 接收依赖系统授予 `RECEIVE_SMS`。安装器、设备管理策略及系统对敏感短信的限制可能影响收信。系统强行停止应用后，需重新打开应用。Google Play 对使用短信权限的应用有专门的发布要求。[Android 权限说明](https://developer.android.com/reference/android/Manifest.permission#RECEIVE_SMS) · [Google Play 短信权限政策](https://support.google.com/googleplay/android-developer/answer/10208820)

## 后台延迟排查

打开应用、确认转发已开启，按 Home 键回到桌面并锁屏。用另一部手机发送一条命中关键词的普通短信，先在另一台设备查看飞书群，记下短信时间和群消息时间。随后回到应用查看下列两项：

- 「最近收信」是系统将短信广播交给应用的本机时间，同时标明是否命中。如果一直没有新记录，检查短信权限以及厂商的自启动、后台运行设置。如果显示「未命中」，用本地预览核对同一条短信的发件号码和正文。
- 「最近结果」显示已入队、开始发送、送达或失败状态。若收信及时，开始发送却晚了，检查手机当时的网络和本应用的电池限制。页面中的「应用系统设置」可打开这台设备的设置页；不同手机的选项名称可能不同。[Android 后台限制说明](https://developer.android.com/develop/background-work/background-tasks/bg-work-restrictions)

## 构建

用 Android Studio 打开本目录，或准备 JDK 17、Android SDK Platform 35、Build Tools 34.0.0，并设置 `ANDROID_HOME`。在 Windows PowerShell 中运行

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

macOS 或 Linux 可使用 `./gradlew :app:testDebugUnitTest :app:assembleDebug`。调试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。该包用于自测，正式分发时应使用自己的发布签名。

应用源码位于 [app/src/main](app/src/main)。[单元测试](app/src/test/java/cn/smsrelay/app) 覆盖短信匹配、飞书消息格式与签名，以及后台发送任务的调度参数。
