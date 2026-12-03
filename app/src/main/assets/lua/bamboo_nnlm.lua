--[[
  长句重排（NNLM）—— 纯输出层重排

  接口约定（librime-lua）：模块返回的表里必须有一个名为 func 的函数，
  否则 lua_filter 初始化会报 "func type: nil ... expect function"，
  并且之后每一帧都报 "attempt to call a nil value"，导致一个候选都没有。

  流程：
    1. 用 input:iter() 把候选收进自己的数组（独立迭代器，不动引擎游标）；
    2. 先算出输出顺序（build_order，纯计算、绝不 yield）；
    3. 再统一 yield：这样中途出错也不会出现「部分已放出去」的重复。

  规则（用户定）：
    · 只算汉字，标点/字母/数字不参与；
    · 尺子 = 第一条候选的汉字数 L0；L0 < K 直接原样放行；
    · 只给「汉字数 == L0」的候选打分（词条不参与，它们本来就在前面）；
    · 最高分那条挪到第一位，其余保持原顺序；
    · 第一条本身就是最高分则不动；
    · 任何一步出错 → 原顺序全部放行，绝不吞候选。

  日志（debug）：每帧一行，写 <shared>/nnlm.log；
  release 版两边都不写 —— 这里先判 nnlm/debug_log，native 侧再兜一层。
]]

-- 取候选的中文字数（CJK 基本区 + 扩展 A + 兼容区 + 扩展 B 以上）
local function hanzi_count(s)
   if not s or s == "" then return 0 end
   local n = 0
   for _, cp in utf8.codes(s) do
      if (cp >= 0x4E00 and cp <= 0x9FFF)
         or (cp >= 0x3400 and cp <= 0x4DBF)
         or (cp >= 0xF900 and cp <= 0xFAFF)
         or (cp >= 0x20000 and cp <= 0x3FFFF) then
         n = n + 1
      end
   end
   return n
end

local function cfg_int(env, key, default)
   local ok, v = pcall(function()
      return env.engine.schema.config:get_int(key)
   end)
   if ok and v then return v end
   return default
end

local function cfg_str(env, key, default)
   local ok, v = pcall(function()
      return env.engine.schema.config:get_string(key)
   end)
   if ok and v and v ~= "" then return v end
   return default
end

-- 当前编码（只用于日志）
local function input_text(env)
   local ok, s = pcall(function()
      return env.engine.context.input
   end)
   if not ok or not s then return "" end
   return s
end

-- 取末尾 n 个字符（按码点，避免切坏 UTF-8）
local function tail_chars(s, n)
   if not s or s == "" then return "" end
   local cps = {}
   for _, cp in utf8.codes(s) do cps[#cps + 1] = cp end
   local start = #cps - n + 1
   if start < 1 then start = 1 end
   local out = {}
   for i = start, #cps do out[#out + 1] = utf8.char(cps[i]) end
   return table.concat(out)
end

-- 取上文：只认「已上屏的历史」，绝不拿当前编码当上文。
-- get_commit_text() 在编码未上屏时返回的是编码本身（拼音串），会把模型带偏，
-- 所以改成遍历 context.commit_history（iter() 为最新在前），只收含汉字的记录。
-- 光标前的真实上文：优先用 Kotlin 侧 push 进来的输入框文本（微信输入法就是这么做的），
-- 没有再用 rime 的 commit_history。
local function editor_context()
   local ok, v = pcall(bamboo_nnlm_editor_context)
   if not ok or type(v) ~= "string" or #v == 0 then return "" end
   if hanzi_count(v) <= 0 then return "" end
   return v
end

local function context_text(env)
   local ec = editor_context()
   if #ec > 0 then return tail_chars(ec, 24) end
   local parts = {}
   pcall(function()
      for cr in env.engine.context.commit_history:iter() do
         local t = cr and cr.text
         if t and t ~= "" and hanzi_count(t) > 0 then
            parts[#parts + 1] = t
         end
      end
   end)
   if #parts == 0 then return "" end
   local ordered = {}
   for i = #parts, 1, -1 do ordered[#ordered + 1] = parts[i] end
   return tail_chars(table.concat(ordered), 24)
end

-- native 日志桥：release 版连调用都不进（DBG 每帧从 nnlm/debug_log 读）
local DBG = false
local function nlog(line)
   if not DBG then return end
   if type(bamboo_nnlm_log) ~= "function" then return end
   pcall(bamboo_nnlm_log, line)
end

local function join(t, sep)
   local out = {}
   for i = 1, #t do out[#out + 1] = tostring(t[i]) end
   return table.concat(out, sep or "|")
end

-- native 打分：返回与 texts 等长的分数数组；没有桥时返回 nil
local function score_texts(texts, context, kind)
   if type(bamboo_nnlm_score) ~= "function" then return nil, "no-bridge" end
   local ok, scores = pcall(bamboo_nnlm_score, texts, context, kind)
   if not ok or type(scores) ~= "table" or #scores ~= #texts then
      return nil, "bridge-fail"
   end
   return scores
end

-- 纯计算：返回「应该按什么顺序放出去」的候选数组；默认就是原顺序
local function build_order(input, env)
   local cands = {}
   for cand in input:iter() do
      cands[#cands + 1] = cand
   end
   DBG = cfg_int(env, "nnlm/debug_log", 0) == 1

   local total = #cands
   local head = "in=" .. input_text(env) .. " total=" .. total
   if total == 0 then
      nlog(head .. " skip=empty")
      return cands
   end

   local K = cfg_int(env, "nnlm/min_chars", 3)
   local N = cfg_int(env, "nnlm/count", 9)
   local kind = cfg_str(env, "nnlm/model_kind", "auto")
   local MARGIN = cfg_int(env, "nnlm/margin", 8)
   if MARGIN < 0 then MARGIN = 0 elseif MARGIN > 20 then MARGIN = 20 end
   -- 长句门槛：长句上下文更足，模型判断更可靠，门槛比短句低（默认 3 nats）
   local MARGIN_LONG = cfg_int(env, "nnlm/margin_long", 3)
   if MARGIN_LONG < 0 then MARGIN_LONG = 0 elseif MARGIN_LONG > 20 then MARGIN_LONG = 20 end
   local ctx = context_text(env)
   if N < 1 then N = 1 end
   if N > total then N = total end

   local l0 = hanzi_count(cands[1].text)
   head = head .. " K=" .. K .. " N=" .. N .. " L0=" .. l0 ..
          " kind=" .. kind .. " first=" .. tostring(cands[1].text)
   -- 无上文时短句不重排：小模型没有上下文可依，判分不可靠（照 WowType 的 MIN_SYLLABLES 门槛）
   local need = K
   if #ctx == 0 and need < 5 then need = 5 end
   if l0 < need then
      nlog(head .. " skip=l0<need(" .. need .. ") ctxlen=" .. #ctx)
      return cands
   end

   local idx, texts = {}, {}
   for i = 1, N do
      if hanzi_count(cands[i].text) == l0 then
         idx[#idx + 1] = i
         texts[#texts + 1] = cands[i].text
      end
   end
   head = head .. " cands=" .. join(texts, "|") .. " same=" .. #idx
   if #idx < 2 then
      nlog(head .. " skip=same<2")
      return cands
   end

   local t0 = os.clock()
   head = head .. " ctxlen=" .. #ctx
   local scores, why = score_texts(texts, ctx, kind)
   if not scores then
      nlog(head .. " skip=" .. tostring(why) .. " ctx=" .. ctx)
      return cands
   end

   local best, best_score = nil, nil
   for k = 1, #scores do
      local v = scores[k]
      if type(v) == "number" and (not best_score or v > best_score) then
         best, best_score = k, v
      end
   end
   local cost = math.floor((os.clock() - t0) * 1000 + 0.5)
   head = head .. " scores=" .. join(scores, ",") ..
          " ctx=" .. ctx .. " pick=" .. tostring(best) .. " ms=" .. cost
   if not best or best == 1 then
      nlog(head .. " moved=0 (best is first)")
      return cands
   end

   -- 第二高分只用于日志观测（防抖逻辑已去掉）
   local second = nil
   for k = 1, #scores do
      local v = scores[k]
      if k ~= best and type(v) == "number" and (not second or v > second) then
         second = v
      end
   end

   -- 唯一护栏：字数自适应门槛决定是否换位，模型主导（rime 质量分只记录，不参与判定）。
   local lead = 0.0
   if type(scores[1]) == "number" and type(best_score) == "number" then
      lead = best_score - scores[1]
   end
   -- 门槛随字数自适应：短句保守（3 字及以下用 MARGIN），长句放开（5 字及以上用 MARGIN_LONG），4 字取中间
   local need_lead
   if l0 <= 3 then
      need_lead = MARGIN + 0.0
   elseif l0 >= 5 then
      need_lead = MARGIN_LONG + 0.0
   else
      need_lead = ((MARGIN + MARGIN_LONG) / 2) + 0.0
   end
   local qs = {}
   for i = 1, total do
      qs[i] = string.format("%.3f", tonumber(cands[i].quality) or 0.0)
   end
   head = head .. " margin=" .. MARGIN .. "/" .. MARGIN_LONG
          " qs=" .. table.concat(qs, ",")
   head = head .. string.format(" lead=%.3f need=%.3f second=%.3f",
                                lead, need_lead, second or -999.0)
   if lead < need_lead then
      nlog(head .. " moved=0 (lead<need)")
      return cands
   end

   local winner = idx[best]
   local out = { cands[winner] }
   for i = 1, total do
      if i ~= winner then out[#out + 1] = cands[i] end
   end
   nlog(head .. " moved=1 from=" .. winner .. " to=1")
   return out
end

-- lua_filter 的入口：算出顺序再统一放出去；出错就原样放行
local function filter(input, env)
   local ok, order = pcall(build_order, input, env)
   if ok and type(order) == "table" and #order > 0 then
      for i = 1, #order do yield(order[i]) end
      return
   end
   nlog("fallback: build_order error=" .. tostring(order))
   -- 兜底：把（可能还没读的）候选原样放出去，绝不吞掉
   pcall(function()
      for cand in input:iter() do yield(cand) end
   end)
end

return { func = filter }
