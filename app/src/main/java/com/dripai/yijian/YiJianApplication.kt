package com.dripai.yijian

import android.app.Application
import com.dripai.yijian.editor.data.ProjectRepository
import com.dripai.yijian.editor.media.ExportCoordinator
import com.dripai.yijian.recording.RecordingHistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

class YiJianApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var recordingHistory: RecordingHistoryRepository
        private set
    lateinit var projects: ProjectRepository
        private set
    lateinit var exporter: ExportCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        recordingHistory = RecordingHistoryRepository(applicationContext)
        projects = ProjectRepository(applicationContext)
        val recovery = applicationScope.async {
            projects.recoverInterruptedJobs()
        }
        exporter = ExportCoordinator(
            context = applicationContext,
            projects = projects,
            startupBarrier = { recovery.await() },
        )
    }
}
