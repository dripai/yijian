package com.dripai.yijian.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.material3.Player as Material3Player
import com.dripai.yijian.editor.data.ProjectSnapshot
import com.dripai.yijian.editor.media.CompositionFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuiltInPlayerScreen(
    uri: Uri,
    title: String,
    onBack: () -> Unit,
    onOpenExternal: () -> Unit,
    onFullscreenChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = true
        }
    }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var fullscreen by remember(uri) { mutableStateOf(false) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(playbackError: PlaybackException) {
                error = playbackError.message ?: "视频播放失败"
            }
        }
        player.addListener(listener)
        onDispose {
            onFullscreenChanged(false)
            player.removeListener(listener)
            player.release()
        }
    }
    BackHandler {
        if (fullscreen) {
            fullscreen = false
            onFullscreenChanged(false)
        } else {
            onBack()
        }
    }

    Scaffold(
        topBar = {
            if (!fullscreen) {
                TopAppBar(
                    title = { Text(title, maxLines = 1) },
                    navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                    actions = {
                        TextButton(onClick = onOpenExternal) { Text("其他应用") }
                        TextButton(
                            onClick = {
                                fullscreen = true
                                onFullscreenChanged(true)
                            },
                        ) { Text("全屏") }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (fullscreen) androidx.compose.foundation.layout.PaddingValues(0.dp) else padding),
            contentAlignment = Alignment.Center,
        ) {
            Material3Player(player = player, modifier = Modifier.fillMaxSize())
            error?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(24.dp),
                )
            }
        }
    }
}

@OptIn(UnstableApi::class, ExperimentalApi::class)
@Composable
fun CompositionPreview(
    snapshot: ProjectSnapshot,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val compositionResult by produceState<Result<androidx.media3.transformer.Composition>?>(
        initialValue = null,
        key1 = snapshot,
    ) {
        value = try {
            Result.success(
                withContext(Dispatchers.IO) { CompositionFactory(context).build(snapshot) },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val composition = compositionResult?.getOrNull()
    val preparationError = compositionResult?.exceptionOrNull()
    val player = remember { CompositionPlayer.Builder(context).build() }
    var error by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(false) }
    var positionMs by remember(snapshot.project.id) { mutableLongStateOf(0L) }
    var seeking by remember(snapshot.project.id) { mutableStateOf(false) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(playbackError: PlaybackException) {
                error = playbackError.message ?: "草稿预览失败"
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(composition) {
        composition?.let {
            error = null
            player.setComposition(it)
            player.prepare()
        }
    }
    LaunchedEffect(player, composition, seeking) {
        while (composition != null) {
            if (!seeking) positionMs = player.currentPosition.coerceAtLeast(0L)
            delay(200)
        }
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            when {
                compositionResult == null -> Text("正在准备草稿预览")
                preparationError != null -> Text(
                    preparationError.message ?: "无法准备草稿预览",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(12.dp),
                )
                composition != null -> PlayerSurface(
                    player = player,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(12.dp),
            )
        }
        if (composition != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(formatPreviewDuration(positionMs))
                Slider(
                    value = if (snapshot.durationMs > 0) {
                        (positionMs.toFloat() / snapshot.durationMs).coerceIn(0f, 1f)
                    } else {
                        0f
                    },
                    onValueChange = { progress ->
                        seeking = true
                        positionMs = (snapshot.durationMs * progress).toLong()
                    },
                    onValueChangeFinished = {
                        player.seekTo(positionMs.coerceIn(0L, snapshot.durationMs))
                        seeking = false
                    },
                    modifier = Modifier.weight(1f),
                )
                Text(formatPreviewDuration(snapshot.durationMs))
            }
        }
        Button(
            onClick = { if (player.isPlaying) player.pause() else player.play() },
            enabled = composition != null && error == null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Text(if (playing) "暂停预览" else "播放预览")
        }
    }
}

private fun formatPreviewDuration(durationMs: Long): String {
    val totalSeconds = durationMs.coerceAtLeast(0L) / 1_000
    return "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
