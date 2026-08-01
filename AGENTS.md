# 一剪 Android 开发约束

使用中文沟通，先给结论，再说明必要依据。先检查项目当前代码、Gradle 配置、测试和
运行结果，再做最小必要修改。

## 当前边界

- 本项目是独立原生 Android 应用，只使用 Kotlin/Jetpack Compose 和 Android 官方
  媒体能力。
- 不重新引入 Rust、JNI 或与桌面端共用的构建链。
- 当前应用 ID 是 `com.dripai.yijian`，没有明确确认时不得修改。
- 当前正式品牌名和用户可见名称都是“一剪”；内部 ASCII 标识使用 `YiJian`/`yijian`。
- `docs/CONTEXT.md` 记录迁移前已经确认的产品行为；不得把规划中能力描述成已实现。

## 技术核验

- 涉及 Android API、Media3、CameraX、Compose、WorkManager、模型能力、版本兼容性
  或系统限制时，先核对项目实际版本与对应的 Android 官方文档。
- 资料优先级：项目 Gradle/锁定配置和本机依赖源码 > 对应版本官方文档 > 官方仓库
  与示例 > 其他资料。
- 区分官方支持、项目已实现、当前设备已验证和规划中能力。
- 不把编译通过描述为真机功能验证通过。

## 媒体架构

- 原始视频、照片和 AI 素材不可被破坏性修改。
- 剪辑采用 Project/Track/Clip 数据模型保存参数，再由统一导出管线生成新 MP4。
- AI 只生产标准化素材或编辑建议，不直接改写最终文件和草稿数据。
- 所有导出先写临时文件；完整成功后再发布到 MediaStore，失败时清理临时产物。
- 不添加静默降级。编码器、音频捕获、导出或 AI 任务失败时必须明确显示原因。

## 版本与发布

- 版本号只维护在 `gradle.properties` 的 `yijianVersion`。
- 版本变更后执行 Debug/Release 单元测试和 APK 构建。
- 只有匹配版本的 `v*` tag 提交会触发 GitHub Actions 编译；创建 tag 前必须在本地完成
  Debug/Release 验证，且不得覆盖已有 tag。
- 正式发布必须使用稳定签名，临时测试证书只能用于真机体验包。

## 验证

修改代码后至少执行：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

涉及发布路径时还要执行：

```powershell
.\gradlew.bat :app:testReleaseUnitTest :app:assembleRelease
```

涉及录屏、CameraX、播放器、硬件编码、系统音频、横竖屏或长时间导出时，必须标注
哪些只完成编译验证，哪些已经在真实设备验证。

## Windows 与编码

- 源码、配置和文档统一使用 UTF-8。
- 修改中文后执行严格 UTF-8 检查，并搜索连续问号和 Unicode replacement character。
- 不使用 PowerShell 默认编码重写源码。
