package io.github.bilihomehider.core.logic

import io.github.bilihomehider.core.i18n.AppStrings
import io.github.bilihomehider.core.model.AppLanguage
import io.github.bilihomehider.core.model.BlockReason
import io.github.bilihomehider.core.model.DailyUsageRecord
import io.github.bilihomehider.core.model.FloatingPillMode
import io.github.bilihomehider.core.model.GateDecision
import io.github.bilihomehider.core.model.ModuleConfig
import io.github.bilihomehider.core.model.TimerSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class BiliDisciplineEngineTest {

    private val defaultConfig = ModuleConfig()

    @Test
    fun defaultsMatchFinalizedDecisions() {
        assertEquals("tv.danmaku.bili", ModuleConfig.TARGET_PACKAGE)
        assertEquals("io.github.bilihomehider.config", ModuleConfig.PROVIDER_AUTHORITY)
        assertEquals(15, defaultConfig.defaultSessionMinutes)
        assertEquals(30, defaultConfig.maxSessionMinutes)
        assertEquals(120, defaultConfig.cooldownMinutes)
        assertTrue(defaultConfig.masterEnabled)
        assertTrue(defaultConfig.mutePlayer)
        assertTrue(defaultConfig.hideSearchHint)
        assertTrue(defaultConfig.adaptiveOverlayTheme)
        assertFalse(defaultConfig.showHint)
        assertFalse(defaultConfig.hideMallTab)
        assertFalse(defaultConfig.hidePublishButton)
        assertFalse(defaultConfig.hideDynamicTab)
        assertFalse(defaultConfig.permanentBlockMode)
        assertEquals(FloatingPillMode.LAST_MINUTE, defaultConfig.floatingPillMode)
        assertEquals(AppLanguage.SYSTEM, defaultConfig.language)
        assertFalse(defaultConfig.dailyLimitEnabled)
        assertFalse(defaultConfig.curfewEnabled)
        assertEquals(listOf(5, 10, 15), ModuleConfig.QUICK_DURATIONS_MIN)
    }

    @Test
    fun startSessionGrants15MinAnd2HourCooldownByDefault() {
        val nowWall = 1_700_000_000_000L
        val nowMono = 500_000L
        val today = DailyUsageRecord("2026-11-30")

        val (snap, granted) = DisciplineEngine.startSession(defaultConfig, 15, today, nowWall, nowMono)
        assertEquals(15, granted)
        assertEquals(nowWall + 15 * 60_000L, snap.browseUntilWallMs)
        assertEquals(nowWall + 135 * 60_000L, snap.cooldownUntilWallMs)

        val during = DisciplineEngine.evaluateGate(
            defaultConfig, snap, today,
            nowWallMs = nowWall + 5 * 60_000L,
            nowElapsedMs = nowMono + 5 * 60_000L,
            minuteOfDay = 12 * 60
        )
        assertTrue(during is GateDecision.Allow)
        assertEquals(10 * 60_000L, (during as GateDecision.Allow).browseRemainingMs)

        val inCooldown = DisciplineEngine.evaluateGate(
            defaultConfig, snap, today,
            nowWallMs = nowWall + 15 * 60_000L + 1000L,
            nowElapsedMs = nowMono + 15 * 60_000L + 1000L,
            minuteOfDay = 12 * 60 + 15
        )
        assertTrue(inCooldown is GateDecision.Block)
        assertEquals(BlockReason.COOLDOWN, (inCooldown as GateDecision.Block).reason)
    }

    @Test
    fun dualClockDefendsAgainstWallClockTamperingAndSurvivesReboot() {
        val nowWall = 1_700_000_000_000L
        val nowMono = 1_000_000L
        val today = DailyUsageRecord("2026-11-30")
        val (snap, _) = DisciplineEngine.startSession(defaultConfig, 15, today, nowWall, nowMono)

        // Setting wall clock backwards 1 hour during break cannot extend break beyond monotonic clock
        val browseLeftTampered = DisciplineEngine.browseRemainingMs(
            snap,
            nowWallMs = nowWall - 3_600_000L,
            nowElapsedMs = nowMono + 14 * 60_000L
        )
        assertEquals(60_000L, browseLeftTampered)

        // Setting wall clock forward 3 hours during cooldown cannot skip cooldown on same boot
        val cdLeftTampered = DisciplineEngine.cooldownRemainingMs(
            snap,
            nowWallMs = nowWall + 3 * 3_600_000L,
            nowElapsedMs = nowMono + 20 * 60_000L
        )
        assertEquals(115 * 60_000L, cdLeftTampered)

        // After device reboot (nowElapsedMs < sessionStartedElapsedMs), falls back to wall clock
        val cdAfterReboot = DisciplineEngine.cooldownRemainingMs(
            snap,
            nowWallMs = nowWall + 35 * 60_000L,
            nowElapsedMs = 30_000L
        )
        assertEquals(100 * 60_000L, cdAfterReboot)
    }

    @Test
    fun earlyEndLocksImmediatelyAndStartsFullCooldown() {
        val nowWall = 1_700_000_000_000L
        val nowMono = 100_000L
        val today = DailyUsageRecord("2026-11-30")

        val (snap, _) = DisciplineEngine.startSession(defaultConfig, 15, today, nowWall, nowMono)
        val stopWall = nowWall + 4 * 60_000L
        val stopMono = nowMono + 4 * 60_000L

        val settlement = DisciplineEngine.settleSession(defaultConfig, snap, stopWall, stopMono, endedEarly = true)
        assertTrue(settlement.endedEarly)
        assertEquals(4, settlement.actualMinutes)
        assertEquals(stopWall + 120 * 60_000L, settlement.updatedSnapshot.cooldownUntilWallMs)

        // Ending within 10 seconds records 0 actual minutes
        val quickSettlement = DisciplineEngine.settleSession(
            defaultConfig, snap, nowWall + 10_000L, nowMono + 10_000L, endedEarly = true
        )
        assertEquals(0, quickSettlement.actualMinutes)
    }

    @Test
    fun overnightAndDaytimeCurfewAndDailyLimitsWorkWhenEnabled() {
        val overnightCfg = defaultConfig.copy(curfewEnabled = true, curfewStartMinute = 23 * 60, curfewEndMinute = 7 * 60)
        val overnightHit = DisciplineEngine.evaluateGate(
            overnightCfg, TimerSnapshot(), DailyUsageRecord("2026-11-30"),
            nowWallMs = 1_700_000_000_000L, nowElapsedMs = 1000L, minuteOfDay = 1 * 60
        ) as GateDecision.Block
        assertEquals(BlockReason.CURFEW, overnightHit.reason)

        val daytimeCfg = defaultConfig.copy(curfewEnabled = true, curfewStartMinute = 9 * 60, curfewEndMinute = 12 * 60)
        assertTrue(DisciplineEngine.isInCurfew(10 * 60, 9 * 60, 12 * 60))
        assertFalse(DisciplineEngine.isInCurfew(12 * 60, 9 * 60, 12 * 60))
        assertFalse(DisciplineEngine.isInCurfew(10 * 60, 10 * 60, 10 * 60))

        val limitCfg = defaultConfig.copy(dailyLimitEnabled = true, dailyMaxMinutes = 25, dailyMaxSessions = 2)
        val usageSessionsFull = DailyUsageRecord("2026-11-30", sessionsCount = 2, browsedMinutes = 20)
        val sessDecision = DisciplineEngine.evaluateGate(
            limitCfg, TimerSnapshot(), usageSessionsFull, 1000L, 1000L, 12 * 60
        ) as GateDecision.Block
        assertEquals(BlockReason.DAILY_SESSIONS_EXCEEDED, sessDecision.reason)

        val usageMinFull = DailyUsageRecord("2026-11-30", sessionsCount = 1, browsedMinutes = 25)
        val minDecision = DisciplineEngine.evaluateGate(
            limitCfg, TimerSnapshot(), usageMinFull, 1000L, 1000L, 12 * 60
        ) as GateDecision.Block
        assertEquals(BlockReason.DAILY_MINUTES_EXCEEDED, minDecision.reason)

        // Remaining daily minutes caps allowedMaxMinutes below maxSessionMinutes
        val usagePartial = DailyUsageRecord("2026-11-30", sessionsCount = 1, browsedMinutes = 18)
        val readyPartial = DisciplineEngine.evaluateGate(
            limitCfg, TimerSnapshot(), usagePartial, 1000L, 1000L, 12 * 60
        ) as GateDecision.Block
        assertEquals(BlockReason.READY_TO_BROWSE, readyPartial.reason)
        assertEquals(7, readyPartial.allowedMaxMinutes)

        // When daily remaining (45 min) exceeds maxSessionMinutes (30 min), dailyMaxMinutes - dailyUsedMinutes
        // must remain 45 while allowedMaxMinutes stays capped at 30.
        val defaultDailyCfg = defaultConfig.copy(dailyLimitEnabled = true, dailyMaxMinutes = 45, maxSessionMinutes = 30)
        val freshReady = DisciplineEngine.evaluateGate(
            defaultDailyCfg, TimerSnapshot(), DailyUsageRecord("2026-11-30"), 1000L, 1000L, 12 * 60
        ) as GateDecision.Block
        assertEquals(30, freshReady.allowedMaxMinutes)
        assertEquals(45, freshReady.dailyMaxMinutes - freshReady.dailyUsedMinutes)
    }

    @Test
    fun anchoredEarlyEndPreservesExactStopTimestampAcrossDelayedResumeAndReboot() {
        val t0Wall = 1_700_000_000_000L
        val t0Mono = 500_000L
        val today = DailyUsageRecord("2026-11-30")
        val (snap, _) = DisciplineEngine.startSession(defaultConfig, 15, today, t0Wall, t0Mono)

        // User tapped End Now in Settings at +3 min, but only reopened Bilibili at +25 min (past original 15m end)
        val reqWall = t0Wall + 3 * 60_000L
        val lateResumeWall = t0Wall + 25 * 60_000L
        val lateResumeMono = t0Mono + 25 * 60_000L

        val (anchorWall, anchorMono) = DisciplineEngine.anchorEarlyEndTime(snap, reqWall, lateResumeWall, lateResumeMono)
        assertEquals(reqWall, anchorWall)
        assertEquals(t0Mono + 3 * 60_000L, anchorMono)

        val settlement = DisciplineEngine.settleSession(defaultConfig, snap, anchorWall, anchorMono, endedEarly = true)
        assertEquals(3, settlement.actualMinutes)
        assertEquals(reqWall + 120 * 60_000L, settlement.updatedSnapshot.cooldownUntilWallMs)
        assertEquals(t0Mono + 123 * 60_000L, settlement.updatedSnapshot.cooldownUntilElapsedMs)

        // Remaining cooldown at +25m should be 98 min (120 - 22), NOT 120 min!
        val cdLeft = DisciplineEngine.cooldownRemainingMs(settlement.updatedSnapshot, lateResumeWall, lateResumeMono)
        assertEquals(98 * 60_000L, cdLeft)

        // If device rebooted before late resume (nowElapsed < sessionStartedElapsedMs), monotonic fields clear cleanly
        val (rebootAnchorWall, rebootAnchorMono) = DisciplineEngine.anchorEarlyEndTime(snap, reqWall, lateResumeWall, 20_000L)
        assertEquals(reqWall, rebootAnchorWall)
        val rebootSettle = DisciplineEngine.settleSession(defaultConfig, snap, rebootAnchorWall, rebootAnchorMono, endedEarly = true)
        assertEquals(3, rebootSettle.actualMinutes)
        assertEquals(0L, rebootSettle.updatedSnapshot.cooldownUntilElapsedMs)
        assertEquals(reqWall + 120 * 60_000L, rebootSettle.updatedSnapshot.cooldownUntilWallMs)
        // Even later in the new boot when elapsedRealtime passes t0Mono, wall clock stays authoritative
        assertEquals(
            98 * 60_000L,
            DisciplineEngine.cooldownRemainingMs(rebootSettle.updatedSnapshot, lateResumeWall, t0Mono + 999_000L)
        )
    }

    @Test
    fun dayResetHourAndStreakCountActiveDaysOnly() {
        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        val cal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.NOVEMBER, 30, 2, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals("2026-11-29", DisciplineEngine.computeDayKey(cal.timeInMillis, 4, tz))

        val records = listOf(
            DailyUsageRecord("2026-11-30", interceptedCount = 3),
            DailyUsageRecord("2026-11-29"),
            DailyUsageRecord("2026-11-28")
        )
        assertEquals(1, DisciplineEngine.computeStreakDays(records, defaultConfig))
    }

    @Test
    fun permanentBlockModeIsOffByDefaultAndOverridesActiveBreakImmediately() {
        assertFalse(defaultConfig.permanentBlockMode)

        val nowWall = 1_700_000_000_000L
        val nowMono = 500_000L
        val today = DailyUsageRecord("2026-11-30")
        val (activeSnap, _) = DisciplineEngine.startSession(defaultConfig, 15, today, nowWall, nowMono)

        val permCfg = defaultConfig.copy(timerEnabled = false)
        assertTrue(permCfg.permanentBlockMode)
        val decision = DisciplineEngine.evaluateGate(
            permCfg, activeSnap, today,
            nowWallMs = nowWall + 2 * 60_000L,
            nowElapsedMs = nowMono + 2 * 60_000L,
            minuteOfDay = 12 * 60
        ) as GateDecision.Block
        assertEquals(BlockReason.TIMER_DISABLED, decision.reason)
        assertFalse(decision.canStartBrowse)

        // Settling when permanent block is turned ON ensures turning it OFF 1 minute later enters cooldown, NOT leftover break
        val settlement = DisciplineEngine.settleSession(
            permCfg, activeSnap,
            nowWallMs = nowWall + 2 * 60_000L,
            nowElapsedMs = nowMono + 2 * 60_000L,
            endedEarly = true
        )
        val afterTurningOffPerm = DisciplineEngine.evaluateGate(
            defaultConfig, settlement.updatedSnapshot, today,
            nowWallMs = nowWall + 3 * 60_000L,
            nowElapsedMs = nowMono + 3 * 60_000L,
            minuteOfDay = 12 * 60
        ) as GateDecision.Block
        assertEquals(BlockReason.COOLDOWN, afterTurningOffPerm.reason)
    }

    @Test
    fun biliFeedMatcherCoversAll6HomeSubtabsAndProtectsNonHomeScreens() {
        // Main host activity matching (FakeMainActivityV2 must NOT match!)
        assertTrue(BiliFeedMatcher.isMainHostActivityName("tv.danmaku.bili.MainActivityV2"))
        assertFalse(BiliFeedMatcher.isMainHostActivityName("tv.danmaku.bili.fakepage.FakeMainActivityV2"))
        assertFalse(BiliFeedMatcher.isMainHostActivityName("com.bilibili.ship.theseus.detail.UnitedBizDetailsActivity"))
        assertFalse(BiliFeedMatcher.isMainHostActivityName("com.bilibili.search2.BiliMainSearchActivity"))

        // Outer shell containers must NEVER be overlaid directly
        assertEquals(
            BiliFeedMatcher.MatchResult.NonFeed,
            BiliFeedMatcher.classify("tv.danmaku.bili.ui.main2.MainFragment")
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.NonFeed,
            BiliFeedMatcher.classify("tv.danmaku.bili.ui.main2.HomeFragmentV2")
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.NonFeed,
            BiliFeedMatcher.classify("tv.danmaku.bili.ui.main2.StartupFragmentV2")
        )

        // All 6 DEX-verified v9.21.0 direct child tabs under HomeFragmentV2
        assertEquals(
            BiliFeedMatcher.MatchResult.Feed("feed_live", "直播"),
            BiliFeedMatcher.classify("com.bilibili.bililive.biz.livehome.videofeed.fragment.LiveTabFragment", isDirectChildOfHomeContainer = true)
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Feed("feed_recommend", "推荐"),
            BiliFeedMatcher.classify("com.bilibili.pegasus.PegasusFragment", isDirectChildOfHomeContainer = true)
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Feed("feed_hot", "热门"),
            BiliFeedMatcher.classify("com.bilibili.pegasus.hot.tab.IndexHotFragment", isDirectChildOfHomeContainer = true)
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Feed("feed_hot", "热门"),
            BiliFeedMatcher.classify("com.bilibili.pegasus.hot.tab.IndexHotFragmentV2", isDirectChildOfHomeContainer = true)
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Feed("feed_bangumi", "动画/影视"),
            BiliFeedMatcher.classify("com.bilibili.ogv.operation2.BangumiHomeFlowFragmentV5", isDirectChildOfHomeContainer = true)
        )
        // EventTopicHomeFragment has "following" in package name, MUST still be blocked when direct child of HomeFragmentV2!
        assertEquals(
            BiliFeedMatcher.MatchResult.Feed("feed_event", "活动页"),
            BiliFeedMatcher.classify(
                "com.bilibili.bplus.following.event.ui.home.EventTopicHomeFragment",
                isDirectChildOfHomeContainer = true
            )
        )

        // Nested grandchildren under HomeFragmentV2 must be HomeDescendant (no duplicate overlay, no unmute!)
        assertEquals(
            BiliFeedMatcher.MatchResult.HomeDescendant,
            BiliFeedMatcher.classify(
                "com.bilibili.player.PlayerFragment",
                isDirectChildOfHomeContainer = false,
                hasHomeContainerAncestor = true
            )
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.HomeDescendant,
            BiliFeedMatcher.classify(
                "com.bilibili.bililive.biz.livehome.indexfeed.ui.live.home.LiveHomeFragment",
                isDirectChildOfHomeContainer = false,
                hasHomeContainerAncestor = true
            )
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.HomeDescendant,
            BiliFeedMatcher.classify(
                "com.bilibili.bililive.biz.livehome.videofeed.fragment.LiveVideoFeedFragment",
                isDirectChildOfHomeContainer = false,
                hasHomeContainerAncestor = true
            )
        )

        // Non-home screens MUST be Excluded (never blocked, immediately unmutes audio)
        assertEquals(
            BiliFeedMatcher.MatchResult.Excluded,
            BiliFeedMatcher.classify("com.bilibili.bplus.following.home.ui.FollowingHomeFragment")
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Excluded,
            BiliFeedMatcher.classify("com.bilibili.bplus.followinglist.page.DynamicHomeTabFragment")
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Excluded,
            BiliFeedMatcher.classify("com.bilibili.search2.BiliMainSearchFragment")
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Excluded,
            BiliFeedMatcher.classify("com.bilibili.ship.theseus.detail.UnitedBizDetailsFragment")
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Excluded,
            BiliFeedMatcher.classify("com.bilibili.app.comm.mine.MineFragment")
        )
        assertEquals(
            BiliFeedMatcher.MatchResult.Excluded,
            BiliFeedMatcher.classify("com.bilibili.im.communication.HomeCommunicationFragment")
        )
    }

    @Test
    fun bottomBarMatcherClassifiesReal921TabsAndProtectsHomeAndMine() {
        assertTrue(BiliBottomBarMatcher.isBottomBarHost("com.bilibili.lib.homepage.widget.TabHost"))
        assertFalse(BiliBottomBarMatcher.isBottomBarHost("android.widget.LinearLayout"))

        // 5 real tabs on Bilibili v9.21.0 (note: only Publish tab has hasVisiblePublishIcon=true or TabHost$h.r=true)
        assertEquals(
            BottomTabKind.HOME,
            BiliBottomBarMatcher.classifyTab("home", "首页", "首页", hasVisiblePublishIcon = false)
        )
        assertEquals(
            BottomTabKind.DYNAMIC,
            BiliBottomBarMatcher.classifyTab("dynamic", "关注", "关注", hasVisiblePublishIcon = false)
        )
        assertEquals(
            BottomTabKind.DYNAMIC,
            BiliBottomBarMatcher.classifyTab(null, "动态", "动态", hasVisiblePublishIcon = false)
        )
        assertEquals(
            BottomTabKind.PUBLISH,
            BiliBottomBarMatcher.classifyTab(null, "发布内容", null, hasVisiblePublishIcon = true)
        )
        assertEquals(
            BottomTabKind.MALL,
            BiliBottomBarMatcher.classifyTab(null, "会员购", "会员购", hasVisiblePublishIcon = false)
        )
        assertEquals(
            BottomTabKind.MINE,
            BiliBottomBarMatcher.classifyTab("mine", "我的", "我的", hasVisiblePublishIcon = false)
        )

        // TabHost$h DEX fields: r=true, k=URI (critical when View is GONE and restoring hidden tabs!)
        assertEquals(
            BottomTabKind.PUBLISH,
            BiliBottomBarMatcher.classifyTab(null, null, null, hasVisiblePublishIcon = false, isPublishModelFlag = true)
        )
        assertEquals(
            BottomTabKind.PUBLISH,
            BiliBottomBarMatcher.classifyTab(
                tabId = null, contentDesc = null, labelText = null,
                tabUri = "bilibili://uper/center_plus?relation_from=center_plus&tab_index=2"
            )
        )
        assertEquals(
            BottomTabKind.HOME,
            BiliBottomBarMatcher.classifyTab(null, null, null, tabUri = "bilibili://main/home")
        )
        assertEquals(
            BottomTabKind.DYNAMIC,
            BiliBottomBarMatcher.classifyTab(null, null, null, tabUri = "bilibili://following/home")
        )
        assertEquals(
            BottomTabKind.MALL,
            BiliBottomBarMatcher.classifyTab(null, null, null, tabUri = "bilibili://mall/home")
        )
        assertEquals(
            BottomTabKind.MINE,
            BiliBottomBarMatcher.classifyTab(null, null, null, tabUri = "bilibili://user_center/mine")
        )
        assertEquals(
            BottomTabKind.OTHER,
            BiliBottomBarMatcher.classifyTab(null, "", "  ", hasVisiblePublishIcon = false, tabUri = null, isPublishModelFlag = false)
        )

        // Verify toggle behavior and strict protection of Home & Mine
        val allHiddenCfg = defaultConfig.copy(
            hideMallTab = true,
            hidePublishButton = true,
            hideDynamicTab = true
        )
        assertTrue(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.MALL, allHiddenCfg))
        assertTrue(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.PUBLISH, allHiddenCfg))
        assertTrue(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.DYNAMIC, allHiddenCfg))
        assertFalse(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.HOME, allHiddenCfg))
        assertFalse(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.MINE, allHiddenCfg))
        assertFalse(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.OTHER, allHiddenCfg))

        // Master switch off restores all bottom tabs
        val pausedCfg = allHiddenCfg.copy(masterEnabled = false)
        assertFalse(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.MALL, pausedCfg))
        assertFalse(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.PUBLISH, pausedCfg))
        assertFalse(BiliBottomBarMatcher.shouldHideTab(BottomTabKind.DYNAMIC, pausedCfg))
    }

    @Test
    fun searchHintPolicyGuardsHomeAndMainSearchAndRespectsMasterToggle() {
        assertTrue(BiliSearchHintPolicy.shouldHideSearchHint(defaultConfig))
        assertFalse(BiliSearchHintPolicy.shouldHideSearchHint(defaultConfig.copy(hideSearchHint = false)))
        assertFalse(BiliSearchHintPolicy.shouldHideSearchHint(defaultConfig.copy(masterEnabled = false)))

        assertTrue(BiliSearchHintPolicy.isNeutralPlaceholder(""))
        assertTrue(BiliSearchHintPolicy.isNeutralPlaceholder("搜索"))
        assertTrue(BiliSearchHintPolicy.isNeutralPlaceholder("Search"))
        assertFalse(BiliSearchHintPolicy.isNeutralPlaceholder("花落桑u 19小时前更新"))
        assertFalse(BiliSearchHintPolicy.isNeutralPlaceholder("热门搜索推荐词"))

        assertTrue(BiliSearchHintPolicy.isHomeSearchTextWidget("tv.danmaku.bili.widget.SwitchTextView", "search_text"))
        assertTrue(BiliSearchHintPolicy.isHomeSearchTextWidget("com.bilibili.pegasus.widget.TintSwitchTextView", null))
        assertTrue(BiliSearchHintPolicy.isHomeSearchTextWidget("android.widget.TextView", "search_text"))
        assertFalse(BiliSearchHintPolicy.isHomeSearchTextWidget("android.widget.TextView", "tab_text"))

        assertTrue(
            BiliSearchHintPolicy.isMainSearchHintTarget(
                "com.bilibili.search2.ogv.OgvSearchView",
                "com.bilibili.search2.BiliMainSearchActivity"
            )
        )
        assertFalse(
            BiliSearchHintPolicy.isMainSearchHintTarget(
                "com.bilibili.app.comm.list.widget.search.TintSearchView",
                "com.bilibili.app.comm.favorite.FavoriteActivity"
            )
        )
    }

    @Test
    fun configSanitizationClampsOutOfRangeValues() {
        val dirty = ModuleConfig(
            defaultSessionMinutes = 999,
            maxSessionMinutes = 3,
            cooldownMinutes = -50,
            dailyMaxMinutes = 2,
            dailyMaxSessions = 0,
            dayResetHour = 99,
            curfewStartMinute = -5,
            curfewEndMinute = 9999,
            customQuote = "   "
        ).sanitized()
        assertEquals(5, dirty.maxSessionMinutes)
        assertEquals(5, dirty.defaultSessionMinutes)
        assertEquals(0, dirty.cooldownMinutes)
        assertEquals(5, dirty.dailyMaxMinutes)
        assertEquals(1, dirty.dailyMaxSessions)
        assertEquals(23, dirty.dayResetHour)
        assertEquals(0, dirty.curfewStartMinute)
        assertEquals(1439, dirty.curfewEndMinute)
        assertEquals(ModuleConfig.DEFAULT_QUOTE, dirty.customQuote)
    }

    @Test
    fun bilingualStringsFormatProperlyAndContainNoMiddleDots() {
        val zh = AppStrings.of(AppLanguage.ZH)
        val en = AppStrings.of(AppLanguage.EN)
        assertFalse(AppLanguage.SYSTEM.resolveIsEnglish(Locale.SIMPLIFIED_CHINESE))
        assertTrue(AppLanguage.SYSTEM.resolveIsEnglish(Locale.US))
        assertEquals("2 小时", zh.formatDuration(120))
        assertEquals("2h", en.formatDuration(120))
        assertEquals("What did you open Bilibili to search for?", en.resolveQuote(ModuleConfig.DEFAULT_QUOTE))

        // Exhaustively inspect every String / List<String> field on AppStrings.ZH and AppStrings.EN
        val badChars = listOf('\u00B7', '\u2022', '\u30FB', '\u2027')
        for (bundle in listOf(zh, en)) {
            for (field in AppStrings::class.java.declaredFields) {
                field.isAccessible = true
                when (val v = field.get(bundle)) {
                    is String -> {
                        for (bad in badChars) {
                            assertFalse("Forbidden dot in ${field.name}: $v", v.contains(bad))
                        }
                    }
                    is List<*> -> {
                        for (item in v) {
                            if (item is String) {
                                for (bad in badChars) {
                                    assertFalse("Forbidden dot in ${field.name}: $item", item.contains(bad))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
