package com.dripai.yijian.editor.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.dripai.yijian.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class ProjectRepository(
    private val context: Context,
    private val database: ProjectDatabase = ProjectDatabase.get(context),
) {
    suspend fun recoverInterruptedJobs() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            database.jobs().failInterruptedExports("应用进程中断，导出未完成", now)
            database.jobs().failInterruptedAiJobs("应用进程中断，AI 任务状态需要重新确认", now)
        }
    }

    suspend fun listProjects(): List<ProjectListItem> = withContext(Dispatchers.IO) {
        database.projects().list()
    }

    suspend fun listAssets(): List<AssetEntity> = withContext(Dispatchers.IO) {
        database.assets().list().filterNot { it.source == AssetSource.GeneratedTitleCard.name }
    }

    suspend fun loadProject(projectId: String): ProjectSnapshot = withContext(Dispatchers.IO) {
        val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
        val allClips = database.timeline().clips(projectId)
        val clips = allClips.filter { it.trackType == TrackType.Main }
        val audioClips = allClips.filter { it.trackType == TrackType.Audio }
        val overlays = database.timeline().overlays(projectId)
        val overlayAssetIds = overlays
            .filter { it.kind == OverlayKind.Image.name }
            .map(OverlayEntity::content)
        val assets = database.assets().getByIds(
            (allClips.map(ClipEntity::assetId) + overlayAssetIds).distinct(),
        )
            .associateBy(AssetEntity::id)
        ProjectSnapshot(
            project = project,
            clips = clips.map { clip ->
                TimelineClip(
                    entity = clip,
                    asset = checkNotNull(assets[clip.assetId]) { "片段引用的素材不存在" },
                )
            },
            audioClips = audioClips.map { clip ->
                TimelineClip(
                    entity = clip,
                    asset = checkNotNull(assets[clip.assetId]) { "音频片段引用的素材不存在" },
                )
            },
            overlays = overlays,
            assetsById = assets,
        )
    }

    suspend fun registerPersistentAsset(
        uri: Uri,
        displayName: String? = null,
        mimeType: String? = null,
        source: AssetSource,
    ): AssetEntity = withContext(Dispatchers.IO) {
        database.assets().getByUri(uri.toString())?.let { return@withContext it }
        val metadata = readMetadata(uri, displayName, mimeType)
        database.assets().insert(metadata.copy(source = source.name))
        metadata.copy(source = source.name)
    }

    suspend fun completeExport(
        uri: Uri,
        displayName: String,
        mimeType: String,
        job: ExportJobEntity,
    ): AssetEntity = withContext(Dispatchers.IO) {
        val existing = database.assets().getByUri(uri.toString())
        val asset = existing ?: readMetadata(uri, displayName, mimeType)
            .copy(source = AssetSource.Exported.name)
        database.withTransaction {
            if (existing == null) database.assets().insert(asset)
            database.jobs().upsertExport(job)
        }
        asset
    }

    suspend fun completeAiResult(
        uri: Uri,
        displayName: String?,
        mimeType: String,
        job: AiJobEntity,
    ): AiJobEntity = withContext(Dispatchers.IO) {
        val existing = database.assets().getByUri(uri.toString())
        val asset = existing ?: readMetadata(uri, displayName, mimeType)
            .copy(source = AssetSource.AiGenerated.name)
        val completed = job.copy(
            status = "COMPLETED",
            resultAssetId = asset.id,
            error = null,
            updatedAtMs = System.currentTimeMillis(),
        )
        database.withTransaction {
            if (existing == null) database.assets().insert(asset)
            database.jobs().upsertAi(completed)
        }
        completed
    }

    suspend fun importAssets(uris: List<Uri>): List<ImportedAsset> = withContext(Dispatchers.IO) {
        require(uris.isNotEmpty()) { "没有选择任何素材" }
        val prepared = mutableListOf<PreparedImport>()
        val resolved = mutableMapOf<String, ImportedAsset>()
        try {
            val results = uris.map { sourceUri ->
                val key = sourceUri.toString()
                resolved[key] ?: run {
                    val imported = database.assets().getByUri(key)?.let {
                        ImportedAsset(it, copiedIntoAppStorage = false)
                    } ?: prepareImportedAsset(sourceUri).also(prepared::add).imported
                    resolved[key] = imported
                    imported
                }
            }
            database.withTransaction {
                prepared.forEach { database.assets().insert(it.imported.asset) }
            }
            results
        } catch (error: Exception) {
            prepared.forEach { it.file.delete() }
            throw error
        }
    }

    suspend fun createProject(assetIds: List<String>, requestedName: String? = null): String =
        withContext(Dispatchers.IO) {
            require(assetIds.isNotEmpty()) { "至少需要一个素材才能创建草稿" }
            val assets = database.assets().getByIds(assetIds).associateBy(AssetEntity::id)
            val orderedAssets = assetIds.map { id ->
                checkNotNull(assets[id]) { "素材不存在或已被删除" }
            }
            val now = System.currentTimeMillis()
            val projectId = UUID.randomUUID().toString()
            val firstVisual = orderedAssets.firstOrNull {
                it.kind == AssetKind.Video.name || it.kind == AssetKind.Image.name
            }
            val defaultName = firstVisual?.displayName
                ?.substringBeforeLast('.')
                ?.ifBlank { "新草稿" }
                ?: "新草稿"
            val project = ProjectEntity(
                id = projectId,
                name = requestedName?.trim()?.takeIf(String::isNotEmpty) ?: defaultName,
                canvasWidth = 0,
                canvasHeight = 0,
                frameRate = 30,
                createdAtMs = now,
                updatedAtMs = now,
            )
            val visualAssets = orderedAssets.filter {
                it.kind == AssetKind.Video.name || it.kind == AssetKind.Image.name
            }
            val audioAssets = orderedAssets.filter { it.kind == AssetKind.Audio.name }
            require(visualAssets.isNotEmpty()) { "草稿至少需要一个视频或图片素材" }
            val clips = visualAssets.mapIndexed { index, asset ->
                createClip(projectId, asset, index, TrackType.Main)
            } + audioAssets.mapIndexed { index, asset ->
                createClip(projectId, asset, index, TrackType.Audio)
            }
            database.withTransaction {
                database.projects().upsert(project)
                database.timeline().upsertClips(clips)
            }
            projectId
        }

    suspend fun addAssets(projectId: String, assetIds: List<String>) = withContext(Dispatchers.IO) {
        if (assetIds.isEmpty()) return@withContext
        database.withTransaction {
            val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
            val existing = database.timeline().clips(projectId)
            val assets = database.assets().getByIds(assetIds).associateBy(AssetEntity::id)
            var audioIndex = existing.count { it.trackType == TrackType.Audio }
            val visualAdditions = mutableListOf<ClipEntity>()
            val audioAdditions = mutableListOf<ClipEntity>()
            assetIds.forEach { id ->
                val asset = checkNotNull(assets[id]) { "素材不存在或已被删除" }
                when (asset.kind) {
                    AssetKind.Audio.name -> audioAdditions += createClip(
                        projectId,
                        asset,
                        audioIndex++,
                        TrackType.Audio,
                    )
                    AssetKind.Video.name, AssetKind.Image.name -> visualAdditions += createClip(
                        projectId,
                        asset,
                        0,
                        TrackType.Main,
                    )
                    else -> error("该素材不能直接加入时间线：${asset.displayName}")
                }
            }
            if (visualAdditions.isNotEmpty()) {
                val mainClips = existing.filter { it.trackType == TrackType.Main }.toMutableList()
                val outroIndex = mainClips.indexOfFirst { it.role == ClipRole.Outro.name }
                    .let { if (it < 0) mainClips.size else it }
                mainClips.addAll(outroIndex, visualAdditions)
                database.timeline().clearTrack(projectId, TrackType.Main)
                database.timeline().upsertClips(
                    mainClips.mapIndexed { index, clip -> clip.copy(sortOrder = index) },
                )
                val addedDurationMs = visualAdditions.sumOf(ClipEntity::durationMs)
                database.timeline().overlays(projectId)
                    .filter { overlay ->
                        mainClips.firstOrNull { it.id == overlay.anchorClipId }
                            ?.role == ClipRole.Outro.name
                    }
                    .forEach { overlay ->
                        database.timeline().upsertOverlay(
                            overlay.copy(startMs = overlay.startMs + addedDurationMs),
                        )
                    }
            }
            if (audioAdditions.isNotEmpty()) database.timeline().upsertClips(audioAdditions)
            database.projects().update(project.copy(updatedAtMs = System.currentTimeMillis()))
        }
    }

    suspend fun setTitleCard(
        projectId: String,
        role: ClipRole,
        title: String,
        animation: OverlayAnimation,
        durationMs: Long,
    ) = withContext(Dispatchers.IO) {
        require(role == ClipRole.Intro || role == ClipRole.Outro) { "只能设置开场或结尾" }
        val normalizedTitle = title.trim()
        require(normalizedTitle.isNotEmpty()) { "标题不能为空" }
        EditorRules.validateTitleCardDuration(durationMs)
        require(animation != OverlayAnimation.None) { "请选择动画模板" }

        val snapshot = loadProjectInternal(projectId)
        val prepared = createTitleCardAsset(snapshot, role, animation)
        try {
            database.withTransaction {
                val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
                val mainClips = database.timeline().clips(projectId)
                    .filter { it.trackType == TrackType.Main }
                val previous = mainClips.firstOrNull { it.role == role.name }
                val remaining = mainClips.filterNot { it.id == previous?.id }.toMutableList()
                val existingOverlays = database.timeline().overlays(projectId)
                val retainedOverlays = existingOverlays.filterNot { it.anchorClipId == previous?.id }
                val introDelta = if (role == ClipRole.Intro) {
                    durationMs - (previous?.durationMs ?: 0L)
                } else {
                    0L
                }
                val shiftedOverlays = retainedOverlays.map { overlay ->
                    if (introDelta == 0L) overlay else overlay.copy(
                        startMs = (overlay.startMs + introDelta).coerceAtLeast(0L),
                    )
                }

                val cardClip = createClip(
                    projectId = projectId,
                    asset = prepared.asset,
                    sortOrder = 0,
                    trackType = TrackType.Main,
                ).copy(
                    durationMs = durationMs,
                    role = role.name,
                )
                if (role == ClipRole.Intro) remaining.add(0, cardClip) else remaining.add(cardClip)
                val cardStartMs = if (role == ClipRole.Intro) {
                    0L
                } else {
                    remaining.dropLast(1).sumOf(ClipEntity::durationMs)
                }
                val titleOverlay = OverlayEntity(
                    id = UUID.randomUUID().toString(),
                    projectId = projectId,
                    kind = OverlayKind.Text.name,
                    content = normalizedTitle,
                    startMs = cardStartMs,
                    durationMs = durationMs,
                    zIndex = (shiftedOverlays.maxOfOrNull(OverlayEntity::zIndex) ?: -1) + 1,
                    anchorClipId = cardClip.id,
                    animation = animation.name,
                )

                database.assets().insert(prepared.asset)
                database.timeline().clearTrack(projectId, TrackType.Main)
                database.timeline().upsertClips(
                    remaining.mapIndexed { index, clip -> clip.copy(sortOrder = index) },
                )
                existingOverlays.forEach { database.timeline().deleteOverlay(it) }
                shiftedOverlays.forEach { database.timeline().upsertOverlay(it) }
                database.timeline().upsertOverlay(titleOverlay)
                touch(project)
            }
        } catch (error: Exception) {
            prepared.file.delete()
            throw error
        }
    }

    suspend fun updateTrim(clipId: String, projectId: String, startMs: Long, durationMs: Long) =
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val snapshot = loadProjectInternal(projectId)
                val timelineClip = checkNotNull(
                    (snapshot.clips + snapshot.audioClips).firstOrNull { it.entity.id == clipId },
                ) {
                    "片段不存在或已被删除"
                }
                EditorRules.validateTrim(
                    timelineClip.asset.kind,
                    timelineClip.asset.durationMs,
                    startMs,
                    durationMs,
                )
                database.timeline().upsertClip(
                    timelineClip.entity.copy(sourceStartMs = startMs, durationMs = durationMs),
                )
                if (
                    timelineClip.entity.trackType == TrackType.Main &&
                    timelineClip.entity.role == ClipRole.Content.name
                ) {
                    val durationDeltaMs = durationMs - timelineClip.entity.durationMs
                    if (durationDeltaMs != 0L) {
                        snapshot.overlays.filter { overlay ->
                            snapshot.clips.firstOrNull { it.entity.id == overlay.anchorClipId }
                                ?.entity?.role == ClipRole.Outro.name
                        }.forEach { overlay ->
                            database.timeline().upsertOverlay(
                                overlay.copy(startMs = overlay.startMs + durationDeltaMs),
                            )
                        }
                    }
                }
                touch(snapshot.project)
            }
        }

    suspend fun moveClip(projectId: String, clipId: String, offset: Int) = withContext(Dispatchers.IO) {
        require(offset == -1 || offset == 1) { "片段每次只能移动一个位置" }
        database.withTransaction {
            val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
            val allClips = database.timeline().clips(projectId)
            val target = checkNotNull(allClips.firstOrNull { it.id == clipId }) {
                "片段不存在或已被删除"
            }
            if (target.trackType == TrackType.Main) {
                require(target.role == ClipRole.Content.name) { "开场和结尾固定在时间线两端" }
            }
            val clips = allClips.filter { it.trackType == target.trackType }
            val from = clips.indexOfFirst { it.id == clipId }
            require(from >= 0) { "片段不存在或已被删除" }
            val destination = from + offset
            if (target.trackType == TrackType.Main && destination in clips.indices) {
                require(clips[destination].role == ClipRole.Content.name) {
                    "正片不能移动到开场之前或结尾之后"
                }
            }
            val reordered = EditorRules.moved(clips, from, offset)
            if (reordered === clips || reordered == clips) return@withTransaction
            database.timeline().clearTrack(projectId, target.trackType)
            database.timeline().upsertClips(
                reordered.mapIndexed { index, clip -> clip.copy(sortOrder = index) },
            )
            touch(project)
        }
    }

    suspend fun removeClip(projectId: String, clipId: String) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
            val allClips = database.timeline().clips(projectId)
            val target = checkNotNull(allClips.firstOrNull { it.id == clipId }) {
                "片段不存在或已被删除"
            }
            val clips = allClips.filter { it.trackType == target.trackType }.toMutableList()
            val removed = clips.removeAll { it.id == clipId }
            check(removed) { "片段不存在或已被删除" }
            if (target.trackType == TrackType.Main) {
                require(clips.any { it.role == ClipRole.Content.name }) {
                    "草稿至少需要保留一个正片画面"
                }
            }
            val overlays = database.timeline().overlays(projectId)
            val remainingById = clips.associateBy(ClipEntity::id)
            val retainedOverlays = overlays.filterNot { it.anchorClipId == clipId }.map { overlay ->
                when {
                    target.role == ClipRole.Intro.name -> overlay.copy(
                        startMs = (overlay.startMs - target.durationMs).coerceAtLeast(0L),
                    )
                    target.role == ClipRole.Content.name &&
                        remainingById[overlay.anchorClipId]?.role == ClipRole.Outro.name -> overlay.copy(
                        startMs = (overlay.startMs - target.durationMs).coerceAtLeast(0L),
                    )
                    else -> overlay
                }
            }
            database.timeline().clearTrack(projectId, target.trackType)
            database.timeline().upsertClips(
                clips.mapIndexed { index, clip -> clip.copy(sortOrder = index) },
            )
            if (
                retainedOverlays.size != overlays.size ||
                target.role == ClipRole.Intro.name ||
                target.role == ClipRole.Content.name
            ) {
                overlays.forEach { database.timeline().deleteOverlay(it) }
                retainedOverlays.forEach { database.timeline().upsertOverlay(it) }
            }
            touch(project)
        }
    }

    suspend fun addTextOverlay(projectId: String, text: String, startMs: Long, durationMs: Long) =
        withContext(Dispatchers.IO) {
            val value = text.trim()
            require(value.isNotEmpty()) { "文字内容不能为空" }
            database.withTransaction {
                val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
                val projectDurationMs = database.timeline().clips(projectId)
                    .filter { it.trackType == TrackType.Main }
                    .sumOf(ClipEntity::durationMs)
                EditorRules.validateOverlayRange(projectDurationMs, startMs, durationMs)
                val overlays = database.timeline().overlays(projectId)
                database.timeline().upsertOverlay(
                    OverlayEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = projectId,
                        kind = OverlayKind.Text.name,
                        content = value,
                        startMs = startMs,
                        durationMs = durationMs,
                        zIndex = overlays.size,
                    ),
                )
                touch(project)
            }
        }

    suspend fun insertStillFrame(
        projectId: String,
        clipId: String,
        atEnd: Boolean,
        durationMs: Long = 1_000,
    ) = withContext(Dispatchers.IO) {
        require(durationMs > 0) { "静止帧时长必须大于 0" }
        val snapshot = loadProjectInternal(projectId)
        val sourceClip = checkNotNull(snapshot.clips.firstOrNull { it.entity.id == clipId }) {
            "片段不存在或已被删除"
        }
        require(sourceClip.asset.kind == AssetKind.Video.name) { "只有视频片段可以提取静止帧" }
        val frameTimeMs = if (atEnd) {
            sourceClip.entity.sourceStartMs + sourceClip.entity.durationMs - 1
        } else {
            sourceClip.entity.sourceStartMs
        }.coerceAtLeast(0)
        val directory = File(context.filesDir, "assets").apply { mkdirs() }
        check(directory.isDirectory) { "无法创建素材目录" }
        val assetId = UUID.randomUUID().toString()
        val file = File(directory, "$assetId.jpg")
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(sourceClip.asset.uri))
            val bitmap = checkNotNull(
                retriever.getFrameAtTime(frameTimeMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST),
            ) { "无法从视频提取静止帧" }
            try {
                file.outputStream().buffered().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output)) { "无法编码静止帧" }
                }
            } finally {
                bitmap.recycle()
            }
        } catch (error: Exception) {
            file.delete()
            throw error
        } finally {
            retriever.release()
        }
        check(file.length() > 0) { "生成的静止帧为空" }
        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file)
        val asset = try {
            readMetadata(
                uri = uri,
                requestedName = "${sourceClip.asset.displayName.substringBeforeLast('.')}_${if (atEnd) "尾帧" else "首帧"}.jpg",
                requestedMime = "image/jpeg",
                knownId = assetId,
                knownKind = AssetKind.Image,
                knownSize = file.length(),
            ).copy(source = AssetSource.DerivedFrame.name)
        } catch (error: Exception) {
            file.delete()
            throw error
        }
        try {
            database.withTransaction {
                database.assets().insert(asset)
                val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
                val clips = database.timeline().clips(projectId)
                    .filter { it.trackType == TrackType.Main }
                    .toMutableList()
                val sourceIndex = clips.indexOfFirst { it.id == clipId }
                check(sourceIndex >= 0) { "片段不存在或已被删除" }
                val targetIndex = if (atEnd) sourceIndex + 1 else sourceIndex
                clips.add(
                    targetIndex,
                    createClip(projectId, asset, targetIndex, TrackType.Main)
                        .copy(durationMs = durationMs),
                )
                database.timeline().clearTrack(projectId, TrackType.Main)
                database.timeline().upsertClips(
                    clips.mapIndexed { index, clip -> clip.copy(sortOrder = index) },
                )
                database.timeline().overlays(projectId)
                    .filter { overlay ->
                        clips.firstOrNull { it.id == overlay.anchorClipId }
                            ?.role == ClipRole.Outro.name
                    }
                    .forEach { overlay ->
                        database.timeline().upsertOverlay(
                            overlay.copy(startMs = overlay.startMs + durationMs),
                        )
                    }
                touch(project)
            }
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    suspend fun addImageOverlay(projectId: String, assetId: String, startMs: Long, durationMs: Long) =
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
                val projectDurationMs = database.timeline().clips(projectId)
                    .filter { it.trackType == TrackType.Main }
                    .sumOf(ClipEntity::durationMs)
                EditorRules.validateOverlayRange(projectDurationMs, startMs, durationMs)
                val asset = checkNotNull(database.assets().getByIds(listOf(assetId)).singleOrNull()) {
                    "图片素材不存在"
                }
                require(asset.kind == AssetKind.Image.name) { "覆盖层必须使用图片素材" }
                val overlays = database.timeline().overlays(projectId)
                database.timeline().upsertOverlay(
                    OverlayEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = projectId,
                        kind = OverlayKind.Image.name,
                        content = asset.id,
                        startMs = startMs,
                        durationMs = durationMs,
                        zIndex = overlays.size,
                    ),
                )
                touch(project)
            }
        }

    suspend fun removeOverlay(projectId: String, overlayId: String) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
            val overlay = checkNotNull(database.timeline().overlays(projectId).firstOrNull { it.id == overlayId }) {
                "覆盖层不存在或已被删除"
            }
            database.timeline().deleteOverlay(overlay)
            touch(project)
        }
    }

    suspend fun deleteProject(projectId: String) = withContext(Dispatchers.IO) {
        val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
        database.projects().delete(project)
    }

    suspend fun replaceTimeline(snapshot: ProjectSnapshot) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val current = checkNotNull(database.projects().get(snapshot.project.id)) { "草稿不存在或已被删除" }
            database.timeline().clearClips(snapshot.project.id)
            database.timeline().clearOverlays(snapshot.project.id)
            database.timeline().upsertClips(
                snapshot.clips.mapIndexed { index, clip ->
                    clip.entity.copy(trackType = TrackType.Main, sortOrder = index)
                } + snapshot.audioClips.mapIndexed { index, clip ->
                    clip.entity.copy(trackType = TrackType.Audio, sortOrder = index)
                },
            )
            for (overlay in snapshot.overlays) {
                database.timeline().upsertOverlay(overlay)
            }
            touch(current)
        }
    }

    fun jobs(): JobDao = database.jobs()

    private fun createTitleCardAsset(
        snapshot: ProjectSnapshot,
        role: ClipRole,
        animation: OverlayAnimation,
    ): PreparedTitleCard {
        val firstContent = snapshot.clips.firstOrNull { it.entity.role == ClipRole.Content.name }
        val landscape = firstContent?.asset?.let { it.width > it.height } == true
        val square = firstContent?.asset?.let { it.width > 0 && it.width == it.height } == true
        val (width, height) = when {
            square -> 1_080 to 1_080
            landscape -> 1_280 to 720
            else -> 720 to 1_280
        }
        val assetId = UUID.randomUUID().toString()
        val directory = File(context.filesDir, "assets").apply { mkdirs() }
        check(directory.isDirectory) { "无法创建素材目录" }
        val file = File(directory, "$assetId.png")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val colors = when (animation) {
                OverlayAnimation.Fade -> intArrayOf(0xFF080B14.toInt(), 0xFF182238.toInt())
                OverlayAnimation.Zoom -> intArrayOf(0xFF10172A.toInt(), 0xFF3457D5.toInt())
                OverlayAnimation.SlideUp -> intArrayOf(0xFF12231E.toInt(), 0xFF1E6654.toInt())
                OverlayAnimation.None -> error("无效的动画模板")
            }
            val gradient = LinearGradient(
                0f,
                0f,
                width.toFloat(),
                height.toFloat(),
                colors,
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply {
                shader = gradient
            })
            val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x33FFFFFF
            }
            val radius = minOf(width, height) * 0.32f
            canvas.drawCircle(width * 0.86f, height * 0.14f, radius, accent)
            canvas.drawCircle(width * 0.08f, height * 0.92f, radius * 0.65f, accent)
            file.outputStream().buffered().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "无法生成动画背景" }
            }
        } catch (error: Exception) {
            file.delete()
            throw error
        } finally {
            bitmap.recycle()
        }
        check(file.length() > 0) { "生成的动画背景为空" }
        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file)
        val label = if (role == ClipRole.Intro) "开场" else "结尾"
        return PreparedTitleCard(
            asset = AssetEntity(
                id = assetId,
                uri = uri.toString(),
                displayName = "${label}_${animation.name}.png",
                mimeType = "image/png",
                kind = AssetKind.Image.name,
                durationMs = 0,
                width = width,
                height = height,
                sizeBytes = file.length(),
                source = AssetSource.GeneratedTitleCard.name,
                createdAtMs = System.currentTimeMillis(),
            ),
            file = file,
        )
    }

    private fun prepareImportedAsset(sourceUri: Uri): PreparedImport {
        val metadata = queryNameAndMime(sourceUri, null, null)
        val kind = kindFromMime(metadata.second)
        val extension = extensionFor(metadata.second, metadata.first)
        val targetDirectory = File(context.filesDir, "assets").apply { mkdirs() }
        check(targetDirectory.isDirectory) { "无法创建素材目录" }
        val id = UUID.randomUUID().toString()
        val partial = File(targetDirectory, "$id.$extension.part")
        val target = File(targetDirectory, "$id.$extension")
        return try {
            val input = checkNotNull(context.contentResolver.openInputStream(sourceUri)) {
                "无法打开所选素材"
            }
            input.use { source -> partial.outputStream().buffered().use(source::copyTo) }
            check(partial.length() > 0) { "所选素材为空文件" }
            check(partial.renameTo(target)) { "无法完成素材导入" }
            val localUri = FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.files",
                target,
            )
            val asset = readMetadata(
                uri = localUri,
                requestedName = metadata.first,
                requestedMime = metadata.second,
                knownId = id,
                knownKind = kind,
                knownSize = target.length(),
            ).copy(source = AssetSource.Imported.name)
            PreparedImport(
                imported = ImportedAsset(asset, copiedIntoAppStorage = true),
                file = target,
            )
        } catch (error: Exception) {
            partial.delete()
            target.delete()
            throw error
        }
    }

    private fun readMetadata(
        uri: Uri,
        requestedName: String?,
        requestedMime: String?,
        knownId: String = UUID.randomUUID().toString(),
        knownKind: AssetKind? = null,
        knownSize: Long? = null,
    ): AssetEntity {
        val (name, mime) = queryNameAndMime(uri, requestedName, requestedMime)
        val kind = knownKind ?: kindFromMime(mime)
        var durationMs = 0L
        var width = 0
        var height = 0
        if (kind == AssetKind.Image) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val input = checkNotNull(context.contentResolver.openInputStream(uri)) {
                "无法打开图片素材"
            }
            input.use { BitmapFactory.decodeStream(it, null, options) }
            width = options.outWidth.coerceAtLeast(0)
            height = options.outHeight.coerceAtLeast(0)
            require(width > 0 && height > 0) { "无法读取图片尺寸" }
        } else if (kind != AssetKind.Subtitle && kind != AssetKind.Document) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.coerceAtLeast(0) ?: 0
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull()?.coerceAtLeast(0) ?: width
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull()?.coerceAtLeast(0) ?: height
            } finally {
                retriever.release()
            }
        }
        val size = knownSize ?: querySize(uri)
        if (kind == AssetKind.Video || kind == AssetKind.Audio) {
            require(durationMs > 0) { "无法读取素材时长" }
        }
        return AssetEntity(
            id = knownId,
            uri = uri.toString(),
            displayName = name,
            mimeType = mime,
            kind = kind.name,
            durationMs = durationMs,
            width = width,
            height = height,
            sizeBytes = size,
            source = AssetSource.Imported.name,
            createdAtMs = System.currentTimeMillis(),
        )
    }

    private fun queryNameAndMime(
        uri: Uri,
        requestedName: String?,
        requestedMime: String?,
    ): Pair<String, String> {
        var displayName = requestedName?.trim().orEmpty()
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst() && displayName.isEmpty()) {
                displayName = cursor.getString(0).orEmpty()
            }
        }
        val mime = requestedMime?.takeIf(String::isNotBlank)
            ?: context.contentResolver.getType(uri)
            ?: mimeFromName(displayName)
        val kind = kindFromMime(mime)
        if (displayName.isEmpty()) {
            displayName = "素材_${System.currentTimeMillis()}.${extensionFor(mime, "")}"
        }
        require(kind.name.isNotEmpty())
        return displayName to mime
    }

    private fun querySize(uri: Uri): Long {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getLong(0).coerceAtLeast(0)
        }
        return 0
    }

    private fun createClip(
        projectId: String,
        asset: AssetEntity,
        sortOrder: Int,
        trackType: String,
    ): ClipEntity {
        val duration = if (asset.kind == AssetKind.Image.name) DEFAULT_IMAGE_DURATION_MS else asset.durationMs
        require(duration > 0) { "素材时长不可用，无法加入草稿" }
        return ClipEntity(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            assetId = asset.id,
            trackType = trackType,
            sortOrder = sortOrder,
            sourceStartMs = 0,
            durationMs = duration,
            volume = 1f,
        )
    }

    private suspend fun loadProjectInternal(projectId: String): ProjectSnapshot {
        val project = checkNotNull(database.projects().get(projectId)) { "草稿不存在或已被删除" }
        val allClips = database.timeline().clips(projectId)
        val clips = allClips.filter { it.trackType == TrackType.Main }
        val audioClips = allClips.filter { it.trackType == TrackType.Audio }
        val overlays = database.timeline().overlays(projectId)
        val overlayAssetIds = overlays
            .filter { it.kind == OverlayKind.Image.name }
            .map(OverlayEntity::content)
        val assets = database.assets().getByIds(
            (allClips.map(ClipEntity::assetId) + overlayAssetIds).distinct(),
        )
            .associateBy(AssetEntity::id)
        return ProjectSnapshot(
            project,
            clips.map { TimelineClip(it, checkNotNull(assets[it.assetId]) { "片段素材不存在" }) },
            audioClips.map { TimelineClip(it, checkNotNull(assets[it.assetId]) { "音频素材不存在" }) },
            overlays,
            assets,
        )
    }

    private suspend fun touch(project: ProjectEntity) {
        database.projects().update(project.copy(updatedAtMs = System.currentTimeMillis()))
    }

    private fun kindFromMime(mime: String): AssetKind = when {
        mime.startsWith("video/") -> AssetKind.Video
        mime.startsWith("image/") -> AssetKind.Image
        mime.startsWith("audio/") -> AssetKind.Audio
        mime == "application/x-subrip" -> AssetKind.Subtitle
        mime == "application/json" -> AssetKind.Document
        else -> error("不支持的素材格式：$mime")
    }

    private fun extensionFor(mime: String, displayName: String): String {
        val existing = displayName.substringAfterLast('.', "").lowercase()
        if (existing.matches(Regex("[a-z0-9]{1,5}"))) return existing
        return when (mime) {
            "video/mp4" -> "mp4"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/aac" -> "aac"
            "application/json" -> "json"
            "application/x-subrip" -> "srt"
            else -> when {
                mime.startsWith("video/") -> "mp4"
                mime.startsWith("image/") -> "jpg"
                mime.startsWith("audio/") -> "m4a"
                else -> "bin"
            }
        }
    }

    private fun mimeFromName(displayName: String): String = when (
        displayName.substringAfterLast('.', "").lowercase()
    ) {
        "mp4", "m4v" -> "video/mp4"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "wav" -> "audio/wav"
        "json" -> "application/json"
        "srt" -> "application/x-subrip"
        else -> "application/octet-stream"
    }

    companion object {
        private const val DEFAULT_IMAGE_DURATION_MS = 3_000L
    }

    private data class PreparedImport(
        val imported: ImportedAsset,
        val file: File,
    )

    private data class PreparedTitleCard(
        val asset: AssetEntity,
        val file: File,
    )
}
