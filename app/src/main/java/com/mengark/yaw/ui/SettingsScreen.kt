package com.mengark.yaw.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mengark.yaw.data.AppLanguage
import com.mengark.yaw.data.Retention
import com.mengark.yaw.data.Settings
import com.mengark.yaw.data.ThemeMode
import com.mengark.yaw.i18n.LocalYawStrings
import com.mengark.yaw.judge.JudgeResult
import com.mengark.yaw.judge.Presets
import com.mengark.yaw.judge.Protocol
import com.mengark.yaw.judge.ProviderPreset
import com.mengark.yaw.session.Strictness
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settings: Settings,
    onBack: () -> Unit,
    onStrictness: (Strictness) -> Unit,
    onFirstCheck: (Long) -> Unit,
    onCheckInterval: (Long) -> Unit,
    onCooldown: (Long) -> Unit,
    onSuspendGrace: (Long) -> Unit,
    onResetTimings: () -> Unit,
    onRetention: (Retention) -> Unit,
    onSaveReason: (Boolean) -> Unit,
    onShowRecentPurposes: (Boolean) -> Unit,
    onClearRecords: () -> Unit,
    onModel: () -> Unit,
    onIsland: () -> Unit,
    onThemeMode: (ThemeMode) -> Unit,
    onLanguage: (AppLanguage) -> Unit,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.settings, color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                s.back,
                color = palette.muted,
                fontSize = 13.sp,
                modifier = Modifier.clickable(onClick = onBack).padding(8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))

        RowItem(
            s.model,
            if (settings.modelConfigured) settings.protocol.key + " · " + settings.model else s.notConfigured,
            onModel,
        )
        RowItem(
            label = s.monitorRing,
            value = "${s.islandAnchorLabel(settings.islandAnchor)} · ${s.islandMotionLabel(settings.islandMotion)}",
            onClick = onIsland,
        )

        SectionLabel(s.general)
        SlotRow(
            label = s.appearance,
            options = listOf(
                ThemeMode.SYSTEM to s.themeSystem,
                ThemeMode.LIGHT to s.themeLight,
                ThemeMode.DARK to s.themeDark,
            ),
            current = settings.themeMode,
            onSelect = onThemeMode,
        )
        SlotRow(
            label = s.languageLabel,
            options = listOf(
                AppLanguage.ZH to "中文",
                AppLanguage.EN to "English",
            ),
            current = settings.language,
            onSelect = onLanguage,
        )

        SectionLabel(s.supervision, actionLabel = s.resetDefaults, onAction = onResetTimings)
        SlotRow(
            label = s.strictness,
            options = Strictness.entries.map { it to s.strictnessLabel(it) },
            current = settings.strictness,
            onSelect = onStrictness,
        )
        DurationRow(
            label = s.firstCheck,
            value = (settings.firstCheckMs / 1_000L).toInt(),
            unit = s.secondsUnit,
            range = 10..1800,
        ) { onFirstCheck(it * 1_000L) }
        DurationRow(
            label = s.interval,
            value = (settings.checkIntervalMs / 60_000L).toInt(),
            unit = s.minutesUnit,
            range = 1..60,
        ) { onCheckInterval(it * 60_000L) }
        DurationRow(
            label = s.cooldown,
            value = (settings.cooldownMs / 60_000L).toInt(),
            unit = s.minutesUnit,
            range = 1..60,
        ) { onCooldown(it * 60_000L) }
        DurationRow(
            label = s.suspendGrace,
            value = (settings.suspendGraceMs / 60_000L).toInt(),
            unit = s.minutesUnit,
            range = 1..60,
        ) { onSuspendGrace(it * 60_000L) }
        SlotRow(
            label = s.showRecentPurposes,
            options = listOf(true to s.on, false to s.off),
            current = settings.showRecentPurposes,
            onSelect = onShowRecentPurposes,
        )
        SectionLabel(s.stats)
        SlotRow(
            label = s.records,
            options = Retention.entries.map { it to s.retentionLabel(it) },
            current = settings.retention,
            onSelect = onRetention,
        )
        SlotRow(
            label = s.saveReason,
            options = listOf(true to s.on, false to s.off),
            current = settings.saveReason,
            onSelect = onSaveReason,
        )
        Spacer(Modifier.height(8.dp))
        RowItem(s.clearRecords, "", onClearRecords)
        Spacer(Modifier.height(20.dp))
        TextRow(s.about, s.versionValue)
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun SectionLabel(
    text: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = yawPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 22.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = palette.muted, fontSize = 11.sp)
        Spacer(Modifier.weight(1f))
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                color = palette.muted,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
    }
}

/** 数字时长输入：失焦或按完成时提交并夹到允许范围。 */
@Composable
private fun DurationRow(
    label: String,
    value: Int,
    unit: String,
    range: IntRange,
    onCommit: (Int) -> Unit,
) {
    val palette = yawPalette()
    var text by remember(value) { mutableStateOf(value.toString()) }
    val focusManager = LocalFocusManager.current
    fun commit() {
        val clamped = (text.toIntOrNull() ?: value).coerceIn(range.first, range.last)
        text = clamped.toString()
        if (clamped != value) onCommit(clamped)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = palette.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        BasicTextField(
            value = text,
            onValueChange = { input ->
                if (input.length <= 4 && input.all { it.isDigit() }) text = input
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                commit()
                focusManager.clearFocus()
            }),
            textStyle = TextStyle(color = palette.text, fontSize = 13.sp, textAlign = TextAlign.End),
            cursorBrush = SolidColor(palette.text),
            modifier = Modifier
                .width(52.dp)
                .onFocusChanged { if (!it.isFocused) commit() },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.panel)
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                ) { inner() }
            },
        )
        Spacer(Modifier.width(6.dp))
        Text(unit, color = palette.muted, fontSize = 12.sp, modifier = Modifier.width(28.dp))
    }
}

@Composable
private fun RowItem(label: String, value: String, onClick: () -> Unit) {
    val palette = yawPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = palette.text, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = palette.muted, fontSize = 13.sp)
    }
}

@Composable
private fun TextRow(label: String, value: String) {
    val palette = yawPalette()
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        Text(label, color = palette.text, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = palette.muted, fontSize = 13.sp)
    }
}

@Composable
fun ModelScreen(
    settings: Settings,
    onBack: () -> Unit,
    onSave: (Protocol, String, String, String) -> Unit,
    onTest: (suspend (Protocol, String, String, String) -> JudgeResult)? = null,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    var protocol by remember(settings.protocol) { mutableStateOf(settings.protocol) }
    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var model by remember(settings.model) { mutableStateOf(settings.model) }
    var apiKey by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.model, color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                text = s.back,
                color = palette.muted,
                fontSize = 13.sp,
                modifier = Modifier
                    .clickable {
                        onSave(protocol, baseUrl, model, apiKey)
                        onBack()
                    }
                    .padding(8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))

        Text(s.protocolLabel, color = palette.text, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Protocol.entries.forEach { entry ->
                val active = entry == protocol
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (active) palette.accent else palette.panel)
                        .clickable { protocol = entry }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        entry.key,
                        color = if (active) palette.onAccent else palette.muted,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        if (protocol == Protocol.OPENAI) {
            Spacer(Modifier.height(16.dp))
            Text(s.presets, color = palette.text, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Presets.all.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { preset ->
                            PresetCell(
                                preset = preset,
                                active = baseUrl.trim().trimEnd('/') == preset.baseUrl.trimEnd('/') &&
                                    model.trim() == preset.model,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    baseUrl = preset.baseUrl
                                    model = preset.model
                                },
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Field(s.baseUrl, baseUrl) { baseUrl = it }
        Field(s.model, model) { model = it }
        Field(s.apiKey, apiKey, secret = true) { apiKey = it }

        Spacer(Modifier.height(10.dp))
        result?.let {
            Text(it, color = palette.muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.panel)
                    .clickable(enabled = !testing && onTest != null) {
                        testing = true
                        result = null
                        onSave(protocol, baseUrl, model, apiKey)
                        scope.launch {
                            val test = onTest
                            val reply = if (test == null) {
                                null
                            } else {
                                runCatching { test(protocol, baseUrl, model, apiKey) }.getOrNull()
                            }
                            result = when (reply) {
                                is JudgeResult.Ok -> s.testSuccess(reply.verdict.name.lowercase(), reply.latencyMs)
                                is JudgeResult.Failed -> s.testFailure(reply.category)
                                null -> s.testNoResult
                            }
                            testing = false
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(if (testing) s.testing else s.test, color = palette.text, fontSize = 13.sp)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.accent)
                    .clickable {
                        onSave(protocol, baseUrl, model, apiKey)
                        onBack()
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(s.save, color = palette.onAccent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun PresetCell(
    preset: ProviderPreset,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = yawPalette()
    val s = LocalYawStrings.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) palette.accent else palette.panel)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(preset.iconRes),
            contentDescription = null,
            tint = if (active) palette.onAccent else palette.muted,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = s.presetName(preset.id, preset.label),
            color = if (active) palette.onAccent else palette.muted,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    val palette = yawPalette()
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(label, color = palette.text, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = palette.text, fontSize = 13.sp),
            cursorBrush = SolidColor(palette.text),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.panel)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) { inner() }
            },
        )
    }
}
