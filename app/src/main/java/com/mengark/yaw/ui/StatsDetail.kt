package com.mengark.yaw.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mengark.yaw.data.AppStat
import com.mengark.yaw.data.Compliance
import com.mengark.yaw.data.PurposeStat
import com.mengark.yaw.data.SessionDetail
import com.mengark.yaw.data.VerdictRow
import com.mengark.yaw.i18n.LocalYawStrings
import com.mengark.yaw.session.CONSEQUENCE_INTERCEPT
import com.mengark.yaw.session.CONSEQUENCE_WARNING
import com.mengark.yaw.session.ERROR_OTHER
import com.mengark.yaw.session.Verdict

private data class BreakdownEntry(
    val name: String,
    val durationMs: Long,
    val sessions: Int,
    val warnings: Int,
    val intercepts: Int,
    val compliance: Compliance,
)

/** “查看详情”独立页：当前档位的完整分布，颜色与前三个入口一致。 */
@Composable
fun BreakdownScreen(
    mode: Int,
    onMode: (Int) -> Unit,
    apps: List<AppStat>,
    purposes: List<PurposeStat>,
    onBack: () -> Unit,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    val entries = remember(mode, apps, purposes) {
        when (mode) {
            0 -> apps.map {
                BreakdownEntry(it.appName, it.foregroundMs, it.sessions, it.warnings, it.intercepts, it.compliance)
            }

            else -> purposes.map {
                BreakdownEntry(
                    truncatePurpose(it.purpose),
                    it.foregroundMs,
                    it.sessions,
                    it.warnings,
                    it.intercepts,
                    it.compliance,
                )
            }
        }.sortedByDescending { it.durationMs }
    }
    val total = entries.sumOf { it.durationMs }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (mode == 0) s.byApp else s.byPurpose,
                color = palette.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = s.back,
                color = palette.muted,
                fontSize = 13.sp,
                modifier = Modifier.clickable(onClick = onBack).padding(8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        SlideToggle(listOf(s.byApp, s.byPurpose), mode, onMode)
        Spacer(Modifier.height(10.dp))
        if (entries.isEmpty()) {
            Spacer(Modifier.height(20.dp))
            EmptyLine()
            return@Column
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(entries) { index, entry -> BreakdownRow(entry, index, total) }
            item { Spacer(Modifier.height(28.dp)) }
        }
    }
}

@Composable
private fun BreakdownRow(entry: BreakdownEntry, rank: Int, total: Long) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    val color = palette.slices[rank.coerceIn(0, palette.slices.lastIndex)]
    val share = if (total > 0L) (entry.durationMs.toFloat() / total).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = entry.name,
                color = palette.text,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(s.formatDuration(entry.durationMs), color = palette.muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .weight(1f)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(palette.track),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(share)
                        .fillMaxHeight()
                        .background(color.copy(alpha = 0.9f)),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = shareText(entry.durationMs, total),
                color = palette.faint,
                fontSize = 10.sp,
                textAlign = TextAlign.End,
                modifier = Modifier.width(32.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = s.breakdownMeta(
                entry.sessions,
                entry.warnings,
                entry.intercepts,
                formatRatio(entry.compliance),
            ),
            color = palette.faint,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private sealed interface DetailEvent {
    data class Start(val at: Long) : DetailEvent

    data class VerdictEvent(val row: VerdictRow) : DetailEvent

    data class End(val at: Long, val reason: String?) : DetailEvent
}

private fun detailEvents(detail: SessionDetail): List<DetailEvent> = buildList {
    add(DetailEvent.Start(detail.session.startedAt))
    detail.verdicts.forEach { add(DetailEvent.VerdictEvent(it)) }
    detail.session.endedAt?.let { add(DetailEvent.End(it, detail.session.endReason)) }
}

/** 单次记录详情：与时间线同一套轨道语言，判定节点按结果着色。 */
@Composable
fun SessionDetailScreen(detail: SessionDetail?, onBack: () -> Unit) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.recordTitle, color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                text = s.back,
                color = palette.muted,
                fontSize = 13.sp,
                modifier = Modifier.clickable(onClick = onBack).padding(8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        if (detail == null) {
            EmptyLine()
            return@Column
        }
        val session = detail.session
        Row(verticalAlignment = Alignment.CenterVertically) {
            SessionBadge(session.app, session.appName)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(session.appName, color = palette.text, fontSize = 15.sp)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = session.purpose,
                    color = palette.muted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = s.detailMeta(
                timeLabel(session.startedAt),
                session.foregroundMs,
                session.warnings,
                session.intercepts,
            ),
            color = palette.faint,
            fontSize = 11.sp,
        )
        val events = remember(detail) { detailEvents(detail) }
        LazyColumn(Modifier.weight(1f)) {
            item { SectionTitle(s.timelineProcess, topPadding = 22.dp) }
            itemsIndexed(events) { index, event ->
                val first = index == 0
                val last = index == events.lastIndex
                when (event) {
                    is DetailEvent.Start -> TerminalItem(event.at, s.start, first, last)
                    is DetailEvent.End -> TerminalItem(
                        at = event.at,
                        label = listOfNotNull(s.end, s.endReasonLabel(event.reason)).joinToString(" · "),
                        first = first,
                        last = last,
                    )

                    is DetailEvent.VerdictEvent -> VerdictItem(event.row, first, last)
                }
            }
            item { Spacer(Modifier.height(28.dp)) }
        }
    }
}

@Composable
private fun SessionBadge(pkg: String, appName: String) {
    val palette = yawPalette()
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.badge),
        contentAlignment = Alignment.Center,
    ) {
        val icon = rememberAppIcon(pkg)
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)),
            )
        } else {
            Text(appName.take(1), color = palette.muted, fontSize = 14.sp)
        }
    }
}

@Composable
private fun TerminalItem(at: Long, label: String, first: Boolean, last: Boolean) {
    val palette = yawPalette()
    RailRow(
        nodeTop = 5.dp,
        nodeSize = 12.dp,
        first = first,
        last = last,
        node = { RingNode(palette.muted) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 3.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = palette.muted, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text(minuteLabel(at), color = palette.faint, fontSize = 10.sp)
        }
    }
}

@Composable
private fun VerdictItem(row: VerdictRow, first: Boolean, last: Boolean) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    RailRow(
        nodeTop = 5.dp,
        nodeSize = 12.dp,
        first = first,
        last = last,
        node = { VerdictNode(row) },
    ) {
        Column(Modifier.padding(top = 3.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (row.verdict == null) {
                        s.errorTitle(row.errorCategory ?: ERROR_OTHER)
                    } else {
                        s.verdictText(row.verdict, row.effective)
                    },
                    color = palette.text,
                    fontSize = 12.sp,
                )
                when (row.consequence) {
                    CONSEQUENCE_WARNING -> Text(s.warningTag, color = palette.warn, fontSize = 10.sp)
                    CONSEQUENCE_INTERCEPT -> Text(s.blockTag, color = palette.intercept, fontSize = 10.sp)
                }
                Spacer(Modifier.weight(1f))
                Text(minuteLabel(row.at), color = palette.faint, fontSize = 10.sp)
            }
            row.reason?.takeIf { it.isNotBlank() }?.let { reason ->
                Spacer(Modifier.height(3.dp))
                Text(
                    text = reason,
                    color = palette.muted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = listOfNotNull(row.provider, row.model, row.latencyMs?.let { "${it}ms" })
                .joinToString(" · ")
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = meta,
                    color = palette.faint,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun RingNode(color: Color) {
    val palette = yawPalette()
    Box(
        modifier = Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(palette.bg),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(7.dp)) {
            drawCircle(
                color = color,
                radius = size.minDimension / 2f - 0.75.dp.toPx(),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun VerdictNode(row: VerdictRow) {
    val palette = yawPalette()
    val effective = row.effective
    val color = when {
        effective == Verdict.ON_TASK -> palette.accent
        effective == Verdict.OFF_TASK && row.consequence == CONSEQUENCE_INTERCEPT -> palette.intercept
        effective == Verdict.OFF_TASK -> palette.warn
        effective == Verdict.UNCLEAR -> palette.muted
        else -> palette.faint
    }
    val hollow = effective == null || effective == Verdict.UNCLEAR
    Box(
        modifier = Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(palette.bg),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(7.dp)) {
            if (hollow) {
                drawCircle(
                    color = color,
                    radius = size.minDimension / 2f - 0.75.dp.toPx(),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            } else {
                drawCircle(color)
            }
        }
    }
}
