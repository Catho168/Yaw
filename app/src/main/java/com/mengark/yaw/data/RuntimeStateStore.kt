package com.mengark.yaw.data

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.mengark.yaw.session.Timing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RuntimeStateStore(context: Context) {
    private val prefs = context.getSharedPreferences("yaw_runtime", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver

    fun loadCooldowns(): Map<String, Long> {
        if (prefs.getInt(KEY_BOOT, -1) != bootCount()) return emptyMap()
        val now = SystemClock.elapsedRealtime()
        val entries = prefs.getStringSet(KEY_COOLDOWNS, null) ?: return emptyMap()
        return entries.mapNotNull { entry ->
            val separator = entry.lastIndexOf('=')
            if (separator <= 0) return@mapNotNull null
            val until = entry.substring(separator + 1).toLongOrNull() ?: return@mapNotNull null
            if (until > now && until <= now + COOLDOWN_MAX_MS) entry.substring(0, separator) to until else null
        }.toMap()
    }

    suspend fun saveCooldowns(untilElapsed: Map<String, Long>) = withContext(Dispatchers.IO) {
        val editor = prefs.edit().putInt(KEY_BOOT, bootCount())
        if (untilElapsed.isEmpty()) {
            editor.remove(KEY_COOLDOWNS)
        } else {
            editor.putStringSet(KEY_COOLDOWNS, untilElapsed.map { (app, until) -> "$app=$until" }.toSet())
        }
        editor.commit()
        Unit
    }

    fun loadBudget(): Pair<String, Int> = prefs.getString(KEY_BUDGET_DAY, "").orEmpty() to prefs.getInt(KEY_BUDGET_USED, 0)

    suspend fun saveBudget(day: String, used: Int) = withContext(Dispatchers.IO) {
        prefs.edit().putString(KEY_BUDGET_DAY, day).putInt(KEY_BUDGET_USED, used).commit()
        Unit
    }

    private fun bootCount(): Int = try {
        Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT)
    } catch (e: Settings.SettingNotFoundException) {
        -1
    }

    private companion object {
        const val KEY_BOOT = "boot_count"
        const val KEY_COOLDOWNS = "cooldowns"
        const val KEY_BUDGET_DAY = "budget_day"
        const val KEY_BUDGET_USED = "budget_used"
        const val COOLDOWN_MAX_MS = Timing.COOLDOWN_MAX_MS + 60_000L
    }
}
