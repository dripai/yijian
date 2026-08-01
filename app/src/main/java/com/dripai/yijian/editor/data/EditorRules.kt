package com.dripai.yijian.editor.data

object EditorRules {
    fun validateTrim(
        assetKind: String,
        assetDurationMs: Long,
        startMs: Long,
        durationMs: Long,
    ) {
        require(startMs >= 0) { "裁剪起点不能为负数" }
        require(durationMs > 0) { "片段时长必须大于 0" }
        if (assetKind != AssetKind.Image.name) {
            require(assetDurationMs > 0) { "素材时长不可用，无法裁剪" }
            require(startMs + durationMs <= assetDurationMs) { "裁剪范围超过素材时长" }
        }
    }

    fun <T> moved(items: List<T>, from: Int, offset: Int): List<T> {
        require(offset == -1 || offset == 1) { "片段每次只能移动一个位置" }
        require(from in items.indices) { "片段位置无效" }
        val to = from + offset
        if (to !in items.indices) return items
        return items.toMutableList().apply {
            add(to, removeAt(from))
        }
    }
}
