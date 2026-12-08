--[[
cute.lua  「可爱兔 CuteRabbit」主题的配色定义脚本（自 creamy.lua 改造）
=================================================================
1、本文件产出两套配色 scheme：浅色的 cute 与深色的 dark（「可爱兔·暗」）；
   浅色 scheme 用 dark_scheme 指向深色一套，跟随系统深色/浅色自动切换。
2、build(palette) 用一份参数表拼出 125 个色键：先把调色板色名暴露到
   scheme 顶层（供 key_style*.lua 用字符串名字查表），再映射 Trime/Lyra
   全部 UI 组件标准字段（候选栏、按键、气泡、T9、剪贴板等）；
   26 个字母键 zmu_a ~ zmu_z 也在这里按键帽白给出，布局文件不用改。
3、颜色格式 "0xRRGGBB"（字符串），引擎自动补 0xFF；"0x00" = 完全透明。
4、功能键（Shift / 退格 / 数字 / 回车 / 空格）的底色由 key_style*.lua
   换成 backgrounds/cr/*.png 键帽图、文字层置透明，这里的键面色值只用于
   未换图的按键与候选栏、气泡等区域。
5、配套：lib/cr/palettes.lua 只做转发，themes/CuteRabbit.lua 用 CP.cute。
]]

local M = {}

---@param p table 单个配色的原始调色板
---@return table 完整 scheme
local function build(p)
  -- 调色板：只放原始十六进制 RGB，不带 Alpha
  local c = {
    -- 彩色（功能键、强调色）
    mint = p.mint,        -- 薄荷/灰绿
    forest = p.forest,    -- 墨绿（大小写键、退格键底色）
    coral = p.coral,      -- 砖红（回车键底色）
    apricot = p.apricot,  -- 杏橙（数字/符号切换键底色）
    sand = p.sand,        -- 按下高亮辅助色
    blossom = p.blossom,  -- 候选高亮辅助色
    butter = p.butter,    -- on 状态辅助色

    -- 文字灰阶
    ink = p.ink,              -- 主文字
    ink_soft = p.ink_soft,    -- 次要文字
    ink_faint = p.ink_faint,  -- 上档符号 / 注释

    -- 中性色阶
    cream0 = p.key_face,     -- 字母键 / 空格键底色
    cream1 = p.number_face,  -- 数字行底色
    cream2 = p.func_face,    -- 标点/切换等功能键底色
    cream3 = p.board,        -- 键盘底板底色
    cream4 = p.root,         -- 输入法最底层背景
    cream5 = p.line,         -- 边框/分隔线
    shadow = p.shadow,       -- 按键阴影色

    none = "0x00"            -- 完全透明
  }

  local scheme = {
    -- 明暗联动：跟随系统深色/浅色自动切到同一套配色的深色版
    light_scheme = p.light_name,
    dark_scheme = p.dark_name,

    -- ===== 调色板色名全部暴露到顶层，key_style*.lua 按名字查表 =====
    mint = c.mint,
    forest = c.forest,
    coral = c.coral,
    apricot = c.apricot,
    sand = c.sand,
    blossom = c.blossom,
    butter = c.butter,
    ink = c.ink,
    ink_soft = c.ink_soft,
    ink_faint = c.ink_faint,
    cream0 = c.cream0,
    cream1 = c.cream1,
    cream2 = c.cream2,
    cream3 = c.cream3,
    cream4 = c.cream4,
    cream5 = c.cream5,
    shadow = c.shadow,
    none = c.none,

    -- ===== 按键样式专用色键（key_style*.lua 各取各的，互不干扰）=====
    shift_key = p.func_face,          -- 大小写键底色：浅灰键面
    shift_key_text = p.forest,        -- 大小写键图标：墨绿
    backspace_key = p.forest,         -- 退格键底色：墨绿
    backspace_key_text = "0xFFFFFF",  -- 退格键图标：纯白
    symbol_key = p.apricot,           -- 数字/符号切换键底色：杏橙
    symbol_key_text = "0xFFFFFF",     -- 数字/符号切换键图标：纯白
    enter_key_text = "0xFFFFFF",      -- 回车键图标：纯白

    -- ===== 字母行 / 数字行 / 功能键底色（key_style*.lua 按行取用）=====
    yipai = p.key_face,      -- 一排（q-p）
    erpai = p.key_face,      -- 二排（a-l）
    sanpai = p.key_face,     -- 三排（z-m）
    sipai = p.key_face,      -- 四排
    shuzi = p.number_face,   -- 数字排
    dipai = p.func_face,     -- 标点 / 切换等功能键
    gongneng = p.func_face,  -- 通用功能键兜底
    space = p.key_face,      -- 空格键
    enter = p.coral,         -- 回车键
    gaoliang = p.sand,       -- 按键按下高亮
    biankuang = p.line,      -- 字母键边框
    gnbiankuang = p.line,    -- 功能键边框

    -- ===== 26 个字母键常态底色：统一键帽白，仅做 ±2 的极轻微差别 =====
    zmu_a = p.letter_a, zmu_b = p.letter_b, zmu_c = p.letter_c,
    zmu_d = p.letter_d, zmu_e = p.letter_e, zmu_f = p.letter_f,
    zmu_g = p.letter_g, zmu_h = p.letter_h, zmu_i = p.letter_i,
    zmu_j = p.letter_j, zmu_k = p.letter_k, zmu_l = p.letter_l,
    zmu_m = p.letter_m, zmu_n = p.letter_n, zmu_o = p.letter_o,
    zmu_p = p.letter_p, zmu_q = p.letter_q, zmu_r = p.letter_r,
    zmu_s = p.letter_s, zmu_t = p.letter_t, zmu_u = p.letter_u,
    zmu_v = p.letter_v, zmu_w = p.letter_w, zmu_x = p.letter_x,
    zmu_y = p.letter_y, zmu_z = p.letter_z,

    -- ===== 基础全局 UI =====
    back_color = p.key_face,
    text_color = p.ink,
    border_color = p.line,

    -- ===== 候选栏 =====
    candidate_text_color = p.ink,
    candidate_background = p.key_face,
    comment_text_color = p.ink_faint,
    hilited_candidate_text_color = p.forest,
    hilited_candidate_back_color = c.none,
    hilited_candidate_button_color = c.none,
    hilited_comment_text_color = p.forest,
    hilited_label_color = p.forest,
    hilited_text_color = p.forest,
    hilited_back_color = p.key_face,
    label_color = p.ink_faint,
    candidate_border_color = p.line,
    candidate_separator_color = p.line,

    -- ===== 预编辑区 =====
    text_back_color = p.key_face,

    -- ===== 按键系统标准颜色 =====
    key_back_color = p.key_face,
    key_border_color = p.line,
    key_text_color = p.ink,
    key_symbol_color = p.ink_faint,

    hilited_key_back_color = p.sand,
    hilited_key_text_color = p.ink,
    hilited_key_symbol_color = p.ink_faint,

    off_key_back_color = p.func_face,
    off_key_text_color = p.ink,
    off_key_symbol_color = p.ink_faint,

    on_key_back_color = p.func_face,
    on_key_text_color = p.forest,
    on_key_symbol_color = p.forest,

    hilited_off_key_back_color = p.sand,
    hilited_off_key_text_color = p.ink,
    hilited_off_key_symbol_color = p.ink,

    hilited_on_key_back_color = p.sand,
    hilited_on_key_text_color = p.forest,
    hilited_on_key_symbol_color = p.forest,

    -- ===== 长按弹出气泡 =====
    popup_back_color = p.key_face,
    popup_text_color = p.ink,
    hilited_popup_back_color = p.blossom,
    hilited_popup_text_color = p.ink,

    -- ===== 键盘底板 / 液态键盘 =====
    keyboard_back_color = p.board,
    keyboard_background = p.board,
    liquid_keyboard_background = p.board,
    shadow_color = p.shadow,
    root_background = p.root,

    -- ===== 长文本（剪贴板大段文本）=====
    long_text_color = p.ink,
    long_text_back_color = p.key_face,

    -- ===== T9 九宫模式侧边栏 =====
    t9_side_back_color = p.func_face,
    t9_side_hilited_back_color = p.key_face,
    t9_side_text_color = p.ink,
    t9_side_border_color = p.line,
    t9_side_spacing_color = p.line,

    -- ===== 剪贴板窗口 =====
    clipboard_category_back_color = p.key_face,
    clipboard_category_selected_back_color = p.func_face,
    clipboard_category_selected_text_color = p.ink,
    clipboard_entry_back_color = p.key_face,
    clipboard_checkbox_color = p.func_face,
    hilited_clipboard_entry_back_color = p.func_face,

    -- ===== 自定义扩展字段（ST.func 使用）=====
    fix_key_text_color = p.ink,
    fix_key_symbol_color = p.ink_faint,

    -- ===== 中英切换键：图里自带「中/英」时把文字层置透明 =====
    cr_switch_text_color = p.switch_text or p.ink
  }

  return scheme
end

-- 可爱兔：浅紫底板 + 白色键帽 + 藏青文字
local cute = build {
  mint = "0xA9B6E8",
  forest = "0x232A6B",
  coral = "0xF08FA4",
  apricot = "0xFFD84D",
  sand = "0xEDEAFC",
  blossom = "0xF9B8C4",
  butter = "0xFFE9A8",
  ink = "0x232A6B",
  ink_soft = "0x5A5F94",
  ink_faint = "0x9AA0C8",
  key_face = "0xFBFAFF",
  number_face = "0xFFFFFF",
  func_face = "0xFFFFFF",
  board = "0xE9E6FB",
  root = "0xF4F2FE",
  line = "0x00",
  shadow = "0xD8D2F5",
  light_name = "可爱兔",
  dark_name = "可爱兔·暗",
  letter_a = "0xFBFAFF", letter_b = "0xFBFAFF", letter_c = "0xFBFAFF", letter_d = "0xFBFAFF", letter_e = "0xFBFAFF", letter_f = "0xFBFAFF", letter_g = "0xFBFAFF", letter_h = "0xFBFAFF", letter_i = "0xFBFAFF", letter_j = "0xFBFAFF", letter_k = "0xFBFAFF", letter_l = "0xFBFAFF", letter_m = "0xFBFAFF", letter_n = "0xFBFAFF", letter_o = "0xFBFAFF", letter_p = "0xFBFAFF", letter_q = "0xFBFAFF", letter_r = "0xFBFAFF", letter_s = "0xFBFAFF", letter_t = "0xFBFAFF", letter_u = "0xFBFAFF", letter_v = "0xFBFAFF", letter_w = "0xFBFAFF", letter_x = "0xFBFAFF", letter_y = "0xFBFAFF", letter_z = "0xFBFAFF"
}

M.cute = cute

-- 可爱兔·暗：深灰键帽 + 深色底板 + 白字，跟随系统深色模式自动切换。
-- 键帽图会自动改用 backgrounds/cr/*_dark.png（ThemeResourceResolver 按
-- keyboard_background 的亮度判断），布局与字号位置完全不变。
-- switch_text = "0x00"：中英键的「中/英」画在 _dark 图里，文字层要透明。
local dark = build {
  mint = "0x6F79B8",
  forest = "0xAEB6E8",
  coral = "0xF08FA4",
  apricot = "0xFFD84D",
  sand = "0x4A4A52",
  blossom = "0x5A4650",
  butter = "0x6B5A3A",
  ink = "0xF5F4F7",
  ink_soft = "0xB9B7C2",
  ink_faint = "0x9C9AA6",
  key_face = "0x3A3A3D",
  number_face = "0x3A3A3D",
  func_face = "0x3A3A3D",
  board = "0x2B2B2E",
  root = "0x17171A",
  line = "0x00",
  shadow = "0x000000",
  switch_text = "0x00",
  light_name = "可爱兔·暗",
  dark_name = "可爱兔·暗",
  letter_a = "0x3A3A3D", letter_b = "0x3A3A3D", letter_c = "0x3A3A3D", letter_d = "0x3A3A3D", letter_e = "0x3A3A3D", letter_f = "0x3A3A3D", letter_g = "0x3A3A3D", letter_h = "0x3A3A3D", letter_i = "0x3A3A3D", letter_j = "0x3A3A3D", letter_k = "0x3A3A3D", letter_l = "0x3A3A3D", letter_m = "0x3A3A3D", letter_n = "0x3A3A3D", letter_o = "0x3A3A3D", letter_p = "0x3A3A3D", letter_q = "0x3A3A3D", letter_r = "0x3A3A3D", letter_s = "0x3A3A3D", letter_t = "0x3A3A3D", letter_u = "0x3A3A3D", letter_v = "0x3A3A3D", letter_w = "0x3A3A3D", letter_x = "0x3A3A3D", letter_y = "0x3A3A3D", letter_z = "0x3A3A3D"
}

M.dark = dark

return M
