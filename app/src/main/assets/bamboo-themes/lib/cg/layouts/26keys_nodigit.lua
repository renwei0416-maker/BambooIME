--[[
layouts.26keys_nodigit.lua  LyraIME灵韵输入法 26 键·无数字行（由 45keys 派生）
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
local S = safe_require("cg.key_style_shared") -- 按键样式

-- 定义26键·无数字行键盘布局对象
local keyboard = keyboard {
  name = "26 键 · 无数字行",
  author = "Carlson24(鹤衔春雪)",         -- 布局作者
  ascii_mode = false,                      -- 打开布局默认中文输入模式；true=默认英文
  reset_ascii_mode = true,            -- 每次进入这个键盘都强制回中文（不回退到上一次的英文状态）
  label_transform = "UPPERCASE",                -- 文字转换策略：NONE不自动大小写；uppercase强制中文模式大写字母
  lock = false,                            -- false：切换应用不锁定当前布局
  keyboard_height = 215,  -- 无数字行：原高度扣除数字行（14%）
  keyboard_height_land = 129,

  rows = { -- 键盘全部行集合，每一个row{}代表键盘一行

    -- ==========第1行 q‑p字母行，S.base模板（最浅底色按键） ==========
    row {
      keys = {
        -- q：上滑 1，下滑 !，左滑 `
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_q", click = "q", label = { { text = "Q", bold = true } }, label_symbol = { { text = { "`", "1" }, align = { "left", "right" } } }, hint = { { text = "!" } }, swipe_up = "1", swipe_down = "!", swipe_left = "`", popup = { "Q" } })),
        -- w：上滑 2，下滑 @，左滑 ~
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_w", click = "w", label = { { text = "W", bold = true } }, label_symbol = { { text = { "~", "2" }, align = { "left", "right" } } }, hint = { { text = "@" } }, swipe_up = "2", swipe_down = "@", swipe_left = "~", popup = { "W" } })),
        -- e：上滑 3，下滑 #，左滑 +
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_e", click = "e", label = { { text = "E", bold = true } }, label_symbol = { { text = { "+", "3" }, align = { "left", "right" } } }, hint = { { text = "#" } }, swipe_up = "3", swipe_down = "#", swipe_left = "+", popup = { "E" } })),
        -- r：上滑 4，下滑 $，左滑 -
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_r", click = "r", label = { { text = "R", bold = true } }, label_symbol = { { text = { "-", "4" }, align = { "left", "right" } } }, hint = { { text = "$" } }, swipe_up = "4", swipe_down = "$", swipe_left = "-", popup = { "R" } })),
        -- t：上滑 5，下滑 %，左滑 =，长按弹出 T / BambooAiOff
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_t", click = "t", label = { { text = "T", bold = true } }, label_symbol = { { text = { "=", "5" }, align = { "left", "right" } } }, hint = { { text = "%" } }, swipe_up = "5", swipe_down = "%", swipe_left = "=", popup = { "T", "BambooAiOff" } })),
        -- y：上滑 6，下滑 ^，左滑 _
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_y", click = "y", label = { { text = "Y", bold = true } }, label_symbol = { { text = { "_", "6" }, align = { "left", "right" } } }, hint = { { text = "^" } }, swipe_up = "6", swipe_down = "^", swipe_left = "_", popup = { "Y" } })),
        -- u：上滑 7，下滑 &，左滑 {
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_u", click = "u", label = { { text = "U", bold = true } }, label_symbol = { { text = { "{", "7" }, align = { "left", "right" } } }, hint = { { text = "&" } }, swipe_up = "7", swipe_down = "&", swipe_left = "{", popup = { "U" } })),
        -- i：上滑 8，下滑 *，左滑 }
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_i", click = "i", label = { { text = "I", bold = true } }, label_symbol = { { text = { "}", "8" }, align = { "left", "right" } } }, hint = { { text = "*" } }, swipe_up = "8", swipe_down = "*", swipe_left = "}", popup = { "I" } })),
        -- o：上滑 9，下滑 (，左滑 :
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_o", click = "o", label = { { text = "O", bold = true } }, label_symbol = { { text = { ":", "9" }, align = { "left", "right" } } }, hint = { { text = "(" } }, swipe_up = "9", swipe_down = "(", swipe_left = ":", popup = { "O" } })),
        -- p：上滑 0，下滑 )，左滑 ?
        key(merge(S.base, key { hint_text_size = 8, key_back_color = "zmu_p", click = "p", label = { { text = "P", bold = true } }, label_symbol = { { text = { "?", "0" }, align = { "left", "right" } } }, hint = { { text = ")" } }, swipe_up = "0", swipe_down = ")", swipe_left = "?", popup = { "P", "?", "¿" } })),
      }
    },

    -- ==========第2行 a‑l字母行，S.mantle模板（中间底色），左右spacer制造缩进 ==========
    row {
      keys = {
        key { spacer = true, width = 0.05 }, -- 左侧空白占位，占总宽度5%，产生左边距
        -- a键：单击a；右上角全选图标ic@select‑all；长按弹出A / SelectAll（全选命令）
        key(merge(S.mantle, key { key_back_color = "zmu_a", click = "a", label = { { text = "A", bold = true } }, label_symbol = { { text = { " ", "ic@select_all" }, align = "justify" } }, popup = { "A", "SelectAll" } })),
        -- s键：单击s；右上角乘号×；上滑输出×；长按弹出S
        key(merge(S.mantle, key { key_back_color = "zmu_s", click = "s", label = { { text = "S", bold = true } }, label_symbol = { { text = { " ", "×" }, align = "justify" } }, swipe_up = "×", popup = { "S" } })),
        -- d键：单击d；右上角除号÷；上滑输出÷；长按弹出D
        key(merge(S.mantle, key { key_back_color = "zmu_d", click = "d", label = { { text = "D", bold = true } }, label_symbol = { { text = { " ", "÷" }, align = "justify" } }, swipe_up = "÷", popup = { "D", "ClearAll" } })),
        -- f键：单击f；右上角上翻页图标；长按弹出F / Page_Up（向上翻页）
        key(merge(S.mantle, key { key_back_color = "zmu_f", click = "f", label = { { text = "F", bold = true } }, label_symbol = { { text = { " ", "ic@page_first" }, align = "justify" } }, popup = { "F", "Page_Up" } })),
        -- g键：单击g；右上角应用菜单图标；长按G / WindowMenu；**下滑打开键盘编辑器 KeyboardEditor**
        key(merge(S.mantle, key { key_back_color = "zmu_g", click = "g", label = { { text = "G", bold = true } }, label_symbol = { { text = { " ", "ic@apps" }, align = "justify" } }, popup = { "G", "WindowMenu" }, swipe_down = "KeyboardEditor" })),
        -- h键：单击h；右上角下翻页图标；长按 H / Page_Down（向下翻页）
        key(merge(S.mantle, key { key_back_color = "zmu_h", click = "h", label = { { text = "H", bold = true } }, label_symbol = { { text = { " ", "ic@page_last" }, align = "justify" } }, popup = { "H", "Page_Down" } })),
        -- j键：单击j；右上角双引号\"；上滑输出\"；长按弹出J
        key(merge(S.mantle, key { key_back_color = "zmu_j", click = "j", label = { { text = "J", bold = true } }, label_symbol = { { text = { " ", "\"" }, align = "justify" } }, swipe_up = "\"", popup = { "J" } })),
        -- k键：单击k；右上角/；上滑输出/；长按弹出K
        key(merge(S.mantle, key { key_back_color = "zmu_k", click = "k", label = { { text = "K", bold = true } }, label_symbol = { { text = { " ", "/" }, align = "justify" } }, swipe_up = "/", popup = { "K" } })),
        -- l键：单击l；右上角分号;；上滑输出;；长按弹出 L · §
        key(merge(S.mantle, key { key_back_color = "zmu_l", click = "l", label = { { text = "L", bold = true } }, label_symbol = { { text = { " ", ";" }, align = "justify" } }, swipe_up = ";", popup = { "L", "·", "§" } })),
        key { spacer = true, width = 0.05 } -- 右侧空白占位，产生右边距
      }
    },

    -- ==========第3行 z‑m + Shift + Backspace，S.crust最深底色模板 ==========
    row {
      keys = {
        -- Shift大小写键：宽度0.15；单击Shift；双击CapsLock大写锁定；显示caps图标；S.shift彩色功能键模板
        key(merge(S.shift, key { click = "Shift", double_click = "CapsLock", width = 0.15 })),
        -- z键：单击z；右上角反斜杠\；上滑输出\；长按弹出Z
        key(merge(S.crust, key { key_back_color = "zmu_z", click = "z", label = { { text = "Z", bold = true } }, label_symbol = { { text = { " ", "\\" }, align = "justify" } }, swipe_up = "\\", popup = { "Z" } })),
        -- x键：单击x；右上角剪切图标；长按 X / Cut（剪切命令）
        key(merge(S.crust, key { key_back_color = "zmu_x", click = "x", label = { { text = "X", bold = true } }, label_symbol = { { text = { " ", "ic@content_cut" }, align = "justify" } }, popup = { "X", "Cut" } })),
        -- c键：单击c；右上角复制图标；长按 C / Copy（复制命令）
        key(merge(S.crust, key { key_back_color = "zmu_c", click = "c", label = { { text = "C", bold = true } }, label_symbol = { { text = { " ", "ic@content_copy" }, align = "justify" } }, popup = { "C", "Copy" } })),
        -- v键：单击v；右上角粘贴图标；长按 V / Paste（粘贴）；**下滑打开剪贴板窗口 WindowClipboard**
        key(merge(S.crust, key { key_back_color = "zmu_v", click = "v", label = { { text = "V", bold = true } }, label_symbol = { { text = { " ", "ic@content_paste" }, align = "justify" } }, popup = { "V", "Paste" }, swipe_down = "WindowClipboard" })),
        -- b键：单击b；右上角放大镜查字图标；长按 B / ZiTools（梓工具查字网页）
        key(merge(S.crust, key { key_back_color = "zmu_b", click = "b", label = { { text = "B", bold = true } }, label_symbol = { { text = { " ", "ic@magnify" }, align = "justify" } }, popup = { "B", "ZiTools", "BaiduSearch" } })),
        -- n键：单击n；右上角<；上滑输出<；长按弹出N
        key(merge(S.crust, key { key_back_color = "zmu_n", click = "n", label = { { text = "N", bold = true } }, label_symbol = { { text = { " ", "<" }, align = "justify" } }, swipe_up = "<", popup = { "N" } })),
        -- m键：单击m；右上角>；上滑输出>；长按弹出M
        key(merge(S.crust, key { key_back_color = "zmu_m", click = "m", label = { { text = "M", bold = true } }, label_symbol = { { text = { " ", ">" }, align = "justify" } }, swipe_up = ">", popup = { "M" } })),
        -- BackSpace退格删除键，宽度0.15，S.backspace彩色功能键模板
        key(merge(S.backspace, key { click = "BackSpace", swipe_left = "DeleteLine", swipe_right = "BambooRevert", swipe_up = "WordDelete", swipe_down = "Escape", width = 0.15 }))
      }
    },

    -- ==========第4行：底栏，数字切换 / 标点 / 空格 /斜杠 /布局切换 /回车 ==========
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
        key(merge(S.switch, key { click = "ModeSwitch" or "KeyboardEnglish", label_symbol = { { text = "ic@keyboard_settings_outline" } }, popup = KS.popup_for("Keyboard45key"), hint = { { text = "ic@web" } }, swipe_down = "IMESwitch" })),
        -- 回车键 S.enter模板；label使用enter_labels，根据上下文自动切换图标（搜索/发送/完成）；单击Enter；宽度0.15
        key(merge(S.enter, key { swipe_up = "AI", swipe_right = "ClipboardAI", click = "Enter", width = 0.15 }))
      }
    }
  }
}

return keyboard -- 输出45键布局对象，NekoCatppuccin.lua通过safe_require加载此布局
