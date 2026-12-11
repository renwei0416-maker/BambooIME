/*
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.osfans.trime.ui.common

import android.content.Context
import com.osfans.trime.data.prefs.AppearancePrefs
import androidx.annotation.ColorInt

/**
 * 设置界面的设计 token（P0 视觉重构，方案 A「石墨·雾蓝」）。
 *
 * 与 [SettingsPalette] 的区别：那是"从键盘主题派生 6 个角色"的老逻辑，
 * 仍在「外观 → 检查当前取色」里用来解释颜色来源；这里是**固定设计系统**：
 * 底色、卡片、文字、分隔线都不随主题变，只有强调色允许跟随主题
 * （`AppearancePrefs.followTheme` 打开时取主题里最像"品牌色"的那个）。
 *
 * 这样做的好处是任何主题下设置页观感一致；跟随主题时也只会换点缀色，
 * 不会出现"高饱和主题把整页弄花"的情况。
 */
data class SettingsTokens(
    /** 页面底色。 */
    @param:ColorInt val background: Int,
    /** 卡片底色。 */
    @param:ColorInt val card: Int,
    /** 主文字（墨色）。 */
    @param:ColorInt val textPrimary: Int,
    /** 次文字（说明、分组标题）。 */
    @param:ColorInt val textSecondary: Int,
    /** 强调色（少量点缀，≤5% 面积）。 */
    @param:ColorInt val accent: Int,
    /** 卡片内分隔线 / 1dp 描边。 */
    @param:ColorInt val divider: Int,
    /** 危险操作。 */
    @param:ColorInt val danger: Int,
    /** 成功 / 已完成（绿）。 */
    @param:ColorInt val success: Int,
    /** 提醒 / 有新版本可更新（琥珀）。 */
    @param:ColorInt val warning: Int,
    /** 中性 chip 底色（标签、次级按钮）。 */
    @param:ColorInt val chip: Int,
    /** 选中态胶囊底色（墨色 / 深色下反相）。 */
    @param:ColorInt val pill: Int,
    /** 选中态胶囊上的文字与图标。 */
    @param:ColorInt val onPill: Int,
    val isDark: Boolean,
    /** 强调色是否跟随键盘主题。 */
    val followTheme: Boolean,
)

/** 间距与圆角（dp）。 */
object SettingsDimens {
    const val SIDE_DP = 20f
    const val CARD_RADIUS_DP = 18f
    const val CARD_PADDING_DP = 16f
    const val ROW_MIN_HEIGHT_DP = 56f
    const val ROW_PADDING_H_DP = 16f
    const val ROW_PADDING_V_DP = 12f
    const val SECTION_GAP_DP = 22f
    const val GRID_GAP_DP = 10f
    const val ICON_SIZE_DP = 22f
    const val TAB_HEIGHT_DP = 36f
    const val TAB_RADIUS_DP = 19f
}

/** 字号（sp）。 */
object SettingsType {
    const val TITLE_SP = 28f
    const val HERO_SP = 22f
    const val LABEL_SP = 15.5f
    const val SUMMARY_SP = 12.5f
    const val CATEGORY_SP = 13f
    const val FOOTER_SP = 11f
}

/** 动效时长与位移（ms / dp）。 */
object SettingsMotion {
    const val TAB_FADE_MS = 180L
    const val TAB_SHIFT_DP = 6f
    const val PAGE_FADE_MS = 220L
    const val PAGE_SHIFT_DP = 16f
    const val SWITCH_MS = 220L
    const val STAGGER_MS = 30L
    const val SLIDER_TICK_MS = 40L
}

object SettingsTokensResolver {
    private const val LIGHT_BG = 0xFFF6F7F9.toInt()
    private const val LIGHT_CARD = 0xFFFFFFFF.toInt()
    private const val LIGHT_TEXT = 0xFF15181E.toInt()
    private const val LIGHT_SUB = 0xFF6C7482.toInt()
    private const val LIGHT_LINE = 0xFFE6E8EE.toInt()
    private const val LIGHT_CHIP = 0xFFF1F3F7.toInt()
    private const val LIGHT_PILL = 0xFF171A20.toInt()
    private const val LIGHT_ON_PILL = 0xFFFFFFFF.toInt()
    private const val LIGHT_ACCENT = 0xFF3E6F9E.toInt()
    private const val LIGHT_DANGER = 0xFFC0392B.toInt()
    private const val LIGHT_SUCCESS = 0xFF2E7D32.toInt()
    private const val LIGHT_WARNING = 0xFF9A6700.toInt()

    private const val DARK_BG = 0xFF0F1115.toInt()
    private const val DARK_CARD = 0xFF171A20.toInt()
    private const val DARK_TEXT = 0xFFEDEFF4.toInt()
    private const val DARK_SUB = 0xFF98A1AF.toInt()
    private const val DARK_LINE = 0xFF242832.toInt()
    private const val DARK_CHIP = 0xFF1E222B.toInt()
    private const val DARK_PILL = 0xFFEDEFF4.toInt()
    private const val DARK_ON_PILL = 0xFF0F1115.toInt()
    private const val DARK_ACCENT = 0xFF8FB4D8.toInt()
    private const val DARK_DANGER = 0xFFE8705F.toInt()
    private const val DARK_SUCCESS = 0xFF8FD7A0.toInt()
    private const val DARK_WARNING = 0xFFF2C879.toInt()

    /** 旧品牌色，仅保留给尚未迁移的调用方（新界面用 A 配色 accent）。 */
    const val BRAND_LIGHT = 0xFF2F4F43.toInt()
    const val BRAND_DARK = 0xFF7FB39A.toInt()

    /**
     * 跟随键盘主题时整页都用主题派生色（P10 后续「全跟随」方案 A）：
     * 底色、卡片、文字、强调色都来自 [SettingsPaletteResolver]，对比度兜底由它负责；
     * 关掉跟随则回到固定的石墨·雾蓝，保证任何主题下设置页观感一致。
     */
    fun resolve(context: Context): SettingsTokens {
        AppearancePrefs.migrateTokensOnce()
        if (AppearancePrefs.followTheme) {
            val palette = runCatching { SettingsPaletteResolver.resolve(context) }.getOrNull()
            if (palette != null) {
                return SettingsTokens(
                    background = palette.background,
                    card = palette.card,
                    textPrimary = palette.textPrimary,
                    textSecondary = palette.textSecondary,
                    accent = palette.accent,
                    divider = palette.divider,
                    danger = palette.warning,
                    success = if (palette.isDark) DARK_SUCCESS else LIGHT_SUCCESS,
                    warning = if (palette.isDark) DARK_WARNING else LIGHT_WARNING,
                    chip = blend(palette.card, palette.textPrimary, 0.06f),
                    pill = palette.textPrimary,
                    onPill = palette.background,
                    isDark = palette.isDark,
                    followTheme = true,
                )
            }
        }

        val mode = AppearancePrefs.forceMode
        val dark =
            when (mode) {
                AppearancePrefs.MODE_LIGHT -> false
                AppearancePrefs.MODE_DARK -> true
                else -> SettingsPaletteResolver.isNight(context)
            }

        return if (dark) {
            SettingsTokens(
                background = DARK_BG,
                card = DARK_CARD,
                textPrimary = DARK_TEXT,
                textSecondary = DARK_SUB,
                accent = DARK_ACCENT,
                divider = DARK_LINE,
                danger = DARK_DANGER,
                success = DARK_SUCCESS,
                warning = DARK_WARNING,
                chip = DARK_CHIP,
                pill = DARK_PILL,
                onPill = DARK_ON_PILL,
                isDark = true,
                followTheme = false,
            )
        } else {
            SettingsTokens(
                background = LIGHT_BG,
                card = LIGHT_CARD,
                textPrimary = LIGHT_TEXT,
                textSecondary = LIGHT_SUB,
                accent = LIGHT_ACCENT,
                divider = LIGHT_LINE,
                danger = LIGHT_DANGER,
                success = LIGHT_SUCCESS,
                warning = LIGHT_WARNING,
                chip = LIGHT_CHIP,
                pill = LIGHT_PILL,
                onPill = LIGHT_ON_PILL,
                isDark = false,
                followTheme = false,
            )
        }
    }

    /** 在两色之间线性插值，用来从主题色派生 chip 这类弱底色。 */
    private fun blend(base: Int, tint: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        fun mix(a: Int, b: Int) = (a + (b - a) * r).toInt().coerceIn(0, 255)
        val red = mix((base shr 16) and 0xFF, (tint shr 16) and 0xFF)
        val green = mix((base shr 8) and 0xFF, (tint shr 8) and 0xFF)
        val blue = mix(base and 0xFF, tint and 0xFF)
        return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
    }
}
