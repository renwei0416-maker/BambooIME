-- 小鹤提示码专用按键样式：在 key_style3 基础上把字母字号收到 17、数字行收到 16。
-- 小鹤双拼（45keys_flypy）仍用 key_style3，互不影响。
-- 出彩·渐暖：小鹤/提示版字号档位（内容等同 lib/key_style3.lua：字母 18 / 长标签 10 / 上符 8 / 提示 8）
--[[
LyraIME(灵韵输入法) key_style.lua
按键样式模板库脚本
注意：
1. 本脚本为灵韵Lua布局专用，原版Trime不支持【颜色名字符串查表】语法
2. 这里所有带双引号的颜色值不是真实色值，是配色scheme中的键名，运行时从latte.lua/mocha.lua读取真实ARGB颜色
3. merge(A,B)：继承模板A的全部属性，B覆盖/新增属性
4. 字段规则：
    key_back_color：按键常态背景
    hilited_key_back_color：按键按下/高亮背景
    key_border_color：按键边框颜色
    key_text_color：按键主文字颜色（字母）
    key_symbol_color：按键右上角上档符号颜色
    key_text_size：主文字字号
    symbol_text_size：上档小符号字号
    key_symbol_offset_x：上档符号横向偏移；正数向右，负数向左
    key_text_offset_y：主文字纵向偏移；正数向下，负数向上
    key_hint_offset_y：底部hint助记提示文字纵向偏移
]]

local ST = {} -- 定义ST表，用来存放全部可复用的按键样式模板

-- 模板：off_key 关闭状态按键基础模板
-- off系列：shift未锁定、普通功能键默认状态的一套颜色，来自配色方案原生字段
ST.off_key = key {
  key_back_color = "shuzi",        -- 常态背景（读取配色中off_key_back_color值）
  key_text_color = "off_key_text_color",        -- 常态文字颜色
  key_symbol_color = "off_key_symbol_color",    -- 常态上档符号颜色
  key_border_color = "gnbiankuang",       -- 边框颜色
  hilited_key_back_color = "gaoliang", -- 按下高亮背景
  hilited_key_text_color = "hilited_off_key_text_color", -- 按下高亮文字
  hilited_key_symbol_color = "hilited_off_key_symbol_color" -- 按下高亮符号
}

-- 模板：hint_offset 文字偏移模板
-- 统一控制按键主文字、底部hint助记提示的上下位置
ST.hint_offset = key {
  key_text_offset_y = -4,  -- 按键主文字纵向偏移，-4：向上偏移4px
  key_hint_offset_y = 1    -- 底部hint助记提示纵向偏移，1：向下偏移1px
}

-- 模板：number 数字行按键模板（小鹤提示码：16 号），继承off_key基础颜色
ST.number = key(merge(ST.off_key, {
  key_text_size = 16,         -- 数字主文字字号16
  symbol_text_size = 8,       -- 右上角上档小符号字号9
  key_symbol_offset_x = 2     -- 上档符号向右偏移2px
}))

-- 模板：settings 设置大图标按键模板
-- 用于菜单页大图标按钮，背景跟随键盘整体底板背景
ST.settings = key {
  key_text_size = 40,                 -- 图标文字大号字号40
  symbol_text_size = 14,              -- 符号字号14
  key_border_color = "keyboard_background", -- 边框颜色：读取键盘底板背景色
  key_back_color = "keyboard_background"     -- 按键背景和键盘底板融为一体
}

-- 模板：func 功能键公共基础模板，继承off_key
-- shift、退格、回车、标点等彩色功能键全部基于此模板扩展
ST.func = key(merge(ST.off_key, {
  key_text_size = 23,                -- 功能键主文字字号23
  symbol_text_size = 8,              -- 功能键右上角上档符号字号8
  key_text_color = "fix_key_text_color",    -- 功能键文字颜色（配色自定义字段）
  key_symbol_color = "fix_key_symbol_color" -- 功能键上档符号颜色
}))

-- 模板：base 字母行B模板（45键第二行 q‑p）
-- Catppuccin主题最浅一层按键底色
ST.base = key {
  key_text_size = 17,                  -- 按键文字字号
  popup_text_size = 20,                -- 弹窗（按键气泡）字号
  key_long_text_size = 10,             -- 长标签按键字号
  symbol_text_size = 8,                -- 符号（上符）字号
  hint_text_size = 8,                      -- 提示字符字号
  key_back_color = "yipai",             -- 常态背景，读取配色base色
  key_border_color = "biankuang",       -- 边框颜色 
  hilited_key_back_color = "gaoliang"  -- 按下高亮背景 
}

-- 模板：mantle 字母行M模板（45键第三行 a‑l）
-- Catppuccin中间层级底色，比base深一点
ST.mantle = key {
  key_text_size = 17,                  -- 按键文字字号
  popup_text_size = 20,                -- 弹窗（按键气泡）字号
  key_long_text_size = 10,             -- 长标签按键字号
  symbol_text_size = 8,                -- 符号（上符）字号
  hint_text_size = 8,                      -- 提示字符字号
  key_back_color = "erpai",             -- 常态背景，读取配色base色
  key_border_color = "biankuang",       -- 边框颜色 
  hilited_key_back_color = "gaoliang"  -- 按下高亮背景 
}

-- 模板：crust 字母行C模板（45键第四行 z‑m）
-- Catppuccin最深一层普通字母按键底色
ST.crust = key {
  key_text_size = 17,                  -- 按键文字字号
  popup_text_size = 20,                -- 弹窗（按键气泡）字号
  key_long_text_size = 10,             -- 长标签按键字号
  symbol_text_size = 8,                -- 符号（上符）字号
  hint_text_size = 8,                      -- 提示字符字号
  key_back_color = "sanpai",             -- 常态背景，读取配色base色
  key_border_color = "biankuang",       -- 边框颜色 
  hilited_key_back_color = "gaoliang"  -- 按下高亮背景 
}

-- 模板：shift 大小写切换按键模板，继承func功能键模板
ST.shift = key(merge(ST.func, {
  key_back_color = "ks_shift.png",   -- Shift 键用截图裁出的按键图（浅灰键面 + 墨绿方帽图标）
  key_text_color = "0x00",          -- 文字层透明：方帽图标由按键图自带
  key_symbol_color = "0x00",
  key_border_color = "gnbiankuang",  -- Shift边框颜色 flamingo
  hilited_key_back_color = "gaoliang"-- Shift按下高亮背景 yellow
}))

-- 模板：backspace 退格删除键模板，继承func
ST.backspace = key(merge(ST.func, {
  key_back_color = "ks_backspace.png",   -- 退格键用截图裁出的按键图（深绿键面 + 白色删除图标）
  key_text_color = "0x00",          -- 文字层透明：删除图标由按键图自带
  key_symbol_color = "0x00",
  key_border_color = "gnbiankuang",      -- 退格边框 pink
  hilited_key_back_color = "gaoliang" -- 按下高亮 flamingo
}))

-- 模板：symbol 布局切换/数字切换功能键，继承func
ST.symbol = key(merge(ST.func, {
  key_back_color = "ks_number.png",   -- 数字/布局切换键用截图裁出的按键图（杏色键面 + 白色笔）
  key_text_color = "0x00",          -- 文字层透明：笔图标由按键图自带
  key_symbol_color = "0x00",
  key_border_color = "gnbiankuang",
  hilited_key_back_color = "gaoliang"
}))

-- 模板：punct 标点键模板（逗号、句号），继承func
ST.punct = key(merge(ST.func, {
  key_back_color = "dipai",
  key_border_color = "gnbiankuang",
  hilited_key_back_color = "gaoliang"
}))

-- 模板：slash 斜杠按键模板，继承func
ST.slash = key(merge(ST.func, {
  key_back_color = "dipai",
  key_border_color = "gnbiankuang",
  hilited_key_back_color = "gaoliang"
}))

-- 模板：switch 输入法/布局切换按键模板，继承func
ST.switch = key(merge(ST.func, {
  key_back_color = "dipai",
  key_border_color = "gnbiankuang",
  hilited_key_back_color = "gaoliang"
}))

-- 模板：space 空格按键模板，继承func
ST.space = key {
  key_text_size = 20,                  -- 按键文字字号
  popup_text_size = 20,                -- 弹窗（按键气泡）字号
  key_long_text_size = 10,             -- 长标签按键字号
  symbol_text_size = 11,               -- 符号（上符）字号
  key_back_color = "ks_space.png",   -- 空格键用截图裁出的按键图（白键面 + FLOWERS 字样）             -- 常态背景，读取配色base色
  key_border_color = "gnbiankuang",       -- 边框颜色 
  hilited_key_back_color = "gaoliang"  -- 按下高亮背景 
}


-- 模板：enter 回车键模板，继承func
ST.enter = key(merge(ST.func, {
  key_back_color = "ks_enter.png",   -- 回车键用截图裁出的按键图（砖红键面 + 白色小花）
  key_text_color = "0x00",          -- 文字层透明：小花由按键图自带
  key_symbol_color = "0x00",
  key_border_color = "gnbiankuang",
  hilited_key_back_color = "gaoliang"
}))

-- 模板：clean 备用清除按键模板，继承func
-- 布局中没有默认使用，预留给自定义布局调用
ST.clean = key(merge(ST.func, {
  key_back_color = "gongneng",
  key_border_color = "gnbiankuang",
  hilited_key_back_color = "gaoliang"
}))


-- ===== 可爱兔：键帽改用 backgrounds/cr/ 下的键帽图 =====
-- base/mantle/crust/number 都是字母区，统一用带淡紫内芯的字母键帽
ST.base.key_back_color = "cr_letter.png"
ST.mantle.key_back_color = "cr_letter.png"
ST.crust.key_back_color = "cr_letter.png"
if ST.qijiansipai then ST.qijiansipai.key_back_color = "cr_letter.png" end
ST.number.key_back_color = "cr_letter.png"
-- 白键：Shift / 中 / 标点 / 斜杠 / 设置等
for _, st in ipairs({ ST.shift, ST.symbol, ST.punct, ST.slash, ST.switch,
                      ST.settings, ST.func, ST.clean, ST.off_key }) do
  if st then
    st.key_back_color = "cr_plain.png"
    st.key_text_color = "key_text_color"
    st.key_symbol_color = "key_symbol_color"
  end
end
-- 带图案的键：图里已经有 123 / 空格兔子 / 回车兔 / 退格兔子，隐藏文字层
ST.number.key_text_color = "key_text_color"
ST.number.key_symbol_color = "key_symbol_color"
ST.space.key_back_color = "cr_space.png"
ST.space.key_text_color = "0x00"
ST.space.key_symbol_color = "0x00"
ST.enter.key_back_color = "cr_enter.png"
ST.enter.key_text_color = "0x00"
ST.enter.key_symbol_color = "0x00"
ST.backspace.key_back_color = "cr_backspace.png"
ST.backspace.key_text_color = "0x00"
ST.backspace.key_symbol_color = "0x00"
-- 字母键文字回到藏青
ST.base.key_text_color = "key_text_color"
ST.base.key_symbol_color = "key_symbol_color"
ST.mantle.key_text_color = "key_text_color"
ST.mantle.key_symbol_color = "key_symbol_color"
ST.crust.key_text_color = "key_text_color"
ST.crust.key_symbol_color = "key_symbol_color"
ST.number.key_text_color = "key_text_color"

-- 切换键（123）改用「符号按键图或者数字按键图」切出的 cr_symbol.png，隐藏文字与符号层
ST.symbol.key_back_color = "cr_symbol.png"
ST.symbol.key_text_color = "0x00"
ST.symbol.key_symbol_color = "0x00"

-- ===== 可爱兔 v3：补齐按键图、微调文字位置 =====
-- Shift 键用「tab按键背景图」切出的 cr_tab.png（图里自带 ↑ 箭头与小鸡），隐藏文字层
ST.shift.key_back_color = "cr_tab.png"
ST.shift.key_text_color = "0x00"
ST.shift.key_symbol_color = "0x00"
-- 字母字号 19→17，主文字整体往左下移一点
ST.base.key_text_size = 17
ST.mantle.key_text_size = 17
ST.crust.key_text_size = 17
ST.base.key_text_offset_x = -2
ST.mantle.key_text_offset_x = -2
ST.crust.key_text_offset_x = -2
ST.base.key_text_offset_y = 4
ST.mantle.key_text_offset_y = 4
ST.crust.key_text_offset_y = 4
-- 上档符号整体下移，避免贴键顶（字母行与数字行）
ST.base.key_symbol_offset_y = 3
ST.mantle.key_symbol_offset_y = 3
ST.crust.key_symbol_offset_y = 3
ST.number.key_symbol_offset_y = 3


-- ===== 可爱兔 v4：按真机反馈微调 =====
-- 提示码键盘：字母略往右下（原来贴着键帽左上角）
ST.base.key_text_offset_x = 8
ST.mantle.key_text_offset_x = 8
ST.crust.key_text_offset_x = 8
ST.base.key_text_offset_y = 12
ST.mantle.key_text_offset_y = 12
ST.crust.key_text_offset_y = 12

-- 字母区上档符号：再往下、往左一点
ST.base.key_symbol_offset_x = -4
ST.mantle.key_symbol_offset_x = -4
ST.crust.key_symbol_offset_x = -4
ST.base.key_symbol_offset_y = 12
ST.mantle.key_symbol_offset_y = 12
ST.crust.key_symbol_offset_y = 12
-- 最底下一排：上档符号下移、hint 图标上移
ST.punct.key_symbol_offset_y = 8
ST.slash.key_symbol_offset_y = 8
ST.switch.key_symbol_offset_y = 8
ST.punct.key_hint_offset_y = -8
ST.slash.key_hint_offset_y = -8
ST.switch.key_hint_offset_y = -8


-- ===== 可爱兔 v5：按 m00766 反馈微调 =====
-- 提示码键盘：字母再往下 8px、往左 5px；提示字再小一号
ST.base.key_text_offset_x = 3
ST.mantle.key_text_offset_x = 3
ST.crust.key_text_offset_x = 3
ST.base.key_text_offset_y = 20
ST.mantle.key_text_offset_y = 20
ST.crust.key_text_offset_y = 20
ST.base.hint_text_size = 7
ST.mantle.hint_text_size = 7
ST.crust.hint_text_size = 7

-- 字母区上档符号再上移一点（v4 的 12 偏低）
ST.base.key_symbol_offset_y = 7
ST.mantle.key_symbol_offset_y = 7
ST.crust.key_symbol_offset_y = 7

-- ===== 可爱兔 v16：按下键帽提亮 + 中英切换键回归普通字母键 =====
-- 按下：所有键帽都换成同名的提亮 30% 图（cr_xxx_hl.png，深色配色自动取 _hl_dark），
-- 按下时仍是键帽纹理，不再是纯色方块。
ST.base.hilited_key_back_color = "cr_letter_hl.png"
ST.mantle.hilited_key_back_color = "cr_letter_hl.png"
ST.crust.hilited_key_back_color = "cr_letter_hl.png"
if ST.qijiansipai then ST.qijiansipai.hilited_key_back_color = "cr_letter_hl.png" end
if ST.number then ST.number.hilited_key_back_color = "cr_letter_hl.png" end
for _, st in ipairs({ ST.shift, ST.symbol, ST.punct, ST.slash,
                      ST.settings, ST.func, ST.clean, ST.off_key }) do
  if st then st.hilited_key_back_color = "cr_plain_hl.png" end
end
if ST.symbol then ST.symbol.hilited_key_back_color = "cr_symbol_hl.png" end
if ST.shift then ST.shift.hilited_key_back_color = "cr_tab_hl.png" end
if ST.space then ST.space.hilited_key_back_color = "cr_space_hl.png" end
if ST.enter then ST.enter.hilited_key_back_color = "cr_enter_hl.png" end
if ST.backspace then ST.backspace.hilited_key_back_color = "cr_backspace_hl.png" end

-- 中英切换键：背景改回普通字母键帽，中文态/英文态靠布局自带的「中 / En」字形区分
-- （KeyboardEnglish 的 states = F830/F831），不再往图里烘字，也不再引用 cr_switch_cn/en。
if ST.switch then
  ST.switch.key_back_color = "cr_letter.png"
  ST.switch.key_text_color = "key_text_color"
  ST.switch.key_symbol_color = "key_symbol_color"
  ST.switch.hilited_key_back_color = "cr_letter_hl.png"
end

return ST -- 将全部ST模板导出，供布局文件使用 safe_require("key_style") 加载
