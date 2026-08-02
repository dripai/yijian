# 一剪 Android

“一剪”是从 ShiTu 仓库独立出来的原生 Android 视频应用项目。正式产品名称为“一剪”，
应用 ID 为 `com.dripai.yijian`；内部 ASCII 标识使用 `YiJian`/`yijian`。

## 当前已实现

- Kotlin + Jetpack Compose Material 3 原生界面；
- `MediaProjection` + `VirtualDisplay` 屏幕采集；
- `MediaCodec` 硬件编码 H.264 视频和 AAC 音频；
- 无声音、系统声音、麦克风三种声音来源；
- 前台录制服务、系统通知停止录制；
- 获得录屏授权后自动退到后台；
- `MediaMuxer` 输出 MP4，并通过 `MediaStore` 保存到 `Movies/一剪`；
- 录制记录、重命名、删除、媒体详情和 Media3 应用内播放；
- CameraX 相机预览、拍照、前后摄像头录像；
- 系统照片选择器和文档选择器导入视频、图片和音频；
- Room 素材库、非破坏性草稿、主视频轨/背景音轨和任务状态；
- 片段裁剪、排序、删除、首尾静止帧、文字/图片覆盖与撤销/重做；
- 开场/结尾固定片段、标题编辑、1–5 秒时长和淡入/缩放/滑入动画模板；
- 使用同一份 Media3 `Composition` 进行草稿预览和 Transformer MP4 导出；
- 导出先写临时文件，校验后通过 `MediaStore IS_PENDING` 原子发布视频和缩略图；
- 后端无关的 AI 异步任务协议，以及提交、刷新、取消、重试和结果素材校验。

应用不创建录制悬浮窗，也不申请“显示在其他应用上层”权限。聊天、金融和隐私应用
可能通过 Android 或厂商安全策略让录制结果黑屏或模糊，本应用不绕过这些保护。

## 技术基线

- Android SDK 36；
- minSdk 26 / targetSdk 36；
- Android Gradle Plugin 8.13.2；
- Kotlin 2.3.21；
- Compose BOM 2026.06.00；
- Media3 1.10.1；
- CameraX 1.6.1；
- Room 2.8.4；
- Gradle Wrapper 8.13；
- JVM 目标 17（构建可使用 JDK 17 或 21）。

项目目录包含中文，Windows 上通过 `android.overridePathCheck=true` 允许 AGP 构建。
如果 Gradle 的单元测试工作进程在中文路径下报告测试类不存在，可临时把项目映射到
纯 ASCII 盘符后执行同一命令，例如 `subst Y: <项目绝对路径>`；这不改变仓库内容。

## 本地构建

Windows：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Linux/macOS：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## GitHub Actions 编译

`.github/workflows/ci.yml` 只在推送 `v*` 版本标签时执行，并要求标签严格等于
`v<yijianVersion>`：

```bash
./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

普通分支推送、Pull Request 和手动运行不会触发编译。标签构建成功后，从本次运行的
Artifacts 下载 `yijian-android-debug`；单元测试和 Lint 报告位于
`yijian-android-reports`。两个产物默认保留 14 天。

版本号统一维护在 `gradle.properties` 的 `yijianVersion`。发布标签必须严格匹配
`v<yijianVersion>`。

## 当前稳定性约束

- 每个应用进程只维护一个导出协调器；页面重建不会重复创建导出任务；
- 导出准备和编码阶段可以取消，进入 MediaStore 发布阶段后不可取消，避免留下半成品；
- 同一时间只允许一项时间线修改，撤销/重做仅在数据库更新成功后改变历史栈；
- 批量素材导入统一登记到 Room；任一文件失败时回滚本批数据库写入并清理已复制文件；
- CameraX 页面退出后不再接受延迟到达的 Provider 绑定结果；
- 草稿预览准备失败会显示明确错误；长视频详情优先读取帧数元数据，不再逐帧扫描。
- 草稿预览只显示 `CompositionPlayer` 支持的播放和进度控件，避免调用不支持的重复模式；
- 图片使用 `BitmapFactory` 读取尺寸，避免把 PNG/JPEG 交给视频元数据解析器。

## 发布说明

当前 GitHub Release 工作流生成带 `-test.apk` 后缀的测试包，使用每次运行临时创建
的测试证书。该证书任务结束后销毁，因此不同标签的测试包不能覆盖安装。

正式分发前必须建立稳定的 upload key / app signing key，并增加 AAB 发布流程。私钥
不得写入仓库，应通过 GitHub Secrets 或应用商店签名服务注入。

MuMu 5.30.2（Android API 32）已验证覆盖安装、Room v1→v2 迁移、图片导入、开场/结尾
动画预览，以及 7 秒 H.264/AAC MP4 导出和 MediaStore 发布。该 MuMu 实例处理视频输入
时会在 Media3 OpenGL 帧管线返回 `GL_INVALID_OPERATION`，因此视频草稿预览/导出、
CameraX、硬件编码、横竖屏和长视频仍必须在真实设备验证。

## 项目文档

- [迁移与会话上下文](docs/CONTEXT.md)
- [产品闭环与技术路线](docs/ROADMAP.md)
