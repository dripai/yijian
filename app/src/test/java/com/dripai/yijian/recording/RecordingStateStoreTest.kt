package com.dripai.yijian.recording

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingStateStoreTest {
    @After
    fun reset() {
        RecordingStateStore.idle()
    }

    @Test
    fun recordingLifecycleExposesActivePhases() {
        RecordingStateStore.authorizing()
        assertEquals(RecordingPhase.Authorizing, RecordingStateStore.state.value.phase)
        assertTrue(RecordingStateStore.state.value.isActive)

        RecordingStateStore.recording(1_250)
        assertEquals(RecordingPhase.Recording, RecordingStateStore.state.value.phase)
        assertEquals(1_250L, RecordingStateStore.state.value.elapsedMs)

        RecordingStateStore.finalizing(2_500)
        assertEquals(RecordingPhase.Finalizing, RecordingStateStore.state.value.phase)
        assertTrue(RecordingStateStore.state.value.isActive)

        RecordingStateStore.completed(2_500, "content://recording/1")
        assertEquals(RecordingPhase.Completed, RecordingStateStore.state.value.phase)
        assertFalse(RecordingStateStore.state.value.isActive)
        assertEquals("content://recording/1", RecordingStateStore.state.value.outputUri)
    }

    @Test
    fun failureKeepsElapsedTimeAndClearsOutput() {
        RecordingStateStore.completed(3_000, "content://recording/1")
        RecordingStateStore.failed("编码失败")

        val state = RecordingStateStore.state.value
        assertEquals(RecordingPhase.Failed, state.phase)
        assertEquals(3_000L, state.elapsedMs)
        assertEquals("编码失败", state.message)
        assertNull(state.outputUri)
    }
}
