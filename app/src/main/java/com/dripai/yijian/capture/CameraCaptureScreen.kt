package com.dripai.yijian.capture

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.core.MirrorMode
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dripai.yijian.BuildConfig
import com.dripai.yijian.editor.data.AssetSource
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CameraCaptureScreen(
    padding: PaddingValues,
    onCaptured: (Uri, String, String, AssetSource) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var audioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var message by remember { mutableStateOf("正在准备相机") }
    var binding by remember { mutableStateOf(false) }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        cameraPermission = result[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        audioPermission = result[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        message = if (cameraPermission) {
            if (audioPermission) "相机已就绪" else "相机已就绪；录像需要录音权限"
        } else {
            "相机权限被拒绝，无法拍照或录像"
        }
    }

    DisposableEffect(cameraPermission, lensFacing, lifecycleOwner, previewView) {
        if (!cameraPermission) {
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
            onDispose { }
        } else {
            binding = true
            var disposed = false
            val future = ProcessCameraProvider.getInstance(context)
            val executor = ContextCompat.getMainExecutor(context)
            future.addListener(
                {
                    try {
                        val provider = future.get()
                        if (disposed) return@addListener
                        val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val photo = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .build()
                        val recorder = Recorder.Builder()
                            .setQualitySelector(
                                QualitySelector.from(
                                    Quality.FHD,
                                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD),
                                ),
                            )
                            .build()
                        val video = VideoCapture.Builder(recorder)
                            .setMirrorMode(MirrorMode.MIRROR_MODE_ON_FRONT_ONLY)
                            .build()
                        provider.unbindAll()
                        provider.bindToLifecycle(lifecycleOwner, selector, preview, photo, video)
                        imageCapture = photo
                        videoCapture = video
                        binding = false
                        message = if (audioPermission) {
                            "相机已就绪，录像优先使用 1080p，设备不支持时自动选择兼容质量"
                        } else {
                            "相机已就绪；录像需要录音权限"
                        }
                    } catch (error: Exception) {
                        if (disposed) return@addListener
                        imageCapture = null
                        videoCapture = null
                        binding = false
                        message = "无法启动相机：${error.message ?: error.javaClass.simpleName}"
                    }
                },
                executor,
            )
            onDispose {
                disposed = true
                recording?.stop()
                recording = null
                if (future.isDone) runCatching { future.get().unbindAll() }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            if (cameraPermission) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            } else {
                Text("需要相机权限才能使用拍照和录像", modifier = Modifier.padding(24.dp))
            }
            if (binding) CircularProgressIndicator()
        }
        Surface(tonalElevation = 3.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(message, style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                                CameraSelector.LENS_FACING_FRONT
                            } else {
                                CameraSelector.LENS_FACING_BACK
                            }
                        },
                        enabled = cameraPermission && recording == null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("切换镜头")
                    }
                    Button(
                        onClick = {
                            val capture = imageCapture
                            if (capture == null) {
                                message = "相机尚未就绪"
                            } else {
                                takePhoto(context, capture) { result ->
                                    result.onSuccess { output ->
                                        message = "照片已保存"
                                        onCaptured(
                                            output.uri,
                                            output.displayName,
                                            "image/jpeg",
                                            AssetSource.CameraPhoto,
                                        )
                                    }.onFailure { error ->
                                        message = "拍照失败：${error.message ?: error.javaClass.simpleName}"
                                    }
                                }
                            }
                        },
                        enabled = cameraPermission && imageCapture != null && recording == null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("拍照")
                    }
                    Button(
                        onClick = {
                            val active = recording
                            if (active != null) {
                                message = "正在保存摄像 MP4"
                                active.stop()
                            } else if (!audioPermission) {
                                message = "录音权限未授予，不能开始带声音录像"
                                permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            } else {
                                val capture = videoCapture
                                if (capture == null) {
                                    message = "相机尚未就绪"
                                } else {
                                    try {
                                        recording = startVideo(context, capture) { event, output ->
                                            when (event) {
                                                is VideoRecordEvent.Start -> message = "正在摄像"
                                                is VideoRecordEvent.Status -> {
                                                    val seconds =
                                                        event.recordingStats.recordedDurationNanos / 1_000_000_000
                                                    message = "正在摄像 ${seconds}s"
                                                }
                                                is VideoRecordEvent.Finalize -> {
                                                    recording = null
                                                    if (event.hasError()) {
                                                        output.cleanup()
                                                        event.outputResults.outputUri
                                                            .takeIf { it != Uri.EMPTY }
                                                            ?.let { context.contentResolver.delete(it, null, null) }
                                                        message =
                                                            "摄像失败：${event.cause?.message ?: "错误码 ${event.error}"}"
                                                    } else {
                                                        val uri = event.outputResults.outputUri
                                                            .takeIf { it != Uri.EMPTY } ?: output.uri
                                                        message = "摄像已保存"
                                                        onCaptured(
                                                            uri,
                                                            output.displayName,
                                                            "video/mp4",
                                                            AssetSource.CameraVideo,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } catch (error: Exception) {
                                        recording = null
                                        message = "无法开始摄像：${error.message ?: error.javaClass.simpleName}"
                                    }
                                }
                            }
                        },
                        enabled = cameraPermission && videoCapture != null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (recording == null) "录像" else "停止")
                    }
                }
            }
        }
    }
}

private data class CaptureOutput(
    val uri: Uri,
    val displayName: String,
    val file: File? = null,
) {
    fun cleanup() {
        file?.delete()
    }
}

private fun takePhoto(
    context: Context,
    imageCapture: ImageCapture,
    callback: (Result<CaptureOutput>) -> Unit,
) {
    val displayName = "一剪_照片_${timestamp()}.jpg"
    val output: CaptureOutput
    val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        output = CaptureOutput(Uri.EMPTY, displayName)
        ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/一剪/")
            },
        ).build()
    } else {
        val file = captureFile(context, Environment.DIRECTORY_PICTURES, "一剪", displayName)
        output = CaptureOutput(
            FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file),
            displayName,
            file,
        )
        ImageCapture.OutputFileOptions.Builder(file).build()
    }
    try {
        imageCapture.takePicture(
            options,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    val uri = result.savedUri?.takeIf { it != Uri.EMPTY } ?: output.uri
                    callback(Result.success(output.copy(uri = uri)))
                }

                override fun onError(exception: ImageCaptureException) {
                    output.cleanup()
                    callback(Result.failure(exception))
                }
            },
        )
    } catch (error: Exception) {
        output.cleanup()
        callback(Result.failure(error))
    }
}

private fun startVideo(
    context: Context,
    videoCapture: VideoCapture<Recorder>,
    callback: (VideoRecordEvent, CaptureOutput) -> Unit,
): Recording {
    check(
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED,
    ) { "录音权限未授权，不能开始带声音的摄像" }
    val displayName = "一剪_相机_${timestamp()}.mp4"
    val output: CaptureOutput
    val pending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        output = CaptureOutput(Uri.EMPTY, displayName)
        videoCapture.output.prepareRecording(
            context,
            MediaStoreOutputOptions.Builder(
                context.contentResolver,
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ).setContentValues(
                ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/一剪/")
                },
            ).build(),
        )
    } else {
        val file = captureFile(context, Environment.DIRECTORY_MOVIES, "一剪", displayName)
        output = CaptureOutput(
            FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file),
            displayName,
            file,
        )
        videoCapture.output.prepareRecording(context, FileOutputOptions.Builder(file).build())
    }
    return try {
        pending
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(context)) { event -> callback(event, output) }
    } catch (error: Exception) {
        output.cleanup()
        throw error
    }
}

private fun captureFile(context: Context, type: String, child: String, displayName: String): File {
    val root = checkNotNull(context.getExternalFilesDir(type)) { "外部应用目录不可用" }
    val directory = File(root, child).apply { mkdirs() }
    check(directory.isDirectory) { "无法创建采集目录" }
    return File(directory, displayName)
}

private fun timestamp(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
