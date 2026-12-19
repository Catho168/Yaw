package com.mengark.yaw.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.mengark.yaw.session.CheckOutcome
import com.mengark.yaw.session.Session
import com.mengark.yaw.session.SessionStore
import com.mengark.yaw.session.Verdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class YawDb(context: Context) : SQLiteOpenHelper(context, "yaw.db", null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE sessions (
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                app TEXT NOT NULL,
                app_name TEXT NOT NULL,
                purpose TEXT NOT NULL,
                started_at INTEGER NOT NULL,
                ended_at INTEGER,
                foreground_ms INTEGER NOT NULL DEFAULT 0,
                end_reason TEXT,
                checks INTEGER NOT NULL DEFAULT 0,
                warnings INTEGER NOT NULL DEFAULT 0,
                intercepts INTEGER NOT NULL DEFAULT 0,
                appeals INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_sessions_started ON sessions(started_at)")
        db.execSQL("CREATE INDEX idx_sessions_app ON sessions(app, started_at)")
        db.execSQL(
            """
            CREATE TABLE verdicts (
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id INTEGER NOT NULL REFERENCES sessions(_id) ON DELETE CASCADE,
                at INTEGER NOT NULL,
                verdict TEXT,
                effective TEXT,
                consequence TEXT,
                confidence REAL,
                reason TEXT,
                provider TEXT,
                model TEXT,
                latency_ms INTEGER,
                error_category TEXT
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_verdicts_session ON verdicts(session_id)")
        db.execSQL("CREATE INDEX idx_verdicts_at ON verdicts(at)")
        db.execSQL("CREATE INDEX idx_verdicts_consequence ON verdicts(consequence, at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private companion object {
        const val VERSION = 1
    }
}

class DbSessionStore(
    private val db: YawDb,
    private val runtime: RuntimeStateStore,
    private val saveReason: () -> Boolean,
    private val recents: RecentPurposeStore,
) : SessionStore {

    override suspend fun startSession(app: String, appName: String, purpose: String, wallNow: Long): Long {
        val id = withContext(Dispatchers.IO) {
            db.writableDatabase.insertOrThrow(
                "sessions",
                null,
                ContentValues().apply {
                    put("app", app)
                    put("app_name", appName)
                    put("purpose", purpose)
                    put("started_at", wallNow)
                },
            )
        }
        recents.add(app, purpose)
        return id
    }

    override suspend fun updateSession(session: Session, wallNow: Long) = withContext(Dispatchers.IO) {
        db.writableDatabase.update("sessions", sessionCounts(session), "_id = ?", arrayOf(session.id.toString()))
        Unit
    }

    override suspend fun endSession(session: Session, endReason: String, wallNow: Long) =
        withContext(Dispatchers.IO) {
            val values = sessionCounts(session).apply {
                put("ended_at", wallNow)
                put("end_reason", endReason)
            }
            db.writableDatabase.update("sessions", values, "_id = ?", arrayOf(session.id.toString()))
            Unit
        }

    override suspend fun recordVerdict(
        sessionId: Long,
        wallNow: Long,
        outcome: CheckOutcome,
        effective: Verdict?,
        consequence: String?,
    ) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("session_id", sessionId)
            put("at", wallNow)
            put("effective", effective?.name?.lowercase())
            put("consequence", consequence)
            when (outcome) {
                is CheckOutcome.Judged -> {
                    put("verdict", outcome.verdict.name.lowercase())
                    put("confidence", outcome.confidence)
                    if (saveReason()) put("reason", outcome.reason)
                    put("provider", outcome.provider)
                    put("model", outcome.model)
                    put("latency_ms", outcome.latencyMs)
                    put("error_category", outcome.errorCategory)
                }

                is CheckOutcome.Failed -> put("error_category", outcome.category)
            }
        }
        db.writableDatabase.insertOrThrow("verdicts", null, values)
        Unit
    }

    override suspend fun saveCooldowns(untilElapsed: Map<String, Long>) = runtime.saveCooldowns(untilElapsed)

    override suspend fun saveBudget(day: String, used: Int) = runtime.saveBudget(day, used)

    private fun sessionCounts(session: Session) = ContentValues().apply {
        put("foreground_ms", session.foregroundMs)
        put("checks", session.checks)
        put("warnings", session.warnings)
        put("intercepts", session.intercepts)
    }
}
