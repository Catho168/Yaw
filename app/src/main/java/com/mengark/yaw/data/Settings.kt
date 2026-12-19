package com.mengark.yaw.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mengark.yaw.judge.Protocol
import com.mengark.yaw.judge.ProviderConfig
import com.mengark.yaw.session.EngineSettings
import com.mengark.yaw.session.Strictness
import com.mengark.yaw.session.Timing
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine

private val Context.yawDataStore: DataStore<Preferences> by preferencesDataStore(name = "yaw_settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class AppLanguage(val tag: String) {
    ZH("zh"),
    EN("en"),
}

fun systemAppLanguage(): AppLanguage =
    if (java.util.Locale.getDefault().language.lowercase().startsWith("zh")) AppLanguage.ZH else AppLanguage.EN

enum class Retention(val days: Int, val label: String) {
    D30(30, "30天"),
    D90(90, "90天"),
    D365(365, "365天"),
    FOREVER(0, "永久"),
}

/**
 * 相机黑点的锚点。自动模式优先跟随真实 DisplayCutout，识别不到时按横竖屏回落。
 * LEFT/RIGHT/BOTTOM_CENTER 只服务 AUTO 的横屏回落，不再作为可选预设
 * （没有设备会把前摄放在侧边或底部）；存量设置读取时归一到 AUTO。
 */
enum class IslandAnchor(val label: String) {
    AUTO("自动"),
    TOP_CENTER("居中"),
    TOP_LEFT("左上"),
    TOP_RIGHT("右上"),
    LEFT("左侧"),
    RIGHT("右侧"),
    BOTTOM_CENTER("底部"),
}

private val SELECTABLE_ANCHORS = setOf(
    IslandAnchor.AUTO,
    IslandAnchor.TOP_CENTER,
    IslandAnchor.TOP_LEFT,
    IslandAnchor.TOP_RIGHT,
)

enum class IslandMotion(val label: String) {
    SPRING("灵动"),
    SOFT("轻柔"),
    OFF("关闭"),
}

object PromptTier {
    const val AUTO = 0
    const val ACCESSIBILITY = 1
    const val APP_OVERLAY = 2
    const val ACTIVITY = 3
}

data class Settings(
    val selectedApps: Set<String> = emptySet(),
    val strictness: Strictness = Strictness.STANDARD,
    val firstCheckMs: Long = Timing.FIRST_CHECK_MS,
    val checkIntervalMs: Long = Timing.CHECK_INTERVAL_MS,
    val cooldownMs: Long = Timing.COOLDOWN_MS,
    val suspendGraceMs: Long = Timing.SUSPEND_GRACE_MS,
    val dailyLimit: Int = 200,
    val protocol: Protocol = Protocol.OPENAI,
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val retention: Retention = Retention.D365,
    val saveReason: Boolean = true,
    val showRecentPurposes: Boolean = false,
    val promptTier: Int = PromptTier.AUTO,
    val islandOffsetDp: Int = 0,
    val islandAnchor: IslandAnchor = IslandAnchor.AUTO,
    val islandOffsetXDp: Int = 0,
    val islandDotSizeDp: Int = 20,
    val islandRingWidthDp: Int = 2,
    val islandRingRadiusDp: Int = 0,
    val islandMotion: IslandMotion = IslandMotion.SPRING,
    val islandHaptics: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = systemAppLanguage(),
) {
    val modelConfigured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && apiKey.isNotBlank()

    fun providerConfig(): ProviderConfig = ProviderConfig(
        protocol = protocol,
        baseUrl = baseUrl.trim().trimEnd('/'),
        apiKey = apiKey.trim(),
        model = model.trim(),
    )

    fun toEngineSettings(): EngineSettings = EngineSettings(
        selectedApps = selectedApps,
        strictness = strictness,
        firstCheckMs = firstCheckMs,
        modelConfigured = modelConfigured,
        dailyLimit = dailyLimit,
        checkIntervalMs = checkIntervalMs,
        cooldownMs = cooldownMs,
        suspendGraceMs = suspendGraceMs,
    )
}

class SettingsStore(private val context: Context) {
    private val secrets = SecretStore(context)
    private val data: DataStore<Preferences> = context.yawDataStore

    val settings: Flow<Settings> = data.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .combine(secrets.apiKey) { prefs, key -> prefs.toSettings(key) }

    suspend fun setSelectedApps(apps: Set<String>) = data.edit { it[SELECTED_APPS] = apps }

    suspend fun setStrictness(value: Strictness) = data.edit { it[STRICTNESS] = value.name }

    suspend fun setFirstCheckMs(value: Long) = data.edit {
        it[FIRST_CHECK_MS] = value.coerceIn(Timing.FIRST_CHECK_MIN_MS, Timing.FIRST_CHECK_MAX_MS)
    }

    suspend fun setCheckIntervalMs(value: Long) = data.edit {
        it[CHECK_INTERVAL_MS] = value.coerceIn(Timing.CHECK_INTERVAL_MIN_MS, Timing.CHECK_INTERVAL_MAX_MS)
    }

    suspend fun setCooldownMs(value: Long) = data.edit {
        it[COOLDOWN_MS] = value.coerceIn(Timing.COOLDOWN_MIN_MS, Timing.COOLDOWN_MAX_MS)
    }

    suspend fun setSuspendGraceMs(value: Long) = data.edit {
        it[SUSPEND_GRACE_MS] = value.coerceIn(Timing.SUSPEND_GRACE_MIN_MS, Timing.SUSPEND_GRACE_MAX_MS)
    }

    suspend fun resetTimings() = data.edit {
        it[FIRST_CHECK_MS] = Timing.FIRST_CHECK_MS
        it[CHECK_INTERVAL_MS] = Timing.CHECK_INTERVAL_MS
        it[COOLDOWN_MS] = Timing.COOLDOWN_MS
        it[SUSPEND_GRACE_MS] = Timing.SUSPEND_GRACE_MS
    }

    suspend fun setDailyLimit(value: Int) = data.edit { it[DAILY_LIMIT] = value.coerceIn(1, 2000) }

    suspend fun setProvider(protocol: Protocol, baseUrl: String, model: String) = data.edit {
        it[PROTOCOL] = protocol.name
        it[BASE_URL] = baseUrl.trim()
        it[MODEL] = model.trim()
    }

    suspend fun setApiKey(value: String) = secrets.setApiKey(value)

    suspend fun setRetention(value: Retention) = data.edit { it[RETENTION_DAYS] = value.days }

    suspend fun setSaveReason(value: Boolean) = data.edit { it[SAVE_REASON] = value }

    suspend fun setShowRecentPurposes(value: Boolean) = data.edit { it[SHOW_RECENT_PURPOSES] = value }

    suspend fun setPromptTier(value: Int) = data.edit { it[PROMPT_TIER] = value }

    suspend fun setIslandOffsetDp(value: Int) = data.edit { it[ISLAND_OFFSET_DP] = value }

    suspend fun setIslandAnchor(value: IslandAnchor) = data.edit { it[ISLAND_ANCHOR] = value.name }

    suspend fun setIslandOffsetXDp(value: Int) = data.edit { it[ISLAND_OFFSET_X_DP] = value.coerceIn(-120, 120) }

    suspend fun setIslandDotSizeDp(value: Int) = data.edit { it[ISLAND_DOT_SIZE_DP] = value.coerceIn(10, 30) }

    suspend fun setIslandRingWidthDp(value: Int) = data.edit { it[ISLAND_RING_WIDTH_DP] = value.coerceIn(1, 5) }

    suspend fun setIslandRingRadiusDp(value: Int) = data.edit { it[ISLAND_RING_RADIUS_DP] = value.coerceIn(0, 12) }

    suspend fun setIslandMotion(value: IslandMotion) = data.edit { it[ISLAND_MOTION] = value.name }

    suspend fun setIslandHaptics(value: Boolean) = data.edit { it[ISLAND_HAPTICS] = value }

    suspend fun setThemeMode(value: ThemeMode) = data.edit { it[THEME_MODE] = value.name }

    suspend fun setLanguage(value: AppLanguage) = data.edit { it[APP_LANGUAGE] = value.name }
}

private val SELECTED_APPS = stringSetPreferencesKey("selected_apps")
private val STRICTNESS = stringPreferencesKey("strictness")
private val FIRST_CHECK_MS = longPreferencesKey("first_check_ms")
private val CHECK_INTERVAL_MS = longPreferencesKey("check_interval_ms")
private val COOLDOWN_MS = longPreferencesKey("cooldown_ms")
private val SUSPEND_GRACE_MS = longPreferencesKey("suspend_grace_ms")
private val DAILY_LIMIT = intPreferencesKey("daily_limit")
private val PROTOCOL = stringPreferencesKey("protocol")
private val BASE_URL = stringPreferencesKey("base_url")
private val MODEL = stringPreferencesKey("model")
private val RETENTION_DAYS = intPreferencesKey("retention_days")
private val SAVE_REASON = booleanPreferencesKey("save_reason")
private val SHOW_RECENT_PURPOSES = booleanPreferencesKey("show_recent_purposes")
private val PROMPT_TIER = intPreferencesKey("prompt_tier")
private val ISLAND_OFFSET_DP = intPreferencesKey("island_offset_dp")
private val ISLAND_ANCHOR = stringPreferencesKey("island_anchor")
private val ISLAND_OFFSET_X_DP = intPreferencesKey("island_offset_x_dp")
private val ISLAND_DOT_SIZE_DP = intPreferencesKey("island_dot_size_dp")
private val ISLAND_RING_WIDTH_DP = intPreferencesKey("island_ring_width_dp")
private val ISLAND_RING_RADIUS_DP = intPreferencesKey("island_ring_radius_dp")
private val ISLAND_MOTION = stringPreferencesKey("island_motion")
private val ISLAND_HAPTICS = booleanPreferencesKey("island_haptics")
private val THEME_MODE = stringPreferencesKey("theme_mode")
private val APP_LANGUAGE = stringPreferencesKey("app_language")

private fun Preferences.toSettings(apiKey: String): Settings {
    val retentionDays = this[RETENTION_DAYS] ?: Retention.D365.days
    return Settings(
        selectedApps = this[SELECTED_APPS] ?: emptySet(),
        strictness = this[STRICTNESS]?.let { name -> Strictness.entries.firstOrNull { it.name == name } }
            ?: Strictness.STANDARD,
        firstCheckMs = (this[FIRST_CHECK_MS] ?: Timing.FIRST_CHECK_MS)
            .coerceIn(Timing.FIRST_CHECK_MIN_MS, Timing.FIRST_CHECK_MAX_MS),
        checkIntervalMs = (this[CHECK_INTERVAL_MS] ?: Timing.CHECK_INTERVAL_MS)
            .coerceIn(Timing.CHECK_INTERVAL_MIN_MS, Timing.CHECK_INTERVAL_MAX_MS),
        cooldownMs = (this[COOLDOWN_MS] ?: Timing.COOLDOWN_MS)
            .coerceIn(Timing.COOLDOWN_MIN_MS, Timing.COOLDOWN_MAX_MS),
        suspendGraceMs = (this[SUSPEND_GRACE_MS] ?: Timing.SUSPEND_GRACE_MS)
            .coerceIn(Timing.SUSPEND_GRACE_MIN_MS, Timing.SUSPEND_GRACE_MAX_MS),
        dailyLimit = this[DAILY_LIMIT] ?: 200,
        protocol = this[PROTOCOL]?.let { name -> Protocol.entries.firstOrNull { it.name == name } }
            ?: Protocol.OPENAI,
        baseUrl = this[BASE_URL] ?: "",
        model = this[MODEL] ?: "",
        apiKey = apiKey,
        retention = Retention.entries.firstOrNull { it.days == retentionDays } ?: Retention.D365,
        saveReason = this[SAVE_REASON] ?: true,
        showRecentPurposes = this[SHOW_RECENT_PURPOSES] ?: false,
        promptTier = this[PROMPT_TIER] ?: PromptTier.AUTO,
        islandOffsetDp = (this[ISLAND_OFFSET_DP] ?: 0).coerceIn(-120, 120),
        islandAnchor = this[ISLAND_ANCHOR]
            ?.let { name -> IslandAnchor.entries.firstOrNull { it.name == name } }
            ?.takeIf { it in SELECTABLE_ANCHORS }
            ?: IslandAnchor.AUTO,
        islandOffsetXDp = (this[ISLAND_OFFSET_X_DP] ?: 0).coerceIn(-120, 120),
        islandDotSizeDp = (this[ISLAND_DOT_SIZE_DP] ?: 20).coerceIn(10, 30),
        islandRingWidthDp = (this[ISLAND_RING_WIDTH_DP] ?: 2).coerceIn(1, 5),
        islandRingRadiusDp = (this[ISLAND_RING_RADIUS_DP] ?: 0).coerceIn(0, 12),
        islandMotion = this[ISLAND_MOTION]
            ?.let { name -> IslandMotion.entries.firstOrNull { it.name == name } }
            ?: IslandMotion.SPRING,
        islandHaptics = this[ISLAND_HAPTICS] ?: true,
        themeMode = this[THEME_MODE]
            ?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
            ?: ThemeMode.SYSTEM,
        language = this[APP_LANGUAGE]
            ?.let { name -> AppLanguage.entries.firstOrNull { it.name == name } }
            ?: systemAppLanguage(),
    )
}
