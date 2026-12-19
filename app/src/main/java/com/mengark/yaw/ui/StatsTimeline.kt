package com.mengark.yaw.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mengark.yaw.data.SessionRow
import com.mengark.yaw.i18n.LocalYawStrings
import java.time.LocalDate

/** 记录时间线的分页状态：触底加载，每页 40 条。 */
class TimelineState(private val load: suspend (offset: Int, limit: Int) -> List<SessionRow>) {

    var rows by mutableStateOf<List<SessionRow>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var endReached by mutableStateOf(false)
        private set

    suspend fun loadMore() {
        if (loading || endReached) return
        loading = true
        val page = runCatching { load(rows.size, PAGE_SIZE) }.getOrElse { emptyList() }
        if (page.isNotEmpty()) rows = rows + page
        if (page.size < PAGE_SIZE) endReached = true
        loading = false
    }

    companion object {
        const val PAGE_SIZE = 40
    }
}

/**
 * 时间线的公共骨架：左侧一条连续轨道，[node] 压在轨道上并自带底色把线“咬断”。
 * [nodeTop]/[nodeSize] 决定节点中心；`first`/`last` 让首尾轨道收在节点中心。
 * 轨道用 drawBehind 画在内容背后，不依赖 intrinsic 测量，避免懒加载列表的高度误差。
 */
@Composable
internal fun RailRow(
    nodeTop: Dp,
    nodeSize: Dp,
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    node: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = yawPalette()
    val railColor = palette.rail
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                val cx = RAIL_CENTER.toPx()
                val cy = nodeTop.toPx() + nodeSize.toPx() / 2f
                val top = if (first) cy else 0f
                val bottom = if (last) cy else size.height
                if (bottom > top) {
                    drawLine(
                        color = railColor,
                        start = Offset(cx, top),
                        end = Offset(cx, bottom),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = RAIL_CENTER + 26.dp),
            content = content,
        )
        if (node != null) {
            Box(Modifier.offset(x = RAIL_CENTER - nodeSize / 2, y = nodeTop)) { node() }
        }
    }
}

private val RAIL_CENTER = 14.dp

@Composable
fun DayHeaderItem(day: Long, first: Boolean) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    RailRow(
        nodeTop = 10.5.dp,
        nodeSize = 12.dp,
        first = first,
        last = false,
        node = {
            Box(Modifier.size(12.dp).clip(CircleShape).background(palette.bg), contentAlignment = Alignment.Center) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(palette.accent))
            }
        },
    ) {
        Box(Modifier.fillMaxWidth().height(33.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                text = s.dayTitle(day, LocalDate.now().toEpochDay()),
                color = palette.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun SessionItem(row: SessionRow, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    RailRow(
        nodeTop = 4.dp,
        nodeSize = 26.dp,
        first = first,
        last = last,
        modifier = Modifier.clickable(onClick = onClick),
        node = { AppNode(row) },
    ) {
        Column(Modifier.padding(top = 9.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.appName,
                    color = palette.muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(s.formatDuration(row.foregroundMs), color = palette.muted, fontSize = 11.sp)
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = row.purpose,
                color = palette.text,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.warnings > 0 || row.intercepts > 0) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (row.warnings > 0) {
                        CountMark(palette.warn, s.warningCount(row.warnings))
                    }
                    if (row.warnings > 0 && row.intercepts > 0) Spacer(Modifier.width(10.dp))
                    if (row.intercepts > 0) {
                        CountMark(palette.intercept, s.blockCount(row.intercepts))
                    }
                }
            }
        }
    }
}

@Composable
private fun CountMark(color: Color, text: String) {
    val palette = yawPalette()
    Box(
        Modifier
            .size(5.dp)
            .clip(CircleShape)
            .background(color),
    )
    Spacer(Modifier.width(4.dp))
    Text(text, color = palette.muted, fontSize = 10.sp)
}

@Composable
private fun AppNode(row: SessionRow) {
    val palette = yawPalette()
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(palette.bg),
        contentAlignment = Alignment.Center,
    ) {
        val icon = rememberAppIcon(row.app)
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.badge),
                contentAlignment = Alignment.Center,
            ) {
                Text(row.appName.take(1), color = palette.muted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
fun TimelineFooter() {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    RailRow(nodeTop = 0.dp, nodeSize = 0.dp, first = false, last = false) {
        Box(Modifier.fillMaxWidth().height(30.dp), contentAlignment = Alignment.CenterStart) {
            Text(s.loading, color = palette.faint, fontSize = 10.sp)
        }
    }
}
