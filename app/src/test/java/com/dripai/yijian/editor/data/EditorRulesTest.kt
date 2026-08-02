package com.dripai.yijian.editor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class EditorRulesTest {
    @Test
    fun videoTrimMustStayInsideSource() {
        EditorRules.validateTrim(AssetKind.Video.name, 10_000, 2_000, 8_000)

        val error = runCatching {
            EditorRules.validateTrim(AssetKind.Video.name, 10_000, 2_001, 8_000)
        }.exceptionOrNull()

        require(error is IllegalArgumentException)
        assertEquals("裁剪范围超过素材时长", error.message)
    }

    @Test
    fun imageDurationDoesNotDependOnSourceDuration() {
        EditorRules.validateTrim(AssetKind.Image.name, 0, 0, 3_000)
    }

    @Test
    fun trimRangeCannotOverflowLong() {
        val error = runCatching {
            EditorRules.validateTrim(AssetKind.Video.name, Long.MAX_VALUE, Long.MAX_VALUE, 1)
        }.exceptionOrNull()

        require(error is IllegalArgumentException)
        assertEquals("裁剪范围超过素材时长", error.message)
    }

    @Test
    fun overlayMustStayInsideProject() {
        EditorRules.validateOverlayRange(10_000, 2_000, 8_000)

        val error = runCatching {
            EditorRules.validateOverlayRange(10_000, 2_001, 8_000)
        }.exceptionOrNull()

        require(error is IllegalArgumentException)
        assertEquals("覆盖层时间范围超过草稿时长", error.message)
    }

    @Test
    fun titleCardDurationMustStayBetweenOneAndFiveSeconds() {
        EditorRules.validateTitleCardDuration(1_000)
        EditorRules.validateTitleCardDuration(5_000)

        val tooShort = runCatching {
            EditorRules.validateTitleCardDuration(999)
        }.exceptionOrNull()
        val tooLong = runCatching {
            EditorRules.validateTitleCardDuration(5_001)
        }.exceptionOrNull()

        require(tooShort is IllegalArgumentException)
        require(tooLong is IllegalArgumentException)
        assertEquals("开场和结尾时长必须在 1 到 5 秒之间", tooShort.message)
        assertEquals("开场和结尾时长必须在 1 到 5 秒之间", tooLong.message)
    }

    @Test
    fun moveChangesOnlyAdjacentOrder() {
        assertEquals(listOf("b", "a", "c"), EditorRules.moved(listOf("a", "b", "c"), 1, -1))
        assertEquals(listOf("a", "c", "b"), EditorRules.moved(listOf("a", "b", "c"), 1, 1))
    }

    @Test
    fun movingPastBoundaryKeepsOriginalList() {
        val items = listOf("a", "b")
        assertSame(items, EditorRules.moved(items, 0, -1))
    }
}
