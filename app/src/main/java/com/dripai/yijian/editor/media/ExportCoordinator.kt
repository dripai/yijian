package com.dripai.yijian.editor.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import com.dripai.yijian.BuildConfig
import com.dripai.yijian.editor.data.ExportJobEntity
import com.dripai.yijian.editor.data.ProjectRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class ExportUiState(
    val projectId: String? = null,
    val running: Boolean = false,
    val progress: Int = 0,
    val message: String = "",
    val outputUri: String? = null,
)

@OptIn(UnstableApi::class)
class ExportCoordinator(
    private val context: Context,
    private val projects: ProjectRepository,
    private val compositionFactory: CompositionFactory = CompositionFactory(context),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(ExportUiState())
    val state: StateFlow<ExportUiState> = mutableState.asStateFlow()

    private var transformer: Transformer? = null
    private var progressJob: Job? = null
    private var activeJob: ExportJobEntity? = null
    private var activeTempFile: File? = null
    private var fallbackMessage: String? = null

    init {
        File(context.cacheDir, EXPORT_CACHE_DIRECTORY).listFiles()
            ?.filter { it.isFile && (it.extension == "mp4" || it.extension == "jpg") }
            ?.forEach(File::delete)
    }

    fun start(projectId: String) {
        check(transformer == null) { "已有导出任务正在运行" }
        scope.launch {
            val now = System.currentTimeMillis()
            val job = ExportJobEntity(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                status = "QUEUED",
                progress = 0,
                outputUri = null,
                thumbnailUri = null,
                error = null,
                createdAtMs = now,
                updatedAtMs = now,
            )
            activeJob = job
            projects.jobs().upsertExport(job)
            mutableState.value = ExportUiState(projectId, running = true, message = "正在准备导出")
            try {
                val composition = withContext(Dispatchers.IO) {
                    compositionFactory.build(projects.loadProject(projectId))
                }
                val directory = File(context.cacheDir, EXPORT_CACHE_DIRECTORY).apply { mkdirs() }
                check(directory.isDirectory) { "无法创建导出临时目录" }
                val tempFile = File(directory, "${job.id}.mp4")
                activeTempFile = tempFile
                val runningJob = job.copy(status = "RUNNING", updatedAtMs = System.currentTimeMillis())
                activeJob = runningJob
                projects.jobs().upsertExport(runningJob)
                startTransformer(composition, tempFile)
            } catch (error: Exception) {
                fail(error.message ?: "无法启动导出")
            }
        }
    }

    fun cancel() {
        val current = activeJob ?: return
        transformer?.cancel()
        transformer = null
        progressJob?.cancel()
        progressJob = null
        activeTempFile?.delete()
        activeTempFile = null
        activeJob = null
        mutableState.value = ExportUiState(message = "导出已取消")
        scope.launch(Dispatchers.IO) {
            projects.jobs().upsertExport(
                current.copy(
                    status = "CANCELLED",
                    error = "用户取消",
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    private fun startTransformer(composition: Composition, tempFile: File) {
        fallbackMessage = null
        val instance = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(
                object : Transformer.Listener {
                    override fun onFallbackApplied(
                        composition: Composition,
                        originalTransformationRequest: TransformationRequest,
                        fallbackTransformationRequest: TransformationRequest,
                    ) {
                        fallbackMessage = "设备不支持全部请求参数，已明确采用系统兼容编码参数"
                        mutableState.value = mutableState.value.copy(message = checkNotNull(fallbackMessage))
                    }

                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        transformer = null
                        progressJob?.cancel()
                        progressJob = null
                        publishCompletedExport(tempFile)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        transformer = null
                        progressJob?.cancel()
                        progressJob = null
                        tempFile.delete()
                        fail(exportException.message ?: "Media3 导出失败")
                    }
                },
            )
            .build()
        transformer = instance
        instance.start(composition, tempFile.absolutePath)
        progressJob = scope.launch {
            val holder = ProgressHolder()
            while (transformer === instance) {
                if (instance.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val progress = holder.progress.coerceIn(0, 99)
                    mutableState.value = mutableState.value.copy(
                        progress = progress,
                        message = fallbackMessage ?: "正在导出 $progress%",
                    )
                    activeJob?.let { job ->
                        val updated = job.copy(progress = progress, updatedAtMs = System.currentTimeMillis())
                        activeJob = updated
                        scope.launch(Dispatchers.IO) { projects.jobs().upsertExport(updated) }
                    }
                }
                delay(500)
            }
        }
    }

    private fun publishCompletedExport(tempFile: File) {
        scope.launch {
            val current = checkNotNull(activeJob)
            val publishing = current.copy(status = "PUBLISHING", progress = 100, updatedAtMs = System.currentTimeMillis())
            activeJob = publishing
            projects.jobs().upsertExport(publishing)
            mutableState.value = mutableState.value.copy(progress = 100, message = "正在发布视频和缩略图")
            var published: PublishedExport? = null
            try {
                published = withContext(Dispatchers.IO) { publishAtomically(tempFile) }
                val completed = publishing.copy(
                    status = "COMPLETED",
                    outputUri = published.videoUri.toString(),
                    thumbnailUri = published.thumbnailUri.toString(),
                    updatedAtMs = System.currentTimeMillis(),
                )
                projects.completeExport(
                    uri = published.videoUri,
                    displayName = published.displayName,
                    mimeType = "video/mp4",
                    job = completed,
                )
                mutableState.value = ExportUiState(
                    projectId = current.projectId,
                    progress = 100,
                    message = fallbackMessage ?: "导出已保存到 Movies/一剪/Exports",
                    outputUri = published.videoUri.toString(),
                )
                activeJob = null
                activeTempFile = null
            } catch (error: Exception) {
                published?.let { output ->
                    withContext(Dispatchers.IO) { runCatching { discardPublishedExport(output) } }
                }
                fail(error.message ?: "发布导出文件失败")
            } finally {
                tempFile.delete()
            }
        }
    }

    private fun fail(message: String) {
        val current = activeJob
        transformer = null
        progressJob?.cancel()
        progressJob = null
        activeTempFile?.delete()
        activeTempFile = null
        activeJob = null
        mutableState.value = ExportUiState(message = message)
        if (current != null) {
            scope.launch(Dispatchers.IO) {
                projects.jobs().upsertExport(
                    current.copy(
                        status = "FAILED",
                        error = message,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private fun publishAtomically(tempFile: File): PublishedExport {
        check(tempFile.isFile && tempFile.length() > 0) { "导出文件为空或不存在" }
        validateVideo(tempFile)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val displayName = "一剪_导出_$timestamp.mp4"
        val thumbnailFile = File(tempFile.parentFile, "${tempFile.nameWithoutExtension}.jpg")
        createThumbnail(tempFile, thumbnailFile)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishToMediaStore(tempFile, thumbnailFile, displayName)
            } else {
                publishToLegacyDirectory(tempFile, thumbnailFile, displayName)
            }
        } finally {
            thumbnailFile.delete()
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun publishToMediaStore(
        videoFile: File,
        thumbnailFile: File,
        displayName: String,
    ): PublishedExport {
        val resolver = context.contentResolver
        var videoUri: Uri? = null
        var thumbnailUri: Uri? = null
        try {
            videoUri = checkNotNull(
                resolver.insert(
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, "$EXPORT_DIRECTORY/")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    },
                ),
            ) { "无法创建系统视频记录" }
            val thumbnailName = "${displayName.substringBeforeLast('.')}.jpg"
            thumbnailUri = checkNotNull(
                resolver.insert(
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, thumbnailName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "$THUMBNAIL_DIRECTORY/")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    },
                ),
            ) { "无法创建系统缩略图记录" }
            resolver.openOutputStream(videoUri, "w")?.use { output ->
                videoFile.inputStream().buffered().use { it.copyTo(output) }
            } ?: error("无法写入系统视频目录")
            resolver.openOutputStream(thumbnailUri, "w")?.use { output ->
                thumbnailFile.inputStream().buffered().use { it.copyTo(output) }
            } ?: error("无法写入系统缩略图目录")
            val completed = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(resolver.update(videoUri, completed, null, null) == 1) { "无法发布系统视频记录" }
            check(resolver.update(thumbnailUri, completed, null, null) == 1) { "无法发布系统缩略图记录" }
            return PublishedExport(videoUri, thumbnailUri, displayName)
        } catch (error: Exception) {
            videoUri?.let { resolver.delete(it, null, null) }
            thumbnailUri?.let { resolver.delete(it, null, null) }
            throw error
        }
    }

    private fun publishToLegacyDirectory(
        videoFile: File,
        thumbnailFile: File,
        displayName: String,
    ): PublishedExport {
        val root = checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)) {
            "外部应用目录不可用"
        }
        val directory = File(root, "一剪/Exports").apply { mkdirs() }
        check(directory.isDirectory) { "无法创建导出目录" }
        val videoTarget = File(directory, displayName)
        val thumbnailTarget = File(directory, "${displayName.substringBeforeLast('.')}.jpg")
        try {
            videoFile.copyTo(videoTarget, overwrite = false)
            thumbnailFile.copyTo(thumbnailTarget, overwrite = false)
            return PublishedExport(
                videoUri = FileProvider.getUriForFile(
                    context,
                    "${BuildConfig.APPLICATION_ID}.files",
                    videoTarget,
                ),
                thumbnailUri = FileProvider.getUriForFile(
                    context,
                    "${BuildConfig.APPLICATION_ID}.files",
                    thumbnailTarget,
                ),
                displayName = displayName,
                videoFile = videoTarget,
                thumbnailFile = thumbnailTarget,
            )
        } catch (error: Exception) {
            videoTarget.delete()
            thumbnailTarget.delete()
            throw error
        }
    }

    private fun validateVideo(file: File) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0
            check(duration > 0) { "导出文件没有有效时长" }
            check(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes",
            ) { "导出文件没有视频轨道" }
        } finally {
            retriever.release()
        }
    }

    private fun createThumbnail(videoFile: File, target: File) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            val bitmap = checkNotNull(retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)) {
                "无法从导出视频生成缩略图"
            }
            bitmap.useBitmap {
                target.outputStream().buffered().use { output ->
                    check(it.compress(Bitmap.CompressFormat.JPEG, 90, output)) { "无法编码缩略图" }
                }
            }
            check(target.length() > 0) { "生成的缩略图为空" }
        } finally {
            retriever.release()
        }
    }

    private fun discardPublishedExport(output: PublishedExport) {
        if (output.videoFile != null || output.thumbnailFile != null) {
            output.videoFile?.delete()
            output.thumbnailFile?.delete()
            return
        }
        context.contentResolver.delete(output.videoUri, null, null)
        context.contentResolver.delete(output.thumbnailUri, null, null)
    }

    private data class PublishedExport(
        val videoUri: Uri,
        val thumbnailUri: Uri,
        val displayName: String,
        val videoFile: File? = null,
        val thumbnailFile: File? = null,
    )

    companion object {
        private const val EXPORT_CACHE_DIRECTORY = "exports"
        private const val EXPORT_DIRECTORY = "Movies/一剪/Exports"
        private const val THUMBNAIL_DIRECTORY = "Pictures/一剪/Exports"
    }
}

private inline fun <T> Bitmap.useBitmap(block: (Bitmap) -> T): T = try {
    block(this)
} finally {
    recycle()
}
