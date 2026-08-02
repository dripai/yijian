# 产品闭环与技术路线

## 产品目标

一剪的长期闭环是：

```mermaid
flowchart LR
    A["屏幕录制 / 拍照 / 摄像 / 导入"] --> B["统一素材库"]
    B --> C["非破坏性草稿与时间线"]
    C --> D["播放器实时预览"]
    C --> E["AI 素材处理"]
    E --> B
    C --> F["Media3 导出"]
    F --> G["新 MP4 + 缩略图"]
    G --> H["应用内播放"]
    H --> I["保存 / 分享 / 再次编辑"]
```

## 推荐模块

当前继续保留单一 `app` 模块，并在包级按下列边界组织；只有测试和发布边界明确后再拆分：

```text
app/                    应用入口、导航、依赖组装
core-model/             Project、Track、Clip、Effect、Job 数据结构
core-database/          Room 草稿、素材、任务与数据库迁移
media-capture/          屏幕录制、CameraX 拍照和摄像
media-playback/         ExoPlayer、CompositionPlayer
media-editor/           时间线、裁剪、文字、封面和效果参数
media-export/           Transformer、临时文件、MediaStore 发布
ai-client/              自有后端 API、任务轮询、素材下载
feature-library/        原始素材、录像记录和导出作品
feature-editor/         编辑器与预览页面
```

不应为了形式一次性创建空模块；只有代码边界和测试边界实际出现后再拆分。

## 核心数据模型

```text
Project
├── canvasWidth / canvasHeight
├── frameRate
├── duration
├── VideoTrack[]
│   └── Clip(sourceUri, timelineStart, sourceStart, duration, effects)
├── OverlayTrack[]
│   └── Text/Image/Sticker Clip
├── AudioTrack[]
│   └── Original/BGM/Voice Clip
├── Asset[]
└── ExportJob[] / AiJob[]
```

数据库只保存素材 URI、时间参数和效果描述。原始文件不可被裁剪、覆盖或就地转码。

推荐使用 Room 保存结构化草稿：
https://developer.android.com/training/data-storage/room

## 媒体管线

### 采集

- 屏幕：继续使用现有 `MediaProjection + MediaCodec + MediaMuxer`。
- 拍照：CameraX `ImageCapture`。
- 摄像：CameraX `VideoCapture<Recorder>`。
- 导入：Android 系统照片选择器。

官方资料：

- https://developer.android.com/media/camera/camerax/take-photo
- https://developer.android.com/media/camera/camerax/video-capture

### 播放与预览

- 普通成品播放使用 Media3 ExoPlayer。
- Compose 页面优先使用 `media3-ui-compose-material3` 的 `Player`。
- 草稿预览使用与导出相同的 `Composition` 描述，减少预览与成片差异。
- 所有 Media3 模块必须使用同一个版本。

当前规划基线为 Media3 1.10.1：

- `androidx.media3:media3-exoplayer:1.10.1`
- `androidx.media3:media3-ui-compose-material3:1.10.1`
- `androidx.media3:media3-transformer:1.10.1`
- `androidx.media3:media3-effect:1.10.1`

本轮已经按项目依赖和官方稳定版本核对：
https://developer.android.com/media/media3/ui/compose

### 剪辑与导出

Media3 `Composition` 负责表达多素材时间线，`EditedMediaItemSequence` 表示顺序或轨道，
`EditedMediaItem` 表示单个素材及其裁剪和效果，`Transformer` 输出最终 MP4。

当前实现支持：

- 视频片段裁剪；
- 视频、图片、音频顺序拼接；
- 固定在主轨两端的开场/结尾图片片段；
- 可编辑标题、1–5 秒时长和淡入/缩放/滑入动画模板；
- 文字、Logo 和静态图片覆盖；
- 背景音乐；
- 导出进度、取消和错误反馈；
- 成功后原子发布到 MediaStore。

统一画布比例、最大分辨率和导出质量仍需产品确认，当前按素材与设备编码能力处理，
不会把尚未确定的约束写死。

官方资料：

- https://developer.android.com/media/media3/transformer/composition
- https://developer.android.com/media/media3/transformer
- https://developer.android.com/reference/androidx/media3/effect/TextOverlay

当前官方限制：Composition 尚不直接支持视频或音频 Crossfade。第一版使用硬切，或把
模板/AI 生成的过渡视频作为独立 MP4 插入时间线。不得把自定义转场描述成官方现成能力。

### 导出安全

```text
草稿快照
  → 创建临时输出
  → Transformer 导出
  → 校验文件和媒体信息
  → 生成临时缩略图
  → MediaStore IS_PENDING 发布
  → 素材与 ExportJob 在同一数据库事务中标记成功
```

任一步失败都保留原素材和草稿，并清理未完成临时文件，不得留下半成品记录。

当前导出随应用进程运行，支持前台页面进度和取消；进程中断后会清理临时文件并把任务
明确标记失败。跨后台的长时间可靠导出尚未实现。WorkManager 可处理可靠长任务，但
Android 16 对长期 Worker 的 job quota 有额外限制，实施时需根据用户主动导出的场景核对：
https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running

## AI 素材管线

移动端不直接集成多个模型厂商，也不保存第三方密钥。推荐统一为自有后端任务：

```text
AiJob
  → 上传选定素材/时间范围/提示词
  → 后端调用单一已选定模型
  → 异步生成
  → 下载结果
  → 校验 MIME、时长、尺寸和大小
  → 标准化
  → 注册为 Asset
  → 用户确认后插入时间线
```

首批 AI 能力按投入产出排序：

1. 自动标题与封面文案；
2. 语音识别和可编辑字幕；
3. 封面图片生成；
4. 文本转语音；
5. 精彩片段和裁剪建议；
6. 图片转短视频；
7. 前后片段之间的生成式过渡视频。

AI 输出统一为 PNG/JPEG、H.264/AAC MP4、AAC/WAV、JSON/SRT，不让模型结果绕开素材
校验直接进入最终导出。

## 分阶段路线

### 阶段 0：独立工程

- [x] 迁移纯 Kotlin Android 源码
- [x] 增加 Gradle 8.13 Wrapper
- [x] 建立独立版本属性
- [x] 建立独立 CI/测试 Release 配置
- [x] 配置远端仓库
- [ ] 建立正式签名和 AAB 发布

### 阶段 1：内置播放器

- [x] Media3 ExoPlayer
- [x] Compose Material3 Player
- [x] 返回、错误、全屏和横竖屏
- [x] 保留“使用其他应用打开”入口

### 阶段 2：CameraX

- [x] 相机预览
- [x] 拍照
- [x] 前后摄像头录像
- [x] 照片选择器导入

### 阶段 3：草稿和素材库

- [x] Room 数据库与 v1 schema
- [x] Project/Track/Clip 模型
- [x] 素材引用与缩略图
- [x] 草稿恢复和中断任务恢复
- [x] Room v1→v2 数据库升级迁移

### 阶段 4：基础剪辑闭环

- [x] 时间线 UI
- [x] 裁剪、排序和删除片段
- [x] 开场/结尾动画模板与首尾静止帧
- [x] 文字与图片覆盖
- [x] CompositionPlayer 预览
- [x] Transformer MP4 导出
- [ ] 后台长时间可靠导出

### 阶段 5：AI

- [x] 后端无关任务协议
- [x] 提交、刷新、取消、重试和结果校验
- [ ] 字幕、封面和标题
- [ ] 配音、图片转视频和过渡素材

### 阶段 6：产品化

- [ ] 稳定签名和应用商店发布
- [ ] 导出性能、发热、电量和存储压力测试
- [x] 撤销/重做
- [x] 草稿持久化与中断任务恢复
- [x] 导出单实例、取消边界和页面重建状态保持
- [x] 批量素材导入失败回滚与临时文件清理
- [x] CameraX 延迟绑定生命周期保护
- [x] 预览准备错误反馈和长视频详情快速读取
- [ ] 隐私、费用和素材生命周期设置

## 验证矩阵

编译和单元测试不能替代真实媒体验证。至少覆盖：

MuMu 5.30.2（Android API 32）已验证图片草稿的开场/结尾预览和 H.264/AAC 导出；
该实例的视频帧处理存在 OpenGL `GL_INVALID_OPERATION`，不能作为视频硬件管线验证结论。

- 红米 K40S 当前系统版本；
- Android 8/9 的旧 MediaStore/FileProvider 路径；
- Android 10+ 系统音频；
- Android 14/15/16 的 MediaProjection 和前台服务限制；
- 720p/1080p、30/60 FPS；
- 横竖屏、长视频、低存储、来电/锁屏和进程重启；
- H.264/AAC 导出与主流系统播放器兼容性；
- AI 网络中断、取消、超时、重复回调和结果损坏。
