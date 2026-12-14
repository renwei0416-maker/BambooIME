--[[
layouts.45keys.lua  LyraIME灵韵输入法 万象45键基础布局脚本
依赖文件：
1. key_style.lua：safe_require加载，S包含全套按键样式模板（number/base/mantle/crust/shift/backspace等）
2. 配色脚本 latte.lua / mocha.lua：key_style内部使用颜色名字查表，控制按键背景、文字颜色
3. preset_keys.lua：提供全部内置命令：SelectAll、Page_Up、Cut、Copy、Paste、ZiTools、Deploy、ThemeReload等
字段释义：
merge(A, key{})：继承模板A的颜色、字号、文字偏移配置，后面key{}的配置会覆盖继承来的属性
click：单击触发，输出字符 / 内置命令
double_click：双击触发动作
long_click：长按触发动作
swipe_up：按键向上滑动手势
swipe_down：按键向下滑动手势
popup = { ... }：长按弹出菜单列表，可以是字符，也可以是preset_keys定义的内置命令
label：按键主显示文字
label_symbol：按键右上角上档符号/矢量图标；align="justify" 两端分散对齐
hint：按键底部助记提示文字/图标，可通过HintSwitch手势开关显示/隐藏
spacer = true：空白占位按键，用于制造左右边距缩进
width：按键宽度，0~1，代表占键盘总宽度的比例
height：行高度，0~1，代表占键盘总高度比例
ascii_mode = false：切换到此布局默认中文输入
label_transform = "NONE"：中文模式不自动把小写字母转大写，完全由label手动控制显示
lock = false：切换App焦点，不会强制锁定本布局
ic@xxx：灵韵内置矢量图标，依赖CarlsonFont.ttf字体，缺失会显示方框□
]]

-- 安全加载按键样式模板 key_style.lua，得到S对象，包含所有预定义按键样式
local KS = safe_require("cg.keyboard_switch")
local S = safe_require("cg.key_style_4pai") -- 按键样式

-- 定义45键键盘布局对象
local keyboard = keyboard {
  name = "出彩·渐暖 45 键四排",                     -- 布局对外显示名称
  author = "Rwei",         -- 布局作者
  ascii_mode = false,                      -- 打开布局默认中文输入模式；true=默认英文
  reset_ascii_mode = true,            -- 每次进入这个键盘都强制回中文（不回退到上一次的英文状态）
  label_transform = "UPPERCASE",                -- 文字转换策略：NONE不自动大小写；uppercase强制中文模式大写字母
  lock = false,                            -- false：切换应用不锁定当前布局

  -- 仅在「四排布局」生效的高度覆盖；0 或不写=跟随主题 style.keyboard_height（255）
  keyboard_height = 260,                   -- 竖屏键盘总高（dp），影响本布局所有行
  keyboard_height_land = 165,               -- 横屏键盘总高（dp）
  horizontal_gap = 4,           -- [int] 按键水平间距，按键和按键之间横向空隙(px)
  vertical_gap = 4,             -- [int] 按键垂直间距，按键行与行之间纵向空隙(px)

  rows = { -- 键盘全部行集合，每一个row{}代表键盘一行

    -- ==========第1行：数字行 1‑0，使用S.number数字按键样式模板 ==========
    row {
      height = 0.13, -- 当前行高度占键盘总高度比例
      keys = {
        -- 1键：单击输出1；右上角justify分散对齐，空格+!；上滑输出!
        key(merge(S.number, key { click = "1", label = { { text = "1", bold = true } }, label_symbol = { { text = { " ", "!" }, align = "justify" } }, swipe_up = "!", swipe_down = "BambooTip1" })),
        -- 2键：单击输出2，上滑输出@
        key(merge(S.number, key { click = "2", label = { { text = "2", bold = true } }, label_symbol = { { text = { " ", "@" }, align = "justify" } }, swipe_up = "@", swipe_down = "BambooTip2" })),
        -- 3键：单击输出3，上滑输出#
        key(merge(S.number, key { click = "3", label = { { text = "3", bold = true } }, label_symbol = { { text = { " ", "#" }, align = "justify" } }, swipe_up = "#", swipe_down = "BambooTip3" })),
        -- 4键：单击输出4，上滑输出$
        key(merge(S.number, key { click = "4", label = { { text = "4", bold = true } }, label_symbol = { { text = { " ", "$" }, align = "justify" } }, swipe_up = "$", swipe_down = "BambooTip4" })),
        -- 5键：单击输出5，上滑输出%
        key(merge(S.number, key { click = "5", label = { { text = "5", bold = true } }, label_symbol = { { text = { " ", "%" }, align = "justify" } }, swipe_up = "%", swipe_down = "BambooTip5" })),
        -- 6键：单击输出6，上滑输出^
        key(merge(S.number, key { click = "6", label = { { text = "6", bold = true } }, label_symbol = { { text = { " ", "^" }, align = "justify" } }, swipe_up = "^", swipe_down = "BambooTip6" })),
        -- 7键：单击输出7，上滑输出&
        key(merge(S.number, key { click = "7", label = { { text = "7", bold = true } }, label_symbol = { { text = { " ", "&" }, align = "justify" } }, swipe_up = "&" })),
        -- 8键：单击输出8，上滑输出*
        key(merge(S.number, key { click = "8", label = { { text = "8", bold = true } }, label_symbol = { { text = { " ", "*" }, align = "justify" } }, swipe_up = "*" })),
        -- 9键：单击输出9，上滑输出(
        key(merge(S.number, key { click = "9", label = { { text = "9", bold = true } }, label_symbol = { { text = { " ", "(" }, align = "justify" } }, swipe_up = "(" })),
        -- 0键：单击输出0，上滑输出)
        key(merge(S.number, key { click = "0", label = { { text = "0", bold = true } }, label_symbol = { { text = { " ", ")" }, align = "justify" } }, swipe_up = ")" }))
      }
    },

    -- ==========第2行 q‑p字母行，S.base模板（最浅底色按键） ==========
    row {
      keys = {
        -- q键：单击q；右上角`；上滑输出`；长按弹出大写Q
        key(merge(S.base, key { key_back_color = "zmu_q", click = "q", label = { { text = "Q", bold = true } }, label_symbol = { { text = { " ", "`" }, align = "justify" } }, swipe_up = "`", popup = { "Q" }, key_symbol_offset_x = 3 })),
        -- w键：单击w；右上角~；上滑输出~；长按弹出W
        key(merge(S.base, key { key_back_color = "zmu_w", click = "w", label = { { text = "W", bold = true } }, label_symbol = { { text = { " ", "~" }, align = "justify" } }, swipe_up = "~", popup = { "W" }, key_symbol_offset_x = 3 })),
		-- e键：单击e；右上角+；上滑输出+；长按弹出E
        key(merge(S.base, key { key_back_color = "zmu_e", click = "e", label = { { text = "E", bold = true } }, label_symbol = { { text = { " ", "+" }, align = "justify" } }, swipe_up = "+", popup = { "E" }, key_symbol_offset_x = 3 })),
        -- t键：单击t；右上角=；上滑输出=；长按弹出T
        key(merge(S.base, key { key_back_color = "zmu_t", click = "t", label = { { text = "T", bold = true } }, label_symbol = { { text = { " ", "=" }, align = "justify" } }, swipe_up = "=", swipe_down = "BambooAiOff", popup = { "T" }, key_symbol_offset_x = 3 })),
		-- i键：单击i；右上角}；上滑输出}；长按弹出I
        key(merge(S.base, key { key_back_color = "zmu_i", click = "i", label = { { text = "I", bold = true } }, label_symbol = { { text = { " ", "}" }, align = "justify" } }, swipe_up = "}", popup = { "I" }, key_symbol_offset_x = 3 })),
		-- o键：单击o；右上角:；上滑输出:；长按弹出O
        key(merge(S.base, key { key_back_color = "zmu_o", click = "o", label = { { text = "O", bold = true } }, label_symbol = { { text = { " ", ":" }, align = "justify" } }, swipe_up = ":", popup = { "O" }, key_symbol_offset_x = 3 })),
        -- p键：单击p；右上角?；上滑输出?；长按弹出 P ? ¿
        key(merge(S.base, key { key_back_color = "zmu_p", click = "p", label = { { text = "P", bold = true } }, label_symbol = { { text = { " ", "?" }, align = "justify" } }, swipe_up = "?", popup = { "P", "?", "¿" }, key_symbol_offset_x = 3 })),
      }
    },

    -- ==========第3行 a‑l字母行，S.mantle模板（中间底色），左右spacer制造缩进 ==========
    row {
      keys = {
        -- a键：单击a；右上角全选图标ic@select‑all；长按弹出A / SelectAll（全选命令）
        key(merge(S.mantle, key { key_back_color = "zmu_a", click = "a", label = { { text = "A", bold = true } }, label_symbol = { { text = { " ", "ic@select_all" }, align = "justify" } }, popup = { "A", "SelectAll" }, key_symbol_offset_x = 3 })),
		-- s键：单击s；右上角乘号×；上滑输出×；长按弹出S
        key(merge(S.mantle, key { key_back_color = "zmu_s", click = "s", label = { { text = "S", bold = true } }, label_symbol = { { text = { " ", "×" }, align = "justify" } }, swipe_up = "×", popup = { "S" }, key_symbol_offset_x = 3 })),
		-- r键：单击r；右上角‑；上滑输出‑；长按弹出R
        key(merge(S.mantle, key { key_back_color = "zmu_r", click = "r", label = { { text = "R", bold = true } }, label_symbol = { { text = { " ", "-" }, align = "justify" } }, swipe_up = "-", popup = { "R" }, key_symbol_offset_x = 3 })),
		-- y键：单击y；右上角_；上滑输出_；长按弹出Y
        key(merge(S.mantle, key { key_back_color = "zmu_y", click = "y", label = { { text = "Y", bold = true } }, label_symbol = { { text = { " ", "_" }, align = "justify" } }, swipe_up = "_", popup = { "Y" }, key_symbol_offset_x = 3 })),
		-- u键：单击u；右上角{；上滑输出{；长按弹出U
        key(merge(S.mantle, key { key_back_color = "zmu_u", click = "u", label = { { text = "U", bold = true } }, label_symbol = { { text = { " ", "{" }, align = "justify" } }, swipe_up = "{", popup = { "U" }, key_symbol_offset_x = 3 })),
		-- k键：单击k；右上角/；上滑输出/；长按弹出K
        key(merge(S.mantle, key { key_back_color = "zmu_k", click = "k", label = { { text = "K", bold = true } }, label_symbol = { { text = { " ", "/" }, align = "justify" } }, swipe_up = "/", popup = { "K" }, key_symbol_offset_x = 3 })),
        -- l键：单击l；右上角分号;；上滑输出;；长按弹出 L · §
        key(merge(S.mantle, key { key_back_color = "zmu_l", click = "l", label = { { text = "L", bold = true } }, label_symbol = { { text = { " ", ";" }, align = "justify" } }, swipe_up = ";", popup = { "L", "·", "§" }, key_symbol_offset_x = 3 })),
      }
    },

    -- ==========第4行 q‑p字母行，S.base模板（最浅底色按键） ==========
    row {
      keys = {
		        -- d键：单击d；右上角除号÷；上滑输出÷；长按弹出D
        key(merge(S.crust, key { key_back_color = "zmu_z", click = "z", label = { { text = "Z", bold = true } }, label_symbol = { { text = { " ", "\\" }, align = "justify" } }, swipe_up = "\\", popup = { "Z" }, key_symbol_offset_x = 3 })),
        -- f键：单击f；右上角上翻页图标；长按弹出F / Page_Up（向上翻页）
        key(merge(S.crust, key { key_back_color = "zmu_d", click = "d", label = { { text = "D", bold = true } }, label_symbol = { { text = { " ", "÷" }, align = "justify" } }, swipe_up = "÷", popup = { "D", "ClearAll" }, key_symbol_offset_x = 3 })),
        -- g键：单击g；右上角应用菜单图标；长按G / WindowMenu；**下滑打开键盘编辑器 KeyboardEditor**
        key(merge(S.crust, key { key_back_color = "zmu_f", click = "f", label = { { text = "F", bold = true } }, label_symbol = { { text = { " ", "ic@page_first" }, align = "justify" } }, popup = { "F", "Page_Up" }, key_symbol_offset_x = 3 })),
        -- h键：单击h；右上角下翻页图标；长按 H / Page_Down（向下翻页）
        key(merge(S.crust, key { key_back_color = "zmu_g", click = "g", label = { { text = "G", bold = true } }, label_symbol = { { text = { " ", "ic@apps" }, align = "justify" } }, popup = { "G", "WindowMenu" }, swipe_down = "KeyboardEditor", key_symbol_offset_x = 3 })),
        -- j键：单击j；右上角双引号\"；上滑输出\"；长按弹出J
        key(merge(S.crust, key { key_back_color = "zmu_h", click = "h", label = { { text = "H", bold = true } }, label_symbol = { { text = { " ", "ic@page_last" }, align = "justify" } }, popup = { "H", "Page_Down" }, key_symbol_offset_x = 3 })),
		-- n键：单击n；右上角<；上滑输出<；长按弹出N
        key(merge(S.crust, key { key_back_color = "zmu_j", click = "j", label = { { text = "J", bold = true } }, label_symbol = { { text = { " ", "\"" }, align = "justify" } }, swipe_up = "\"", popup = { "J" }, key_symbol_offset_x = 3 })),
        -- m键：单击m；右上角>；上滑输出>；长按弹出M
        key(merge(S.crust, key { key_back_color = "zmu_m", click = "m", label = { { text = "M", bold = true } }, label_symbol = { { text = { " ", ">" }, align = "justify" } }, swipe_up = ">", popup = { "M" }, key_symbol_offset_x = 3 })),
      }
    },

    -- ==========第5行 z‑m + Shift + Backspace，S.crust最深底色模板 ==========
    row {
      keys = {
        -- Shift大小写键：宽度0.15；单击Shift；双击CapsLock大写锁定；显示caps图标；S.shift彩色功能键模板
        key(merge(S.shift, key { click = "Shift", double_click = "CapsLock", label_symbol = { { text = "ic@keyboard_caps" } } })),
		-- z键：单击z；右上角反斜杠\；上滑输出\；长按弹出Z
        key(merge(S.qijiansipai, key { key_back_color = "zmu_x", click = "x", label = { { text = "X", bold = true } }, label_symbol = { { text = { " ", "ic@content_cut" }, align = "justify" } }, popup = { "X", "Cut" }, key_symbol_offset_x = 3 })),
        -- x键：单击x；右上角剪切图标；长按 X / Cut（剪切命令）
        key(merge(S.qijiansipai, key { key_back_color = "zmu_c", click = "c", label = { { text = "C", bold = true } }, label_symbol = { { text = { " ", "ic@content_copy" }, align = "justify" } }, popup = { "C", "Copy" }, key_symbol_offset_x = 3 })),
        -- c键：单击c；右上角复制图标；长按 C / Copy（复制命令）
        key(merge(S.qijiansipai, key { key_back_color = "zmu_v", click = "v", label = { { text = "V", bold = true } }, label_symbol = { { text = { " ", "ic@content_paste" }, align = "justify" } }, popup = { "V", "Paste" }, swipe_down = "WindowClipboard", key_symbol_offset_x = 3 })),
		-- v键：单击v；右上角粘贴图标；长按 V / Paste（粘贴）；**下滑打开剪贴板窗口 WindowClipboard**
        key(merge(S.qijiansipai, key { key_back_color = "zmu_b", click = "b", label = { { text = "B", bold = true } }, label_symbol = { { text = { " ", "ic@magnify" }, align = "justify" } }, popup = { "B", "ZiTools", "BaiduSearch" }, key_symbol_offset_x = 3 })),
        -- b键：单击b；右上角放大镜查字图标；长按 B / ZiTools（梓工具查字网页）
        key(merge(S.qijiansipai, key { key_back_color = "zmu_n", click = "n", label = { { text = "N", bold = true } }, label_symbol = { { text = { " ", "<" }, align = "justify" } }, swipe_up = "<", popup = { "N" }, key_symbol_offset_x = 3 })),
        -- BackSpace退格删除键，宽度0.15，S.backspace彩色功能键模板
        key(merge(S.backspace, key { click = "BackSpace", swipe_left = "DeleteLine", swipe_right = "BambooRevert", swipe_up = "WordDelete", swipe_down = "Escape" }))
      }
    },

    -- ==========第6行：底栏，数字切换 / 标点 / 空格 /斜杠 /布局切换 /回车 ==========
    row {
      keys = {
        -- 数字布局切换键 S.symbol模板；单击切数字键盘；长按菜单：计算器、重载主题、部署配置
        key(merge(S.symbol, key { click = "BambooSymbol", swipe_up = "BambooEmoji", popup = { "BambooEmoji", "ThemeReload", "Deploy" }, has_menu = "Tab", width = 0.15 })),
-- /斜杠按键 S.slash模板；上滑输出单引号'；hint调色板图标；下滑ThemeList：打开主题列表；单引号放大1.5倍加粗
        key(merge(S.slash, key { click = "KeyboardNumber", popup = { "Calculator" }, label_symbol = { { text = "'", bold = true, scale = 1.5 } }, swipe_up = "'", hint = { { text = "ic@palette_swatch_outline" } }, swipe_down = "ThemeList" })),
        -- 逗号键 S.punct模板；主标签"，"；上滑输出[；hint提示图标；下滑 SchemeList：打开配色方案列表
        key(merge(S.punct, key { label = { { text = "，" } }, click = ",", label_symbol = { { text = "[" } }, swipe_up = "[", hint = { { text = "ic@list_box_outline" } }, swipe_down = "SchemeList", key_text_offset_y = -5 })),
        -- 空格键：宽度0.3；主标签"指尖文流"；单击空格Space；长按VoiceAssist语音输入；hint提示--；下滑LiquidEmoji打开表情面板；文字纵向偏移+1
        key(merge(S.space, key { click = "Space", long_click = "VoiceAi", swipe_down = "LiquidEmoji", width = 0.3 })),
        -- key { click = "Space", long_click = "VoiceAi", swipe_down = "LiquidEmoji", width = 0.4 },
-- 句号键 S.punct模板；主标签"。"；上滑输出]；hint灯泡图标；下滑 HideSymbols：收起符号与顶部图标；左滑 HintSwitch：提示开关
        key(merge(S.punct, key { label = { { text = "。" } }, click = ".", label_symbol = { { text = "]" } }, swipe_up = "]", hint = { { text = "ic@lightbulb_outline" } }, swipe_down = "HideSymbols", swipe_left = "HintSwitch", key_text_offset_y = -5 })),
        -- 模式切换 S.switch模板；单击ModeSwitch；长按弹出切换键盘布局：英文/18键/9键；hint网页图标；下滑IMESwitch切换Rime输入方案
        key(merge(S.switch, key { click = "KeyboardEnglish", label_symbol = { { text = "ic@keyboard_settings_outline" } }, long_click = "BambooKeyPanel", hint = { { text = "ic@web" } }, swipe_down = "IMESwitch" })),
        -- 回车键 S.enter模板；label使用enter_labels，根据上下文自动切换图标（搜索/发送/完成）；单击Enter；宽度0.15
        key(merge(S.enter, key { swipe_up = "AI", swipe_right = "ClipboardAI", click = "Enter", width = 0.15 }))
      }
    }
  }
}

return keyboard -- 输出45键布局对象，NekoCatppuccin.lua通过safe_require加载此布局