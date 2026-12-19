package com.mengark.yaw.data

import android.database.Cursor
import com.mengark.yaw.session.Verdict
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class StatsWindow(val label: String, val days: Int) {
    val isAll: Boolean get() = days == 0

    fun startMillis(zone: ZoneId): Long? =
        if (isAll) {
            null
        } else {
            LocalDate.now(zone).minusDays((days - 1).toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        }

    companion object {
        val entries = listOf(StatsWindow("7天", 7), StatsWindow("30天", 30), StatsWindow("90天", 90), StatsWindow("全部", 0))
    }
}

data class Compliance(val onTask: Int, val offTask: Int) {
    val ratio: Double?
        get() = if (onTask + offTask == 0) null else onTask.toDouble() / (onTask + offTask)
}

data class Overview(
    val sessions: Int,
    val foregroundMs: Long,
    val warnings: Int,
    val intercepts: Int,
    val compliance: Compliance,
)

data class DayPoint(
    val epochDay: Long,
    val sessions: Int,
    val foregroundMs: Long,
    val warnings: Int,
    val intercepts: Int,
)

data class AppStat(
    val app: String,
    val appName: String,
    val sessions: Int,
    val foregroundMs: Long,
    val warnings: Int,
    val intercepts: Int,
    val compliance: Compliance,
)

data class PurposeStat(
    val purpose: String,
    val sessions: Int,
    val foregroundMs: Long,
    val warnings: Int,
    val intercepts: Int,
    val compliance: Compliance,
)

data class HourPoint(val hour: Int, val warnings: Int, val intercepts: Int)

data class SessionRow(
    val id: Long,
    val app: String,
    val appName: String,
    val purpose: String,
    val startedAt: Long,
    val endedAt: Long?,
    val foregroundMs: Long,
    val endReason: String?,
    val checks: Int,
    val warnings: Int,
    val intercepts: Int,
)

data class VerdictRow(
    val at: Long,
    val verdict: Verdict?,
    val effective: Verdict?,
    val consequence: String?,
    val confidence: Double?,
    val reason: String?,
    val provider: String?,
    val model: String?,
    val latencyMs: Long?,
    val errorCategory: String?,
)

data class SessionDetail(val session: SessionRow, val verdicts: List<VerdictRow>)

class StatsRepository(private val db: YawDb) {

    suspend fun overview(window: StatsWindow, zone: ZoneId = ZoneId.systemDefault()): Overview =
        withContext(Dispatchers.IO) {
            val since = window.startMillis(zone)
            val sessions = db.readableDatabase.rawQuery(
                """
                SELECT COUNT(*), COALESCE(SUM(foreground_ms), 0), COALESCE(SUM(warnings), 0),
                       COALESCE(SUM(intercepts), 0)
                FROM sessions ${where(since, "started_at")}
                """.trimIndent(),
                args(since),
            ).use { it.moveToFirstOrZero() }
            val compliance = complianceOf(
                """
                SELECT effective, COUNT(*) FROM verdicts
                WHERE effective IN ('on_task', 'off_task') ${andSince(since, "at")}
                GROUP BY effective
                """.trimIndent(),
                args(since),
            )
            Overview(
                sessions = sessions[0].toInt(),
                foregroundMs = sessions[1],
                warnings = sessions[2].toInt(),
                intercepts = sessions[3].toInt(),
                compliance = compliance,
            )
        }

    suspend fun trend(window: StatsWindow, zone: ZoneId = ZoneId.systemDefault()): List<DayPoint> =
        withContext(Dispatchers.IO) {
            val since = window.startMillis(zone)
            val firstDay: Long
            val readable = db.readableDatabase
            val dayStats = HashMap<Long, DayPoint>()
            readable.rawQuery(
                "SELECT started_at, foreground_ms FROM sessions " + where(since, "started_at"),
                args(since),
            ).use { cursor ->
                var minDay = Long.MAX_VALUE
                while (cursor.moveToNext()) {
                    val day = cursor.getLong(0).toEpochDay(zone)
                    minDay = minOf(minDay, day)
                    val point = dayStats[day] ?: DayPoint(day, 0, 0, 0, 0)
                    dayStats[day] = point.copy(
                        sessions = point.sessions + 1,
                        foregroundMs = point.foregroundMs + cursor.getLong(1),
                    )
                }
                firstDay = minDay
            }
            // 提醒/拦截只按判定记录的事件时间归日，避免与会话汇总重复计数。
            readable.rawQuery(
                "SELECT at, consequence FROM verdicts WHERE consequence IS NOT NULL ${andSince(since, "at")}",
                args(since),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val day = cursor.getLong(0).toEpochDay(zone)
                    val point = dayStats.getOrPut(day) { DayPoint(day, 0, 0, 0, 0) }
                    dayStats[day] = when (cursor.getString(1)) {
                        "intercept" -> point.copy(intercepts = point.intercepts + 1)
                        else -> point.copy(warnings = point.warnings + 1)
                    }
                }
            }
            val today = LocalDate.now(zone).toEpochDay()
            val start = maxOf(if (since != null) since.toEpochDay(zone) else if (firstDay == Long.MAX_VALUE) today else firstDay, today - MAX_TREND_DAYS)
            (start..today).map { dayStats[it] ?: DayPoint(it, 0, 0, 0, 0) }
        }

    suspend fun byApp(window: StatsWindow, zone: ZoneId = ZoneId.systemDefault()): List<AppStat> =
        withContext(Dispatchers.IO) {
            val since = window.startMillis(zone)
            val compliance = groupedCompliance("s.app", since)
            db.readableDatabase.rawQuery(
                """
                SELECT app,
                       (SELECT app_name FROM sessions s2 WHERE s2.app = sessions.app
                        ORDER BY started_at DESC LIMIT 1) AS app_name,
                       COUNT(*), COALESCE(SUM(foreground_ms), 0), COALESCE(SUM(warnings), 0),
                       COALESCE(SUM(intercepts), 0)
                FROM sessions ${where(since, "started_at")}
                GROUP BY app ORDER BY COALESCE(SUM(foreground_ms), 0) DESC
                """.trimIndent(),
                args(since),
            ).use { cursor ->
                val result = ArrayList<AppStat>()
                while (cursor.moveToNext()) {
                    val app = cursor.getString(0)
                    result += AppStat(
                        app = app,
                        appName = cursor.getString(1) ?: app,
                        sessions = cursor.getInt(2),
                        foregroundMs = cursor.getLong(3),
                        warnings = cursor.getInt(4),
                        intercepts = cursor.getInt(5),
                        compliance = compliance[app] ?: Compliance(0, 0),
                    )
                }
                result
            }
        }

    suspend fun byPurpose(window: StatsWindow, zone: ZoneId = ZoneId.systemDefault()): List<PurposeStat> =
        withContext(Dispatchers.IO) {
            val since = window.startMillis(zone)
            val compliance = groupedCompliance("s.purpose", since)
            db.readableDatabase.rawQuery(
                """
                SELECT purpose, COUNT(*), COALESCE(SUM(foreground_ms), 0), COALESCE(SUM(warnings), 0),
                       COALESCE(SUM(intercepts), 0)
                FROM sessions ${where(since, "started_at")}
                GROUP BY purpose ORDER BY COUNT(*) DESC, COALESCE(SUM(foreground_ms), 0) DESC LIMIT 20
                """.trimIndent(),
                args(since),
            ).use { cursor ->
                val result = ArrayList<PurposeStat>()
                while (cursor.moveToNext()) {
                    val purpose = cursor.getString(0)
                    result += PurposeStat(
                        purpose = purpose,
                        sessions = cursor.getInt(1),
                        foregroundMs = cursor.getLong(2),
                        warnings = cursor.getInt(3),
                        intercepts = cursor.getInt(4),
                        compliance = compliance[purpose] ?: Compliance(0, 0),
                    )
                }
                result
            }
        }

    suspend fun hours(window: StatsWindow, zone: ZoneId = ZoneId.systemDefault()): List<HourPoint> =
        withContext(Dispatchers.IO) {
            val since = window.startMillis(zone)
            val hours = HashMap<Int, HourPoint>()
            db.readableDatabase.rawQuery(
                "SELECT at, consequence FROM verdicts WHERE consequence IS NOT NULL ${andSince(since, "at")}",
                args(since),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val hour = Instant.ofEpochMilli(cursor.getLong(0)).atZone(zone).hour
                    val point = hours.getOrPut(hour) { HourPoint(hour, 0, 0) }
                    hours[hour] = if (cursor.getString(1) == "intercept") {
                        point.copy(intercepts = point.intercepts + 1)
                    } else {
                        point.copy(warnings = point.warnings + 1)
                    }
                }
            }
            hours.values.sortedBy { it.hour }
        }

    suspend fun sessions(
        window: StatsWindow,
        offset: Int,
        limit: Int,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<SessionRow> = withContext(Dispatchers.IO) {
        val since = window.startMillis(zone)
        val queryArgs = buildList {
            since?.let { add(it.toString()) }
            add(limit.toString())
            add(offset.toString())
        }.toTypedArray()
        db.readableDatabase.rawQuery(
            "${SESSION_COLUMNS} FROM sessions ${where(since, "started_at")} " +
                "ORDER BY started_at DESC LIMIT ? OFFSET ?",
            queryArgs,
        ).use { it.readSessionRows() }
    }

    suspend fun detail(sessionId: Long): SessionDetail? = withContext(Dispatchers.IO) {
        val session = db.readableDatabase.rawQuery(
            "${SESSION_COLUMNS} FROM sessions WHERE _id = ?",
            arrayOf(sessionId.toString()),
        ).use { it.readSessionRows().firstOrNull() } ?: return@withContext null
        val verdicts = db.readableDatabase.rawQuery(
            "SELECT at, verdict, effective, consequence, confidence, reason, provider, model, latency_ms, error_category " +
                "FROM verdicts WHERE session_id = ? ORDER BY at",
            arrayOf(sessionId.toString()),
        ).use { cursor ->
            val result = ArrayList<VerdictRow>()
            while (cursor.moveToNext()) {
                result += VerdictRow(
                    at = cursor.getLong(0),
                    verdict = cursor.verdict(1),
                    effective = cursor.verdict(2),
                    consequence = cursor.string(3),
                    confidence = cursor.nullable(4) { getDouble(it) },
                    reason = cursor.string(5),
                    provider = cursor.string(6),
                    model = cursor.string(7),
                    latencyMs = cursor.nullable(8) { getLong(it) },
                    errorCategory = cursor.string(9),
                )
            }
            result
        }
        SessionDetail(session, verdicts)
    }

    suspend fun recentPurposes(app: String): List<String> = withContext(Dispatchers.IO) {
        db.readableDatabase.rawQuery(
            """
            SELECT purpose, MAX(started_at) AS last_used FROM sessions WHERE app = ?
            GROUP BY purpose ORDER BY last_used DESC LIMIT 3
            """.trimIndent(),
            arrayOf(app),
        ).use { cursor ->
            val result = ArrayList<String>()
            while (cursor.moveToNext()) result += cursor.getString(0)
            result
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        val writable = db.writableDatabase
        writable.execSQL("DELETE FROM verdicts")
        writable.execSQL("DELETE FROM sessions")
        writable.execSQL("DELETE FROM sqlite_sequence WHERE name IN ('sessions', 'verdicts')")
        Unit
    }

    suspend fun purgeBefore(cutoffMillis: Long) = withContext(Dispatchers.IO) {
        val writable = db.writableDatabase
        writable.execSQL("DELETE FROM verdicts WHERE session_id IN (SELECT _id FROM sessions WHERE started_at < ?)", arrayOf(cutoffMillis))
        writable.execSQL("DELETE FROM sessions WHERE started_at < ?", arrayOf(cutoffMillis))
        Unit
    }

    suspend fun firstSessionTime(): Long? = withContext(Dispatchers.IO) {
        db.readableDatabase.rawQuery("SELECT MIN(started_at) FROM sessions", null).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }
    }

    private fun groupedCompliance(keyExpression: String, since: Long?): Map<String, Compliance> {
        val result = HashMap<String, MutableList<Int>>()
        db.readableDatabase.rawQuery(
            """
            SELECT $keyExpression AS k, v.effective AS e, COUNT(*)
            FROM verdicts v JOIN sessions s ON s._id = v.session_id
            WHERE v.effective IN ('on_task', 'off_task') ${andSince(since, "s.started_at")}
            GROUP BY k, e
            """.trimIndent(),
            args(since),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val counts = result.getOrPut(cursor.getString(0)) { mutableListOf(0, 0) }
                if (cursor.getString(1) == "on_task") counts[0] = cursor.getInt(2) else counts[1] = cursor.getInt(2)
            }
        }
        return result.mapValues { Compliance(it.value[0], it.value[1]) }
    }

    private fun complianceOf(sql: String, args: Array<String>?): Compliance {
        var onTask = 0
        var offTask = 0
        db.readableDatabase.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(0) == "on_task") onTask = cursor.getInt(1) else offTask = cursor.getInt(1)
            }
        }
        return Compliance(onTask, offTask)
    }

    private fun where(since: Long?, column: String) = if (since != null) "WHERE $column >= ?" else ""

    private fun andSince(since: Long?, column: String) = if (since != null) "AND $column >= ?" else ""

    private fun args(since: Long?) = since?.let { arrayOf(it.toString()) }

    private companion object {
        const val MAX_TREND_DAYS = 180

        const val SESSION_COLUMNS =
            "SELECT _id, app, app_name, purpose, started_at, ended_at, foreground_ms, end_reason, " +
                "checks, warnings, intercepts"
    }
}

private fun Long.toEpochDay(zone: ZoneId): Long = Instant.ofEpochMilli(this).atZone(zone).toLocalDate().toEpochDay()

private fun Cursor.string(column: Int): String? = if (isNull(column)) null else getString(column)

private fun <T> Cursor.nullable(column: Int, read: Cursor.(Int) -> T): T? = if (isNull(column)) null else read(column)

private fun Cursor.verdict(column: Int): Verdict? =
    string(column)?.let { name -> Verdict.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }

private fun Cursor.moveToFirstOrZero(): LongArray =
    if (moveToFirst()) longArrayOf(getLong(0), getLong(1), getLong(2), getLong(3)) else LongArray(4)

private fun Cursor.readSessionRows(): List<SessionRow> {
    val result = ArrayList<SessionRow>()
    while (moveToNext()) {
        result += SessionRow(
            id = getLong(0),
            app = getString(1),
            appName = getString(2),
            purpose = getString(3),
            startedAt = getLong(4),
            endedAt = nullable(5) { getLong(it) },
            foregroundMs = getLong(6),
            endReason = string(7),
            checks = getInt(8),
            warnings = getInt(9),
            intercepts = getInt(10),
        )
    }
    return result
}
