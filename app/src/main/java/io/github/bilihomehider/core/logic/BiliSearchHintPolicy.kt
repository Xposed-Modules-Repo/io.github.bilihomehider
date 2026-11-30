package io.github.bilihomehider.core.logic

import io.github.bilihomehider.core.model.ModuleConfig

/**
 * 纯 Kotlin 的哔哩哔哩搜索栏联想词屏蔽策略（可直接在 JVM 单元测试）。
 *
 * 屏蔽顶部搜索框（@id/expand_search -> SwitchTextView @id/search_text）以及主搜索页输入框
 * （BiliMainSearchActivity -> OgvSearchView#setQueryHint）中的热搜与 UP 主更新联想词，
 * 替换为极简中性占位词，100% 保留主动输入搜索与搜索结果页。
 */
object BiliSearchHintPolicy {

    fun shouldHideSearchHint(config: ModuleConfig): Boolean =
        config.masterEnabled && config.hideSearchHint

    fun isNeutralPlaceholder(text: CharSequence?): Boolean {
        val trimmed = text?.toString()?.trim().orEmpty()
        return trimmed.isEmpty() ||
            trimmed == "搜索" ||
            trimmed.equals("Search", ignoreCase = true)
    }

    fun isHomeSearchTextWidget(className: String?, idEntryName: String? = null): Boolean {
        if (idEntryName == "search_text") return true
        val cn = className ?: return false
        return cn.endsWith(".SwitchTextView") || cn.endsWith(".TintSwitchTextView")
    }

    fun isMainSearchHintTarget(viewClassName: String?, activityClassName: String?): Boolean {
        val vcn = viewClassName.orEmpty()
        val acn = activityClassName.orEmpty()
        return vcn.endsWith(".OgvSearchView") ||
            acn.endsWith(".BiliMainSearchActivity") ||
            acn.contains("search2.BiliMainSearch", ignoreCase = true)
    }
}
