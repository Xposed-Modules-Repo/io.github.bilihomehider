package io.github.bilihomehider.hook

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.bilihomehider.XLog
import io.github.bilihomehider.core.logic.BiliFeedMatcher
import io.github.bilihomehider.core.logic.BiliSearchHintPolicy
import java.util.Collections
import java.util.WeakHashMap

/**
 * 哔哩哔哩 v9.21.0 搜索栏联想词屏蔽守卫：
 * - 拦截首页顶部搜索栏 @id/expand_search -> tv.danmaku.bili.widget.SwitchTextView(@id/search_text) 的轮播热搜与 UP 主更新提示词；
 * - 拦截主搜索页 BiliMainSearchActivity 内 OgvSearchView#setQueryHint 的联想占位词；
 * - 绝不触碰用户主动输入与搜索结果；关闭开关或暂停总开关时免重启热恢复原始文案。
 */
class BiliSearchBarGuard {

    private val switchTextViews = Collections.newSetFromMap(WeakHashMap<TextView, Boolean>())
    private val mainSearchViews = Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    fun install(classLoader: ClassLoader) {
        installSwitchTextViewHooks(classLoader, HookAnchors.SWITCH_TEXT_VIEW_CLASS)
        installSwitchTextViewHooks(classLoader, HookAnchors.TINT_SWITCH_TEXT_VIEW_CLASS)
        installSearchViewHintHooks(classLoader)
    }

    private fun installSwitchTextViewHooks(classLoader: ClassLoader, className: String) {
        val cls = XposedHelpers.findClassIfExists(className, classLoader) ?: return
        try {
            XposedBridge.hookAllConstructors(cls, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tv = param.thisObject as? TextView ?: return
                    registerAndGuardSwitchTextView(tv)
                }
            })

            XposedBridge.hookAllMethods(cls, "onAnimationStart", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val tv = param.thisObject as? TextView ?: return
                    registerAndGuardSwitchTextView(tv)
                    if (!shouldHideNow()) return
                    capturePendingAnimText(tv)
                    replacePendingAnimText(tv, neutralPlaceholder())
                    try { tv.clearAnimation() } catch (_: Throwable) {}
                }
            })

            XposedBridge.hookAllMethods(cls, "onAnimationEnd", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val tv = param.thisObject as? TextView ?: return
                    registerAndGuardSwitchTextView(tv)
                    if (!shouldHideNow()) return
                    capturePendingAnimText(tv)
                    replacePendingAnimText(tv, neutralPlaceholder())
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val tv = param.thisObject as? TextView ?: return
                    if (!shouldHideNow()) return
                    try { tv.clearAnimation() } catch (_: Throwable) {}
                    applyToSwitchTextView(tv)
                }
            })

            XLog.i("已挂搜索栏联想词 Hook: $className")
        } catch (t: Throwable) {
            XLog.d("挂载 $className Hook 失败（已忽略）: ${t.message}")
        }
    }

    private fun installSearchViewHintHooks(classLoader: ClassLoader) {
        val searchViewCls = XposedHelpers.findClassIfExists(HookAnchors.BILI_SEARCH_VIEW_CLASS, classLoader) ?: return
        try {
            XposedBridge.hookAllMethods(searchViewCls, "setQueryHint", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val view = param.thisObject as? View ?: return
                    if (!isMainSearchTarget(view)) return
                    if (view.getTag(HookAnchors.KEY_SEARCH_UPDATING) == true) return

                    synchronized(mainSearchViews) { mainSearchViews.add(view) }
                    val incoming = param.args?.firstOrNull() as? CharSequence
                    if (incoming != null && !BiliSearchHintPolicy.isNeutralPlaceholder(incoming)) {
                        try { view.setTag(HookAnchors.KEY_ORIGINAL_SEARCH_TEXT, incoming.toString()) } catch (_: Throwable) {}
                    }
                    if (shouldHideNow() && param.args != null && param.args.isNotEmpty()) {
                        param.args[0] = neutralPlaceholder()
                    }
                }
            })
            XLog.i("已挂搜索页输入框提示 Hook: ${HookAnchors.BILI_SEARCH_VIEW_CLASS}#setQueryHint")
        } catch (t: Throwable) {
            XLog.d("挂载 SearchView#setQueryHint Hook 失败（已忽略）: ${t.message}")
        }
    }

    fun syncForActivity(activity: Activity?) {
        val act = activity ?: return
        if (act.isDestroyed || act.isFinishing) return
        val decor = try {
            act.window?.decorView as? ViewGroup
        } catch (_: Throwable) {
            null
        } ?: return

        val actName = act.javaClass.name
        if (BiliFeedMatcher.isMainHostActivityName(actName)) {
            findHomeSearchTextViews(decor, 0)
            syncTracked()
        } else if (BiliSearchHintPolicy.isMainSearchHintTarget(null, actName)) {
            findMainSearchViews(decor, 0)
            syncTracked()
        }
    }

    fun syncTracked() {
        val tvs = try {
            synchronized(switchTextViews) { switchTextViews.toList() }
        } catch (_: Throwable) {
            emptyList()
        }
        for (tv in tvs) {
            applyToSwitchTextView(tv)
        }

        val svs = try {
            synchronized(mainSearchViews) { mainSearchViews.toList() }
        } catch (_: Throwable) {
            emptyList()
        }
        for (sv in svs) {
            applyToMainSearchView(sv)
        }
    }

    private fun registerAndGuardSwitchTextView(tv: TextView) {
        synchronized(switchTextViews) { switchTextViews.add(tv) }
        attachTextWatcherIfNeeded(tv)
        applyToSwitchTextView(tv)
    }

    private fun attachTextWatcherIfNeeded(tv: TextView) {
        if (tv.getTag(HookAnchors.KEY_SEARCH_TEXT_GUARDED) == true) return
        try {
            tv.setTag(HookAnchors.KEY_SEARCH_TEXT_GUARDED, true)
            tv.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (tv.getTag(HookAnchors.KEY_SEARCH_UPDATING) == true) return
                    val incoming = s?.toString().orEmpty()
                    if (!BiliSearchHintPolicy.isNeutralPlaceholder(incoming)) {
                        try { tv.setTag(HookAnchors.KEY_ORIGINAL_SEARCH_TEXT, incoming) } catch (_: Throwable) {}
                    }
                    if (!shouldHideNow()) return
                    val placeholder = neutralPlaceholder()
                    if (incoming != placeholder) {
                        setSwitchTextSafely(tv, placeholder, clearAnim = true)
                    }
                }

                override fun afterTextChanged(s: Editable?) {}
            })
        } catch (_: Throwable) {}
    }

    private fun applyToSwitchTextView(tv: TextView) {
        try {
            val current = tv.text?.toString().orEmpty()
            if (!BiliSearchHintPolicy.isNeutralPlaceholder(current)) {
                tv.setTag(HookAnchors.KEY_ORIGINAL_SEARCH_TEXT, current)
            }
            if (shouldHideNow()) {
                val placeholder = neutralPlaceholder()
                capturePendingAnimText(tv)
                replacePendingAnimText(tv, placeholder)
                if (current != placeholder) {
                    setSwitchTextSafely(tv, placeholder, clearAnim = true)
                }
            } else {
                val original = tv.getTag(HookAnchors.KEY_ORIGINAL_SEARCH_TEXT) as? String
                if (!original.isNullOrEmpty() && BiliSearchHintPolicy.isNeutralPlaceholder(current) && current != original) {
                    setSwitchTextSafely(tv, original, clearAnim = false)
                }
            }
        } catch (_: Throwable) {}
    }

    private fun applyToMainSearchView(view: View) {
        if (!view.isAttachedToWindow) return
        try {
            val currentHint = try {
                XposedHelpers.getObjectField(view, "mQueryHint") as? CharSequence
            } catch (_: Throwable) {
                null
            }
            if (currentHint != null && !BiliSearchHintPolicy.isNeutralPlaceholder(currentHint)) {
                view.setTag(HookAnchors.KEY_ORIGINAL_SEARCH_TEXT, currentHint.toString())
            }
            val targetHint = if (shouldHideNow()) {
                neutralPlaceholder()
            } else {
                (view.getTag(HookAnchors.KEY_ORIGINAL_SEARCH_TEXT) as? String)?.takeIf { it.isNotEmpty() }
            } ?: return

            if (currentHint?.toString() != targetHint) {
                view.setTag(HookAnchors.KEY_SEARCH_UPDATING, true)
                try {
                    XposedHelpers.callMethod(view, "setQueryHint", targetHint)
                } finally {
                    view.setTag(HookAnchors.KEY_SEARCH_UPDATING, null)
                }
            }
        } catch (_: Throwable) {}
    }

    private fun setSwitchTextSafely(tv: TextView, text: String, clearAnim: Boolean) {
        if (tv.getTag(HookAnchors.KEY_SEARCH_UPDATING) == true) return
        tv.setTag(HookAnchors.KEY_SEARCH_UPDATING, true)
        try {
            if (clearAnim) {
                try { tv.clearAnimation() } catch (_: Throwable) {}
            }
            tv.text = text
        } finally {
            tv.setTag(HookAnchors.KEY_SEARCH_UPDATING, null)
        }
    }

    private fun capturePendingAnimText(tv: TextView) {
        try {
            val pending = XposedHelpers.getObjectField(tv, "a") as? CharSequence
            if (pending != null && !BiliSearchHintPolicy.isNeutralPlaceholder(pending)) {
                tv.setTag(HookAnchors.KEY_ORIGINAL_SEARCH_TEXT, pending.toString())
            }
        } catch (_: Throwable) {}
    }

    private fun replacePendingAnimText(tv: TextView, placeholder: String) {
        try {
            if (XposedHelpers.getObjectField(tv, "a") is CharSequence) {
                XposedHelpers.setObjectField(tv, "a", placeholder)
            }
        } catch (_: Throwable) {}
    }

    private fun findHomeSearchTextViews(vg: ViewGroup, depth: Int) {
        if (depth > HookAnchors.MAX_TREE_DEPTH) return
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            val idName = entryNameOf(c)
            if (c is TextView && BiliSearchHintPolicy.isHomeSearchTextWidget(c.javaClass.name, idName)) {
                registerAndGuardSwitchTextView(c)
            } else if (c is ViewGroup) {
                findHomeSearchTextViews(c, depth + 1)
            }
        }
    }

    private fun findMainSearchViews(vg: ViewGroup, depth: Int) {
        if (depth > HookAnchors.MAX_TREE_DEPTH) return
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (isMainSearchTarget(c)) {
                synchronized(mainSearchViews) { mainSearchViews.add(c) }
            }
            if (c is ViewGroup) {
                findMainSearchViews(c, depth + 1)
            }
        }
    }

    private fun isMainSearchTarget(view: View): Boolean {
        val actName = findActivity(view.context)?.javaClass?.name
        return BiliSearchHintPolicy.isMainSearchHintTarget(view.javaClass.name, actName)
    }

    private fun shouldHideNow(): Boolean =
        BiliSearchHintPolicy.shouldHideSearchHint(HostBridgeClient.config)

    private fun neutralPlaceholder(): String =
        HostBridgeClient.resolveStrings().searchBarPlaceholder

    private fun findActivity(c: Context?): Activity? {
        var ctx = c
        var guard = 0
        while (guard < 12) {
            if (ctx is Activity) return ctx
            ctx = (ctx as? ContextWrapper)?.baseContext ?: break
            guard++
        }
        return null
    }

    private fun entryNameOf(view: View): String? {
        if (view.id == View.NO_ID) return null
        return try {
            view.resources.getResourceEntryName(view.id)
        } catch (_: Throwable) {
            null
        }
    }
}
