package io.github.bilihomehider.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bilihomehider.core.i18n.AppStrings
import io.github.bilihomehider.core.logic.TimeFormatter
import io.github.bilihomehider.core.model.BlockReason
import io.github.bilihomehider.core.model.GateDecision
import io.github.bilihomehider.core.model.ModuleConfig

/**
 * 与哔哩哔哩宿主进程内 BiliOverlayRenderer 1:1 对应的 Compose 实时视觉预览组件：
 * - 自动匹配浅色极简纸白（#FFFFFF + 低饱和 B 站粉 #D95B7F）与深色 AMOLED 纯黑（#000000 + #EC7FA0）；
 * - 实时联动底栏精简开关（会员购 / + 发布 / 动态），并供 Compose Preview 直接渲染走查。
 */
@Composable
fun OverlayMockCard(
    config: ModuleConfig,
    decision: GateDecision.Block,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    darkModePreview: Boolean = isSystemInDarkTheme()
) {
    val s = AppStrings.of(config.language)
    val isDark = !config.adaptiveOverlayTheme || darkModePreview

    val bg = if (isDark) Color(0xFF000000) else Color(0xFFFFFFFF)
    val cardBorder = if (isDark) Color(0x1FFFFFFF) else Color(0x18000000)
    val navBg = if (isDark) Color(0xFF0A0A0A) else Color(0xFFFAFAFA)
    val searchBg = if (isDark) Color(0xFF181A1F) else Color(0xFFF3F4F6)
    val searchFg = if (isDark) Color(0xFF8A92A0) else Color(0xFF7D8592)
    val topTabsColor = if (isDark) Color(0x99FFFFFF) else Color(0xFF757C87)
    val titleColor = if (isDark) Color(0xFFF1F4F8) else Color(0xFF1A1D24)
    val quoteColor = if (isDark) Color(0xFF9AA3B0) else Color(0xFF5C6470)
    val statsBg = if (isDark) Color(0x14FFFFFF) else Color(0xFFF4F5F7)
    val statsFg = if (isDark) Color(0xFF8A95A5) else Color(0xFF616A77)
    val captionColor = if (isDark) Color(0xFF6D7785) else Color(0xFF7D8592)
    val footerColor = if (isDark) Color(0xFF545D6A) else Color(0xFF9AA1AD)
    val navActive = if (isDark) Color(0xFFF299B4) else Color(0xFFD95B7F)
    val navInactive = if (isDark) Color(0x99FFFFFF) else Color(0xFF6E7682)
    val navPlusBg = if (isDark) Color(0xFFEC7FA0) else Color(0xFFD95B7F)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(bg)
            .border(1.dp, cardBorder, RoundedCornerShape(24.dp))
    ) {
        // 模拟 B 站顶部搜索栏 + 频道 Tab（均完整保留不被遮挡）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = searchBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (config.hideSearchHint) s.searchBarPlaceholder else s.mockSearchHint,
                    color = searchFg,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Text(
                text = s.mockTopTabs,
                color = topTabsColor,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }

        // 中央遮罩主体
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 16.dp else 22.dp, vertical = if (compact) 18.dp else 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val (badgeText, badgeBg, badgeFg, badgeStroke) = when (decision.reason) {
                    BlockReason.READY_TO_BROWSE -> if (isDark) {
                        Quad(s.badgeFocus, Color(0xFF2B151D), Color(0xFFF299B4), Color(0x44F299B4))
                    } else {
                        Quad(s.badgeFocus, Color(0xFFFFF1F5), Color(0xFFC84C71), Color(0x2EC84C71))
                    }
                    BlockReason.TIMER_DISABLED -> if (isDark) {
                        Quad(s.badgeHardcore, Color(0xFF1D2228), Color(0xFFB0BEC5), Color(0x2AFFFFFF))
                    } else {
                        Quad(s.badgeHardcore, Color(0xFFF1F3F5), Color(0xFF555E6B), Color(0x1F000000))
                    }
                    BlockReason.COOLDOWN -> if (isDark) {
                        Quad(s.badgeCooldown, Color(0xFF2E2314), Color(0xFFFFCC80), Color(0x44FFCC80))
                    } else {
                        Quad(s.badgeCooldown, Color(0xFFFFF5E6), Color(0xFFB86B00), Color(0x33B86B00))
                    }
                    BlockReason.CURFEW -> if (isDark) {
                        Quad(s.badgeCurfew, Color(0xFF281D30), Color(0xFFCE93D8), Color(0x44CE93D8))
                    } else {
                        Quad(s.badgeCurfew, Color(0xFFF5EEFA), Color(0xFF7B3FA0), Color(0x337B3FA0))
                    }
                    BlockReason.DAILY_MINUTES_EXCEEDED, BlockReason.DAILY_SESSIONS_EXCEEDED -> if (isDark) {
                        Quad(s.badgeQuotaFull, Color(0xFF2F1B1F), Color(0xFFF09CAA), Color(0x44F09CAA))
                    } else {
                        Quad(s.badgeQuotaFull, Color(0xFFFDF0F3), Color(0xFFB93B5C), Color(0x33B93B5C))
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeBg,
                    border = BorderStroke(1.dp, badgeStroke)
                ) {
                    Text(
                        text = badgeText,
                        color = badgeFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = s.overlayTitle,
                    color = titleColor,
                    fontSize = if (compact) 17.sp else 20.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )

                if (config.showHint) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = s.resolveQuote(config.customQuote),
                        color = quoteColor,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }

                if (config.showQuotaOnOverlay) {
                    val caption = buildList {
                        if (decision.interceptedToday > 0) add(s.overlayStatIntercepted(decision.interceptedToday))
                        if (config.dailyLimitEnabled) {
                            add(s.overlayStatBrowsedOf(decision.dailyUsedMinutes, decision.dailyMaxMinutes))
                        } else if (decision.dailyUsedMinutes > 0) {
                            add(s.overlayStatBrowsed(decision.dailyUsedMinutes))
                        }
                    }.joinToString("  |  ")
                    if (caption.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = statsBg
                        ) {
                            Text(
                                text = caption,
                                color = statsFg,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (config.timerEnabled) {
                    Spacer(Modifier.height(18.dp))
                    val (pillText, pillBg, pillFg, pillStroke, subText) = when (decision.reason) {
                        BlockReason.READY_TO_BROWSE -> {
                            val cd = s.formatDuration(config.cooldownMinutes)
                            val cap = if (config.cooldownMinutes > 0) {
                                s.overlayBrowseCaptionWithCooldown(config.defaultSessionMinutes, cd)
                            } else {
                                s.overlayBrowseCaptionNoCooldown(config.defaultSessionMinutes)
                            }
                            if (isDark) {
                                Penta(s.overlayBrowseButton, Color(0xFFEC7FA0), Color(0xFF330A18), Color.Transparent, cap)
                            } else {
                                Penta(s.overlayBrowseButton, Color(0xFFD95B7F), Color.White, Color.Transparent, cap)
                            }
                        }
                        BlockReason.COOLDOWN -> if (isDark) {
                            Penta(
                                s.overlayCooldownButton(TimeFormatter.formatCountdown(decision.cooldownRemainingMs)),
                                Color(0xFF191D24), Color(0xFFC2C9D2), Color(0x30FFFFFF),
                                s.overlayCooldownCaption
                            )
                        } else {
                            Penta(
                                s.overlayCooldownButton(TimeFormatter.formatCountdown(decision.cooldownRemainingMs)),
                                Color(0xFFF4F5F7), Color(0xFF555E6B), Color(0x1A000000),
                                s.overlayCooldownCaption
                            )
                        }
                        BlockReason.CURFEW -> if (isDark) {
                            Penta(
                                s.overlayCurfewButton(decision.curfewWindowText ?: ""),
                                Color(0xFF1D1924), Color(0xFFC5B4CC), Color(0x30CE93D8),
                                s.overlayCurfewCaption
                            )
                        } else {
                            Penta(
                                s.overlayCurfewButton(decision.curfewWindowText ?: ""),
                                Color(0xFFF6F1FA), Color(0xFF6D3A8C), Color(0x267B3FA0),
                                s.overlayCurfewCaption
                            )
                        }
                        BlockReason.DAILY_MINUTES_EXCEEDED -> if (isDark) {
                            Penta(
                                s.overlayDailyMinButton,
                                Color(0xFF24191D), Color(0xFFDAB0BA), Color(0x30F09CAA),
                                s.overlayDailyMinCaption(TimeFormatter.formatClockMinute(config.dayResetHour * 60))
                            )
                        } else {
                            Penta(
                                s.overlayDailyMinButton,
                                Color(0xFFFDF0F3), Color(0xFFA53654), Color(0x26B93B5C),
                                s.overlayDailyMinCaption(TimeFormatter.formatClockMinute(config.dayResetHour * 60))
                            )
                        }
                        BlockReason.DAILY_SESSIONS_EXCEEDED -> if (isDark) {
                            Penta(
                                s.overlayDailySessButton,
                                Color(0xFF24191D), Color(0xFFDAB0BA), Color(0x30F09CAA),
                                s.overlayDailySessCaption(decision.dailySessionsUsed, decision.dailyMaxSessions)
                            )
                        } else {
                            Penta(
                                s.overlayDailySessButton,
                                Color(0xFFFDF0F3), Color(0xFFA53654), Color(0x26B93B5C),
                                s.overlayDailySessCaption(decision.dailySessionsUsed, decision.dailyMaxSessions)
                            )
                        }
                        BlockReason.TIMER_DISABLED -> Penta("", Color.Transparent, Color.Transparent, Color.Transparent, "")
                    }
                    if (pillText.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = pillBg,
                            border = if (pillStroke != Color.Transparent) BorderStroke(1.dp, pillStroke) else null,
                            modifier = Modifier.widthIn(min = 168.dp)
                        ) {
                            Text(
                                text = pillText,
                                color = pillFg,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 11.dp)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = subText,
                            color = captionColor,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                if (config.showHint) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = s.overlayFooterHint,
                        color = footerColor,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        // 模拟 B 站底部导航栏（实时联动隐藏动态 / 发布 + / 会员购开关，永远保留首页与我的）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(navBg)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.mockNavHome, color = navActive, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            if (!config.hideDynamicTab) {
                Text(s.mockNavDynamic, color = navInactive, fontSize = 11.sp)
            }
            if (!config.hidePublishButton) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = navPlusBg
                ) {
                    Text(
                        text = "+",
                        color = if (isDark) Color(0xFF330A18) else Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 1.dp)
                    )
                }
            }
            if (!config.hideMallTab) {
                Text(s.mockNavMall, color = navInactive, fontSize = 11.sp)
            }
            Text(s.mockNavMine, color = navInactive, fontSize = 11.sp)
        }
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
private data class Penta<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
