package com.dripai.yijian.editor.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.dripai.yijian.editor.data.AssetKind
import com.dripai.yijian.editor.data.OverlayKind
import com.dripai.yijian.editor.data.OverlayAnimation
import com.dripai.yijian.editor.data.ProjectSnapshot

@OptIn(UnstableApi::class)
class CompositionFactory(
    private val context: Context,
) {
    fun build(snapshot: ProjectSnapshot): Composition {
        require(snapshot.clips.isNotEmpty()) { "草稿中没有可导出的片段" }
        val editedItems = snapshot.clips.map { timelineClip ->
            val clip = timelineClip.entity
            val asset = timelineClip.asset
            val mediaBuilder = MediaItem.Builder().setUri(Uri.parse(asset.uri))
            if (asset.kind == AssetKind.Image.name) {
                mediaBuilder.setImageDurationMs(clip.durationMs)
            } else {
                mediaBuilder.setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.sourceStartMs)
                        .setEndPositionMs(clip.sourceStartMs + clip.durationMs)
                        .build(),
                )
            }
            EditedMediaItem.Builder(mediaBuilder.build())
                .setDurationUs(clip.durationMs * 1_000)
                .apply {
                    if (asset.kind == AssetKind.Image.name) {
                        setFrameRate(snapshot.project.frameRate)
                    }
                }
                .build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence.withAudioAndVideoFrom(editedItems))
        if (snapshot.audioClips.isNotEmpty()) {
            var remainingMs = snapshot.durationMs
            val audioItems = snapshot.audioClips.mapNotNull { timelineClip ->
                if (remainingMs <= 0) return@mapNotNull null
                val clip = timelineClip.entity
                val durationMs = minOf(clip.durationMs, remainingMs)
                remainingMs -= durationMs
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.parse(timelineClip.asset.uri))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.sourceStartMs)
                            .setEndPositionMs(clip.sourceStartMs + durationMs)
                            .build(),
                    )
                    .build()
                EditedMediaItem.Builder(mediaItem)
                    .setDurationUs(durationMs * 1_000)
                    .build()
            }
            if (audioItems.isNotEmpty()) {
                val audioDurationMs = audioItems.sumOf { it.durationUs / 1_000 }
                sequences += EditedMediaItemSequence.withAudioFrom(audioItems)
                    .buildUpon()
                    .setIsLooping(audioDurationMs < snapshot.durationMs)
                    .build()
            }
        }
        val builder = Composition.Builder(sequences)
        val overlays = buildOverlays(snapshot)
        if (overlays.isNotEmpty()) {
            builder.setEffects(
                Effects(
                    emptyList(),
                    listOf(OverlayEffect(overlays)),
                ),
            )
        }
        return builder.build()
    }

    private fun buildOverlays(snapshot: ProjectSnapshot): List<TextureOverlay> =
        snapshot.overlays.sortedBy { it.zIndex }.map { overlay ->
            when (overlay.kind) {
                OverlayKind.Text.name -> TimedTextOverlay(
                    text = overlay.content,
                    startUs = overlay.startMs * 1_000,
                    endUs = (overlay.startMs + overlay.durationMs) * 1_000,
                    animation = OverlayAnimation.entries.firstOrNull {
                        it.name == overlay.animation
                    } ?: error("不支持的文字动画：${overlay.animation}"),
                )
                OverlayKind.Image.name -> {
                    val asset = checkNotNull(snapshot.assetsById[overlay.content]) {
                        "图片覆盖层引用的素材不存在"
                    }
                    TimedBitmapOverlay(
                        bitmap = loadOverlayBitmap(Uri.parse(asset.uri)),
                        startUs = overlay.startMs * 1_000,
                        endUs = (overlay.startMs + overlay.durationMs) * 1_000,
                    )
                }
                else -> error("不支持的覆盖层类型：${overlay.kind}")
            }
        }

    private fun loadOverlayBitmap(uri: Uri): Bitmap {
        val source = context.contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
        val bitmap = checkNotNull(source) { "无法读取图片覆盖层" }
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_OVERLAY_EDGE) return bitmap
        val scale = MAX_OVERLAY_EDGE.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        bitmap.recycle()
        return scaled
    }

    private class TimedTextOverlay(
        text: String,
        private val startUs: Long,
        private val endUs: Long,
        private val animation: OverlayAnimation,
    ) : TextOverlay() {
        private val visibleText = SpannableString(text).apply {
            setSpan(ForegroundColorSpan(Color.WHITE), 0, length, 0)
            setSpan(BackgroundColorSpan(0x99000000.toInt()), 0, length, 0)
            setSpan(AbsoluteSizeSpan(48, true), 0, length, 0)
        }
        override fun getText(presentationTimeUs: Long): SpannableString = visibleText

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
            if (presentationTimeUs !in startUs until endUs) {
                return StaticOverlaySettings.Builder().setAlphaScale(0f).build()
            }
            if (animation == OverlayAnimation.None) {
                return StaticOverlaySettings.Builder().build()
            }
            val durationUs = (endUs - startUs).coerceAtLeast(1L)
            val progress = ((presentationTimeUs - startUs).toFloat() / durationUs).coerceIn(0f, 1f)
            val enterProgress = (progress / ENTER_FRACTION).coerceIn(0f, 1f)
            val exitProgress = ((1f - progress) / EXIT_FRACTION).coerceIn(0f, 1f)
            val alpha = minOf(easeOutCubic(enterProgress), exitProgress)
            val builder = StaticOverlaySettings.Builder().setAlphaScale(alpha)
            when (animation) {
                OverlayAnimation.None, OverlayAnimation.Fade -> Unit
                OverlayAnimation.Zoom -> {
                    val scale = 0.78f + 0.22f * easeOutCubic(enterProgress)
                    builder.setScale(scale, scale)
                }
                OverlayAnimation.SlideUp -> {
                    val y = -0.34f + 0.34f * easeOutCubic(enterProgress)
                    builder.setBackgroundFrameAnchor(0f, y)
                }
            }
            return builder.build()
        }
    }

    private class TimedBitmapOverlay(
        private val bitmap: Bitmap,
        private val startUs: Long,
        private val endUs: Long,
    ) : BitmapOverlay() {
        private val transparent = Bitmap.createBitmap(
            bitmap.width.coerceAtLeast(1),
            bitmap.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )

        override fun getBitmap(presentationTimeUs: Long): Bitmap =
            if (presentationTimeUs in startUs until endUs) bitmap else transparent

        override fun release() {
            bitmap.recycle()
            transparent.recycle()
            super.release()
        }
    }

    companion object {
        private const val MAX_OVERLAY_EDGE = 1_024
        private const val ENTER_FRACTION = 0.28f
        private const val EXIT_FRACTION = 0.22f

        private fun easeOutCubic(value: Float): Float {
            val inverse = 1f - value
            return 1f - inverse * inverse * inverse
        }
    }
}
