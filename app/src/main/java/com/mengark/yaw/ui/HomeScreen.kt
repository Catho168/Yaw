package com.mengark.yaw.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.mengark.yaw.i18n.LocalYawStrings
import kotlinx.coroutines.launch

data class AppEntry(val pkg: String, val label: String, val icon: ImageBitmap? = null)

@Composable
fun HomeScreen(
    apps: List<AppEntry>,
    selected: Set<String>,
    accessibilityOn: Boolean,
    modelConfigured: Boolean,
    onToggle: (String, Boolean) -> Unit,
    onStats: () -> Unit,
    onSettings: () -> Unit,
    onAccessibility: () -> Unit,
    onModel: () -> Unit,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps else apps.filter { it.label.contains(query, true) }
    }
    val sections = remember(filtered) { appSections(filtered) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg),
    ) {
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(s.appName, color = palette.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                text = s.stats,
                color = palette.muted,
                fontSize = 13.sp,
                modifier = Modifier.clickable(onClick = onStats).padding(8.dp),
            )
            Text(
                text = s.settings,
                color = palette.muted,
                fontSize = 13.sp,
                modifier = Modifier.clickable(onClick = onSettings).padding(8.dp),
            )
        }

        Spacer(Modifier.height(14.dp))
        Column(Modifier.padding(horizontal = 20.dp)) {
            StatusRow(s.accessibility, accessibilityOn, onAccessibility)
            StatusRow(s.model, modelConfigured, onModel)
        }

        Spacer(Modifier.height(16.dp))
        BasicTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            textStyle = TextStyle(color = palette.text, fontSize = 14.sp),
            cursorBrush = SolidColor(palette.text),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.panel)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    if (query.isEmpty()) {
                        Text(s.search, color = palette.muted, fontSize = 14.sp)
                    }
                    inner()
                }
            },
        )

        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp),
            ) {
                sections.forEach { section ->
                    item(key = "header:${section.letter}") {
                        Text(
                            text = section.letter.toString(),
                            color = palette.muted,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                        )
                    }
                    items(section.apps, key = { it.pkg }) { app ->
                        AppRow(app = app, checked = app.pkg in selected, onToggle = onToggle)
                    }
                }
            }
            if (query.isBlank() && sections.size >= 4) {
                // 仿通讯录索引：悬浮在列表上、贴右边缘、按列表全高均分，不占布局宽度。
                AlphabetIndex(
                    letters = sections.map { it.letter },
                    onPick = { letter ->
                        val target = sections.indexOfFirst { it.letter == letter }
                        if (target >= 0) {
                            var index = 0
                            for (i in 0 until target) index += 1 + sections[i].apps.size
                            scope.launch { listState.scrollToItem(index) }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .padding(vertical = 6.dp)
                        .width(20.dp),
                )
            }
        }
    }
}

@Composable
private fun AppRow(app: AppEntry, checked: Boolean, onToggle: (String, Boolean) -> Unit) {
    val palette = yawPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppBadge(app)
        Spacer(Modifier.width(12.dp))
        Text(
            text = app.label,
            color = palette.text,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = { onToggle(app.pkg, it) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onAccent,
                checkedTrackColor = palette.accent,
                checkedBorderColor = palette.accent,
                uncheckedThumbColor = palette.switchUncheckedThumb,
                uncheckedTrackColor = palette.switchUncheckedTrack,
                uncheckedBorderColor = palette.faint,
            ),
        )
    }
}

/**
 * 通讯录式字母索引：常隐，只有按上右侧字母带时才淡入；每个字母占等高槽位、
 * 铺满列表高度；触按的字母浮起为白色圆片，与全局“选中即白底深字”的语言一致。
 */
@Composable
private fun AlphabetIndex(
    letters: List<Char>,
    onPick: (Char) -> Unit,
    modifier: Modifier = Modifier,
) {
    var active by remember { mutableStateOf<Char?>(null) }
    val palette = yawPalette()
    val alpha by animateFloatAsState(
        targetValue = if (active != null) 1f else 0f,
        animationSpec = tween(if (active != null) 120 else 220),
        label = "indexAlpha",
    )
    Column(
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .pointerInput(letters) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun pick(y: Float) {
                        val i = ((y / size.height) * letters.size).toInt().coerceIn(0, letters.lastIndex)
                        val letter = letters[i]
                        if (letter != active) {
                            active = letter
                            onPick(letter)
                        }
                    }
                    pick(down.position.y)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        pick(change.position.y)
                        change.consume()
                    }
                    active = null
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        letters.forEach { letter ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (letter == active) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(palette.accent),
                    )
                }
                Text(
                    text = letter.toString(),
                    color = if (letter == active) palette.onAccent else palette.muted,
                    fontSize = 10.sp,
                    fontWeight = if (letter == active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, onClick: () -> Unit) {
    val palette = yawPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (ok) palette.statusOk else palette.statusBad),
        )
        Text(label, color = palette.muted, fontSize = 12.sp)
    }
}

@Composable
private fun AppBadge(app: AppEntry) {
    val palette = yawPalette()
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(palette.badge),
        contentAlignment = Alignment.Center,
    ) {
        val icon = app.icon
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)),
            )
        } else {
            Text(app.label.take(1), color = palette.muted, fontSize = 14.sp)
        }
    }
}

fun launchableApps(context: Context, ownPackage: String): List<AppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .asSequence()
        .mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == ownPackage) return@mapNotNull null
            AppEntry(pkg, info.loadLabel(pm).toString(), loadIcon(pm, info))
        }
        .distinctBy { it.pkg }
        .toList()
}

private fun loadIcon(pm: android.content.pm.PackageManager, info: android.content.pm.ResolveInfo): ImageBitmap? =
    runCatching {
        info.loadIcon(pm).toBitmap(width = ICON_PX, height = ICON_PX).asImageBitmap()
    }.getOrNull()

private const val ICON_PX = 96

/** 无障碍服务当前是否在系统设置里处于开启状态。 */
fun accessibilityEnabled(context: Context): Boolean {
    val expected = "${context.packageName}/${com.mengark.yaw.service.YawAccessibilityService::class.java.name}"
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
}

fun openAccessibilitySettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
