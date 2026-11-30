package io.github.bilihomehider.hook

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.Toast
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.bilihomehider.XLog
import io.github.bilihomehider.core.logic.BiliFeedMatcher
import io.github.bilihomehider.core.logic.DisciplineEngine
import io.github.bilihomehider.core.logic.TimeFormatter
import io.github.bilihomehider.core.model.BlockReason
import io.github.bilihomehider.core.model.FloatingPillMode
import io.github.bilihomehider.core.model.GateDecision
import io.github.bilihomehider.core.model.ModuleConfig
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * 哔哩哔哩首页信息流守卫：
 * - 统一屏蔽 HomeFragmentV2 下全部 6 大子分区（直播 / 推荐 / 热门 / 动画 / 影视 / 活动页），绝不遮挡顶栏搜索、频道 Tab 与底部导航栏；
 * - 兼容 RecyclerView、ComposeView（动画/影视/热门 V2）、SwipeRefreshLayout 与 SurfaceView/TextureView（直播预览），
 *   仅隐藏并恢复模块自身标记的视图，绝不把原本 GONE 的 ViewStub / 空态容器误设为 VISIBLE；
 * - 配合 Activity 与底栏 Tab 焦点门控静音：离开首页（进入视频详情、番剧详情、直播间、搜索、动态、我的）立即解除静音。
 */
class BiliFeedGuard(
    private val audioSilencer: BiliAudioSilencer,
    private val bottomBarGuard: BiliBottomBarGuard,
    private val searchBarGuard: BiliSearchBarGuard
) {

    private val feedRoots = Collections.newSetFromMap(WeakHashMap<ViewGroup, Boolean>())
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val reminderCallbacks = ArrayList<Runnable>()
    @Volatile private var mainActivityRef: WeakReference<Activity>? = null
    @Volatile private var isMainActivityForeground: Boolean = false
    @Volatile private var scheduledForBrowseUntil = 0L
    @Volatile private var lastAppliedConfigVersion = -1L

    private val overlayRenderer: BiliOverlayRenderer by lazy {
        BiliOverlayRenderer(
            evaluateCurrentGate = { evaluateNow() },
            onStartBrowseRequested = { minutes, ctx -> startBrowseSession(minutes, ctx) },
            onEndBrowseEarlyRequested = { ctx -> endBrowseEarly(ctx) },
            getBottomNavTopOnScreen = { bottomBarGuard.getVisibleBottomNavTopOnScreen() }
        )
    }

    private val reblackRunnable = Runnable { settleAndRelock(endedEarly = false) }

    private val pillTickerRunnable = object : Runnable {
        override fun run() {
            val cfg = HostBridgeClient.config
            if (!cfg.masterEnabled || cfg.permanentBlockMode) {
                cancelScheduledTimers()
                overlayRenderer.removeFloatingPill()
                return
            }
            val nowWall = System.currentTimeMillis()
            val nowMono = SystemClock.elapsedRealtime()
            val left = DisciplineEngine.browseRemainingMs(HostBridgeClient.timerSnapshot, nowWall, nowMono)
            if (left <= 0L) {
                settleAndRelock(endedEarly = false)
                return
            }
            val inLastMinute = left <= ModuleConfig.LAST_MINUTE_PILL_SECONDS * 1000L
            val inFinalWarning = left <= ModuleConfig.FINAL_WARNING_SECONDS * 1000L
            val shouldShowPill = isMainActivityForeground && when (cfg.floatingPillMode) {
                FloatingPillMode.ALWAYS -> true
                FloatingPillMode.LAST_MINUTE -> inLastMinute
                FloatingPillMode.OFF -> false
            }
            if (shouldShowPill) {
                overlayRenderer.showOrUpdateFloatingPill(
                    activity = mainActivityRef?.get(),
                    remainingMs = left,
                    isFinalCountdown = inFinalWarning
                )
            } else {
                overlayRenderer.removeFloatingPill()
            }
            val nextDelay = if (shouldShowPill || left <= (ModuleConfig.LAST_MINUTE_PILL_SECONDS + 5) * 1000L) 1000L else 5000L
            mainHandler.postDelayed(this, nextDelay)
        }
    }

    fun install(classLoader: ClassLoader) {
        installActivityFocusHook()
        installFragmentHooks(classLoader)
    }

    /**
     * Activity 焦点门控 Hook：
     * - onStart / onResume 切入视频详情 / 番剧详情 / 直播间 / 搜索 / 私信等任意非主界面页面时，
     *   第一时间解除静音并隐藏悬浮微胶囊，确保早于 onResume 启动的播放器也 100% 正常出声；
     * - 返回主界面 onResume 时统一刷新配置、遮罩、底栏、悬浮胶囊与音频状态。
     */
    private fun installActivityFocusHook() {
        try {
            XposedBridge.hookAllMethods(Activity::class.java, "onStart", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    try {
                        val act = param.thisObject as? Activity ?: return
                        if (!BiliFeedMatcher.isMainHostActivityName(act.javaClass.name)) {
                            audioSilencer.setMuted(false, force = true)
                            overlayRenderer.removeFloatingPill()
                        }
                    } catch (_: Throwable) {}
                }
            })
            XposedBridge.hookAllMethods(Activity::class.java, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    try {
                        val act = param.thisObject as? Activity ?: return
                        HostBridgeClient.attachContext(act)
                        val isMain = BiliFeedMatcher.isMainHostActivityName(act.javaClass.name)
                        isMainActivityForeground = isMain
                        if (!isMain) {
                            audioSilencer.setMuted(false, force = true)
                            overlayRenderer.removeFloatingPill()
                            HostBridgeClient.refreshConfigIfNeeded()
                            searchBarGuard.syncForActivity(act)
                            act.window?.decorView?.post { searchBarGuard.syncForActivity(act) }
                            return
                        }
                        mainActivityRef = WeakReference(act)
                        HostBridgeClient.refreshConfigIfNeeded(bypassThrottle = true)
                        applyForceLockIfRequested()
                        settleIfExpiredUnsettled()
                        bottomBarGuard.syncForActivity(act)
                        searchBarGuard.syncForActivity(act)
                        act.window?.decorView?.post {
                            bottomBarGuard.syncForActivity(act)
                            searchBarGuard.syncForActivity(act)
                        }
                        refreshAllTrackedRoots(forceMuteCheck = true)
                    } catch (t: Throwable) {
                        XLog.e("Activity#onResume 焦点同步异常（已忽略）", t)
                    }
                }
            })
            XLog.i("已挂 Activity 焦点门控 Hook: Activity#onStart / onResume")
        } catch (t: Throwable) {
            XLog.e("挂载 Activity 焦点 Hook 失败", t)
        }
    }

    private fun installFragmentHooks(classLoader: ClassLoader) {
        for (clazzName in HookAnchors.FRAGMENT_BASE_CLASSES) {
            val fragClass = XposedHelpers.findClassIfExists(clazzName, classLoader) ?: continue
            for (method in HookAnchors.FRAGMENT_LIFECYCLE_METHODS) {
                val mName = method
                try {
                    XposedBridge.hookAllMethods(fragClass, method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            try {
                                onFragmentLifecycle(param.thisObject, mName)
                            } catch (t: Throwable) {
                                XLog.e("Fragment 回调异常（已忽略）", t)
                            }
                        }
                    })
                    XLog.i("已挂 Fragment Hook: $clazzName#$method")
                } catch (t: Throwable) {
                    XLog.e("挂载 $clazzName#$method 失败", t)
                }
            }

            // B 站主界面底栏切换采用 FragmentTransaction.hide/show，二次切回不会触发 onResume，必须监听 onHiddenChanged
            try {
                XposedBridge.hookAllMethods(fragClass, "onHiddenChanged", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val hidden = param.args?.firstOrNull() as? Boolean ?: return
                            onFragmentHiddenChanged(param.thisObject, hidden)
                        } catch (t: Throwable) {
                            XLog.e("Fragment#onHiddenChanged 异常（已忽略）", t)
                        }
                    }
                })
                XLog.i("已挂 Fragment Hook: $clazzName#onHiddenChanged")
            } catch (t: Throwable) {
                XLog.e("挂载 $clazzName#onHiddenChanged 失败", t)
            }
        }
    }

    /** 由 BiliBottomBarGuard 在底栏 Tab 切换时触发，立即切换首页/非首页静音与遮罩状态 */
    fun onBottomTabChanged(selectedHome: Boolean) {
        if (!selectedHome) {
            audioSilencer.setMuted(false, force = true)
            return
        }
        val changed = HostBridgeClient.refreshConfigIfNeeded()
        applyForceLockIfRequested()
        settleIfExpiredUnsettled()
        val needsBottomSync = changed || HostBridgeClient.config.configVersion != lastAppliedConfigVersion
        refreshAllTrackedRoots(forceMuteCheck = true)
        if (needsBottomSync) {
            bottomBarGuard.syncTracked()
        }
    }

    private fun onFragmentHiddenChanged(fragment: Any?, hidden: Boolean) {
        if (fragment == null) return
        val fragName = fragment.javaClass.name
        if (BiliFeedMatcher.isHomeContainerName(fragName)) {
            if (hidden) {
                audioSilencer.setMuted(false, force = true)
            } else {
                val changed = HostBridgeClient.refreshConfigIfNeeded()
                applyForceLockIfRequested()
                settleIfExpiredUnsettled()
                val needsBottomSync = changed || HostBridgeClient.config.configVersion != lastAppliedConfigVersion
                refreshAllTrackedRoots(forceMuteCheck = true)
                if (needsBottomSync) {
                    bottomBarGuard.syncTracked()
                }
            }
            return
        }
        if (!hidden && BiliFeedMatcher.classify(fragName) is BiliFeedMatcher.MatchResult.Excluded) {
            audioSilencer.setMuted(false, force = true)
        }
    }

    private fun onFragmentLifecycle(fragment: Any?, method: String) {
        if (fragment == null) return
        val root = (try {
            XposedHelpers.callMethod(fragment, "getView") as? View
        } catch (_: Throwable) {
            null
        }) as? ViewGroup ?: return

        HostBridgeClient.attachContext(root.context)
        val configChanged = HostBridgeClient.refreshConfigIfNeeded()
        applyForceLockIfRequested()
        settleIfExpiredUnsettled()

        val isResume = method == "onResume"
        val hostActivity = try {
            XposedHelpers.callMethod(fragment, "getActivity") as? Activity
        } catch (_: Throwable) {
            null
        }
        if (hostActivity != null && !BiliFeedMatcher.isMainHostActivityName(hostActivity.javaClass.name)) {
            if (isResume) {
                audioSilencer.setMuted(false, force = true)
            }
            return
        }
        if (hostActivity != null) {
            mainActivityRef = WeakReference(hostActivity)
            if (isResume || configChanged) {
                bottomBarGuard.syncForActivity(hostActivity)
                searchBarGuard.syncForActivity(hostActivity)
            }
        }

        if (configChanged || HostBridgeClient.config.configVersion != lastAppliedConfigVersion) {
            refreshAllTrackedRoots()
            bottomBarGuard.syncTracked()
            searchBarGuard.syncTracked()
        }

        val fragName = fragment.javaClass.name
        val parentFrag = parentFragmentOf(fragment)
        val parentName = parentFrag?.javaClass?.name
        val isDirectHomeChild = parentName != null && BiliFeedMatcher.isHomeContainerName(parentName)
        val hasHomeAncestor = isDirectHomeChild || hasHomeContainerAncestor(parentFrag)

        val match = BiliFeedMatcher.classify(
            fragmentClassName = fragName,
            isDirectChildOfHomeContainer = isDirectHomeChild,
            hasHomeContainerAncestor = hasHomeAncestor
        )

        DiagnosticCollector.maybeDump(root, fragName, parentName, method, match)

        when (match) {
            is BiliFeedMatcher.MatchResult.Excluded -> {
                if (isResume) {
                    audioSilencer.setMuted(false, force = true)
                }
            }
            is BiliFeedMatcher.MatchResult.HomeDescendant -> {
                // 首页子分区内部嵌套的子 Fragment（如 LiveHomeFragment / PlayerFragment），不叠第二层遮罩也不得解除静音；
                // 若当前处于拦截态，隐藏其内动态创建的 SurfaceView / TextureView 防止画面穿透。
                val cfg = HostBridgeClient.config
                if (cfg.masterEnabled && evaluateNow() is GateDecision.Block) {
                    hideSurfacesInTree(root, 0)
                    if (isResume) syncAudioFocusState(force = false)
                }
            }
            is BiliFeedMatcher.MatchResult.NonFeed -> return
            is BiliFeedMatcher.MatchResult.Feed -> {
                try {
                    root.setTag(HookAnchors.KEY_FEED_KEY, match.feedKey)
                } catch (_: Throwable) {}
                attachKeeper(root)
                applyDecisionToRoot(
                    root = root,
                    isForegroundEvent = isResume,
                    feedLabel = match.label,
                    fragName = fragName
                )
            }
        }
    }

    private fun applyDecisionToRoot(
        root: ViewGroup,
        isForegroundEvent: Boolean,
        feedLabel: String? = null,
        fragName: String? = null
    ) {
        val config = HostBridgeClient.config
        val host = overlayRenderer.resolveOverlayHost(root)
        if (!config.masterEnabled) {
            if (isForegroundEvent) audioSilencer.setMuted(false)
            overlayRenderer.removeOverlay(root)
            restoreHostContent(root, host)
            overlayRenderer.removeFloatingPill()
            return
        }

        val decision = evaluateNow()
        when (decision) {
            is GateDecision.Allow -> {
                if (isForegroundEvent) audioSilencer.setMuted(false)
                overlayRenderer.removeOverlay(root)
                restoreHostContent(root, host)
                if (decision.isFromTimer) {
                    ensureBrowseTimersScheduled()
                } else {
                    overlayRenderer.removeFloatingPill()
                }
            }
            is GateDecision.Block -> {
                overlayRenderer.removeFloatingPill()
                hideHostContent(root, host)
                overlayRenderer.ensureOverlay(root, config, decision)
                if (isForegroundEvent || isMainActivityForeground) {
                    syncAudioFocusState(force = false)
                }
                if (isForegroundEvent) {
                    HostBridgeClient.reportInterceptIfDue()
                    if (config.diagnosticEnabled && feedLabel != null) {
                        XLog.i("已屏蔽 feed=$feedLabel reason=${decision.reason} frag=$fragName")
                    }
                }
            }
        }
    }

    private fun syncAudioFocusState(force: Boolean) {
        val cfg = HostBridgeClient.config
        if (!cfg.masterEnabled || !cfg.mutePlayer || !isMainActivityForeground) {
            audioSilencer.setMuted(false, force = force)
            return
        }
        val act = mainActivityRef?.get()
        if (!bottomBarGuard.isHomeTabSelected(act)) {
            audioSilencer.setMuted(false, force = force)
            return
        }
        val decision = evaluateNow()
        val shouldMute = decision is GateDecision.Block
        audioSilencer.setMuted(shouldMute, force = force)
    }

    private fun evaluateNow(): GateDecision {
        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        val minuteOfDay = DisciplineEngine.currentMinuteOfDay(nowWall)
        return DisciplineEngine.evaluateGate(
            rawConfig = HostBridgeClient.config,
            snapshot = HostBridgeClient.timerSnapshot,
            todayUsage = HostBridgeClient.todayUsage,
            nowWallMs = nowWall,
            nowElapsedMs = nowMono,
            minuteOfDay = minuteOfDay
        )
    }

    private fun settleIfExpiredUnsettled() {
        val snap = HostBridgeClient.timerSnapshot
        if (snap.settled || snap.browseUntilWallMs <= 0L) return
        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        if (DisciplineEngine.browseRemainingMs(snap, nowWall, nowMono) <= 0L) {
            val result = DisciplineEngine.settleSession(
                rawConfig = HostBridgeClient.config,
                snapshot = snap,
                nowWallMs = nowWall,
                nowElapsedMs = nowMono,
                endedEarly = false
            )
            HostBridgeClient.saveTimerOnSessionSettle(
                snapshot = result.updatedSnapshot,
                startedAtMs = snap.sessionStartedWallMs,
                plannedMinutes = snap.plannedMinutes,
                actualMinutes = result.actualMinutes,
                endedEarly = false
            )
        }
    }

    private fun applyForceLockIfRequested() {
        val snap = HostBridgeClient.timerSnapshot
        val reqAt = HostBridgeClient.config.forceLockRequestedAtMs
        if (!snap.settled && snap.sessionStartedWallMs > 0L && reqAt > snap.sessionStartedWallMs) {
            val endedEarly = snap.browseUntilWallMs <= 0L || reqAt < snap.browseUntilWallMs
            settleAndRelock(endedEarly = endedEarly, anchorWallMs = reqAt)
            XLog.i("收到模块主页提前结束信号，已立即恢复遮罩")
        }
    }

    private fun startBrowseSession(requestedMinutes: Int, context: Context) {
        HostBridgeClient.refreshConfigIfNeeded(bypassThrottle = true)
        applyForceLockIfRequested()
        settleIfExpiredUnsettled()
        val cfg = HostBridgeClient.config
        val s = HostBridgeClient.resolveStrings(cfg.language)
        val latestDecision = evaluateNow()
        if (latestDecision is GateDecision.Block && latestDecision.reason != BlockReason.READY_TO_BROWSE) {
            refreshAllTrackedRoots(forceMuteCheck = true)
            when (latestDecision.reason) {
                BlockReason.COOLDOWN -> toast(context, s.toastCooldownWait(TimeFormatter.formatCountdown(latestDecision.cooldownRemainingMs)))
                BlockReason.CURFEW -> toast(context, s.toastCurfewActive(latestDecision.curfewWindowText ?: ""))
                BlockReason.DAILY_MINUTES_EXCEEDED -> toast(context, s.toastDailyMinFull)
                BlockReason.DAILY_SESSIONS_EXCEEDED -> toast(context, s.toastDailySessFull)
                else -> {}
            }
            return
        }
        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        val (snapshot, granted) = DisciplineEngine.startSession(
            rawConfig = cfg,
            requestedMinutes = requestedMinutes,
            todayUsage = HostBridgeClient.todayUsage,
            nowWallMs = nowWall,
            nowElapsedMs = nowMono
        )
        HostBridgeClient.saveTimerOnSessionStart(snapshot)
        audioSilencer.setMuted(false, force = true)

        for (r in snapshotRoots()) {
            val host = overlayRenderer.resolveOverlayHost(r)
            overlayRenderer.removeOverlay(r)
            restoreHostContent(r, host)
        }

        scheduledForBrowseUntil = 0L
        ensureBrowseTimersScheduled()
        val cdText = s.formatDuration(cfg.cooldownMinutes)
        val msg = if (cfg.cooldownMinutes > 0) {
            s.toastBrowseStartWithCooldown(granted, cdText)
        } else {
            s.toastBrowseStartNoCooldown(granted)
        }
        toast(context, msg)
        XLog.i("放风开始: $granted 分钟，冷静期 ${cfg.cooldownMinutes} 分钟")
    }

    private fun endBrowseEarly(context: Context) {
        settleAndRelock(endedEarly = true)
        toast(context, HostBridgeClient.resolveStrings(HostBridgeClient.config.language).toastBrowseEndedEarly)
        XLog.i("用户提前结束放风")
    }

    private fun settleAndRelock(endedEarly: Boolean, anchorWallMs: Long? = null) {
        cancelScheduledTimers()
        overlayRenderer.removeFloatingPill()

        val snap = HostBridgeClient.timerSnapshot
        if (!snap.settled && snap.browseUntilWallMs > 0L) {
            val nowWall = System.currentTimeMillis()
            val nowMono = SystemClock.elapsedRealtime()
            val (settleWall, settleMono) = if (endedEarly && anchorWallMs != null && anchorWallMs > 0L) {
                DisciplineEngine.anchorEarlyEndTime(snap, anchorWallMs, nowWall, nowMono)
            } else {
                nowWall to nowMono
            }
            val settlement = DisciplineEngine.settleSession(
                rawConfig = HostBridgeClient.config,
                snapshot = snap,
                nowWallMs = settleWall,
                nowElapsedMs = settleMono,
                endedEarly = endedEarly
            )
            HostBridgeClient.saveTimerOnSessionSettle(
                snapshot = settlement.updatedSnapshot,
                startedAtMs = snap.sessionStartedWallMs,
                plannedMinutes = snap.plannedMinutes,
                actualMinutes = settlement.actualMinutes,
                endedEarly = endedEarly
            )
        }

        refreshAllTrackedRoots(forceMuteCheck = true)
    }

    private fun refreshAllTrackedRoots(forceMuteCheck: Boolean = false) {
        val cfg = HostBridgeClient.config
        lastAppliedConfigVersion = cfg.configVersion
        if (cfg.permanentBlockMode) {
            val snap = HostBridgeClient.timerSnapshot
            if (!snap.settled && snap.browseUntilWallMs > 0L) {
                val reqAt = cfg.forceLockRequestedAtMs.takeIf { it > snap.sessionStartedWallMs }
                settleAndRelock(endedEarly = true, anchorWallMs = reqAt)
                return
            }
            cancelScheduledTimers()
            overlayRenderer.removeFloatingPill()
        }
        val decision = evaluateNow()
        for (r in snapshotRoots()) {
            try {
                val host = overlayRenderer.resolveOverlayHost(r)
                val allowThisRoot = !cfg.masterEnabled || decision is GateDecision.Allow
                if (allowThisRoot) {
                    overlayRenderer.removeOverlay(r)
                    restoreHostContent(r, host)
                } else if (decision is GateDecision.Block) {
                    hideHostContent(r, host)
                    overlayRenderer.ensureOverlay(r, cfg, decision)
                }
            } catch (_: Throwable) {}
        }
        if (cfg.masterEnabled && !cfg.permanentBlockMode && decision is GateDecision.Allow && decision.isFromTimer) {
            ensureBrowseTimersScheduled()
            // 立即刷新悬浮微胶囊（例如从设置页热切换 floatingPillMode 或从视频详情返回主界面时免等 5s 轮询）
            mainHandler.removeCallbacks(pillTickerRunnable)
            mainHandler.post(pillTickerRunnable)
        } else {
            overlayRenderer.removeFloatingPill()
        }
        searchBarGuard.syncTracked()
        syncAudioFocusState(force = forceMuteCheck)
    }

    private fun ensureBrowseTimersScheduled() {
        val snap = HostBridgeClient.timerSnapshot
        val bu = snap.browseUntilWallMs
        if (bu <= 0L || scheduledForBrowseUntil == bu) return
        scheduledForBrowseUntil = bu

        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        val leftMs = DisciplineEngine.browseRemainingMs(snap, nowWall, nowMono)
        if (leftMs <= 0L) {
            settleAndRelock(endedEarly = false)
            return
        }

        cancelScheduledTimers()
        scheduledForBrowseUntil = bu
        try {
            mainHandler.postDelayed(reblackRunnable, leftMs)
            val cfg = HostBridgeClient.config
            if (cfg.remindEnabled) {
                for (m in ModuleConfig.REMINDER_MINUTES) {
                    val delay = leftMs - m * 60_000L
                    if (delay > 10_000L) {
                        val cb = Runnable {
                            val s = HostBridgeClient.resolveStrings(HostBridgeClient.config.language)
                            toastCurrent(s.toastBrowseRemainingMin(m))
                        }
                        reminderCallbacks.add(cb)
                        mainHandler.postDelayed(cb, delay)
                    }
                }
            }
            mainHandler.post(pillTickerRunnable)
        } catch (_: Throwable) {}
    }

    private fun cancelScheduledTimers() {
        scheduledForBrowseUntil = 0L
        try {
            mainHandler.removeCallbacks(reblackRunnable)
            mainHandler.removeCallbacks(pillTickerRunnable)
            for (cb in reminderCallbacks) mainHandler.removeCallbacks(cb)
            reminderCallbacks.clear()
        } catch (_: Throwable) {}
    }

    private fun attachKeeper(root: ViewGroup) {
        try { synchronized(feedRoots) { feedRoots.add(root) } } catch (_: Throwable) {}
        try {
            if (root.getTag(HookAnchors.KEY_KEEPER) != null) return
            val vto = root.viewTreeObserver ?: return
            val listener = ViewTreeObserver.OnGlobalLayoutListener {
                try {
                    val cfg = HostBridgeClient.config
                    val host = overlayRenderer.resolveOverlayHost(root)
                    if (!cfg.masterEnabled) {
                        overlayRenderer.removeOverlay(root)
                        restoreHostContent(root, host)
                        return@OnGlobalLayoutListener
                    }
                    val decision = evaluateNow()
                    when (decision) {
                        is GateDecision.Block -> {
                            hideHostContent(root, host)
                            overlayRenderer.ensureOverlay(root, cfg, decision)
                            if (root.hasWindowFocus()) {
                                syncAudioFocusState(force = false)
                            }
                        }
                        is GateDecision.Allow -> {
                            overlayRenderer.removeOverlay(root)
                            restoreHostContent(root, host)
                            if (decision.isFromTimer) ensureBrowseTimersScheduled()
                        }
                    }
                } catch (_: Throwable) {}
            }
            vto.addOnGlobalLayoutListener(listener)
            root.setTag(HookAnchors.KEY_KEEPER, listener)
        } catch (t: Throwable) {
            XLog.e("挂载 O(1) keeper 失败", t)
        }
    }

    /**
     * 安全隐藏首页分区内容：
     * - 仅隐藏当前为 VISIBLE 的子视图（含 RecyclerView / ComposeView / 悬浮挂件 / SwipeRefreshLayout）与 SurfaceView/TextureView，
     *   并用 KEY_HIDDEN_BY_MODULE 标记；原本为 GONE 的 ViewStub、空态页绝不触碰；
     * - 对 SwipeRefreshLayout 临时关闭下拉刷新，防止用户在遮罩上下拉出刷新圆圈。
     */
    private fun hideHostContent(root: ViewGroup, host: ViewGroup) {
        val hideMode = if (host is LinearLayout) View.GONE else View.INVISIBLE
        for (i in 0 until host.childCount) {
            val child = host.getChildAt(i) ?: continue
            if (child.tag == HookAnchors.OVERLAY_TAG) continue
            if (child.visibility == View.VISIBLE) {
                child.setTag(HookAnchors.KEY_HIDDEN_BY_MODULE, true)
                child.visibility = hideMode
            }
            maybeDisableRefreshLayout(child)
        }
        if (host !== root) {
            maybeDisableRefreshLayout(root)
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i) ?: continue
                if (child === host || child.tag == HookAnchors.OVERLAY_TAG) continue
                if (child.visibility == View.VISIBLE) {
                    child.setTag(HookAnchors.KEY_HIDDEN_BY_MODULE, true)
                    child.visibility = View.INVISIBLE
                }
            }
        }
        hideSurfacesInTree(root, 0)
    }

    /**
     * 仅恢复被模块自身标记隐藏的视图与下拉刷新开关，绝不误显原本 GONE 的宿主视图。
     */
    private fun restoreHostContent(root: ViewGroup, host: ViewGroup) {
        restoreMarkedViewsInTree(root, 0)
        if (host !== root) {
            restoreMarkedViewsInTree(host, 0)
        }
    }

    private fun maybeDisableRefreshLayout(v: View) {
        val cn = v.javaClass.name.lowercase()
        if ((cn.contains("swiperefresh") || cn.contains("refreshlayout")) && v.isEnabled) {
            try {
                v.setTag(HookAnchors.KEY_DISABLED_REFRESH, true)
                v.isEnabled = false
            } catch (_: Throwable) {}
        }
    }

    private fun hideSurfacesInTree(v: View, depth: Int) {
        if (depth > HookAnchors.MAX_TREE_DEPTH) return
        if (v.tag == HookAnchors.OVERLAY_TAG) return
        if (v is SurfaceView || v is TextureView) {
            if (v.visibility == View.VISIBLE) {
                try {
                    v.setTag(HookAnchors.KEY_HIDDEN_BY_MODULE, true)
                    v.visibility = View.INVISIBLE
                } catch (_: Throwable) {}
            }
            return
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = try { v.getChildAt(i) } catch (_: Throwable) { null } ?: continue
                hideSurfacesInTree(c, depth + 1)
            }
        }
    }

    private fun restoreMarkedViewsInTree(v: View, depth: Int) {
        if (depth > HookAnchors.MAX_TREE_DEPTH) return
        if (v.tag == HookAnchors.OVERLAY_TAG) return
        try {
            if (v.getTag(HookAnchors.KEY_HIDDEN_BY_MODULE) == true) {
                v.setTag(HookAnchors.KEY_HIDDEN_BY_MODULE, null)
                if (v.visibility != View.VISIBLE) {
                    v.visibility = View.VISIBLE
                }
            }
            if (v.getTag(HookAnchors.KEY_DISABLED_REFRESH) == true) {
                v.setTag(HookAnchors.KEY_DISABLED_REFRESH, null)
                if (!v.isEnabled) {
                    v.isEnabled = true
                }
            }
        } catch (_: Throwable) {}
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = try { v.getChildAt(i) } catch (_: Throwable) { null } ?: continue
                restoreMarkedViewsInTree(c, depth + 1)
            }
        }
    }

    private fun parentFragmentOf(fragment: Any?): Any? {
        if (fragment == null) return null
        return try {
            XposedHelpers.callMethod(fragment, "getParentFragment")
        } catch (_: Throwable) {
            null
        }
    }

    private fun hasHomeContainerAncestor(startParent: Any?): Boolean {
        var f = startParent
        var guard = 0
        while (f != null && guard < 16) {
            guard++
            if (BiliFeedMatcher.isHomeContainerName(f.javaClass.name)) return true
            f = parentFragmentOf(f)
        }
        return false
    }

    private fun snapshotRoots(): List<ViewGroup> = try {
        synchronized(feedRoots) { feedRoots.toList() }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun toastCurrent(msg: String) {
        val ctx = mainActivityRef?.get() ?: HostBridgeClient.appContext ?: return
        toast(ctx, msg)
    }

    private fun toast(context: Context, msg: String) {
        try { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
    }
}
