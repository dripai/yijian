# 一剪 Android

“一剪”是从 ShiTu 仓库独立出来的原生 Android 视频应用项目。当前可用产品仍使用
`ShiPing` 名称和 `com.dripai.shiping` 应用 ID；品牌名称与应用 ID 是否更换需要单独
决策，迁移本身不改变已验证的应用行为。

## 当前已实现

- Kotlin + Jetpack Compose Material 3 原生界面；
- `MediaProjection` + `VirtualDisplay` 屏幕采集；
- `MediaCodec` 硬件编码 H.264 视频和 AAC 音频；
- 无声音、系统声音、麦克风三种声音来源；
- 前台录制服务、系统通知停止录制；
- 获得录屏授权后自动退到后台；
- `MediaMuxer` 输出 MP4，并通过 `MediaStore` 保存到 `Movies/ShiPing`；
- 录制记录、重命名、删除和媒体详情；
- 当前点击记录后由系统播放器打开。

应用不创建录制悬浮窗，也不申请“显示在其他应用上层”权限。聊天、金融和隐私应用
可能通过 Android 或厂商安全策略让录制结果黑屏或模糊，本应用不绕过这些保护。

## 技术基线

- Android SDK 36；
- minSdk 26 / targetSdk 36；
- Android Gradle Plugin 8.13.2；
- Kotlin 2.3.21；
- Compose BOM 2026.06.00；
- Gradle Wrapper 8.13；
- JDK 17。

项目目录包含中文，Windows 上通过 `android.overridePathCheck=true` 允许 AGP 构建。

## 本地构建

Windows：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Linux/macOS：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

版本号统一维护在 `gradle.properties` 的 `shipingVersion`。发布标签必须严格匹配
`v<shipingVersion>`。

## 发布说明

当前 GitHub Release 工作流生成带 `-test.apk` 后缀的测试包，使用每次运行临时创建
的测试证书。该证书任务结束后销毁，因此不同标签的测试包不能覆盖安装。

正式分发前必须建立稳定的 upload key / app signing key，并增加 AAB 发布流程。私钥
不得写入仓库，应通过 GitHub Secrets 或应用商店签名服务注入。

## 项目文档

- [迁移与会话上下文](docs/CONTEXT.md)
- [产品闭环与技术路线](docs/ROADMAP.md)

