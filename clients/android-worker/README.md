# Babata Android Worker

原生 Java，最低 Android 9（API 28），构建目标 API 35。使用 JDK 17、Gradle 8.9、Android SDK 35 和 Build Tools 35。可使用 Android Studio 打开本目录，也可在此执行以下命令。

```sh
gradle assembleDebug assembleDebugAndroidTest
adb install -r build/outputs/apk/debug/*-debug.apk
```

1. 在工作台「设备中心」选择「配对手机」。在手机填写 HTTPS 服务根地址和一次性配对码，核对地址后配对。服务器与对象存储的证书均须受手机信任。
2. 在工作台授权录音请求。在「会议纪要」发起请求，保持应用在前台接收。确认所有参与者已同意后，在手机勾选同意并启动录音。首次申请权限后需再次确认。系统限制启动时回到前台处理。
3. 从通知或应用停止。断网时录音留在应用私有目录，联网后按缺失分片续传。系统回收进程后重新打开应用恢复上传。录音中发生进程终止会舍弃不完整文件，绝不自动重启麦克风。可选择标准 44 字节文件头、16 kHz、单声道、16 位 PCM WAV，最大 256 MiB。
4. 拒绝或取消会删除本机未上传文件。撤销离线设备时需要本机停止。服务端已收到的文件另在工作台删除。

## 隔离设备测试

仅使用空白模拟器或经授权的测试设备，测试会短暂打开麦克风并清除测试命令。不要使用已配对设备。安装应用与 androidTest APK 后执行下列命令，在 Android 13 及以上先授予通知权限。拒绝场景使用尚未授予麦克风权限的新安装。

```sh
adb shell am instrument -w -e granted no cc.guyimaple.babata.phone.test/cc.guyimaple.babata.phone.RecordingTest
adb shell pm grant cc.guyimaple.babata.phone android.permission.RECORD_AUDIO
adb shell am instrument -w -e granted yes cc.guyimaple.babata.phone.test/cc.guyimaple.babata.phone.RecordingTest
```

预期两次均输出 PASS。第二次测试检查通知停止、生成 WAV、再次启动及取消删除。测试不设置平台地址或上传文件。
