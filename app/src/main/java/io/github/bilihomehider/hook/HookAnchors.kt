package io.github.bilihomehider.hook

object HookAnchors {
    val FRAGMENT_BASE_CLASSES = listOf(
        "androidx.fragment.app.Fragment"
    )

    val FRAGMENT_LIFECYCLE_METHODS = listOf(
        "onResume",
        "onViewCreated"
    )

    const val TAB_HOST_CLASS = "com.bilibili.lib.homepage.widget.TabHost"
    const val TAB_HOST_CLICK_LISTENER_CLASS = "com.bilibili.lib.homepage.widget.TabHost\$a"
    const val SWITCH_TEXT_VIEW_CLASS = "tv.danmaku.bili.widget.SwitchTextView"
    const val TINT_SWITCH_TEXT_VIEW_CLASS = "com.bilibili.pegasus.widget.TintSwitchTextView"
    const val BILI_SEARCH_VIEW_CLASS = "tv.danmaku.bili.widget.SearchView"
    const val IJK_LEGACY_PLAYER_CLASS = "tv.danmaku.ijk.media.player.IjkMediaPlayer"
    const val IJK_MODERN_PLAYER_CLASS = "com.bilibili.ijk.player.IJKMediaPlayer"
    const val ABS_LIVE_PLAYER_CLASS = "com.bilibili.bililive.blps.core.business.player.AbsLivePlayer"
    const val MULTIPLE_THEME_UTILS_CLASS = "com.bilibili.lib.ui.util.MultipleThemeUtils"
    const val GARB_MANAGER_CLASS = "com.bilibili.lib.ui.garb.GarbManager"

    const val MAX_TREE_DEPTH = 48

    // 高位安全 View.setTag key（(key ushr 24) >= 2）
    const val KEY_OVERLAY_REF = 0x5B01_0001
    const val KEY_OVERLAY_VERSION = 0x5B01_0002
    const val KEY_KEEPER = 0x5B01_0003
    const val KEY_FEED_KEY = 0x5B01_0004
    const val KEY_HIDDEN_BY_MODULE = 0x5B01_0005
    const val KEY_DISABLED_REFRESH = 0x5B01_0006
    const val KEY_BOTTOM_BAR_GUARDED = 0x5B01_0007
    const val KEY_TAB_KIND = 0x5B01_0008
    const val KEY_SEARCH_TEXT_GUARDED = 0x5B01_0009
    const val KEY_ORIGINAL_SEARCH_TEXT = 0x5B01_000A
    const val KEY_SEARCH_UPDATING = 0x5B01_000B

    const val OVERLAY_TAG = "bili_home_hider_overlay_v2"
}
