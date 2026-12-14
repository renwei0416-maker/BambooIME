--[[
AI Robot.lua —— AI Robot 机器人主题（由 Gboard.lua 派生）

与 Gboard 的差异只有三处：
  1. 按键背景图：style.background_folder = "air"，
     配色里的 img_* 指向 backgrounds/air/{letter,space,enter,symbol,backspace}.png，
     暗色自动取同名 *_dark.png；按下态用 *_pressed.png。
  2. 字母键：lib/ar/key_style*.lua 的 base/mantle/crust 模板控制字号（常规字重，不加粗）。
  3. 空格 / 回车 / 退格 / 符号键去掉布局标签（底图已烘死文字与图标）。
4. 字体：font_combo 首位 robocode-ov3vx.ttf（内置），中文回退 HarmonyOS。
布局、键位、行为、其余视觉全部沿用 Gboard。

文件组成：
  themes/AIRobot.lua             ← 本文件（主题入口）
  lib/ar/colors/gboard.lua       ← 浅色 / 深色两套配色 + img_* 图片键
  lib/ar/key_style*.lua          ← 按键样式（键帽图 + 字母 20 粗体）
  lib/ar/layouts/*.lua           ← 14 个布局（与 Gboard 完全一致）
  backgrounds/air/*.png          ← 键帽图（含 *_pressed / *_dark）
]]

-- 字体组合：顺序即回退顺序，第一个生效
local font_combo = {
  "robocode-ov3vx.ttf",            -- 主题字体：字母/数字的机甲方块字形（内置 assets/bamboo-themes/fonts）
  "HarmonyOS_Sans_SC_Regular.ttf", -- 主字体：中文 + 拉丁
  "LXGW975YuanSC.ttf",             -- 霞鹜：兜底汉字与 ␣ 等等宽符号
  "OpenMoji.ttf",                  -- emoji
  "CarlsonFont.ttf", "DejaVuSans.ttf",               -- 本主题图标的私有区字形（\u{F83B} 之类）
  "SourceHanSans.otf",             -- 思源：覆盖生僻字
  "PlangothicP1.otf",              -- 遍黑：超大字集
  "PlangothicP2.otf",              -- 遍黑：续
}

-- 配色模块：light / dark 两张表
local C = safe_require("ar.colors.gboard")

local theme = theme {
  name = "AI Robot",
  version = "1.0",
  author = "AI Robot",
  -- 说明：Theme 只认 name / version / author / style / preedit / window / toolbar /
  -- candidates_tool / preset_keys / preset_keyboards / preset_color_schemes / liquid_keyboard，
  -- 没有 description 字段，写了会被静默丢弃，所以主题简介放在文件头部注释里。

  -- ======================================================================
  -- 全局样式
  -- ======================================================================
  style = style {
    keyboard_height = 265,                  -- 竖屏键盘高度（比 Catppuccin 的 255 略高，配 7 的行距）
    keyboard_height_land = 158,             -- 横屏键盘高度
    horizontal_gap = 4,                     -- 键间横向间距（Gboard 比默认更疏）
    vertical_gap = 6,                       -- 行间纵向间距
    round_corner = 10,                      -- 按键圆角：Gboard 的大圆角
    background_folder = "air",              -- 键帽图片目录：backgrounds/air/
    key_border = 0,                         -- 不画按键描边，靠底色区分
    key_shadow_radius = 0.0,                -- 无阴影：Material 3 是纯平面
    key_shadow_direction = { "down" },      -- 半径 0 时无效果，保留以便你要阴影时改半径
    keyboard_padding = 3,                   -- 键盘左右内边距
    keyboard_padding_top = 4,               -- 顶部内边距（键盘与候选栏之间）
    keyboard_padding_bottom = 10,           -- 底部内边距（留给手势条）
    keyboard_padding_land = 40,             -- 横屏左右内边距
    keyboard_padding_land_bottom = 0,
    content_padding = 0,                    -- 面板内容上下内缩（用图片背景时才需要）

    -- 候选栏：Gboard 的候选是一行文字，选中项是浅蓝色药丸
    candidate_view_height = 34,
    candidate_padding = 4,
    candidate_spacing = 1.0,
    candidate_text_vertical_bias = 1.0,
    candidate_border = 0,
    candidate_border_round = 0,
    candidate_corner_radius = 0,
    comment_height = 0,                     -- 不占位显示注释
    comment_vertical_bias = 0.0,
    comment_position = "OVERLAY",           -- 注释叠在候选上（占 0 高度）
    candidate_label = false,                -- 候选不显示序号（Gboard 没有 12345）

    -- 按键气泡 / 长按弹窗
    popup_bottom_margin = 68,
    popup_width = 48,
    popup_height = 50,
    popup_key_height = 52,

    -- 侧栏（T9 / 14 键 / 18 键）：跟随按键圆角
    sidebar_round_corner = -1,

    -- 回车标签：全部走图标（配合 enter_label_mode = 3）
    enter_label_mode = 3,
    enter_labels = {
      go = "ic@web",
      done = "ic@keyboard_return",
      next = "ic@keyboard_return",
      pre = "ic@keyboard_return",
      search = "ic@magnify",
      send = "ic@keyboard_return",
      default = "ic@keyboard_return",
    },

    auto_caps = false,
    reset_ascii_mode_on_focus_change = false,

    -- 字体：当前版本只认 font_list + 各项字号（逐项字体数组已废弃）
    fonts = {
      font_list = font_combo,
      candidate_size = 18,
      comment_size = 9,
      key_size = 22,
      key_long_size = 15,
      label_size = 22,
      symbol_size = 8,
      hint_size = 10,
      popup_size = 18,
      sidebar_size = 19,            -- 侧栏字号（与其它主题统一）
      clipboard_size = 13,
      clipboard_category_size = 14,
      liquid_tabs_size = 14,
    },
  },

  -- ======================================================================
  -- 配色（每个 scheme 一张独立的表，不能复用同一张表两次）
  -- ======================================================================
  -- default = 深色：内置主题时用户开箱即见深色，想换亮色选「Gboard Light」。
  -- 之所以改主题而不是改全局偏好（normalModeColor），是为了只影响 Gboard 一个主题。
  preset_color_schemes = {
    scheme("AI Robot Light", C.light),
    scheme("AI Robot Dark", C.dark),
  },

  -- ======================================================================
  -- 预编辑（拼音输入中那行字母）
  -- ======================================================================
  preedit = preedit {
    horizontal_padding = 8,
    top_end_radius = 5,
    alpha = 0.8,
    foreground = {
      font_size = 16,
    },
  },

  -- ======================================================================
  -- 悬浮窗（剪贴板、编辑器等弹出面板）
  -- ======================================================================
  window = window {
    insets = { vertical = 4, horizontal = 6 },
    item_padding = { horizontal = 6 },
    min_width = 0,
    corner_radius = 12,
    border = 0,
    shadow = 8,
    alpha = 1.0,
    foreground = {
      label_font_size = 16,
      text_font_size = 18,
      comment_font_size = 12,
    },
  },

  -- ======================================================================
  -- 候选栏两侧的导航按钮
  -- ======================================================================
  candidates_tool = {
    nav_width = 41,
    background = "back_color",
    buttons = {
      { action = "Up",              foreground = { style = "ic@arrow_up_bold",   font_size = 12, padding = 2, normal = "text_color" } },
      { action = "Down",            foreground = { style = "ic@arrow_down_bold", font_size = 12, padding = 2, normal = "text_color" } },
      { action = "BackSpace",       foreground = { style = "ic@backspace_outline", font_size = 12, padding = 2, normal = "text_color" } },
      { action = "CommitScriptText", foreground = { style = "ic@keyboard_return", font_size = 12, padding = 2, normal = "text_color" } },
    },
    -- 候选长按弹窗
    popup_width = 60,
    popup_text_size = 18,
    popup_text_color = "text_color",
    popup_background_color = "back_color",
    popup = {
      { action = "CandPin",    label = "置顶" },
      { action = "CandUp", label = "上移" },
      { action = "CandDown", label = "下移" },
      { action = "CandReset", label = "重置" },
      { action = "CandDelete", label = "删除" },
    },
    -- 已置顶词条换一套弹窗
    popup_by_type = {
      pinned = {
        popup_width = 100,
        popup = {
          { action = "CandPin",    label = "取消置顶" },
          { action = "CandUp",     label = "前移该词" },
          { action = "CandDown",   label = "后移该词" },
          { action = "CandReset", label = "重置" },
          { action = "CandDelete", label = "删除该词" },
        },
      },
    },
  },

  -- ======================================================================
  -- 顶部工具栏
  -- ======================================================================
  tool_bar = toolbar {
    back_style = "ic@chevron_triple_left",
    primary_button = {
      action = "KeyboardSettings",
      background = {
        type = "circle",
        corner_radius = 10,
        highlight = "hilited_candidate_button_color",
        normal = "none",
        vertical_inset = 4,
        horizontal_inset = 0,
      },
      foreground = {
        font_size = 18,
        padding = 2,
        normal = "text_color",
        style = "ic@cogs",
      },
    },
    buttons = {
      { action = "HideKeyboard",   foreground = { font_size = 18, padding = 2, normal = "text_color", style = "ic@keyboard_close" } },
      { action = "VoiceSwitch",    foreground = { font_size = 18, padding = 2, normal = "text_color", option_styles = { "ic@microphone", "ic@stop_circle" } } },
      { action = "BambooSymbol",  foreground = { font_size = 18, padding = 2, normal = "text_color", style = "ic@symbol" } },
      { action = "WindowClipboard", foreground = { font_size = 18, padding = 2, normal = "text_color", style = "ic@clipboard_list_outline" } },
      { action = "KeyboardEditor", foreground = { font_size = 18, padding = 2, normal = "text_color", style = "ic@cursor_move" } },
      { action = "Redo",           foreground = { font_size = 18, padding = 2, normal = "text_color", style = "ic@rotate_right" } },
      { action = "Undo",           foreground = { font_size = 18, padding = 2, normal = "text_color", style = "ic@rotate_left" } },
      { action = "FloatingSwitch", foreground = { font_size = 18, padding = 2, normal = "text_color", option_styles = { "ic@dock_window", "ic@keyboard_outline" } } },
      { action = "OneHandSwitch",  foreground = { font_size = 18, padding = 2, normal = "text_color", option_styles = { "ic@keyboard_variant", "ic@keyboard_outline" } } },
    },
  },

  -- ======================================================================
  -- 预设按键：与 Catppuccin 主题共用同一份命令表
  -- ======================================================================
  preset_keys = safe_require("ar.preset_keys"),

  -- ======================================================================
  -- 键盘列表：default 是 Gboard 版 45 键，其余沿用现有布局
  -- ======================================================================
  preset_keyboards = {
    default = safe_require("ar.layouts.gboard_45keys"),                     -- Gboard 45 键
    wanxiang_26nodigit = safe_require("ar.layouts.26keys_nodigit"), -- 26 键·无数字行（面板「26 键·无数字行」按钮）
    number = safe_require("ar.layouts.number"),                             -- 数字键盘
    editor = safe_require("ar.layouts.editor"),                             -- 编辑键盘（方向键等）
    calculator = safe_require("ar.layouts.calculator"),                     -- 计算器
    settings = safe_require("ar.layouts.settings"),                         -- 设置与导航
    qijian = safe_require("ar.layouts.gboard_45keys_4pai"),                  -- Gboard 45 键四排
    wanxiang_pro = safe_require("ar.layouts.gboard_45keys"),   -- 万象拼音PRO 主键盘（普通 45 键，无韵母提示）
        wanxiang    = safe_require("ar.layouts.gboard_45keys"),    -- 万象拼音 BASE/T9 共用：与 26 键同布局
    xiaohe = safe_require("ar.layouts.gboard_45keys_flypy"),   -- 小鹤辅助码提示版（用切换键弹窗里的「鹤」进入）
    wanxiang_18key = safe_require("ar.layouts.gboard_37keys_zrm"),    -- Gboard 18 键
    wanxiang_14key = safe_require("ar.layouts.14keys"),
    wanxiang_t9 = safe_require("ar.layouts.gboard_17keys"),       -- Gboard T9 九宫
    wanxiang_english = safe_require("ar.layouts.gboard_english"),
  },

  -- ======================================================================
  -- 液态键盘（符号 / emoji / 历史 / 剪贴板等面板）
  -- ======================================================================
  liquid_keyboard = safe_require("ar.liquid_keyboard"),
}

-- ======================================================================
-- 图片键去字：空格 / 回车 / 退格 / 符号这四类键的底图里已经画好了
-- 文字或图标（「空格」「符」、回车箭头、退格 X），所以清掉布局标签，
-- 避免文字叠在底图上。其余键（字母、Shift、123、中/英……）不动。
-- ======================================================================
local function strip_baked_labels(kb)
  if type(kb) ~= "table" or type(kb.rows) ~= "table" then return end
  local baked = { Space = true, Enter = true, BackSpace = true, BambooSymbol = true }
  for _, row in ipairs(kb.rows) do
    if type(row) == "table" and type(row.keys) == "table" then
      for _, k in ipairs(row.keys) do
        if type(k) == "table" and type(k.click) == "string" and baked[k.click] then
          k.label = { { text = " " } }
      k.ascii_label = { { text = " " } }  -- 英文模式：ASCII 只认 asciiLabel
          k.label_symbol = { { text = " " } }
          k.hint = nil
        end
      end
    end
  end
end

pcall(function()
  for _, kb in pairs(theme.preset_keyboards or {}) do strip_baked_labels(kb) end
end)

-- 对比度守卫：把「文字/图标 vs 背景」太接近的组合自动拉开（图片与半透明背景跳过）
local guard = safe_require("ar.colors.contrast_guard")
for _, s in ipairs(theme.preset_color_schemes or {}) do guard.apply(s) end

return theme
