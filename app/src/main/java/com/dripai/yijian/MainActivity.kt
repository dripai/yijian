package com.dripai.yijian

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dripai.yijian.recording.AudioMode
import com.dripai.yijian.recording.RecordingConfig
import com.dripai.yijian.recording.RecordingItem
import com.dripai.yijian.recording.RecordingService
import com.dripai.yijian.recording.RecordingStateStore
import com.dripai.yijian.ui.YiJianApp
import com.dripai.yijian.ui.theme.YiJianTheme

class MainActivity : ComponentActivity() {
    private var pendingConfig: RecordingConfig? = null
    private val services: YiJianApplication
        get() = application as YiJianApplication

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val config = pendingConfig ?: return@registerForActivityResult
            if (granted) {
                launchProjectionConsent(config)
            } else {
                pendingConfig = null
                RecordingStateStore.failed("录音权限被拒绝，请选择无声音或在系统设置中授权")
            }
        }

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val config = pendingConfig
            pendingConfig = null

            if (
                config == null ||
                result.resultCode != Activity.RESULT_OK ||
                result.data == null
            ) {
                RecordingStateStore.failed("系统录屏授权被取消")
                return@registerForActivityResult
            }

            RecordingService.start(
                context = this,
                resultCode = result.resultCode,
                projectionData = result.data!!,
                config = config,
            )
            moveTaskToBack(true)
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            YiJianTheme {
                YiJianApp(
                    state = RecordingStateStore.state,
                    onStart = ::requestRecording,
                    onStop = { RecordingService.stop(this) },
                    onLoadRecordings = services.recordingHistory::load,
                    onRenameRecording = services.recordingHistory::rename,
                    onDeleteRecording = services.recordingHistory::delete,
                    onLoadRecordingDetails = services.recordingHistory::loadDetails,
                    canOpenExternalRecording = ::canOpenRecording,
                    onOpenExternalRecording = ::openRecording,
                    projects = services.projects,
                    exporter = services.exporter,
                    onFullscreenChanged = ::setPlayerFullscreen,
                )
            }
        }
    }

    private fun requestRecording(config: RecordingConfig) {
        if (RecordingStateStore.state.value.isActive) {
            return
        }

        continueRecordingRequest(config)
    }

    private fun continueRecordingRequest(config: RecordingConfig) {
        if (
            config.audioMode != AudioMode.None &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingConfig = config
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        launchProjectionConsent(config)
    }

    private fun launchProjectionConsent(config: RecordingConfig) {
        pendingConfig = config
        RecordingStateStore.authorizing()
        val manager = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun canOpenRecording(recording: RecordingItem): Boolean =
        recordingViewIntent(recording).resolveActivity(packageManager) != null

    private fun openRecording(recording: RecordingItem): Boolean {
        return try {
            startActivity(recordingViewIntent(recording))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun recordingViewIntent(recording: RecordingItem): Intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(recording.uri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    private fun setPlayerFullscreen(fullscreen: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            WindowCompat.setDecorFitsSystemWindows(window, false)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller.show(WindowInsetsCompat.Type.systemBars())
            WindowCompat.setDecorFitsSystemWindows(window, true)
        }
    }
}
