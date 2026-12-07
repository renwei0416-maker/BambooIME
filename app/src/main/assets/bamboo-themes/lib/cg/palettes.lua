--[[
lib\cg\palettes.lua    「奶油花园」主题的配色入口
=================================================================
配色主体在 lib\cg\colors\creamy.lua 里用 build(palette) 拼装，产出两套浅色 scheme：
  · cool —— 参考截图取色（键帽 #F8F8F8、底板 #D4D4D4，中性不偏黄）＝默认配色
  · warm —— 首版奶油白 + 莫兰迪彩的偏暖配色，留作可选
本文件只做转发，themes/CreamGarden.lua 用它拼出 4 套 scheme
（两套浅色 + 各自 cg.invert 生成的深色版）。
]]

local M = {}

local creamy = safe_require("cg.colors.creamy")

M.cool = creamy.cool
M.warm = creamy.warm

return M
