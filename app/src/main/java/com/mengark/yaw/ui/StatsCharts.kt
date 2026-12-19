package com.mengark.yaw.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mengark.yaw.data.DayPoint
import com.mengark.yaw.data.HourPoint
import com.mengark.yaw.i18n.LocalYawStrings
import kotlin.math.atan2

@Composable
fun SectionTitle(
    text: String,
    topPadding: Dp = 24.dp,
    legend: List<Pair<Color, String>> = emptyList(),
) {
    val palette = yawPalette()
    Spacer(Modifier.height(topPadding))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = palette.muted, fontSize = 12.sp)
        if (legend.isNotEmpty()) {
            Spacer(Modifier.weight(1f))
            legend.forEachIndexed { index, (color, label) ->
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(color),
                )
                Spacer(Modifier.width(4.dp))
                Text(label, color = palette.faint, fontSize = 10.sp)
                if (index != legend.lastIndex) Spacer(Modifier.width(10.dp))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
fun EmptyLine() {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    Text(s.empty, color = palette.faint, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
}

/** 两档滑槽：滑块随档位滑动，文字颜色同步过渡。 */
@Composable
fun SlideToggle(labels: List<String>, index: Int, onIndex: (Int) -> Unit) {
    val palette = yawPalette()
    BoxWithConstraints(
        modifier = Modifier
            .width(176.dp)
            .height(30.dp),
    ) {
        val fraction by animateFloatAsState(
            targetValue = index.toFloat(),
            animationSpec = tween(200, easing = FastOutSlowInEasing),
            label = "toggleThumb",
        )
        val thumbWidth = (maxWidth - 4.dp) / labels.size
        Box(
            modifier = Modifier
                .offset(x = 2.dp + thumbWidth * fraction, y = 2.dp)
                .width(thumbWidth)
                .height(26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(palette.accent),
        )
        Row(Modifier.matchParentSize()) {
            labels.forEachIndexed { i, label ->
                val active = i == index
                val color by animateColorAsState(
                    targetValue = if (active) palette.onAccent else palette.muted,
                    animationSpec = tween(200),
                    label = "toggleText",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onIndex(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = color,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                        autoSize = TextAutoSize.StepBased(
                            minFontSize = 9.sp,
                            maxFontSize = 12.sp,
                            stepSize = 0.5.sp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
fun DonutChart(
    slices: List<DonutSlice>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 124.dp,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    val total = slices.sumOf { it.durationMs }
    if (total <= 0L) return
    val dim by animateFloatAsState(
        targetValue = if (selected >= 0) 1f else 0f,
        animationSpec = tween(160),
        label = "donutDim",
    )
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(slices, selected) {
                    detectTapGestures { position ->
                        val radius = size.width / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val delta = position - center
                        if (delta.getDistance() < radius * 0.30f) {
                            onSelect(-1)
                            return@detectTapGestures
                        }
                        if (delta.getDistance() > radius + 2.dp.toPx()) return@detectTapGestures
                        var angle = Math.toDegrees(atan2(delta.y.toDouble(), delta.x.toDouble()))
                            .toFloat() + 90f
                        if (angle < 0f) angle += 360f
                        var acc = 0f
                        var hit = -1
                        slices.forEachIndexed { i, slice ->
                            val sweep = 360f * slice.durationMs / total
                            if (hit < 0 && angle >= acc && angle < acc + sweep) hit = i
                            acc += sweep
                        }
                        if (hit >= 0) onSelect(if (hit == selected) -1 else hit)
                    }
                },
        ) {
            val ringRadius = size.minDimension / 2f - 10.dp.toPx()
            val normalStroke = 13.dp.toPx()
            val selectedStroke = 18.dp.toPx()
            var startAngle = -90f
            slices.forEachIndexed { i, slice ->
                val sweep = 360f * slice.durationMs / total
                val gap = if (slices.size > 1) 2.4f else 0f
                val begin = startAngle + gap / 2f
                val end = startAngle + sweep - gap / 2f
                val isSelected = i == selected
                val alpha = if (selected < 0 || isSelected) 1f else 1f - 0.68f * dim
                drawArc(
                    color = slice.color.copy(alpha = alpha),
                    startAngle = begin,
                    sweepAngle = (end - begin).coerceAtLeast(0.8f),
                    useCenter = false,
                    style = Stroke(
                        width = if (isSelected) selectedStroke else normalStroke,
                        cap = StrokeCap.Butt,
                    ),
                    topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                    size = Size(ringRadius * 2f, ringRadius * 2f),
                )
                startAngle += sweep
            }
        }
        val current = slices.getOrNull(selected)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(diameter - 44.dp),
        ) {
            if (current == null) {
                Text(
                    text = s.formatDurationCompact(total),
                    color = palette.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 10.sp,
                        maxFontSize = 15.sp,
                        stepSize = 0.5.sp,
                    ),
                )
                Text(s.monitored, color = palette.muted, fontSize = 9.sp, maxLines = 1)
            } else {
                Text(
                    text = shareText(current.durationMs, total),
                    color = palette.text,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = current.label,
                    color = palette.muted,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 趋势柱：单色柱状，点按选中某天并在下方给出读数。 */
@Composable
fun TrendChart(points: List<DayPoint>) {
    if (points.isEmpty() || points.all { it.sessions == 0 && it.foregroundMs == 0L }) {
        EmptyLine()
        return
    }
    val palette = yawPalette()
    val s = LocalYawStrings.current
    var selected by remember(points) { mutableIntStateOf(points.lastIndex) }
    val maxSessions = points.maxOf { it.sessions }.coerceAtLeast(1)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp)
            .pointerInput(points) {
                detectTapGestures { position ->
                    val slot = size.width.toFloat() / points.size
                    selected = (position.x / slot).toInt().coerceIn(0, points.lastIndex)
                }
            },
    ) {
        val baseline = 1.dp.toPx()
        drawLine(
            color = palette.track,
            start = Offset(0f, size.height - baseline / 2f),
            end = Offset(size.width, size.height - baseline / 2f),
            strokeWidth = baseline,
        )
        val slot = size.width / points.size
        val barWidth = (slot * 0.55f)
            .coerceAtMost(12.dp.toPx())
            .coerceAtLeast(1.dp.toPx())
        val usable = size.height - 4.dp.toPx()
        points.forEachIndexed { i, point ->
            val height = if (point.sessions == 0) {
                2.dp.toPx()
            } else {
                (usable * point.sessions / maxSessions).coerceAtLeast(2.dp.toPx())
            }
            val color = when {
                i == selected -> palette.accent
                point.sessions == 0 -> palette.barQuiet
                else -> palette.bar
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(slot * i + slot / 2f - barWidth / 2f, size.height - height),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(2.dp.toPx()),
            )
        }
    }
    Spacer(Modifier.height(7.dp))
    val point = points.getOrNull(selected) ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(datePointLabel(point.epochDay), color = palette.text, fontSize = 11.sp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = s.trendReadout(point.sessions, point.foregroundMs, point.warnings, point.intercepts),
            color = palette.muted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 时段堆叠柱：琥珀为提醒、锈色为拦截；点按选中某小时并在下方给出读数。 */
@Composable
fun HoursChart(points: List<HourPoint>) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    if (points.isEmpty()) {
        EmptyLine()
        return
    }
    val warnings = IntArray(24)
    val intercepts = IntArray(24)
    points.forEach { point ->
        if (point.hour in 0..23) {
            warnings[point.hour] = point.warnings
            intercepts[point.hour] = point.intercepts
        }
    }
    val busiest = (0 until 24).maxByOrNull { warnings[it] + intercepts[it] } ?: 0
    var selected by remember(points) { mutableIntStateOf(busiest) }
    var touched by remember(points) { mutableStateOf(false) }
    val maxTotal = (0 until 24).maxOf { warnings[it] + intercepts[it] }.coerceAtLeast(1)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .pointerInput(points) {
                detectTapGestures { position ->
                    val slot = size.width.toFloat() / 24f
                    selected = (position.x / slot).toInt().coerceIn(0, 23)
                    touched = true
                }
            },
    ) {
        val baseline = 1.dp.toPx()
        drawLine(
            color = palette.track,
            start = Offset(0f, size.height - baseline / 2f),
            end = Offset(size.width, size.height - baseline / 2f),
            strokeWidth = baseline,
        )
        val slot = size.width / 24f
        val barWidth = (slot * 0.55f)
            .coerceAtMost(11.dp.toPx())
            .coerceAtLeast(2.dp.toPx())
        val usable = size.height - 4.dp.toPx()
        for (hour in 0 until 24) {
            val warn = warnings[hour]
            val intercept = intercepts[hour]
            val x = slot * hour + slot / 2f - barWidth / 2f
            if (warn + intercept == 0) {
                drawRoundRect(
                    color = palette.barQuiet,
                    topLeft = Offset(x, size.height - 2.dp.toPx()),
                    size = Size(barWidth, 2.dp.toPx()),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
                continue
            }
            val alpha = if (touched && hour != selected) 0.35f else 1f
            val warnHeight = usable * warn / maxTotal
            val interceptHeight = usable * intercept / maxTotal
            var y = size.height
            if (warnHeight > 0f) {
                drawRoundRect(
                    color = palette.warn.copy(alpha = alpha),
                    topLeft = Offset(x, y - warnHeight),
                    size = Size(barWidth, warnHeight),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
                y -= warnHeight
            }
            if (interceptHeight > 0f) {
                drawRoundRect(
                    color = palette.intercept.copy(alpha = alpha),
                    topLeft = Offset(x, y - interceptHeight),
                    size = Size(barWidth, interceptHeight),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        listOf("00", "06", "12", "18").forEach { label ->
            Box(Modifier.weight(1f)) {
                Text(label, color = palette.faint, fontSize = 9.sp)
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(s.hourLabel(selected), color = palette.text, fontSize = 11.sp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = s.warnBlockCounts(warnings[selected], intercepts[selected]),
            color = palette.muted,
            fontSize = 11.sp,
        )
    }
}
