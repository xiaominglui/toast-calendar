# 吐司日历 · Toast Calendar

吐司日历是一款原生 Android 待办和日历应用。把想做的事记下来，给重要的事留出时间，做完一件就让一张吐司出炉。

**[访问官网](https://xiaominglui.github.io/toast-calendar/)** · **[查看使用手册（Wiki）](https://github.com/xiaominglui/toast-calendar/wiki/%E4%BD%BF%E7%94%A8%E6%89%8B%E5%86%8C)** · [下载 Android APK](https://github.com/xiaominglui/toast-calendar/releases/latest)

<p>
  <img src="docs/screenshots/01-board.png" alt="准备周末野餐的清单和进度" width="250">
  <img src="docs/screenshots/02-calendar.png" alt="同一组待办被安排进日历时段" width="250">
  <img src="docs/screenshots/03-done.png" alt="三项准备全部勾选，吐司出炉" width="250">
</p>

## 主要功能

- **待办与看板**。只填标题就能收进收件箱。可拆分子订单、拖动排序、标记已委派，并按状态、日期或类别筛选。Top 3 高亮会同步到日历。
- **日历与炉温**。在日、三日、周、双周、月、年之间缩放，拖动已排程订单改期。用炉温标出适合专注的时段，结合工作量和精力需求查看时间建议。
- **重复与提醒**。支持按日、周、月、年及自定义重复规则。可针对结束时间或截止日期设置多条提醒，也可开启每日回顾。
- **完成反馈**。完成订单时播放音效并显示吐司出炉动画，两项可分别关闭。
- **私密空间与备份**。订单默认保存在设备上，日常使用无需账号。支持独立加密的私密空间、跨空间移动或复制，以及备份导出和换机导入。
- **可选 AI 拆分**。连接自己的 AI 服务后可生成子订单建议，勾选后才会加入订单。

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
