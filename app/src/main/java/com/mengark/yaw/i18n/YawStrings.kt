package com.mengark.yaw.i18n

import androidx.compose.runtime.staticCompositionLocalOf
import com.mengark.yaw.data.AppLanguage
import com.mengark.yaw.data.IslandAnchor
import com.mengark.yaw.data.IslandMotion
import com.mengark.yaw.data.Retention
import com.mengark.yaw.data.StatsWindow
import com.mengark.yaw.session.ERROR_AUTH
import com.mengark.yaw.session.ERROR_CAPTURE
import com.mengark.yaw.session.ERROR_NETWORK
import com.mengark.yaw.session.ERROR_NOT_CONFIGURED
import com.mengark.yaw.session.ERROR_OTHER
import com.mengark.yaw.session.ERROR_PARSE
import com.mengark.yaw.session.ERROR_QUOTA
import com.mengark.yaw.session.ERROR_SAFETY
import com.mengark.yaw.session.ERROR_TIMEOUT
import com.mengark.yaw.session.Strictness
import com.mengark.yaw.session.Verdict
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

interface YawStrings {
    val language: AppLanguage
    val appName: String
    val back: String

    // Home
    val stats: String
    val settings: String
    val accessibility: String
    val model: String
    val search: String

    // Settings
    val notConfigured: String
    val monitorRing: String
    val general: String
    val appearance: String
    val themeSystem: String
    val themeLight: String
    val themeDark: String
    val languageLabel: String
    val supervision: String
    val resetDefaults: String
    val strictness: String
    val firstCheck: String
    val interval: String
    val cooldown: String
    val suspendGrace: String
    val secondsUnit: String
    val minutesUnit: String
    val records: String
    val saveReason: String
    val showRecentPurposes: String
    val on: String
    val off: String
    val clearRecords: String
    val about: String
    val versionValue: String

    // Model
    val protocolLabel: String
    val presets: String
    val baseUrl: String
    val apiKey: String
    val test: String
    val testing: String
    val save: String
    val testSuccessPrefix: String
    val testFailedPrefix: String
    val testNoResult: String

    // Island
    val preset: String
    val horizontal: String
    val vertical: String
    val dotSize: String
    val ringWidth: String
    val ringRadius: String
    val motion: String
    val haptics: String
    val demoPurpose: String

    // Stats
    val trend: String
    val byApp: String
    val byPurpose: String
    val other: String
    val viewDetails: String
    val monitored: String
    val compliance: String
    val sessions: String
    val warnings: String
    val blocks: String
    val hours: String
    val empty: String
    val loading: String
    val today: String
    val yesterday: String
    val timelineProcess: String
    val recordTitle: String
    val start: String
    val end: String
    val onTask: String
    val offTask: String
    val unclear: String
    val failed: String
    val warningTag: String
    val blockTag: String

    // Overlay
    val monitorStatus: String
    val judgingStatus: String
    val changePurpose: String
    val acknowledge: String
    val warningTitle: String
    val unavailable: String
    val notCounted: String
    val retry: String
    val budgetStopped: String
    val promptTitle: String
    val modelNotConfigured: String
    val configure: String
    val startAction: String
    val leaveAction: String

    fun strictnessLabel(value: Strictness): String
    fun retentionLabel(value: Retention): String
    fun islandAnchorLabel(value: IslandAnchor): String
    fun islandMotionLabel(value: IslandMotion): String
    fun statsWindowLabel(window: StatsWindow): String
    fun presetName(id: String, fallback: String): String
    fun formatDuration(ms: Long): String
    fun formatDurationCompact(ms: Long): String
    fun dayTitle(epochDay: Long, today: Long): String
    fun endReasonLabel(reason: String?): String?
    fun errorTitle(category: String): String
    fun errorAdvice(category: String): String
    fun testSuccess(verdict: String, latencyMs: Long): String
    fun testFailure(category: String): String
    fun originalPurpose(purpose: String): String
    fun interceptBody(countdown: String): String
    fun budgetText(limit: Int): String
    fun hourLabel(hour: Int): String
    fun trendReadout(sessions: Int, durationMs: Long, warnings: Int, intercepts: Int): String
    fun warnBlockCounts(warnings: Int, intercepts: Int): String
    fun warningCount(n: Int): String
    fun blockCount(n: Int): String
    fun breakdownMeta(sessions: Int, warnings: Int, intercepts: Int, compliance: String): String
    fun detailMeta(time: String, durationMs: Long, warnings: Int, intercepts: Int): String

    fun verdictText(verdict: Verdict?, effective: Verdict?): String {
        val base = when (verdict) {
            Verdict.ON_TASK -> onTask
            Verdict.OFF_TASK -> offTask
            Verdict.UNCLEAR -> unclear
            null -> failed
        }
        if (effective == null || effective == verdict) return base
        return base + " → " + when (effective) {
            Verdict.ON_TASK -> onTask
            Verdict.OFF_TASK -> offTask
            Verdict.UNCLEAR -> unclear
        }
    }
}

private val DayFormat = DateTimeFormatter.ofPattern("MM-dd")
private val YearDayFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")

private fun dayTitleText(
    epochDay: Long,
    today: Long,
    todayWord: String,
    yesterdayWord: String,
    zone: ZoneId = ZoneId.systemDefault(),
): String = when (epochDay) {
    today -> todayWord
    today - 1 -> yesterdayWord
    else -> {
        val date = LocalDate.ofEpochDay(epochDay)
        if (date.year == LocalDate.now(zone).year) date.format(DayFormat) else date.format(YearDayFormat)
    }
}

object ZhStrings : YawStrings {
    override val language = AppLanguage.ZH
    override val appName = "偏航"
    override val back = "返回"

    override val stats = "统计"
    override val settings = "设置"
    override val accessibility = "无障碍"
    override val model = "模型"
    override val search = "搜索"

    override val notConfigured = "未配置"
    override val monitorRing = "监控环"
    override val general = "通用"
    override val appearance = "外观"
    override val themeSystem = "跟随"
    override val themeLight = "浅色"
    override val themeDark = "深色"
    override val languageLabel = "语言"
    override val supervision = "监督"
    override val resetDefaults = "还原默认"
    override val strictness = "严格度"
    override val firstCheck = "首检"
    override val interval = "周期"
    override val cooldown = "冷却"
    override val suspendGrace = "退出应用后停止监控"
    override val secondsUnit = "秒"
    override val minutesUnit = "分钟"
    override val records = "记录"
    override val saveReason = "保存判定理由"
    override val showRecentPurposes = "展示最近的目的"
    override val on = "开"
    override val off = "关"
    override val clearRecords = "清除记录"
    override val about = "关于"
    override val versionValue = "偏航 0.1.0"

    override val protocolLabel = "协议"
    override val presets = "预设"
    override val baseUrl = "地址"
    override val apiKey = "密钥"
    override val test = "测试"
    override val testing = "测试中"
    override val save = "保存"
    override val testSuccessPrefix = "成功"
    override val testFailedPrefix = "失败"
    override val testNoResult = "失败 · 未返回结果"

    override val preset = "预设"
    override val horizontal = "水平"
    override val vertical = "垂直"
    override val dotSize = "点大小"
    override val ringWidth = "环粗"
    override val ringRadius = "环半径"
    override val motion = "动效"
    override val haptics = "震动反馈"
    override val demoPurpose = "查资料"

    override val trend = "趋势"
    override val byApp = "按应用"
    override val byPurpose = "按目的"
    override val other = "其他"
    override val viewDetails = "查看详情"
    override val monitored = "监控时长"
    override val compliance = "符合目的"
    override val sessions = "会话"
    override val warnings = "提醒"
    override val blocks = "拦截"
    override val hours = "时段"
    override val empty = "暂无记录"
    override val loading = "加载中"
    override val today = "今天"
    override val yesterday = "昨天"
    override val timelineProcess = "过程"
    override val recordTitle = "记录"
    override val start = "开始"
    override val end = "结束"
    override val onTask = "符合"
    override val offTask = "偏航"
    override val unclear = "不确定"
    override val failed = "失败"
    override val warningTag = " · 提醒"
    override val blockTag = " · 拦截"

    override val monitorStatus = "监控中"
    override val judgingStatus = "判定中"
    override val changePurpose = "改目的"
    override val acknowledge = "知道了"
    override val warningTitle = "偏航"
    override val unavailable = "判定不可用"
    override val notCounted = "本轮未计入偏航"
    override val retry = "重试"
    override val budgetStopped = "今日判定已停"
    override val promptTitle = "你准备？"
    override val modelNotConfigured = "模型未配置"
    override val configure = "配置"
    override val startAction = "开始"
    override val leaveAction = "离开"

    override fun strictnessLabel(value: Strictness): String = when (value) {
        Strictness.LOOSE -> "宽松"
        Strictness.STANDARD -> "标准"
        Strictness.STRICT -> "严格"
    }

    override fun retentionLabel(value: Retention): String = when (value) {
        Retention.D30 -> "30天"
        Retention.D90 -> "90天"
        Retention.D365 -> "365天"
        Retention.FOREVER -> "永久"
    }

    override fun islandAnchorLabel(value: IslandAnchor): String = when (value) {
        IslandAnchor.AUTO -> "自动"
        IslandAnchor.TOP_CENTER -> "居中"
        IslandAnchor.TOP_LEFT -> "左上"
        IslandAnchor.TOP_RIGHT -> "右上"
        IslandAnchor.LEFT -> "左侧"
        IslandAnchor.RIGHT -> "右侧"
        IslandAnchor.BOTTOM_CENTER -> "底部"
    }

    override fun islandMotionLabel(value: IslandMotion): String = when (value) {
        IslandMotion.SPRING -> "灵动"
        IslandMotion.SOFT -> "轻柔"
        IslandMotion.OFF -> "关闭"
    }

    override fun statsWindowLabel(window: StatsWindow): String = when (window.days) {
        7 -> "7天"
        30 -> "30天"
        90 -> "90天"
        else -> "全部"
    }

    override fun presetName(id: String, fallback: String): String = fallback

    override fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "0 分"
        val minutes = ms / 60_000L
        if (minutes < 60) return "$minutes 分"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0L) "$hours 时" else "$hours 时 $rest 分"
    }

    override fun formatDurationCompact(ms: Long): String {
        if (ms <= 0L) return "0分"
        val minutes = ms / 60_000L
        if (minutes < 60) return "${minutes}分"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0L) "${hours}时" else "${hours}时${rest}分"
    }

    override fun dayTitle(epochDay: Long, today: Long): String =
        dayTitleText(epochDay, today, this.today, this.yesterday)

    override fun endReasonLabel(reason: String?): String? = when (reason) {
        "left" -> "离开"
        "intercepted" -> "拦截"
        "replaced" -> "切换"
        "purpose_changed" -> "改目的"
        "service_stopped" -> "服务停止"
        "deselected" -> "取消勾选"
        else -> null
    }

    override fun errorTitle(category: String): String = when (category) {
        ERROR_CAPTURE -> "截图失败"
        ERROR_NETWORK -> "网络不可达"
        ERROR_AUTH -> "密钥无效"
        ERROR_QUOTA -> "额度受限"
        ERROR_SAFETY -> "内容被拦截"
        ERROR_PARSE -> "返回格式异常"
        ERROR_TIMEOUT -> "请求超时"
        ERROR_NOT_CONFIGURED -> "模型未配置"
        else -> "判定失败"
    }

    override fun errorAdvice(category: String): String = when (category) {
        ERROR_CAPTURE -> "本轮已跳过"
        ERROR_NETWORK -> "检查网络后重试"
        ERROR_AUTH -> "检查密钥后重试"
        ERROR_QUOTA -> "稍后再试或更换模型"
        ERROR_SAFETY -> "本轮已跳过"
        ERROR_PARSE -> "确认模型支持看图"
        ERROR_TIMEOUT -> "稍后重试"
        ERROR_NOT_CONFIGURED -> "配置后继续判定"
        else -> "稍后重试"
    }

    override fun testSuccess(verdict: String, latencyMs: Long): String =
        "$testSuccessPrefix · $verdict · ${latencyMs}ms"

    override fun testFailure(category: String): String =
        "$testFailedPrefix · ${errorTitle(category)}\n${errorAdvice(category)}"

    override fun originalPurpose(purpose: String): String = "原目的：$purpose"

    override fun interceptBody(countdown: String): String = "航行已锁定，$countdown 后方可重新启航"

    override fun budgetText(limit: Int): String = "请求次数已达上限（$limit）"

    override fun hourLabel(hour: Int): String = "%02d时".format(hour)

    override fun trendReadout(sessions: Int, durationMs: Long, warnings: Int, intercepts: Int): String =
        "会话 $sessions · ${formatDuration(durationMs)} · 提醒 $warnings · 拦截 $intercepts"

    override fun warnBlockCounts(warnings: Int, intercepts: Int): String =
        "提醒 $warnings · 拦截 $intercepts"

    override fun warningCount(n: Int): String = "提醒 $n"

    override fun blockCount(n: Int): String = "拦截 $n"

    override fun breakdownMeta(sessions: Int, warnings: Int, intercepts: Int, compliance: String): String =
        "$sessions 次 · 提醒 $warnings · 拦截 $intercepts · 符合 $compliance"

    override fun detailMeta(time: String, durationMs: Long, warnings: Int, intercepts: Int): String =
        "$time · ${formatDuration(durationMs)} · 提醒 $warnings · 拦截 $intercepts"
}

object EnStrings : YawStrings {
    override val language = AppLanguage.EN
    override val appName = "Yaw"
    override val back = "Back"

    override val stats = "Stats"
    override val settings = "Settings"
    override val accessibility = "Accessibility"
    override val model = "Model"
    override val search = "Search"

    override val notConfigured = "Not configured"
    override val monitorRing = "Monitor ring"
    override val general = "General"
    override val appearance = "Appearance"
    override val themeSystem = "System"
    override val themeLight = "Light"
    override val themeDark = "Dark"
    override val languageLabel = "Language"
    override val supervision = "Supervision"
    override val resetDefaults = "Reset defaults"
    override val strictness = "Strictness"
    override val firstCheck = "First check"
    override val interval = "Interval"
    override val cooldown = "Cooldown"
    override val suspendGrace = "Stop after leaving"
    override val secondsUnit = "s"
    override val minutesUnit = "min"
    override val records = "Records"
    override val saveReason = "Save reasons"
    override val showRecentPurposes = "Show recent purposes"
    override val on = "On"
    override val off = "Off"
    override val clearRecords = "Clear records"
    override val about = "About"
    override val versionValue = "Yaw 0.1.0"

    override val protocolLabel = "Protocol"
    override val presets = "Presets"
    override val baseUrl = "Base URL"
    override val apiKey = "API key"
    override val test = "Test"
    override val testing = "Testing"
    override val save = "Save"
    override val testSuccessPrefix = "OK"
    override val testFailedPrefix = "Failed"
    override val testNoResult = "Failed · no result"

    override val preset = "Preset"
    override val horizontal = "Horizontal"
    override val vertical = "Vertical"
    override val dotSize = "Dot size"
    override val ringWidth = "Ring width"
    override val ringRadius = "Ring radius"
    override val motion = "Motion"
    override val haptics = "Haptics"
    override val demoPurpose = "Research"

    override val trend = "Trend"
    override val byApp = "By app"
    override val byPurpose = "By purpose"
    override val other = "Other"
    override val viewDetails = "Details"
    override val monitored = "Monitored"
    override val compliance = "On task"
    override val sessions = "Sessions"
    override val warnings = "Warnings"
    override val blocks = "Blocks"
    override val hours = "Hours"
    override val empty = "No records"
    override val loading = "Loading"
    override val today = "Today"
    override val yesterday = "Yesterday"
    override val timelineProcess = "Timeline"
    override val recordTitle = "Record"
    override val start = "Start"
    override val end = "End"
    override val onTask = "On task"
    override val offTask = "Off task"
    override val unclear = "Unclear"
    override val failed = "Failed"
    override val warningTag = " · Warning"
    override val blockTag = " · Block"

    override val monitorStatus = "Monitoring"
    override val judgingStatus = "Checking"
    override val changePurpose = "Change purpose"
    override val acknowledge = "Got it"
    override val warningTitle = "Off course"
    override val unavailable = "Judging unavailable"
    override val notCounted = "Not counted this round"
    override val retry = "Retry"
    override val budgetStopped = "Daily limit reached"
    override val promptTitle = "What's your purpose?"
    override val modelNotConfigured = "Model not configured"
    override val configure = "Configure"
    override val startAction = "Start"
    override val leaveAction = "Leave"

    override fun strictnessLabel(value: Strictness): String = when (value) {
        Strictness.LOOSE -> "Loose"
        Strictness.STANDARD -> "Normal"
        Strictness.STRICT -> "Strict"
    }

    override fun retentionLabel(value: Retention): String = when (value) {
        Retention.D30 -> "30d"
        Retention.D90 -> "90d"
        Retention.D365 -> "365d"
        Retention.FOREVER -> "Always"
    }

    override fun islandAnchorLabel(value: IslandAnchor): String = when (value) {
        IslandAnchor.AUTO -> "Auto"
        IslandAnchor.TOP_CENTER -> "Center"
        IslandAnchor.TOP_LEFT -> "Left"
        IslandAnchor.TOP_RIGHT -> "Right"
        IslandAnchor.LEFT -> "Left"
        IslandAnchor.RIGHT -> "Right"
        IslandAnchor.BOTTOM_CENTER -> "Bottom"
    }

    override fun islandMotionLabel(value: IslandMotion): String = when (value) {
        IslandMotion.SPRING -> "Vivid"
        IslandMotion.SOFT -> "Gentle"
        IslandMotion.OFF -> "Off"
    }

    override fun statsWindowLabel(window: StatsWindow): String = when (window.days) {
        7 -> "7d"
        30 -> "30d"
        90 -> "90d"
        else -> "All"
    }

    override fun presetName(id: String, fallback: String): String = when (id) {
        "zhipu" -> "Bigmodel"
        "qwen" -> "Alibaba Bailian"
        else -> fallback
    }

    override fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "0m"
        val minutes = ms / 60_000L
        if (minutes < 60) return "${minutes}m"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0L) "${hours}h" else "${hours}h ${rest}m"
    }

    override fun formatDurationCompact(ms: Long): String {
        if (ms <= 0L) return "0m"
        val minutes = ms / 60_000L
        if (minutes < 60) return "${minutes}m"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0L) "${hours}h" else "${hours}h${rest}m"
    }

    override fun dayTitle(epochDay: Long, today: Long): String =
        dayTitleText(epochDay, today, this.today, this.yesterday)

    override fun endReasonLabel(reason: String?): String? = when (reason) {
        "left" -> "Left"
        "intercepted" -> "Blocked"
        "replaced" -> "Switched"
        "purpose_changed" -> "Purpose changed"
        "service_stopped" -> "Service stopped"
        "deselected" -> "Deselected"
        else -> null
    }

    override fun errorTitle(category: String): String = when (category) {
        ERROR_CAPTURE -> "Capture failed"
        ERROR_NETWORK -> "Network unreachable"
        ERROR_AUTH -> "Invalid API key"
        ERROR_QUOTA -> "Quota limited"
        ERROR_SAFETY -> "Blocked by safety"
        ERROR_PARSE -> "Invalid response"
        ERROR_TIMEOUT -> "Request timed out"
        ERROR_NOT_CONFIGURED -> "Model not configured"
        else -> "Check failed"
    }

    override fun errorAdvice(category: String): String = when (category) {
        ERROR_CAPTURE -> "Skipped this round"
        ERROR_NETWORK -> "Check your network and retry"
        ERROR_AUTH -> "Check your API key and retry"
        ERROR_QUOTA -> "Try later or switch model"
        ERROR_SAFETY -> "Skipped this round"
        ERROR_PARSE -> "Make sure the model supports images"
        ERROR_TIMEOUT -> "Try again later"
        ERROR_NOT_CONFIGURED -> "Configure to resume checks"
        else -> "Try again later"
    }

    override fun testSuccess(verdict: String, latencyMs: Long): String =
        "$testSuccessPrefix · $verdict · ${latencyMs}ms"

    override fun testFailure(category: String): String =
        "$testFailedPrefix · ${errorTitle(category)}\n${errorAdvice(category)}"

    override fun originalPurpose(purpose: String): String = "Original purpose: $purpose"

    override fun interceptBody(countdown: String): String = "Locked. Try again in $countdown"

    override fun budgetText(limit: Int): String = "Request limit reached ($limit)"

    override fun hourLabel(hour: Int): String = "%02d:00".format(hour)

    override fun trendReadout(sessions: Int, durationMs: Long, warnings: Int, intercepts: Int): String =
        "Sessions $sessions · ${formatDuration(durationMs)} · Warnings $warnings · Blocks $intercepts"

    override fun warnBlockCounts(warnings: Int, intercepts: Int): String =
        "Warnings $warnings · Blocks $intercepts"

    override fun warningCount(n: Int): String = "Warnings $n"

    override fun blockCount(n: Int): String = "Blocks $n"

    override fun breakdownMeta(sessions: Int, warnings: Int, intercepts: Int, compliance: String): String =
        "$sessions sessions · Warnings $warnings · Blocks $intercepts · On task $compliance"

    override fun detailMeta(time: String, durationMs: Long, warnings: Int, intercepts: Int): String =
        "$time · ${formatDuration(durationMs)} · Warnings $warnings · Blocks $intercepts"
}

fun yawStrings(language: AppLanguage): YawStrings = when (language) {
    AppLanguage.ZH -> ZhStrings
    AppLanguage.EN -> EnStrings
}

val LocalYawStrings = staticCompositionLocalOf<YawStrings> { ZhStrings }
