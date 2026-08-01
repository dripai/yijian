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
