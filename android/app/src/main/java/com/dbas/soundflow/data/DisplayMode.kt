package com.dbas.soundflow.data

enum class DisplayMode(val value: String, val title: String, val description: String) {
    AUTO("auto", "自动适配", "根据窗口大小自动放大，推荐用于手机和平板"),
    STANDARD("standard", "标准", "保留原有紧凑尺寸"),
    LARGE("large", "大号", "在自动适配基础上进一步放大"),
    CAR("car", "车机大字", "放大文字、按钮及触控区域，适合较远距离观看");

    companion object {
        fun fromValue(value: String?): DisplayMode = entries.firstOrNull { it.value == value } ?: AUTO
    }
}

/** 使用系统窗口的逻辑短边，不把像素分辨率当作可直接使用的布局宽度。 */
fun displayScale(mode: DisplayMode, shortSideDp: Float): Float {
    if (!shortSideDp.isFinite() || shortSideDp <= 0f) return 1f
    // 大屏统一收敛到易读宽度；手机默认仍保留此前的紧凑布局。
    val automatic = if (shortSideDp >= 600f) shortSideDp / 520f else 1f
    val requested = when (mode) {
        DisplayMode.AUTO -> automatic
        DisplayMode.STANDARD -> 1f
        DisplayMode.LARGE -> automatic * 1.15f
        DisplayMode.CAR -> maxOf(automatic, shortSideDp / 440f)
    }
    // 缩放后至少保留 320dp 短边，防止放大使操作入口挤出屏幕。
    return requested.coerceIn(1f, minOf(3.5f, (shortSideDp / 320f).coerceAtLeast(1f)))
}
