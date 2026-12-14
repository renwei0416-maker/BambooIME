local KS = safe_require("ar.keyboard_switch")
local S = safe_require("ar.key_style_gboard") -- 按键样式

local keyboard = keyboard {
  name = "Gboard T9",
  -- 九宫键区单独高度：比主题基准矮，让 T9 更紧凑（其它布局不受影响）
  keyboard_height = 200,
  keyboard_height_land = 158,  -- 横屏保持主题原有高度
  author = "Carlson24(鹤衔春雪)",
  ascii_mode = false,
  label_transform = "NONE",
  lock = false,
  -- 侧栏（九宫格左侧那一列符号）。2026-08-22 起字段由 t9_* 改名为 sidebar_*
  sidebar_mode = true,
  sidebar_layout = "t9",
  sidebar_width = 0.15,
  sidebar_position = "left",
  sidebar_span_rows = 3,
  sidebar_show_items = 4,
  sidebar_symbols = { "，", "。", "？", "！", "、", "：", "；" },
  rows = {
    row {
      keys = {
        key { spacer = true, width = 0.15 },
        key(merge(S.base, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "分词" } }, click = "1", label_symbol = { { text = "`" } }, swipe_up = "`", hint = { { text = "1" } } })),
        key(merge(S.base, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "ABC" } }, click = "2", label_symbol = { { text = "#" } }, swipe_up = "#", popup = { "a", "b", "c", "A", "B", "C" }, hint = { { text = "2" } } })),
        key(merge(S.base, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "DEF" } }, click = "3", label_symbol = { { text = "@" } }, swipe_up = "@", popup = { "d", "e", "f", "D", "E", "F" }, hint = { { text = "3" } } })),
        -- 退格：单击删除；左滑删到行首、右滑回退最近一笔、上滑删一个词、下滑 Esc（与 45 键一致）
        key(merge(S.backspace, key {
          click       = "BackSpace",
          swipe_left  = "DeleteLine",
          swipe_right = "BambooRevert",
          swipe_up    = "WordDelete",
          swipe_down  = "Escape",
          width       = 0.15,
        }))
      }
    },
    row {
      keys = {
        key { spacer = true, width = 0.15 },
        key(merge(S.mantle, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "GHI" } }, click = "4", label_symbol = { { text = "$" } }, swipe_up = "$", popup = { "g", "h", "i", "G", "H", "I" }, hint = { { text = "4" } } })),
        key(merge(S.mantle, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "JKL" } }, click = "5", label_symbol = { { text = "%" } }, swipe_up = "%", popup = { "j", "k", "l", "J", "K", "L" }, hint = { { text = "5" } } })),
        key(merge(S.mantle, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "MNO" } }, click = "6", label_symbol = { { text = "&" } }, swipe_up = "&", popup = { "m", "n", "o", "M", "N", "O" }, hint = { { text = "6" } } })),
        key(merge(S.clean, key { click = "T9Clean", width = 0.15 }))
      }
    },
    row {
      keys = {
        key { spacer = true, width = 0.15 },
        key(merge(S.crust, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "PQRS" } }, click = "7", label_symbol = { { text = "+" } }, swipe_up = "+", popup = { "p", "q", "r", "s", "P", "Q", "R", "S" }, hint = { { text = "7" } } })),
        key(merge(S.crust, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "TUV" } }, click = "8", label_symbol = { { text = "-" } }, swipe_up = "-", popup = { "t", "u", "v", "T", "U", "V" }, hint = { { text = "8" } } })),
        key(merge(S.crust, key { key_text_size = 15, key_hint_offset_y = 3, key_text_offset_x = 0, key_text_offset_y = 0, label = { { text = "WXYZ" } }, click = "9", label_symbol = { { text = "=" } }, swipe_up = "=", popup = { "w", "x", "y", "z", "W", "X", "Y", "Z" }, hint = { { text = "9" } } })),
        key(merge(S.func, key { click = "ZiTools", width = 0.15 }))
      }
    },
    row {
      keys = {
        key(merge(S.symbol, key { key_text_size = 21, symbol_text_size = 6, click = "BambooSymbol", swipe_up = "BambooEmoji", popup = { "BambooEmoji", "ThemeReload", "Deploy" }, has_menu = "Tab", width = 0.15 })),
        key(merge(S.slash, key { label = { { text = "ic@numeric" } }, key_text_size = 21, click = "KeyboardNumber", popup = { "Calculator" }, label_symbol = { { text = "'", bold = true, scale = 1.5 } }, swipe_up = "BambooQuoteSingle", hint = { { text = "ic@palette_swatch_outline" } }, swipe_down = "ThemeList" })),
        -- 逗号键 S.punct模板；主标签"，"；上滑输出[；hint提示图标；下滑 SchemeList：打开配色方案列表
        key(merge(S.punct, key { label = { { text = "，" } }, click = ",", label_symbol = { { text = "[" } }, swipe_up = "[", hint = { { text = "ic@list_box_outline" } }, swipe_down = "SchemeList", key_text_offset_y = -5 })),
        key(merge(S.space, key { key_text_size = 18, label = { { text = "␣" } }, click = "Space", long_click = "VoiceAi", swipe_down = "LiquidEmoji", key_text_offset_y = 1, width = 0.3 })),
        -- 句号键 S.punct模板；主标签"。"；上滑输出]；hint灯泡图标；下滑 HideSymbols：收起符号与顶部图标；左滑 HintSwitch：提示开关
        key(merge(S.punct, key { label = { { text = "。" } }, click = ".", label_symbol = { { text = "]" } }, swipe_up = "]", hint = { { text = "ic@lightbulb_outline" } }, swipe_down = "HideSymbols", swipe_left = "HintSwitch", key_text_offset_y = -5 })),
        key(merge(S.switch, key { key_text_size = 21, click = "KeyboardEnglish", label_symbol = { { text = "ic@keyboard_settings_outline" } }, popup = KS.popup_for("Keyboard45key"), hint = { { text = "ic@web" } }, swipe_down = "IMESwitch" })),
        key(merge(S.enter, key { key_text_size = 21, swipe_up = "AI", swipe_right = "ClipboardAI", label = { { text = "enter_labels" } }, click = "Enter", width = 0.15 }))
      }
    }
  }
}

return keyboard
