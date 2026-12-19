package com.mengark.yaw

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.os.SystemClock
import android.util.Log
import com.mengark.yaw.capture.TestImage
import com.mengark.yaw.data.AppLanguage
import com.mengark.yaw.data.DbSessionStore
import com.mengark.yaw.data.RecentPurposeStore
import com.mengark.yaw.data.Retention
import com.mengark.yaw.data.RuntimeStateStore
import com.mengark.yaw.data.Settings
import com.mengark.yaw.data.SettingsStore
import com.mengark.yaw.data.StatsRepository
import com.mengark.yaw.data.YawDb
import com.mengark.yaw.judge.JudgeClient
import com.mengark.yaw.judge.JudgeResult
import com.mengark.yaw.judge.PromptBuilder
import com.mengark.yaw.judge.ProviderConfig
import com.mengark.yaw.session.SessionEngine
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 进程级装配。引擎、数据、判定都在这里存活；无障碍服务只借用，不拥有。
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settingsStore = SettingsStore(appContext)
    val runtimeStore = RuntimeStateStore(appContext)
    val db = YawDb(appContext)
    val judgeClient = JudgeClient()
    val recentPurposes = RecentPurposeStore(appContext)

    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val saveReason = { _settings.value.saveReason }

    val store = DbSessionStore(db, runtimeStore, saveReason, recentPurposes)

    val engine = SessionEngine(
        scope = scope,
        clock = { SystemClock.elapsedRealtime() },
        wallClock = { System.currentTimeMillis() },
        dayKey = { LocalDate.now().toString() },
        ownPackage = appContext.packageName,
        store = store,
        settings = { _settings.value.toEngineSettings() },
        appNameOf = { pkg -> appLabel(pkg) },
        log = { Log.d(TAG, it) },
        cooldownsAtStart = runtimeStore.loadCooldowns(),
        budgetAtStart = runtimeStore.loadBudget(),
    )

    val stats = StatsRepository(db)
    /** 无障碍服务实例，用于截图与 HOME；服务断开后为 null。 */
    @Volatile
    var service: AccessibilityService? = null
        private set

    init {
        scope.launch {
            settingsStore.settings.collect {
                _settings.value = it
                engine.onSettingsChanged()
            }
        }
        scope.launch {
            settingsStore.settings
                .map { it.language }
                .distinctUntilChanged()
                .collect { applyAppLocale(appContext, it) }
        }
    }

    /** 按保留策略清理旧记录；启动与改设置时调用。 */
    fun applyRetention(retention: Retention = _settings.value.retention) {
        if (retention.days <= 0) return
        val cutoff = System.currentTimeMillis() - retention.days * DAY_MS
        scope.launch { stats.purgeBefore(cutoff) }
    }

    /** 设置页“测试”：合成图走一遍真实请求，验证地址/密钥/模型/解析。 */
    suspend fun testModel(config: ProviderConfig): JudgeResult = withContext(Dispatchers.IO) {
        judgeClient.judge(config, PromptBuilder.TEST_PURPOSE, TestImage.create())
    }

    fun attachService(service: AccessibilityService) {
        this.service = service
    }

    fun detachService() {
        service = null
    }

    fun goHome() {
        service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
    }

    fun appLabel(pkg: String): String = runCatching {
        val pm = appContext.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    /** Android 13+ 按应用语言：让桌面名与无障碍服务标签跟随应用内语言设置。 */
    private fun applyAppLocale(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT < 33) return
        runCatching {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return@runCatching
            if (manager.applicationLocales.toLanguageTags() != language.tag) {
                manager.applicationLocales = LocaleList.forLanguageTags(language.tag)
            }
        }.onFailure { Log.w(TAG, "apply locale failed", it) }
    }

    private companion object {
        const val TAG = "Yaw"
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}

class YawApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
