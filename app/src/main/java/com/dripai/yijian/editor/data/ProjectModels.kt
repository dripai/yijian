package com.dripai.yijian.editor.data

enum class AssetKind {
    Video,
    Image,
    Audio,
    Subtitle,
    Document,
}

enum class AssetSource {
    ScreenRecording,
    CameraPhoto,
    CameraVideo,
    Imported,
    DerivedFrame,
    GeneratedTitleCard,
    AiGenerated,
    Exported,
}

enum class OverlayKind {
    Text,
    Image,
}

enum class ClipRole {
    Intro,
    Content,
    Outro,
}

enum class OverlayAnimation {
    None,
    Fade,
    Zoom,
    SlideUp,
}

data class TimelineClip(
    val entity: ClipEntity,
    val asset: AssetEntity,
)

data class ProjectSnapshot(
    val project: ProjectEntity,
    val clips: List<TimelineClip>,
    val audioClips: List<TimelineClip>,
    val overlays: List<OverlayEntity>,
    val assetsById: Map<String, AssetEntity>,
) {
    val durationMs: Long
        get() = clips.sumOf { it.entity.durationMs }
}

object TrackType {
    const val Main = "MAIN"
    const val Audio = "AUDIO"
}

data class ImportedAsset(
    val asset: AssetEntity,
    val copiedIntoAppStorage: Boolean,
)
