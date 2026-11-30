package io.github.bilihomehider

import android.os.Process
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.callbacks.XC_LoadPackage
import io.github.bilihomehider.core.model.ModuleConfig
import io.github.bilihomehider.hook.BiliAudioSilencer
import io.github.bilihomehider.hook.BiliBottomBarGuard
import io.github.bilihomehider.hook.BiliFeedGuard
import io.github.bilihomehider.hook.BiliSearchBarGuard
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed / Xposed 模块主入口（经典 API 82，兼容 LSPosed v1.9 至 v2.x 与 Android 8.1 至 17）。
 * 仅在哔哩哔哩主进程（tv.danmaku.bili）安装一次 Hook，彻底跳过 :ijkservice / :pushservice / :web 等 15 个子进程与同进程二次注入。
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != ModuleConfig.TARGET_PACKAGE) return
        if (lpparam.processName != ModuleConfig.TARGET_PACKAGE) return

        if (!INSTALLED.compareAndSet(false, true)) {
            XLog.d("检测到同进程重复 handleLoadPackage，已幂等跳过 pid=${Process.myPid()}")
            return
        }

        try {
            XLog.i("BiliHomeHider v${BuildConfig.VERSION_NAME} 注入哔哩哔哩主进程 pid=${Process.myPid()}")
            val silencer = BiliAudioSilencer()
            silencer.install(lpparam.classLoader)

            val bottomBarGuard = BiliBottomBarGuard()
            val searchBarGuard = BiliSearchBarGuard()
            val feedGuard = BiliFeedGuard(silencer, bottomBarGuard, searchBarGuard)
            bottomBarGuard.onTabSelectionChanged = { selectedHome ->
                feedGuard.onBottomTabChanged(selectedHome)
            }
            bottomBarGuard.install(lpparam.classLoader)
            searchBarGuard.install(lpparam.classLoader)
            feedGuard.install(lpparam.classLoader)
        } catch (t: Throwable) {
            XLog.e("主入口安装 Hook 异常（已忽略，不影响哔哩哔哩运行）", t)
        }
    }

    companion object {
        private val INSTALLED = AtomicBoolean(false)
    }
}
