package com.dripai.yijian.editor.data

object EditorRules {
    const val MIN_TITLE_CARD_DURATION_MS = 1_000L
    const val MAX_TITLE_CARD_DURATION_MS = 5_000L

    fun validateTitleCardDuration(durationMs: Long) {
        require(durationMs in MIN_TITLE_CARD_DURATION_MS..MAX_TITLE_CARD_DURATION_MS) {
            "开场和结尾时长必须在 1 到 5 秒之间"
        }
    }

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
            require(startMs <= assetDurationMs && durationMs <= assetDurationMs - startMs) {
                "裁剪范围超过素材时长"
            }
        }
    }

    fun validateOverlayRange(projectDurationMs: Long, startMs: Long, durationMs: Long) {
        require(projectDurationMs > 0) { "草稿时长不可用" }
        require(startMs >= 0) { "覆盖层起点不能为负数" }
        require(durationMs > 0) { "覆盖层时长必须大于 0" }
        require(startMs <= projectDurationMs && durationMs <= projectDurationMs - startMs) {
            "覆盖层时间范围超过草稿时长"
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
