package com.dbas.soundflow.data

/** 同一时间的原文与译文合并显示；普通歌词没有时间轴。 */
data class LyricLine(val timeMs: Long, val text: String)

data class Lyrics(val lines: List<LyricLine> = emptyList(), val timed: Boolean = false) {
    /** 找到播放位置之前最近的一行，拖动进度条和回退时同样适用。 */
    fun indexAt(positionMs: Long): Int {
        if (!timed) return -1
        var low = 0
        var high = lines.size
        while (low < high) {
            val middle = (low + high) / 2
            if (lines[middle].timeMs <= positionMs) low = middle + 1 else high = middle
        }
        return low - 1
    }
}

object LyricParser {
    private val timestamp = Regex("\\[(\\d{1,3}):([0-5]\\d)(?:[.:](\\d{1,3}))?]")
    private val offset = Regex("\\[offset:\\s*([+-]?\\d+)]", RegexOption.IGNORE_CASE)
    private val metadata = Regex("^\\[(?:ti|ar|al|by|offset|length|re|ve):", RegexOption.IGNORE_CASE)
    private val wordTimestamp = Regex("<\\d{1,3}:[0-5]\\d(?:[.:]\\d{1,3})?>")

    fun parse(raw: String): Lyrics {
        val text = raw.trim().removePrefix("\uFEFF")
        if (text.isBlank() || text.lowercase() in setOf("null", "none")) return Lyrics()
        // 与网页保持一致：offset 是加到每行时间上的毫秒偏移。
        val offsetMs = offset.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val timed = mutableListOf<LyricLine>()
        val plain = mutableListOf<LyricLine>()
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isBlank() || metadata.containsMatchIn(line)) return@forEach
            val times = timestamp.findAll(line).toList()
            val words = wordTimestamp.replace(timestamp.replace(line, ""), "").trim()
            if (words.isBlank()) return@forEach
            if (times.isEmpty()) {
                plain += LyricLine(0, words)
            } else {
                times.forEach { match ->
                    val fraction = match.groupValues[3].padEnd(3, '0').toLong()
                    val millis = match.groupValues[1].toLong() * 60_000 +
                        match.groupValues[2].toLong() * 1_000 + fraction + offsetMs
                    timed += LyricLine(millis.coerceAtLeast(0), words)
                }
            }
        }
        if (timed.isEmpty()) return Lyrics(plain)
        val merged = timed.groupBy { it.timeMs }.toSortedMap().map { (time, lines) ->
            LyricLine(time, lines.map { it.text }.distinct().joinToString("\n"))
        }
        return Lyrics(merged, timed = true)
    }
}

/** 不依赖短期播放 token，切歌与歌词缓存都按曲目身份隔离。 */
internal fun Track.lyricKey(): String = listOf(source, identifier, songName, singers).joinToString("\u0000")
