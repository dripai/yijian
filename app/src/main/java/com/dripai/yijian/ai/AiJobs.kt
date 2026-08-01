package com.dripai.yijian.ai

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.dripai.yijian.editor.data.AiJobEntity
import com.dripai.yijian.editor.data.ProjectRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

enum class AiJobKind {
    Title,
    CoverCopy,
    Subtitle,
    CoverImage,
    TextToSpeech,
    EditSuggestion,
    ImageToVideo,
    TransitionVideo,
}

enum class AiRemoteStatus {
    Queued,
    Running,
    Completed,
    Failed,
    Cancelled,
}

data class AiSubmitRequest(
    val kind: AiJobKind,
    val requestJson: String,
    val inputUris: List<String>,
)

data class AiRemoteJob(
    val id: String,
    val status: AiRemoteStatus,
    val resultUrl: String? = null,
    val resultMimeType: String? = null,
    val resultDisplayName: String? = null,
    val error: String? = null,
)

data class AiDownloadedResult(
    val localUri: Uri,
    val mimeType: String,
    val displayName: String? = null,
)

interface AiBackend {
    suspend fun submit(request: AiSubmitRequest): AiRemoteJob
    suspend fun get(remoteJobId: String): AiRemoteJob
    suspend fun cancel(remoteJobId: String)
    suspend fun downloadResult(job: AiRemoteJob): AiDownloadedResult
}

class AiJobManager(
    private val context: Context,
    private val projects: ProjectRepository,
    private val backend: AiBackend,
) {
    suspend fun submit(
        projectId: String,
        kind: AiJobKind,
        requestJson: String,
        inputUris: List<String>,
    ): AiJobEntity = withContext(Dispatchers.IO) {
        require(requestJson.isNotBlank()) { "AI 请求参数不能为空" }
        val now = System.currentTimeMillis()
        var local = AiJobEntity(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            remoteJobId = null,
            kind = kind.name,
            status = "UPLOADING",
            requestJson = requestJson,
            resultAssetId = null,
            error = null,
            createdAtMs = now,
            updatedAtMs = now,
        )
        projects.jobs().upsertAi(local)
        try {
            val remote = backend.submit(AiSubmitRequest(kind, requestJson, inputUris))
            local = local.copy(
                remoteJobId = remote.id,
                status = remote.status.toLocalStatus(),
                error = remote.error,
                updatedAtMs = System.currentTimeMillis(),
            )
            projects.jobs().upsertAi(local)
            if (remote.status == AiRemoteStatus.Completed) complete(local, remote) else local
        } catch (error: Exception) {
            val failed = local.copy(
                status = "FAILED",
                error = error.message ?: "AI 任务提交失败",
                updatedAtMs = System.currentTimeMillis(),
            )
            projects.jobs().upsertAi(failed)
            throw error
        }
    }

    suspend fun refresh(localJobId: String): AiJobEntity = withContext(Dispatchers.IO) {
        val local = checkNotNull(projects.jobs().getAi(localJobId)) { "AI 任务不存在" }
        val remoteId = checkNotNull(local.remoteJobId) { "AI 任务尚未提交到后端" }
        val remote = backend.get(remoteId)
        if (remote.status == AiRemoteStatus.Completed) {
            complete(local, remote)
        } else {
            local.copy(
                status = remote.status.toLocalStatus(),
                error = remote.error,
                updatedAtMs = System.currentTimeMillis(),
            ).also { projects.jobs().upsertAi(it) }
        }
    }

    suspend fun cancel(localJobId: String): AiJobEntity = withContext(Dispatchers.IO) {
        val local = checkNotNull(projects.jobs().getAi(localJobId)) { "AI 任务不存在" }
        local.remoteJobId?.let { backend.cancel(it) }
        local.copy(
            status = "CANCELLED",
            error = null,
            updatedAtMs = System.currentTimeMillis(),
        ).also { projects.jobs().upsertAi(it) }
    }

    suspend fun retry(localJobId: String, inputUris: List<String>): AiJobEntity {
        val previous = withContext(Dispatchers.IO) {
            checkNotNull(projects.jobs().getAi(localJobId)) { "AI 任务不存在" }
        }
        require(previous.status == "FAILED" || previous.status == "CANCELLED") {
            "只有失败或已取消的 AI 任务可以重试"
        }
        return submit(
            projectId = previous.projectId,
            kind = AiJobKind.valueOf(previous.kind),
            requestJson = previous.requestJson,
            inputUris = inputUris,
        )
    }

    private suspend fun complete(local: AiJobEntity, remote: AiRemoteJob): AiJobEntity = try {
        checkNotNull(remote.resultUrl) { "AI 后端未返回结果地址" }
        val expectedMime = checkNotNull(remote.resultMimeType) { "AI 后端未返回结果格式" }
        val downloading = local.copy(
            remoteJobId = remote.id,
            status = "DOWNLOADING",
            error = null,
            updatedAtMs = System.currentTimeMillis(),
        )
        projects.jobs().upsertAi(downloading)
        val result = backend.downloadResult(remote)
        require(result.mimeType == expectedMime) {
            "AI 下载结果格式与任务声明不一致：${result.mimeType}"
        }
        val validating = downloading.copy(
            status = "VALIDATING",
            updatedAtMs = System.currentTimeMillis(),
        )
        projects.jobs().upsertAi(validating)
        validateResult(result.localUri, result.mimeType)
        projects.completeAiResult(
            uri = result.localUri,
            displayName = result.displayName ?: remote.resultDisplayName,
            mimeType = result.mimeType,
            job = validating,
        )
    } catch (error: Exception) {
        projects.jobs().upsertAi(
            local.copy(
                remoteJobId = remote.id,
                status = "FAILED",
                error = error.message ?: "AI 结果下载或校验失败",
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
        throw error
    }

    private fun validateResult(uri: Uri, mimeType: String) {
        require(mimeType in ALLOWED_RESULT_MIME_TYPES) { "AI 返回了不支持的格式：$mimeType" }
        val descriptor = checkNotNull(context.contentResolver.openAssetFileDescriptor(uri, "r")) {
            "无法打开 AI 结果"
        }
        descriptor.use {
            require(it.length != 0L) { "AI 返回了空文件" }
        }
        if (mimeType.startsWith("video/") || mimeType.startsWith("audio/")) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0
                require(duration > 0) { "AI 媒体结果没有有效时长" }
            } finally {
                retriever.release()
            }
        }
    }

    companion object {
        val ALLOWED_RESULT_MIME_TYPES = setOf(
            "image/png",
            "image/jpeg",
            "video/mp4",
            "audio/aac",
            "audio/wav",
            "audio/x-wav",
            "application/json",
            "application/x-subrip",
        )
    }
}

private fun AiRemoteStatus.toLocalStatus(): String = when (this) {
    AiRemoteStatus.Queued -> "QUEUED"
    AiRemoteStatus.Running -> "RUNNING"
    AiRemoteStatus.Completed -> "VALIDATING"
    AiRemoteStatus.Failed -> "FAILED"
    AiRemoteStatus.Cancelled -> "CANCELLED"
}
