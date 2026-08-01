package com.dripai.yijian.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.media3.ui.compose.material3.Player as Material3Player
import com.dripai.yijian.editor.data.ProjectSnapshot
import com.dripai.yijian.editor.media.CompositionFactory
import kotlinx.coroutines.Dispatchers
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
    val composition by produceState<androidx.media3.transformer.Composition?>(
        initialValue = null,
        key1 = snapshot,
    ) {
        value = runCatching {
            withContext(Dispatchers.IO) { CompositionFactory(context).build(snapshot) }
        }.getOrNull()
    }
    val player = remember { CompositionPlayer.Builder(context).build() }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(playbackError: PlaybackException) {
                error = playbackError.message ?: "草稿预览失败"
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

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            if (composition == null) {
                Text("正在准备草稿预览")
            } else {
                Material3Player(player = player, modifier = Modifier.fillMaxSize())
            }
        }
        error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(12.dp),
            )
        }
        Button(
            onClick = { if (player.isPlaying) player.pause() else player.play() },
            enabled = composition != null && error == null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Text(if (player.isPlaying) "暂停预览" else "播放预览")
        }
    }
}
