# Android 语音输入客户端

使用 JDK 17、Android SDK 35 和 Gradle 8.9，在本目录执行 `gradle assembleDebug`，安装到 Android 9 及以上设备。

1. 打开应用，输入可信 HTTPS 平台地址与设备连接器签发的单次票据，核对后配对。
2. 如果系统提供语音识别界面，手机会声明 `speech.recognize@1`。在工作台核对并启用对应设备连接器，保持应用在前台。
3. Agent 请求输入时，手机用户可以拒绝，也可以点「同意并说话」。系统语音识别服务可能联网。确认后客户端将识别文字返回给 Agent，模型能够看到文字。客户端不保存语音文件。
4. 取消、超时或断开连接后，原请求无法继续提交。每次语音输入都需要本机确认。

刷新凭据经 Android Keystore 加密，客户端只接受 HTTPS 和 WSS。详见[工具协议](../../docs/device/README.md)。
