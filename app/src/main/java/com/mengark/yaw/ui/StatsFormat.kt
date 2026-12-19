package com.mengark.yaw.ui

import androidx.compose.ui.graphics.Color
import com.mengark.yaw.data.Compliance
import com.mengark.yaw.data.SessionRow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

data class DonutSlice(val label: String, val durationMs: Long, val color: Color)

/** 取时长前三，其余聚合为“其他”；零时长条目忽略。 */
fun donutSlices(
    items: List<Pair<String, Long>>,
    top: Int = 3,
    colors: List<Color> = DarkPalette.slices,
    otherLabel: String = "其他",
): List<DonutSlice> {
    val sorted = items.filter { it.second > 0L }.sortedByDescending { it.second }
    if (sorted.isEmpty()) return emptyList()
    val head = sorted.take(top).mapIndexed { index, (label, ms) ->
        DonutSlice(label, ms, colors[index.coerceIn(0, colors.lastIndex)])
    }
    val restMs = sorted.drop(top).sumOf { it.second }
    return if (restMs > 0L) {
        head + DonutSlice(otherLabel, restMs, colors.last())
    } else {
        head
    }
}

sealed interface TimelineItem {
    data class Day(val epochDay: Long) : TimelineItem

    data class Session(val row: SessionRow) : TimelineItem
}

fun buildTimelineItems(rows: List<SessionRow>, zone: ZoneId = ZoneId.systemDefault()): List<TimelineItem> {
    val items = ArrayList<TimelineItem>(rows.size + 8)
    var lastDay: Long? = null
    for (row in rows) {
        val day = row.startedAt.toEpochDay(zone)
        if (day != lastDay) {
            items += TimelineItem.Day(day)
            lastDay = day
        }
        items += TimelineItem.Session(row)
    }
    return items
}

fun shareText(part: Long, total: Long): String {
    if (total <= 0L) return "—"
    val pct = part * 100.0 / total
    return when {
        pct <= 0.0 -> "0%"
        pct < 1.0 -> "<1%"
        else -> "${pct.roundToInt()}%"
    }
}

fun formatRatio(compliance: Compliance): String {
    val ratio = compliance.ratio ?: return "—"
    return "${(ratio * 100).toInt()}%"
}

fun truncatePurpose(purpose: String, max: Int = 12): String =
    if (purpose.length <= max) purpose else purpose.take(max) + "…"

private val zone: ZoneId get() = ZoneId.systemDefault()
private val dayFormat = DateTimeFormatter.ofPattern("MM-dd")
private val minuteFormat = DateTimeFormatter.ofPattern("HH:mm")
private val stampFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm")

fun timeLabel(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(zone).format(stampFormat)

fun minuteLabel(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(zone).format(minuteFormat)

fun datePointLabel(epochDay: Long): String =
    LocalDate.ofEpochDay(epochDay).format(dayFormat)

private fun Long.toEpochDay(zone: ZoneId): Long =
    Instant.ofEpochMilli(this).atZone(zone).toLocalDate().toEpochDay()
