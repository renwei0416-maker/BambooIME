--[[
creamy.lua  「奶油花园」主题的配色定义脚本
=================================================================
1、本文件同时产出两套浅色配色的完整 scheme：
   ① cool —— 严格取自参考截图的像素色：键帽 #F8F8F8、底板 #D4D4D4、
      大小写键浅灰 #EBE9EA、退格墨绿 #4D6357、数字键杏橙 #E7B384、
      回车砖红 #BA4438，整体中性不偏黄（默认配色）；
   ② warm —— 首版那套「奶油白 + 莫兰迪彩」的偏黄配色，整体更暖，
      留作同主题下的第二套可切换 scheme。
2、build(palette) 用一份参数表拼出 125 个色键：先把调色板色名暴露到
   scheme 顶层（供 key_style*.lua 用字符串名字查表），再映射 Trime/Lyra
   全部 UI 组件标准字段（候选栏、按键、气泡、T9、剪贴板等）；
   26 个字母键 zmu_a ~ zmu_z 也在这里按键帽白给出（±2 微差），
   布局文件里 key_back_color = "zmu_q" 这类写法不用改。
3、颜色格式 "0xRRGGBB"（字符串），引擎自动补 0xFF；"0x00" = 完全透明。
4、两套配色的功能键（Shift / 退格 / 数字 / 回车）共用同一组色值，
   这样「功能键按键图」（backgrounds/cg/*.png，图上自带底色）在
   两套 scheme 下都不会撞色。
5、配套：palettes.lua 只做转发，themes/CreamGarden.lua 用 cg.invert
   生成各自对应的深色版。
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
    fix_key_symbol_color = p.ink_faint
  }

  return scheme
end

--[[
  cool：严格对齐参考截图的取值
  文字深灰 #2A2A2A、上档符号 #9A9A9A、键帽 #F8F8F8、数字键 #F7F7F7、
  功能浅灰键 #EBE9EA、底板 #D4D4D4、按下 #E9E9E9、阴影 #B8B8B8。
]]
local cool = build {
  mint = "0x8DA198",
  forest = "0x4D6357",
  coral = "0xBA4438",
  apricot = "0xE7B384",
  sand = "0xE9E9E9",
  blossom = "0xF0DCD8",
  butter = "0xF3E6C8",
  ink = "0x2A2A2A",
  ink_soft = "0x6E6E6E",
  ink_faint = "0x9A9A9A",
  key_face = "0xF8F8F8",
  number_face = "0xF7F7F7",
  func_face = "0xEBE9EA",
  board = "0xD4D4D4",
  root = "0xF2F2F2",
  line = "0x00",       -- 键帽无描边，靠投影分层
  shadow = "0xB8B8B8",
  light_name = "奶油花园",
  dark_name = "奶油花园·暗",
  letter_a = "0xF8F8F8", letter_b = "0xF6F6F6", letter_c = "0xF7F7F7",
  letter_d = "0xF9F9F9", letter_e = "0xF6F6F6", letter_f = "0xF7F7F7",
  letter_g = "0xF8F8F8", letter_h = "0xF6F6F6", letter_i = "0xF8F8F8",
  letter_j = "0xF7F7F7", letter_k = "0xF9F9F9", letter_l = "0xF6F6F6",
  letter_m = "0xF8F8F8", letter_n = "0xF7F7F7", letter_o = "0xF6F6F6",
  letter_p = "0xF8F8F8", letter_q = "0xF9F9F9", letter_r = "0xF7F7F7",
  letter_s = "0xF6F6F6", letter_t = "0xF8F8F8", letter_u = "0xF7F7F7",
  letter_v = "0xF6F6F6", letter_w = "0xF8F8F8", letter_x = "0xF7F7F7",
  letter_y = "0xF9F9F9", letter_z = "0xF6F6F6"
}

--[[
  warm：首版那套「奶油白 + 莫兰迪彩」，整体偏暖偏黄，留作可选配色。
  功能键四种颜色与 cool 保持一致（按键图共用），只换键帽 / 底板 / 文字。
]]
local warm = build {
  mint = "0xA8CBB4",
  forest = "0x4D6357",
  coral = "0xBA4438",
  apricot = "0xE7B384",
  sand = "0xE7DCC6",
  blossom = "0xF3D3C8",
  butter = "0xF6E7B8",
  ink = "0x3A3630",
  ink_soft = "0x6E675C",
  ink_faint = "0xA69C8B",
  key_face = "0xFDFBF6",
  number_face = "0xF7F2E8",
  func_face = "0xF1ECE2",
  board = "0xEDE8DF",
  root = "0xF7F3EC",
  line = "0x00",
  shadow = "0xCFC4B0",
  light_name = "奶油花园·暖",
  dark_name = "奶油花园·暖·暗",
  letter_a = "0xFDFBF6", letter_b = "0xFCFAF4", letter_c = "0xFDFAF5",
  letter_d = "0xFCF9F3", letter_e = "0xFDFBF5", letter_f = "0xFCFAF5",
  letter_g = "0xFEFCF7", letter_h = "0xFCF9F2", letter_i = "0xFDFBF6",
  letter_j = "0xFCFAF4", letter_k = "0xFDFAF6", letter_l = "0xFCF9F3",
  letter_m = "0xFDFBF7", letter_n = "0xFCFAF5", letter_o = "0xFDFAF4",
  letter_p = "0xFCF9F4", letter_q = "0xFEFCF7", letter_r = "0xFDFBF5",
  letter_s = "0xFCFAF4", letter_t = "0xFDFAF5", letter_u = "0xFDFBF6",
  letter_v = "0xFCFAF3", letter_w = "0xFDFBF5", letter_x = "0xFCF9F4",
  letter_y = "0xFDFAF6", letter_z = "0xFCFAF4"
}

M.cool = cool
M.warm = warm

return M
