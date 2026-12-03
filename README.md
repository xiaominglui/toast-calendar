# 吐司日历 · Toast Calendar

吐司日历是一款原生 Android 待办和日历应用。把想做的事记下来，给重要的事留出时间，做完一件就让一张吐司出炉。

<p>
  <img src="docs/screenshots/01-board.png" alt="准备周末野餐的清单和进度" width="250">
  <img src="docs/screenshots/02-calendar.png" alt="同一组待办被安排进日历时段" width="250">
  <img src="docs/screenshots/03-done.png" alt="三项准备全部勾选，吐司出炉" width="250">
</p>

## 用法

- 想到一件事时，只写标题就能存入收件箱。把复杂的待办拆成子订单，完成一项勾选一项。
- 在日历安排什么时候做，在截止日期记录最晚什么时候做完。炉温代表不同时间段可投入的精力。
- 常做的事可设置重复，重要的时间可添加提醒。完成后的动画和音效可以分别关闭。
- 日常使用无需账号，订单保存在设备上。可导出备份换机，或把订单放在独立加密的私密空间。AI 拆分为可选功能，需自行配置服务。

支持简体中文、繁体中文、英语和日语。

## 下载

从 [GitHub Releases](https://github.com/xiaominglui/toast-calendar/releases) 下载 APK。最低支持 Android 8.0（API 26）。

## 从源码构建

使用 Android Studio 打开仓库，配置 JDK 17 和 Android SDK 37。首次同步需要访问 Google Maven 和 Maven Central。

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

本地构建默认使用你机器上的调试签名。要覆盖安装官方 APK，需使用同一签名证书。

## 许可证

项目源码采用 [Apache License 2.0](LICENSE)。第三方库的许可证与署名见 [第三方声明](app/src/main/assets/licenses/NOTICE-kyant.txt)。
