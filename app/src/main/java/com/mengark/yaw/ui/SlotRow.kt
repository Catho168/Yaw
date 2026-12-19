package com.mengark.yaw.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 所有选择模块共用的滑钮宽度：等宽才能在不同选项数之间保持同一手感，
 * 46dp 保证 4 个选项 + 标签在 320dp 内容宽度内仍有余量。
 */
private val SlotThumbWidth = 46.dp
private val SlotHeight = 30.dp
private val SlotPad = 2.dp

/** 标签在左、滑槽在右的选择行。 */
@Composable
fun <T> SlotRow(
    label: String,
    options: List<Pair<T, String>>,
    current: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = yawPalette()
    val index = options.indexOfFirst { it.first == current }.coerceAtLeast(0)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = palette.text, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        SlotToggle(
            labels = options.map { it.second },
            index = index,
            onIndex = { i -> onSelect(options[i].first) },
        )
    }
}

@Composable
private fun SlotToggle(labels: List<String>, index: Int, onIndex: (Int) -> Unit) {
    val palette = yawPalette()
    val fraction by animateFloatAsState(
        targetValue = index.toFloat(),
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "slotThumb",
    )
    Box(
        modifier = Modifier
            .width(SlotThumbWidth * labels.size + SlotPad * 2)
            .height(SlotHeight),
    ) {
        Box(
            modifier = Modifier
                .offset(x = SlotPad + SlotThumbWidth * fraction, y = SlotPad)
                .width(SlotThumbWidth)
                .height(SlotHeight - SlotPad * 2)
                .clip(RoundedCornerShape(7.dp))
                .background(palette.accent),
        )
        Row(
            modifier = Modifier
                .matchParentSize()
                .padding(horizontal = SlotPad),
        ) {
            labels.forEachIndexed { i, label ->
                val color by animateColorAsState(
                    targetValue = if (i == index) palette.onAccent else palette.muted,
                    animationSpec = tween(200),
                    label = "slotText$i",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onIndex(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = color,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                        autoSize = TextAutoSize.StepBased(
                            minFontSize = 8.sp,
                            maxFontSize = 12.sp,
                            stepSize = 0.5.sp,
                        ),
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
            }
        }
    }
}
