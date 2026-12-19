package com.mengark.yaw.ui

import com.mengark.yaw.data.SessionRow
import com.mengark.yaw.i18n.EnStrings
import com.mengark.yaw.i18n.ZhStrings
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsLogicTest {

    private fun row(id: Long, startedAt: Long, app: String = "pkg", appName: String = "App") = SessionRow(
        id = id,
        app = app,
        appName = appName,
        purpose = "目的",
        startedAt = startedAt,
        endedAt = startedAt + 60_000,
        foregroundMs = 60_000,
        endReason = "left",
        checks = 0,
        warnings = 0,
        intercepts = 0,
    )

    @Test
    fun `donut keeps top three and aggregates the rest`() {
        val slices = donutSlices(
            listOf(
                "a" to 100L,
                "b" to 200L,
                "c" to 50L,
                "d" to 30L,
                "e" to 20L,
            ),
        )
        assertEquals(listOf("b", "a", "c", "其他"), slices.map { it.label })
        assertEquals(listOf(200L, 100L, 50L, 50L), slices.map { it.durationMs })
        assertEquals(DarkPalette.slices, slices.map { it.color })
    }

    @Test
    fun `donut has no remainder when items fit`() {
        val slices = donutSlices(listOf("a" to 10L, "b" to 20L))
        assertEquals(listOf("b", "a"), slices.map { it.label })
        assertEquals(2, slices.size)
    }

    @Test
    fun `donut ignores zero durations`() {
        assertTrue(donutSlices(listOf("a" to 0L, "b" to -5L)).isEmpty())
        val slices = donutSlices(listOf("a" to 0L, "b" to 10L, "c" to 10L, "d" to 10L, "e" to 10L))
        assertEquals(listOf("b", "c", "d", "其他"), slices.map { it.label })
    }

    @Test
    fun `share text handles edge values`() {
        assertEquals("—", shareText(0L, 0L))
        assertEquals("0%", shareText(0L, 100L))
        assertEquals("<1%", shareText(1L, 1000L))
        assertEquals("33%", shareText(1L, 3L))
        assertEquals("100%", shareText(10L, 10L))
    }

    @Test
    fun `duration formatting`() {
        assertEquals("0 分", ZhStrings.formatDuration(0L))
        assertEquals("0 分", ZhStrings.formatDuration(59_000L))
        assertEquals("1 分", ZhStrings.formatDuration(60_000L))
        assertEquals("59 分", ZhStrings.formatDuration(59 * 60_000L))
        assertEquals("1 时", ZhStrings.formatDuration(60 * 60_000L))
        assertEquals("1 时 1 分", ZhStrings.formatDuration(61 * 60_000L))
        assertEquals("12 时 45 分", ZhStrings.formatDuration((12 * 60 + 45) * 60_000L))
        assertEquals("12时45分", ZhStrings.formatDurationCompact((12 * 60 + 45) * 60_000L))
        assertEquals("45分", ZhStrings.formatDurationCompact(45 * 60_000L))
        assertEquals("2时", ZhStrings.formatDurationCompact(120 * 60_000L))
        assertEquals("2h", EnStrings.formatDurationCompact(120 * 60_000L))
        assertEquals("12h45m", EnStrings.formatDurationCompact((12 * 60 + 45) * 60_000L))
        assertEquals("12h 45m", EnStrings.formatDuration((12 * 60 + 45) * 60_000L))
    }

    @Test
    fun `timeline inserts one day header per day and across page seams`() {
        val day0 = LocalDate.of(2026, 11, 28)
        val day1 = LocalDate.of(2026, 11, 29)
        val rows = listOf(
            row(4, day1.atStartOfDay(zone()).plusHours(15).toInstant().toEpochMilli()),
            row(3, day1.atStartOfDay(zone()).plusHours(9).toInstant().toEpochMilli()),
            row(2, day0.atStartOfDay(zone()).plusHours(20).toInstant().toEpochMilli()),
            row(1, day0.atStartOfDay(zone()).plusHours(8).toInstant().toEpochMilli()),
        )
        val items = buildTimelineItems(rows)
        assertEquals(6, items.size)
        assertEquals(listOf(4L, 3L), (items[1] as TimelineItem.Session).let { listOf(it.row.id, (items[2] as TimelineItem.Session).row.id) })
        assertEquals(day1.toEpochDay(), (items[0] as TimelineItem.Day).epochDay)
        assertEquals(day0.toEpochDay(), (items[3] as TimelineItem.Day).epochDay)
        // 分页续接：第二页首行与第一页末行同日时不再重复插入日期断点
        val pageOne = rows.take(1)
        val pageTwo = rows.drop(1)
        val combined = buildTimelineItems(pageOne + pageTwo)
        assertEquals(items, combined)
        assertEquals(1, combined.count { it is TimelineItem.Day && it.epochDay == day1.toEpochDay() })
    }

    @Test
    fun `day title shows today yesterday and dates`() {
        val today = LocalDate.of(2026, 12, 1)
        val todayEpoch = today.toEpochDay()
        assertEquals("今天", ZhStrings.dayTitle(todayEpoch, todayEpoch))
        assertEquals("昨天", ZhStrings.dayTitle(todayEpoch - 1, todayEpoch))
        assertEquals("11-20", ZhStrings.dayTitle(LocalDate.of(2026, 11, 20).toEpochDay(), todayEpoch))
        assertEquals("Today", EnStrings.dayTitle(todayEpoch, todayEpoch))
        assertEquals("Yesterday", EnStrings.dayTitle(todayEpoch - 1, todayEpoch))
    }

    @Test
    fun `end reason labels`() {
        assertEquals("离开", ZhStrings.endReasonLabel("left"))
        assertEquals("拦截", ZhStrings.endReasonLabel("intercepted"))
        assertEquals("切换", ZhStrings.endReasonLabel("replaced"))
        assertEquals("改目的", ZhStrings.endReasonLabel("purpose_changed"))
        assertEquals("服务停止", ZhStrings.endReasonLabel("service_stopped"))
        assertEquals("取消勾选", ZhStrings.endReasonLabel("deselected"))
        assertNull(ZhStrings.endReasonLabel(null))
        assertNull(ZhStrings.endReasonLabel("unknown"))
        assertEquals("Left", EnStrings.endReasonLabel("left"))
        assertEquals("Purpose changed", EnStrings.endReasonLabel("purpose_changed"))
    }

    @Test
    fun `i18n names and overlay copy`() {
        assertEquals("偏航", ZhStrings.appName)
        assertEquals("Yaw", EnStrings.appName)
        assertEquals("你准备？", ZhStrings.promptTitle)
        assertEquals("What's your purpose?", EnStrings.promptTitle)
        assertEquals("航行已锁定，05:00 后方可重新启航", ZhStrings.interceptBody("05:00"))
        assertEquals("Locked. Try again in 05:00", EnStrings.interceptBody("05:00"))
        assertEquals("原目的：查资料", ZhStrings.originalPurpose("查资料"))
        assertEquals("Original purpose: 查资料", EnStrings.originalPurpose("查资料"))
    }

    private fun zone() = java.time.ZoneId.systemDefault()
}
