package com.ppdev.rovaplayerv2.domain

data class LyricLine(val timeMs: Long, val text: String)

private val timeTag = Regex("""\[(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?]""")
private val offsetTag = Regex("""\[offset:([+-]?\d+)]""", RegexOption.IGNORE_CASE)

/** Handles repeated choruses with multiple timestamps and LRC's positive = earlier offset. */
fun parseLyrics(text: String): List<LyricLine> {
    val offset = offsetTag.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    return buildList {
        text.lineSequence().forEach { line ->
            val words = line.replace(timeTag, "").trim().trimStart('\uFEFF')
            if (words.isBlank()) return@forEach
            for (stamp in timeTag.findAll(line)) {
                val (min, sec, fraction) = stamp.destructured
                val ms = min.toLong() * 60_000 + sec.toInt() * 1000 + fraction.padEnd(3, '0').toInt()
                add(LyricLine((ms - offset).coerceAtLeast(0), words))
            }
        }
    }.sortedBy { it.timeMs }
}

fun List<LyricLine>.currentLine(positionMs: Long): Int {
    val match = binarySearchBy(positionMs) { it.timeMs }
    return if (match >= 0) match else -match - 2
}
