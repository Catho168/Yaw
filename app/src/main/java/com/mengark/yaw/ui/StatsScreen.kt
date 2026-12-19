package com.mengark.yaw.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mengark.yaw.data.AppStat
import com.mengark.yaw.data.DayPoint
import com.mengark.yaw.data.HourPoint
import com.mengark.yaw.data.Overview
import com.mengark.yaw.data.PurposeStat
import com.mengark.yaw.data.StatsWindow
import com.mengark.yaw.i18n.LocalYawStrings

data class StatsData(
    val overview: Overview,
    val trend: List<DayPoint>,
    val byApp: List<AppStat>,
    val byPurpose: List<PurposeStat>,
    val hours: List<HourPoint>,
)

@Composable
fun StatsScreen(
    data: StatsData?,
    window: StatsWindow,
    onWindow: (StatsWindow) -> Unit,
    mode: Int,
    onMode: (Int) -> Unit,
    listState: LazyListState,
    timeline: TimelineState,
    onBack: () -> Unit,
    onSession: (Long) -> Unit,
    onBreakdown: () -> Unit,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    LaunchedEffect(timeline) {
        if (timeline.rows.isEmpty()) timeline.loadMore()
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.stats, color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                text = s.back,
                color = palette.muted,
                fontSize = 13.sp,
                modifier = Modifier.clickable(onClick = onBack).padding(8.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatsWindow.entries.forEach { entry ->
                val active = entry == window
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (active) palette.accent else palette.panel)
                        .clickable { onWindow(entry) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = s.statsWindowLabel(entry),
                        color = if (active) palette.onAccent else palette.muted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        if (data == null) {
            Spacer(Modifier.height(40.dp))
            Text(s.empty, color = palette.muted, fontSize = 13.sp)
            return@Column
        }

        val timelineItems = remember(timeline.rows) { buildTimelineItems(timeline.rows) }
        val endReached = timeline.endReached

        LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
            item(key = "overview") { OverviewBlock(data.overview) }
            item(key = "trend") {
                SectionTitle(s.trend, topPadding = 22.dp)
                TrendChart(data.trend)
            }
            item(key = "share") {
                Spacer(Modifier.height(26.dp))
                ShareModule(
                    apps = data.byApp,
                    purposes = data.byPurpose,
                    mode = mode,
                    onMode = onMode,
                    onBreakdown = onBreakdown,
                )
            }
            item(key = "hours") {
                SectionTitle(
                    text = s.hours,
                    legend = listOf(palette.warn to s.warnings, palette.intercept to s.blocks),
                )
                HoursChart(data.hours)
            }
            item(key = "records") { SectionTitle(s.records, topPadding = 26.dp) }
            if (timelineItems.isEmpty()) {
                if (endReached) {
                    item(key = "records-empty") { EmptyLine() }
                }
            } else {
                itemsIndexed(
                    items = timelineItems,
                    key = { _, item ->
                        when (item) {
                            is TimelineItem.Day -> "day${item.epochDay}"
                            is TimelineItem.Session -> "session${item.row.id}"
                        }
                    },
                ) { index, item ->
                    when (item) {
                        is TimelineItem.Day -> DayHeaderItem(item.epochDay, first = index == 0)
                        is TimelineItem.Session -> SessionItem(
                            row = item.row,
                            first = index == 0,
                            last = index == timelineItems.lastIndex && endReached,
                            onClick = { onSession(item.row.id) },
                        )
                    }
                }
            }
            if (!endReached) {
                item(key = "timeline-footer") {
                    LaunchedEffect(timeline.rows.size, timeline) { timeline.loadMore() }
                    TimelineFooter()
                }
            }
            item(key = "bottom") { Spacer(Modifier.height(28.dp)) }
        }
    }
}

@Composable
private fun OverviewBlock(overview: Overview) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column {
            Text(
                text = s.formatDuration(overview.foregroundMs),
                color = palette.text,
                fontSize = 24.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(2.dp))
            Text(s.monitored, color = palette.muted, fontSize = 11.sp)
        }
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = formatRatio(overview.compliance),
                color = palette.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(2.dp))
            Text(s.compliance, color = palette.muted, fontSize = 11.sp)
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        InlineMetric(s.sessions, overview.sessions.toString())
        InlineMetric(s.warnings, overview.warnings.toString())
        InlineMetric(s.blocks, overview.intercepts.toString())
    }
}

@Composable
private fun InlineMetric(label: String, value: String) {
    val palette = yawPalette()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(value, color = palette.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(5.dp))
        Text(label, color = palette.muted, fontSize = 11.sp)
    }
}

/** 按应用 / 按目的：滑槽切换；左侧环形分布，右侧前三名（兼作图例）与详情入口。 */
@Composable
private fun ShareModule(
    apps: List<AppStat>,
    purposes: List<PurposeStat>,
    mode: Int,
    onMode: (Int) -> Unit,
    onBreakdown: () -> Unit,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    val entries = remember(apps, purposes, mode) {
        when (mode) {
            0 -> apps.map { it.appName to it.foregroundMs }
            else -> purposes.map { it.purpose to it.foregroundMs }
        }
    }
    val slices = remember(entries, palette, s) {
        donutSlices(entries, colors = palette.slices, otherLabel = s.other)
    }
    var selected by remember(slices) { mutableIntStateOf(-1) }
    Column {
        SlideToggle(listOf(s.byApp, s.byPurpose), mode, onMode)
        Spacer(Modifier.height(12.dp))
        if (slices.isEmpty()) {
            EmptyLine()
            return@Column
        }
        val total = slices.sumOf { it.durationMs }
        Row(verticalAlignment = Alignment.CenterVertically) {
            DonutChart(
                slices = slices,
                selected = selected,
                onSelect = { selected = it },
            )
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                slices.forEachIndexed { index, slice ->
                    DonutLegendRow(
                        slice = slice,
                        total = total,
                        selected = index == selected,
                        dimmed = selected >= 0 && index != selected,
                        onClick = { selected = if (selected == index) -1 else index },
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = s.viewDetails,
                    color = palette.muted,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.End)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onBreakdown)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/**
 * 图例行：圆点固定 7dp，选中时不放大、不挤压文字——只用颜色与明暗做景深，
 * 选中项保持正文色，其余项向背景退后。
 */
@Composable
private fun DonutLegendRow(
    slice: DonutSlice,
    total: Long,
    selected: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    val dotAlpha by animateFloatAsState(
        targetValue = if (dimmed) 0.35f else 1f,
        animationSpec = tween(160),
        label = "legendDotAlpha",
    )
    val labelColor by animateColorAsState(
        targetValue = if (dimmed) palette.muted else palette.text,
        animationSpec = tween(160),
        label = "legendLabel",
    )
    val valueColor by animateColorAsState(
        targetValue = when {
            selected -> palette.text
            dimmed -> palette.faint
            else -> palette.muted
        },
        animationSpec = tween(160),
        label = "legendValue",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(slice.color.copy(alpha = dotAlpha)),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text = slice.label,
            color = labelColor,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (selected) s.formatDuration(slice.durationMs) else shareText(slice.durationMs, total),
            color = valueColor,
            fontSize = 11.sp,
        )
    }
}
