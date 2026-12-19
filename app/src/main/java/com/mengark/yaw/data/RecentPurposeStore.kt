package com.mengark.yaw.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 每个应用最近 3 个成功开始的目的；去重、最近在前。 */
class RecentPurposeStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("yaw_recent_purposes", Context.MODE_PRIVATE)

    fun get(app: String): List<String> = prefs.getString(KEY_PREFIX + app, null)
        ?.split(SEPARATOR)
        ?.filter { it.isNotBlank() }
        ?.take(LIMIT)
        .orEmpty()

    suspend fun add(app: String, purpose: String) = withContext(Dispatchers.IO) {
        val trimmed = purpose.trim()
        if (trimmed.isEmpty()) return@withContext
        val updated = (listOf(trimmed) + get(app).filter { it != trimmed }).take(LIMIT)
        prefs.edit().putString(KEY_PREFIX + app, updated.joinToString(SEPARATOR)).commit()
        Unit
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        prefs.edit().clear().commit()
        Unit
    }

    private companion object {
        const val LIMIT = 3
        const val SEPARATOR = "\u0000"
        const val KEY_PREFIX = "app:"
    }
}
