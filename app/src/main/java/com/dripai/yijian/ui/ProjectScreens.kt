package com.dripai.yijian.ui

import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dripai.yijian.editor.data.AssetEntity
import com.dripai.yijian.editor.data.AssetKind
import com.dripai.yijian.editor.data.ClipRole
import com.dripai.yijian.editor.data.OverlayAnimation
import com.dripai.yijian.editor.data.OverlayEntity
import com.dripai.yijian.editor.data.OverlayKind
import com.dripai.yijian.editor.data.ProjectListItem
import com.dripai.yijian.editor.data.ProjectRepository
import com.dripai.yijian.editor.data.ProjectSnapshot
import com.dripai.yijian.editor.data.TimelineClip
import com.dripai.yijian.editor.media.ExportCoordinator
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun ProjectsScreen(
    padding: PaddingValues,
    repository: ProjectRepository,
    onOpenProject: (String) -> Unit,
) {
    var projects by remember { mutableStateOf(emptyList<ProjectListItem>()) }
    var assets by remember { mutableStateOf(emptyList<AssetEntity>()) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var reloadVersion by remember { mutableIntStateOf(0) }
    var deleteTarget by remember { mutableStateOf<ProjectListItem?>(null) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val imported = repository.importAssets(uris)
                val projectId = repository.createProject(imported.map { it.asset.id })
                onOpenProject(projectId)
            } catch (error: Exception) {
                message = error.message ?: "无法导入素材"
            }
        }
    }

    LaunchedEffect(reloadVersion) {
        loading = true
        try {
            projects = repository.listProjects()
            assets = repository.listAssets()
        } catch (error: Exception) {
            message = error.message ?: "无法读取草稿和素材库"
        } finally {
            loading = false
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("草稿与素材", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Button(
                    onClick = {
                        picker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                        )
                    },
                ) { Text("导入并新建") }
            }
        }
        message?.let { text ->
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { message = null }) { Text("关闭") }
                    }
                }
            }
        }
        if (loading) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(36.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
            }
        } else {
            item { Text("草稿", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            if (projects.isEmpty()) {
                item { Text("还没有草稿。导入图片或视频即可创建。") }
            } else {
                items(projects, key = { it.id }) { project ->
                    Card(onClick = { onOpenProject(project.id) }, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${project.clipCount} 个片段 · ${formatProjectTime(project.updatedAtMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { deleteTarget = project }) { Text("删除") }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                HorizontalDivider()
                Spacer(Modifier.height(4.dp))
                Text("素材库", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (assets.isEmpty()) {
                item { Text("素材库为空。录屏、拍照、摄像或导入后会显示在这里。") }
            } else {
                items(assets.take(50), key = { it.id }) { asset ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AssetThumbnail(asset)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(asset.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${assetKindLabel(asset.kind)} · ${formatShortDuration(asset.durationMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        try {
                                            onOpenProject(repository.createProject(listOf(asset.id)))
                                        } catch (error: Exception) {
                                            message = error.message ?: "无法创建草稿"
                                        }
                                    }
                                },
                                enabled = asset.kind == AssetKind.Video.name ||
                                    asset.kind == AssetKind.Image.name,
                            ) { Text("新建草稿") }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除草稿？") },
            text = { Text("只删除编辑参数，不会删除原始素材。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            try {
                                repository.deleteProject(target.id)
                                reloadVersion++
                            } catch (error: Exception) {
                                message = error.message ?: "无法删除草稿"
                            }
                        }
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
fun EditorScreen(
    projectId: String,
    repository: ProjectRepository,
    exporter: ExportCoordinator,
    onBack: () -> Unit,
) {
    var snapshot by remember(projectId) { mutableStateOf<ProjectSnapshot?>(null) }
    var loading by remember(projectId) { mutableStateOf(true) }
    var reloadVersion by remember(projectId) { mutableIntStateOf(0) }
    var error by remember(projectId) { mutableStateOf<String?>(null) }
    var trimTarget by remember { mutableStateOf<TimelineClip?>(null) }
    var addTextDialog by remember { mutableStateOf(false) }
    var addContentDialog by remember { mutableStateOf(false) }
    var titleCardRole by remember { mutableStateOf<ClipRole?>(null) }
    var mutating by remember(projectId) { mutableStateOf(false) }
    val undoStack = remember(projectId) { mutableStateListOf<ProjectSnapshot>() }
    val redoStack = remember(projectId) { mutableStateListOf<ProjectSnapshot>() }
    val exportState by exporter.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    fun mutate(action: suspend () -> Unit) {
        if (mutating || exportState.running) return
        val before = snapshot ?: return
        mutating = true
        scope.launch {
            try {
                action()
                undoStack += before
                redoStack.clear()
                reloadVersion++
            } catch (exception: Exception) {
                error = exception.message ?: "编辑操作失败"
            } finally {
                mutating = false
            }
        }
    }

    fun restore(target: ProjectSnapshot, onSuccess: () -> Unit) {
        if (mutating || exportState.running) return
        mutating = true
        scope.launch {
            try {
                repository.replaceTimeline(target)
                onSuccess()
                reloadVersion++
            } catch (exception: Exception) {
                error = exception.message ?: "无法恢复时间线"
            } finally {
                mutating = false
            }
        }
    }

    val addMediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        mutate {
            val imported = repository.importAssets(uris)
            repository.addAssets(projectId, imported.map { it.asset.id })
        }
    }
    val imageOverlayPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val current = snapshot ?: return@rememberLauncherForActivityResult
        mutate {
            val imported = repository.importAssets(listOf(uri)).single().asset
            repository.addImageOverlay(
                projectId = projectId,
                assetId = imported.id,
                startMs = 0,
                durationMs = current.durationMs,
            )
        }
    }
    val addAudioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        mutate {
            val imported = repository.importAssets(listOf(uri)).single().asset
            repository.addAssets(projectId, listOf(imported.id))
        }
    }

    LaunchedEffect(projectId, reloadVersion) {
        loading = true
        try {
            snapshot = repository.loadProject(projectId)
            error = null
        } catch (exception: Exception) {
            error = exception.message ?: "无法读取草稿"
        } finally {
            loading = false
        }
    }
    BackHandler(onBack = onBack)

    if (loading || snapshot == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (error == null) CircularProgressIndicator() else Text(checkNotNull(error))
        }
        return
    }
    val current = checkNotNull(snapshot)
    val editorEnabled = !mutating && !exportState.running
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                current.project.name,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(
                onClick = {
                    val target = undoStack.lastOrNull() ?: return@TextButton
                    restore(target) {
                        undoStack.removeAt(undoStack.lastIndex)
                        redoStack += current
                    }
                },
                enabled = undoStack.isNotEmpty() && editorEnabled,
            ) { Text("撤销") }
            TextButton(
                onClick = {
                    val target = redoStack.lastOrNull() ?: return@TextButton
                    restore(target) {
                        redoStack.removeAt(redoStack.lastIndex)
                        undoStack += current
                    }
                },
                enabled = redoStack.isNotEmpty() && editorEnabled,
            ) { Text("重做") }
        }
        CompositionPreview(
            snapshot = current,
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp),
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            error?.let { text ->
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(text, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { error = null }) { Text("关闭") }
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = { addContentDialog = true },
                    enabled = editorEnabled,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("＋ 添加内容") }
            }
            item { Text("时间线 · ${formatShortDuration(current.durationMs)}", fontWeight = FontWeight.SemiBold) }
            items(current.clips, key = { it.entity.id }) { clip ->
                val clipIndex = current.clips.indexOfFirst { it.entity.id == clip.entity.id }
                val previousIsContent = current.clips.getOrNull(clipIndex - 1)
                    ?.entity?.role == ClipRole.Content.name
                val nextIsContent = current.clips.getOrNull(clipIndex + 1)
                    ?.entity?.role == ClipRole.Content.name
                ClipCard(
                    clip = clip,
                    enabled = editorEnabled,
                    canMoveUp = clip.entity.role == ClipRole.Content.name && previousIsContent,
                    canMoveDown = clip.entity.role == ClipRole.Content.name && nextIsContent,
                    onMoveUp = { mutate { repository.moveClip(projectId, clip.entity.id, -1) } },
                    onMoveDown = { mutate { repository.moveClip(projectId, clip.entity.id, 1) } },
                    onTrim = { trimTarget = clip },
                    onStillStart = {
                        mutate { repository.insertStillFrame(projectId, clip.entity.id, atEnd = false) }
                    },
                    onStillEnd = {
                        mutate { repository.insertStillFrame(projectId, clip.entity.id, atEnd = true) }
                    },
                    onDelete = { mutate { repository.removeClip(projectId, clip.entity.id) } },
                )
            }
            if (current.audioClips.isNotEmpty()) {
                item { Text("背景音乐", fontWeight = FontWeight.SemiBold) }
                items(current.audioClips, key = { it.entity.id }) { clip ->
                    ClipCard(
                        clip = clip,
                        enabled = editorEnabled,
                        canMoveUp = clip.entity.sortOrder > 0,
                        canMoveDown = clip.entity.sortOrder < current.audioClips.lastIndex,
                        onMoveUp = { mutate { repository.moveClip(projectId, clip.entity.id, -1) } },
                        onMoveDown = { mutate { repository.moveClip(projectId, clip.entity.id, 1) } },
                        onTrim = { trimTarget = clip },
                        onStillStart = { },
                        onStillEnd = { },
                        onDelete = { mutate { repository.removeClip(projectId, clip.entity.id) } },
                    )
                }
            }
            if (current.overlays.isNotEmpty()) {
                item { Text("覆盖层", fontWeight = FontWeight.SemiBold) }
                items(current.overlays, key = OverlayEntity::id) { overlay ->
                    val anchoredRole = current.clips.firstOrNull {
                        it.entity.id == overlay.anchorClipId
                    }?.entity?.role?.let { value ->
                        ClipRole.entries.firstOrNull { it.name == value }
                    }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (anchoredRole == ClipRole.Intro) {
                                    "开场标题：${overlay.content}"
                                } else if (anchoredRole == ClipRole.Outro) {
                                    "结尾标题：${overlay.content}"
                                } else if (overlay.kind == OverlayKind.Text.name) {
                                    "文字：${overlay.content}"
                                } else {
                                    "图片覆盖 · ${formatShortDuration(overlay.durationMs)}"
                                },
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(
                                onClick = {
                                    if (anchoredRole == ClipRole.Intro || anchoredRole == ClipRole.Outro) {
                                        titleCardRole = anchoredRole
                                    } else {
                                        mutate { repository.removeOverlay(projectId, overlay.id) }
                                    }
                                },
                                enabled = editorEnabled,
                            ) { Text(if (anchoredRole == null) "移除" else "编辑") }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                if (exportState.running && exportState.projectId == projectId) {
                    Text("${exportState.message} · ${exportState.progress}%")
                    Button(
                        onClick = exporter::cancel,
                        enabled = exportState.cancellable,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("取消导出") }
                } else {
                    exportState.message.takeIf(String::isNotBlank)?.let { Text(it) }
                    Button(
                        onClick = { runCatching { exporter.start(projectId) }.onFailure { error = it.message } },
                        enabled = !mutating && !exportState.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("导出 H.264 / AAC MP4") }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    trimTarget?.let { clip ->
        TrimDialog(
            clip = clip,
            onDismiss = { trimTarget = null },
            onConfirm = { startMs, durationMs ->
                trimTarget = null
                mutate { repository.updateTrim(clip.entity.id, projectId, startMs, durationMs) }
            },
        )
    }
    if (addTextDialog) {
        TextOverlayDialog(
            projectDurationMs = current.durationMs,
            onDismiss = { addTextDialog = false },
            onConfirm = { text, startMs, durationMs ->
                addTextDialog = false
                mutate { repository.addTextOverlay(projectId, text, startMs, durationMs) }
            },
        )
    }
    if (addContentDialog) {
        AddContentDialog(
            hasIntro = current.clips.any { it.entity.role == ClipRole.Intro.name },
            hasOutro = current.clips.any { it.entity.role == ClipRole.Outro.name },
            onDismiss = { addContentDialog = false },
            onSelect = { action ->
                addContentDialog = false
                when (action) {
                    AddContentAction.Media -> addMediaPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                    )
                    AddContentAction.Text -> addTextDialog = true
                    AddContentAction.ImageOverlay -> imageOverlayPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                    AddContentAction.Audio -> addAudioPicker.launch(arrayOf("audio/*"))
                    AddContentAction.Intro -> titleCardRole = ClipRole.Intro
                    AddContentAction.Outro -> titleCardRole = ClipRole.Outro
                }
            },
        )
    }
    titleCardRole?.let { role ->
        val existingClip = current.clips.firstOrNull { it.entity.role == role.name }
        val existingOverlay = current.overlays.firstOrNull {
            it.anchorClipId == existingClip?.entity?.id
        }
        TitleCardDialog(
            role = role,
            initialTitle = existingOverlay?.content,
            initialDurationMs = existingClip?.entity?.durationMs,
            initialAnimation = existingOverlay?.animation?.let { value ->
                OverlayAnimation.entries.firstOrNull { it.name == value }
            },
            projectName = current.project.name,
            onDismiss = { titleCardRole = null },
            onConfirm = { title, animation, durationMs ->
                titleCardRole = null
                mutate {
                    repository.setTitleCard(projectId, role, title, animation, durationMs)
                }
            },
        )
    }
}

@Composable
private fun ClipCard(
    clip: TimelineClip,
    enabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onTrim: () -> Unit,
    onStillStart: () -> Unit,
    onStillEnd: () -> Unit,
    onDelete: () -> Unit,
) {
    val roleLabel = when (clip.entity.role) {
        ClipRole.Intro.name -> "开场"
        ClipRole.Outro.name -> "结尾"
        else -> null
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssetThumbnail(clip.asset)
                Spacer(Modifier.width(10.dp))
                Text(
                    clip.asset.displayName,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                listOfNotNull(
                    roleLabel,
                    assetKindLabel(clip.asset.kind),
                    "起点 ${clip.entity.sourceStartMs} ms",
                    formatShortDuration(clip.entity.durationMs),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onMoveUp, enabled = enabled && canMoveUp) { Text("前移") }
                TextButton(onClick = onMoveDown, enabled = enabled && canMoveDown) { Text("后移") }
                TextButton(
                    onClick = onTrim,
                    enabled = enabled && clip.entity.role == ClipRole.Content.name,
                ) {
                    Text(if (clip.asset.kind == AssetKind.Image.name) "时长" else "裁剪")
                }
            }
            if (clip.asset.kind == AssetKind.Video.name) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onStillStart, enabled = enabled) { Text("插入首帧") }
                    TextButton(onClick = onStillEnd, enabled = enabled) { Text("插入尾帧") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDelete, enabled = enabled) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                Row {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDelete, enabled = enabled) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrimDialog(
    clip: TimelineClip,
    onDismiss: () -> Unit,
    onConfirm: (Long, Long) -> Unit,
) {
    var start by remember(clip.entity.id) { mutableStateOf(clip.entity.sourceStartMs.toString()) }
    var duration by remember(clip.entity.id) { mutableStateOf(clip.entity.durationMs.toString()) }
    var validation by remember(clip.entity.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (clip.asset.kind == AssetKind.Image.name) "设置图片时长" else "裁剪片段") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (clip.asset.kind != AssetKind.Image.name) {
                    OutlinedTextField(value = start, onValueChange = { start = it }, label = { Text("素材起点（毫秒）") })
                }
                OutlinedTextField(value = duration, onValueChange = { duration = it }, label = { Text("片段时长（毫秒）") })
                validation?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val startMs = if (clip.asset.kind == AssetKind.Image.name) 0 else start.toLongOrNull()
                    val durationMs = duration.toLongOrNull()
                    validation = when {
                        startMs == null || startMs < 0 -> "起点必须是非负整数"
                        durationMs == null || durationMs <= 0 -> "时长必须是正整数"
                        else -> null
                    }
                    if (validation == null) onConfirm(checkNotNull(startMs), checkNotNull(durationMs))
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun TextOverlayDialog(
    projectDurationMs: Long,
    onDismiss: () -> Unit,
    onConfirm: (String, Long, Long) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("0") }
    var duration by remember(projectDurationMs) { mutableStateOf(projectDurationMs.toString()) }
    var validation by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加文字覆盖") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("文字") })
                OutlinedTextField(value = start, onValueChange = { start = it }, label = { Text("开始时间（毫秒）") })
                OutlinedTextField(value = duration, onValueChange = { duration = it }, label = { Text("显示时长（毫秒）") })
                validation?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val startMs = start.toLongOrNull()
                    val durationMs = duration.toLongOrNull()
                    validation = when {
                        text.isBlank() -> "文字不能为空"
                        startMs == null || startMs < 0 -> "开始时间无效"
                        durationMs == null || durationMs <= 0 -> "显示时长无效"
                        else -> null
                    }
                    if (validation == null) onConfirm(text, checkNotNull(startMs), checkNotNull(durationMs))
                },
            ) { Text("添加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private enum class AddContentAction {
    Media,
    Text,
    ImageOverlay,
    Audio,
    Intro,
    Outro,
}

@Composable
private fun AddContentDialog(
    hasIntro: Boolean,
    hasOutro: Boolean,
    onDismiss: () -> Unit,
    onSelect: (AddContentAction) -> Unit,
) {
    val actions = listOf(
        AddContentAction.Media to "视频或图片片段",
        AddContentAction.Text to "文字",
        AddContentAction.ImageOverlay to "图片覆盖",
        AddContentAction.Audio to "背景音乐",
        AddContentAction.Intro to
            if (hasIntro) "编辑开场" else "开场",
        AddContentAction.Outro to
            if (hasOutro) "编辑结尾" else "结尾",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加内容") },
        text = {
            Column {
                actions.forEachIndexed { index, (action, title) ->
                    ListItem(
                        headlineContent = { Text(title) },
                        modifier = Modifier.clickable { onSelect(action) },
                    )
                    if (index < actions.lastIndex) HorizontalDivider()
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun TitleCardDialog(
    role: ClipRole,
    initialTitle: String?,
    initialDurationMs: Long?,
    initialAnimation: OverlayAnimation?,
    projectName: String,
    onDismiss: () -> Unit,
    onConfirm: (String, OverlayAnimation, Long) -> Unit,
) {
    val defaultTitle = if (role == ClipRole.Intro) projectName else "感谢观看"
    var title by remember(role, initialTitle) { mutableStateOf(initialTitle ?: defaultTitle) }
    var duration by remember(role, initialDurationMs) {
        mutableStateOf((initialDurationMs ?: 2_000L).toString())
    }
    var animation by remember(role, initialAnimation) {
        mutableStateOf(initialAnimation ?: OverlayAnimation.Fade)
    }
    var validation by remember(role) { mutableStateOf<String?>(null) }
    val roleLabel = if (role == ClipRole.Intro) "开场" else "结尾"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置$roleLabel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("标题") },
                    singleLine = true,
                )
                Text("动画模板", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        OverlayAnimation.Fade to "淡入",
                        OverlayAnimation.Zoom to "缩放",
                        OverlayAnimation.SlideUp to "滑入",
                    ).forEach { (candidate, label) ->
                        TextButton(onClick = { animation = candidate }) {
                            Text(if (animation == candidate) "✓ $label" else label)
                        }
                    }
                }
                OutlinedTextField(
                    value = duration,
                    onValueChange = { duration = it },
                    label = { Text("时长（毫秒，1000–5000）") },
                    singleLine = true,
                )
                Text(
                    "动画只发生在${roleLabel}片段内部，和正片之间使用稳定硬切。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                validation?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val durationMs = duration.toLongOrNull()
                    validation = when {
                        title.isBlank() -> "标题不能为空"
                        durationMs == null || durationMs !in 1_000L..5_000L -> "时长必须在 1000 到 5000 毫秒之间"
                        else -> null
                    }
                    if (validation == null) onConfirm(title, animation, checkNotNull(durationMs))
                },
            ) { Text(if (initialTitle == null) "添加" else "保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun assetKindLabel(kind: String): String = when (kind) {
    AssetKind.Video.name -> "视频"
    AssetKind.Image.name -> "图片"
    AssetKind.Audio.name -> "音频"
    AssetKind.Subtitle.name -> "字幕"
    AssetKind.Document.name -> "文档"
    else -> kind
}

private fun formatShortDuration(durationMs: Long): String {
    if (durationMs <= 0) return "时长不可用"
    val totalSeconds = durationMs / 1_000
    return "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

private fun formatProjectTime(timestampMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestampMs))

@Composable
private fun AssetThumbnail(asset: AssetEntity) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = asset.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(asset.uri)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(uri, Size(160, 100), null)
                } else if (asset.kind == AssetKind.Image.name) {
                    context.contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
                } else if (asset.kind == AssetKind.Video.name) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } finally {
                        retriever.release()
                    }
                } else {
                    null
                }
            }.getOrNull()
        }
    }
    Card(modifier = Modifier.width(72.dp).height(48.dp)) {
        if (bitmap != null) {
            Image(
                bitmap = checkNotNull(bitmap).asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(assetKindLabel(asset.kind), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
