package io.github.bilihomehider

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.bilihomehider.core.i18n.AppStrings
import io.github.bilihomehider.core.logic.DisciplineEngine
import io.github.bilihomehider.core.model.AppLanguage
import io.github.bilihomehider.core.model.ModuleConfig
import io.github.bilihomehider.ipc.BridgeContract
import io.github.bilihomehider.ipc.LocalStore
import io.github.bilihomehider.ui.MainScreen
import io.github.bilihomehider.ui.theme.BiliHiderTheme
import kotlinx.coroutines.delay

/**
 * B站首页屏蔽主设置 Activity（Material 3 + Jetpack Compose）。
 * 同时支持：
 * 1. 从 LSPosed 管理器内直达（de.robv.android.xposed.category.MODULE_SETTINGS）；
 * 2. 桌面启动器图标（可通过 LauncherAlias 一键隐藏或恢复）；
 * 3. ADB / 脚本快捷控制（am start -n io.github.bilihomehider/.SettingsActivity --ez hide_mall_tab true）。
 */
class SettingsActivity : ComponentActivity() {

    private val store by lazy { LocalStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (maybeHandleControlIntent(intent)) {
            finish()
            return
        }

        enableEdgeToEdge()

        setContent {
            var config by remember { mutableStateOf(store.readConfig()) }
            var summary by remember { mutableStateOf(store.readUsageSummary()) }
            var timerSnapshot by remember { mutableStateOf(store.readMirroredTimer()) }
            var launcherHidden by remember { mutableStateOf(isLauncherIconHidden()) }
            var nowWallMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
            var nowMonoMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
            val installedHostVer = remember { queryHostVersionName() }
            val lifecycleOwner = LocalLifecycleOwner.current

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        val nowWall = System.currentTimeMillis()
                        val nowMono = SystemClock.elapsedRealtime()
                        nowWallMs = nowWall
                        nowMonoMs = nowMono
                        config = store.readConfig()
                        summary = store.readUsageSummary(nowWall)
                        timerSnapshot = store.readMirroredTimer()
                        launcherHidden = isLauncherIconHidden()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            LaunchedEffect(Unit) {
                var tick = 0
                while (true) {
                    delay(1000L)
                    tick++
                    nowWallMs = System.currentTimeMillis()
                    nowMonoMs = SystemClock.elapsedRealtime()
                    if (tick % 3 == 0) {
                        summary = store.readUsageSummary(nowWallMs)
                        timerSnapshot = store.readMirroredTimer()
                    }
                }
            }

            val gateDecision = DisciplineEngine.evaluateGate(
                rawConfig = config,
                snapshot = timerSnapshot,
                todayUsage = summary.today,
                nowWallMs = nowWallMs,
                nowElapsedMs = nowMonoMs,
                minuteOfDay = DisciplineEngine.currentMinuteOfDay(nowWallMs)
            )

            BiliHiderTheme {
                MainScreen(
                    config = config,
                    summary = summary,
                    gateDecision = gateDecision,
                    installedHostVersion = installedHostVer,
                    launcherIconHidden = launcherHidden,
                    nowWallMs = nowWallMs,
                    onUpdateConfig = { updated ->
                        val nowWall = System.currentTimeMillis()
                        val nowMono = SystemClock.elapsedRealtime()
                        val (savedCfg, savedSnap) = store.writeConfigAndSettleIfPermanent(updated, nowWall, nowMono)
                        nowWallMs = nowWall
                        nowMonoMs = nowMono
                        config = savedCfg
                        timerSnapshot = savedSnap
                        summary = store.readUsageSummary(nowWall)
                    },
                    onEndBrowseEarly = {
                        val nowWall = System.currentTimeMillis()
                        val nowMono = SystemClock.elapsedRealtime()
                        val (updatedCfg, updatedTimer) = store.requestEarlyEndFromApp(nowWall, nowMono)
                        nowWallMs = nowWall
                        nowMonoMs = nowMono
                        config = updatedCfg
                        timerSnapshot = updatedTimer
                        summary = store.readUsageSummary(nowWall)
                        Toast.makeText(this, AppStrings.of(updatedCfg.language).toastEarlyEndFromApp, Toast.LENGTH_SHORT).show()
                    },
                    onToggleLauncherIconHidden = { hide ->
                        setLauncherIconHidden(hide, config.language)
                        launcherHidden = isLauncherIconHidden()
                    },
                    onClearStats = {
                        store.clearStats()
                        summary = store.readUsageSummary()
                        Toast.makeText(this, AppStrings.of(config.language).toastStatsCleared, Toast.LENGTH_SHORT).show()
                    },
                    onOpenHost = { launchHost(config.language) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (maybeHandleControlIntent(intent)) {
            finish()
        }
    }

    private fun maybeHandleControlIntent(intent: Intent?): Boolean {
        val ex = intent?.extras ?: return false
        var cur = store.readConfig()
        var handled = false
        if (ex.containsKey(BridgeContract.KEY_MASTER_ENABLED)) {
            cur = cur.copy(masterEnabled = ex.getBoolean(BridgeContract.KEY_MASTER_ENABLED)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_MUTE_PLAYER)) {
            cur = cur.copy(mutePlayer = ex.getBoolean(BridgeContract.KEY_MUTE_PLAYER)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_HIDE_SEARCH_HINT)) {
            cur = cur.copy(hideSearchHint = ex.getBoolean(BridgeContract.KEY_HIDE_SEARCH_HINT)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_ADAPTIVE_OVERLAY_THEME)) {
            cur = cur.copy(adaptiveOverlayTheme = ex.getBoolean(BridgeContract.KEY_ADAPTIVE_OVERLAY_THEME)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_HIDE_MALL_TAB)) {
            cur = cur.copy(hideMallTab = ex.getBoolean(BridgeContract.KEY_HIDE_MALL_TAB)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_HIDE_PUBLISH_BUTTON)) {
            cur = cur.copy(hidePublishButton = ex.getBoolean(BridgeContract.KEY_HIDE_PUBLISH_BUTTON)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_HIDE_DYNAMIC_TAB)) {
            cur = cur.copy(hideDynamicTab = ex.getBoolean(BridgeContract.KEY_HIDE_DYNAMIC_TAB)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_SHOW_HINT)) {
            cur = cur.copy(showHint = ex.getBoolean(BridgeContract.KEY_SHOW_HINT)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_DIAGNOSTIC)) {
            cur = cur.copy(diagnosticEnabled = ex.getBoolean(BridgeContract.KEY_DIAGNOSTIC)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_TIMER_ENABLED)) {
            cur = cur.copy(timerEnabled = ex.getBoolean(BridgeContract.KEY_TIMER_ENABLED)); handled = true
        }
        if (ex.containsKey("permanent_block_mode")) {
            cur = cur.copy(timerEnabled = !ex.getBoolean("permanent_block_mode")); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_COOLDOWN_MIN)) {
            cur = cur.copy(cooldownMinutes = ex.getInt(BridgeContract.KEY_COOLDOWN_MIN)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_DEFAULT_SESSION_MIN)) {
            cur = cur.copy(defaultSessionMinutes = ex.getInt(BridgeContract.KEY_DEFAULT_SESSION_MIN)); handled = true
        }
        if (ex.containsKey(BridgeContract.KEY_APP_LANGUAGE)) {
            cur = cur.copy(language = AppLanguage.fromId(ex.getString(BridgeContract.KEY_APP_LANGUAGE))); handled = true
        }
        if (!handled) return false
        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        val (saved, _) = store.writeConfigAndSettleIfPermanent(cur, nowWall, nowMono)
        android.util.Log.i(ModuleConfig.LOG_TAG, "control intent applied ver=${saved.configVersion} master=${saved.masterEnabled} perm=${saved.permanentBlockMode} hideBottom=${saved.hideMallTab}/${saved.hidePublishButton}/${saved.hideDynamicTab}")
        return true
    }

    private fun launcherAliasComponent() = ComponentName(this, "$packageName.LauncherAlias")

    private fun isLauncherIconHidden(): Boolean = try {
        packageManager.getComponentEnabledSetting(launcherAliasComponent()) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    } catch (_: Throwable) {
        false
    }

    private fun setLauncherIconHidden(hidden: Boolean, language: AppLanguage) {
        try {
            val state = if (hidden) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
            packageManager.setComponentEnabledSetting(
                launcherAliasComponent(),
                state,
                PackageManager.DONT_KILL_APP
            )
            val s = AppStrings.of(language)
            val msg = if (hidden) s.toastLauncherHidden else s.toastLauncherRestored
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {}
    }

    private fun queryHostVersionName(): String? = try {
        packageManager.getPackageInfo(ModuleConfig.TARGET_PACKAGE, 0).versionName
    } catch (_: Throwable) {
        null
    }

    private fun launchHost(language: AppLanguage) {
        val intent = packageManager.getLaunchIntentForPackage(ModuleConfig.TARGET_PACKAGE)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } else {
            Toast.makeText(this, AppStrings.of(language).toastHostNotFound, Toast.LENGTH_SHORT).show()
        }
    }
}
