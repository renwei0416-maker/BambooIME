// 长句重排 filter（NNLM）
//
// 设计红线（用户定）：**绝不改变候选的生成，也绝不增删候选、不改文本、不改 quality**。
// 只做一件事：在「前 window_ 条候选」里按字数分组（只算整句），从字数最长的组往下，
// 取第一个「字数 >= min_chars_ 且组内 >= 2 条」的组，用神经网络模型给组内候选打分，
// 把分数最高的一条挪到第一位，其余保持原相对顺序。
//
// 关键工程约束（血泪教训）：
//   1. **绝不把输入的 Translation 读干**。Translation 是有状态游标，读干之后
//      Menu 分页 / 引擎缓存再读就是空的，表现正是「词组消失、只剩单字」。
//      所以只预读前 window_ 条，剩下的交给 LazyReorderTranslation 继续 1:1 拉。
//   2. 开关关闭 / 没有 translation 时，直接 `return translation;`（一个字都不读）。
//   3. 任何异常、缺模型、字数不足、合格候选 < 2，一律按原顺序放出（不重排）。
#include "nnlm_filter.h"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdint>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <map>
#include <cmath>
#include <limits>
#include <fstream>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include <rime_api.h>

#include <rime/candidate.h>
#include <rime/engine.h>
#include <rime/gear/translator_commons.h>
#include <rime/schema.h>
#include <rime/translation.h>
#include <rime/service.h>
#include <rime/ticket.h>
#include <rime/config.h>

#include "nnlm_model.h"

namespace {

// 当前输入光标前的上文（由 Kotlin 侧 NnlmContext.set 写入）。
std::string g_context;
// 当前 composition 的编码（同上，只用来打日志）。
std::string g_input;
std::mutex g_context_mutex;

// 最近一次 Apply 的决策摘要，供 Kotlin 侧读出来打日志（C++ 里没法调 Timber）。
std::string g_last_status = "init";
std::mutex g_status_mutex;

constexpr const char* kSentenceType = "sentence";
constexpr int64_t kModelRetryMs = 5000;   // 模型加载失败后 5 秒内不重试
constexpr double kScoreFloor = 0.0;       // 分数必须显著优于？保留字段，暂不启用

void SetStatus(const std::string& text) {
  std::lock_guard<std::mutex> lock(g_status_mutex);
  g_last_status = text;
}

std::string GetStatus() {
  std::lock_guard<std::mutex> lock(g_status_mutex);
  return g_last_status;
}

// ---- 调试日志（只在 debug 构建打开；release 不产生任何文件） ----
bool g_debug_log = false;
std::string g_log_path;
std::mutex g_log_mutex;

// ---- 光标前真实上文：由 Kotlin 侧 InputConnection.getTextBeforeCursor 推入 ----
std::string g_editor_ctx;
std::mutex g_editor_ctx_mutex;

std::string EditorContext() {
  std::lock_guard<std::mutex> lock(g_editor_ctx_mutex);
  return g_editor_ctx;
}

void InitLogPath() {
  if (!g_log_path.empty()) {
    return;
  }
  if (auto* api = rime_get_api(); api && api->get_shared_data_dir) {
    if (const char* dir = api->get_shared_data_dir(); dir) {
      g_log_path = std::string(dir) + "/nnlm.log";
    }
  }
}

void NnlmLog(const std::string& line) {
  // 无论 set_debug 是否成功，都把决策日志并入 rime 的 INFO 日志（便于排查）。
  LOG(INFO) << "[nnlm] " << line;
  if (!g_debug_log) {
    return;
  }
  InitLogPath();
  if (g_log_path.empty()) {
    return;
  }
  std::lock_guard<std::mutex> lock(g_log_mutex);
  if (FILE* f = std::fopen(g_log_path.c_str(), "a")) {
    std::time_t now = std::time(nullptr);
    std::tm tm_buf{};
#if defined(_WIN32)
    localtime_s(&tm_buf, &now);
#else
    localtime_r(&now, &tm_buf);
#endif
    char ts[16];
    std::strftime(ts, sizeof(ts), "%H:%M:%S", &tm_buf);
    std::fprintf(f, "[%s] %s\n", ts, line.c_str());
    std::fclose(f);
  }
}

long long ElapsedUs(const std::chrono::steady_clock::time_point& t0) {
  return std::chrono::duration_cast<std::chrono::microseconds>(
             std::chrono::steady_clock::now() - t0)
      .count();
}

// 统计 UTF-8 码点个数（汉字按 3 字节，表情按 4 字节，都算 1 个）。
int Utf8Length(const std::string& text) {
  int count = 0;
  for (unsigned char c : text) {
    if ((c & 0xC0) != 0x80) {
      ++count;
    }
  }
  return count;
}

// 取字符串末尾 n 个码点（日志里只显示上文尾巴）
std::string TailOf(const char* text, int n) {
  if (!text) {
    return "";
  }
  std::string str(text);
  if (Utf8Length(str) <= n) {
    return str;
  }
  size_t pos = str.size();
  int seen = 0;
  while (pos > 0) {
    --pos;
    if ((static_cast<unsigned char>(str[pos]) & 0xC0) != 0x80) {
      ++seen;
      if (seen == n) {
        break;
      }
    }
  }
  return str.substr(pos);
}

bool IsSentence(const rime::an<rime::Candidate>& candidate) {
  return candidate && candidate->type() == kSentenceType;
}

// 打在中选候选 comment 上的标记：既是「模型选的」可视化，也是幂等判据。
constexpr const char* kMark = "NN";

bool IsMarked(const rime::an<rime::Candidate>& candidate) {
  return candidate && candidate->comment().rfind(kMark, 0) == 0;
}

bool AnyMarked(const std::vector<rime::an<rime::Candidate>>& head) {
  for (const auto& c : head) {
    if (IsMarked(c)) return true;
  }
  return false;
}

// 只留前 n 个码点，避免日志被长上文撑爆。
std::string Utf8Truncate(const std::string& text, int max_chars) {
  if (max_chars <= 0) return {};
  int count = 0;
  size_t i = 0;
  while (i < text.size()) {
    const unsigned char c = static_cast<unsigned char>(text[i]);
    size_t step = 1;
    if ((c & 0x80) == 0x00) step = 1;
    else if ((c & 0xE0) == 0xC0) step = 2;
    else if ((c & 0xF0) == 0xE0) step = 3;
    else step = 4;
    i += step;
    if (++count >= max_chars) break;
  }
  return text.substr(0, i);
}

// w=词条 s=整句：一眼看出这次为什么跳过。
std::string TypesString(const std::vector<rime::an<rime::Candidate>>& head) {
  std::string out;
  for (const auto& c : head) {
    if (!out.empty()) out.push_back(',');
    out.push_back(IsSentence(c) ? 's' : 'w');
  }
  return out;
}

std::string OrderString(int n, int best_at) {
  if (n <= 0) return {};
  std::string out;
  auto push = [&out](int v) {
    if (!out.empty()) out.push_back(',');
    out += std::to_string(v);
  };
  if (best_at > 0) push(best_at);
  for (int i = 0; i < n; ++i) {
    if (i != best_at) push(i);
  }
  return out;
}

}  // namespace

namespace bamboo {
namespace nnlm {

extern "C" void bamboo_nnlm_set_context(const char* utf8) {
  std::lock_guard<std::mutex> lock(g_context_mutex);
  g_context = utf8 ? utf8 : "";
}

extern "C" void bamboo_nnlm_set_input(const char* utf8) {
  std::lock_guard<std::mutex> lock(g_context_mutex);
  g_input = utf8 ? utf8 : "";
}

// ── 供 lua filter 调用的批量打分（纯函数：不读 Translation、不碰 Candidate）──
namespace {
std::mutex g_score_mutex;
struct ModelDeleter {
  void operator()(Model* m) const {
    if (m) {
      Free(m);
    }
  }
};
std::unique_ptr<Model, ModelDeleter> g_score_model;
bool g_score_load_failed = false;
std::string g_score_kind;
}  // namespace

extern "C" void bamboo_nnlm_set_editor_context(const char* text) {
  std::string value = text ? text : "";
  {
    std::lock_guard<std::mutex> lock(g_editor_ctx_mutex);
    g_editor_ctx = value;
  }
  if (g_debug_log) {
    LOG(INFO) << "[nnlm] editor_ctx len=" << value.size()
              << " tail=" << TailOf(value.c_str(), 12);
  }
}

extern "C" const char* bamboo_nnlm_editor_context() {
  static std::string snapshot;
  snapshot = EditorContext();
  return snapshot.c_str();
}

extern "C" int bamboo_nnlm_score_many(const char** texts, int n,
                                      const char* context, const char* kind,
                                      float* out) {
  if (!texts || n <= 0 || !out) {
    NnlmLog("score: bad args");
    return -1;
  }
  std::string want = kind ? kind : "auto";
  if (want != "wtnn" && want != "wechat") {
    want = "auto";
  }
  // 优先用「光标前真实上文」；lua 传来的 context 为空时用它
  const std::string eff_ctx =
      (context && *context) ? std::string(context) : EditorContext();
  const auto t0 = std::chrono::steady_clock::now();
  if (g_debug_log) {
    std::string joined;
    for (int i = 0; i < n; ++i) {
      if (!texts[i]) continue;
      if (!joined.empty()) joined += "|";
      joined += texts[i];
    }
    LOG(INFO) << "[nnlm] score_many n=" << n << " kind=" << want
              << " ctxlen=" << eff_ctx.size()
              << " ctx=" << TailOf(eff_ctx.c_str(), 8)
              << " texts=" << joined;
  }
  std::lock_guard<std::mutex> lock(g_score_mutex);
  if (!g_score_model || g_score_kind != want) {
    if (g_score_model) {
      g_score_model.reset();
    }
    g_score_load_failed = false;
    g_score_kind = want;
    std::vector<std::string> paths;
    if (auto* api = rime_get_api(); api && api->get_shared_data_dir) {
      if (const char* dir = api->get_shared_data_dir(); dir) {
        const std::string base = std::string(dir) + "/nnlm/";
        if (want == "wtnn") {
          paths.push_back(base + "nnlm.bin");
        } else if (want == "wechat") {
          paths.push_back(base + "nnlm_wechat.bin");
        } else {
          paths.push_back(base + "nnlm.bin");
          paths.push_back(base + "nnlm_wechat.bin");
        }
      }
    }
    if (paths.empty()) {
      NnlmLog("model: shared dir unavailable kind=" + want);
    }
    for (const auto& p : paths) {
      if (Model* raw = Load(p)) {
        g_score_model.reset(raw);
        SetStatus("lua: model loaded " + p);
        NnlmLog("model loaded kind=" + want + " path=" + p);
        break;
      }
      NnlmLog("model load fail path=" + p + " err=" + LastError());
    }
    if (!g_score_model) {
      g_score_load_failed = true;
      SetStatus("lua: model load failed (" + LastError() + ")");
      NnlmLog("model load failed kind=" + want + " err=" + LastError());
      return -3;
    }
  }
  if (g_debug_log) {
    LOG(INFO) << "[nnlm] model kind=" << want
              << " ok=" << (g_score_model ? 1 : 0)
              << " ms=" << ElapsedUs(t0) / 1000;
  }
  std::vector<std::string> in;
  in.reserve(static_cast<size_t>(n));
  for (int i = 0; i < n; ++i) {
    in.emplace_back(texts[i] ? texts[i] : "");
  }
  std::vector<float> scores;
  if (!ScoreMany(g_score_model.get(), eff_ctx, in, &scores)) {
    NnlmLog("score failed n=" + std::to_string(n) + " err=" + LastError());
    return -4;
  }
  if (static_cast<int>(scores.size()) != n) {
    NnlmLog("score size mismatch");
    return -5;
  }
  std::copy(scores.begin(), scores.end(), out);
  if (g_debug_log) {
    std::string line = "score n=" + std::to_string(n) + " kind=" + want +
                       " ctx=" + TailOf(context, 8) + " texts=";
    for (size_t i = 0; i < in.size(); ++i) {
      if (i) {
        line += "|";
      }
      line += in[i];
    }
    line += " scores=";
    for (size_t i = 0; i < scores.size(); ++i) {
      char buf[32];
      std::snprintf(buf, sizeof(buf), (i ? ",%.3f" : "%.3f"),
                    static_cast<double>(scores[i]));
      line += buf;
    }
    line += " us=" + std::to_string(ElapsedUs(t0));
    NnlmLog(line);
  }
  {
    std::string s;
    for (size_t i = 0; i < scores.size(); ++i) {
      char b[32];
      std::snprintf(b, sizeof(b), (i ? ",%.3f" : "%.3f"),
                    static_cast<double>(scores[i]));
      s += b;
    }
    if (g_debug_log) {
      LOG(INFO) << "[nnlm] score ok n=" << n << " kind=" << want
                << " scores=" << s << " ms=" << ElapsedUs(t0) / 1000;
    }
  }
  return 0;
}

extern "C" void bamboo_nnlm_set_debug(int on) {
  g_debug_log = (on != 0);
  if (g_debug_log) {
    InitLogPath();
  }
  if (g_debug_log) {
    LOG(INFO) << "[nnlm] set_debug on=" << g_debug_log
              << " path=" << g_log_path;
  }
  if (g_debug_log) {
    NnlmLog("==== nnlm debug log started ====");
  }
}

extern "C" void bamboo_nnlm_log(const char* line) {
  if (line) {
    NnlmLog(line);
  }
}

extern "C" const char* bamboo_nnlm_get_status() {
  static std::string snapshot;
  snapshot = GetStatus();
  return snapshot.c_str();
}

NnlmFilter::NnlmFilter(const rime::Ticket& ticket) : rime::Filter(ticket) {
  auto* config = engine_ && engine_->schema() ? engine_->schema()->config() : nullptr;
  if (!config) {
    return;
  }
  const std::string ns = name_space_;
  config->GetBool(ns + "/enabled", &enabled_);
  if (config->GetInt(ns + "/min_chars", &min_chars_)) {
    min_chars_ = std::clamp(min_chars_, 2, 15);
  }
  // 取样个数 N（跨页，含第一候选）：[2,15]
  if (config->GetInt(ns + "/count", &window_)) {
    window_ = std::clamp(window_, 2, 15);
  }
  config->GetBool(ns + "/debug_log", &debug_log_);
  config->GetString(ns + "/model_kind", &model_kind_);
  if (model_kind_.empty()) {
    model_kind_ = "auto";
  }
}

NnlmFilter::~NnlmFilter() = default;

// 是否加载模型：按 model_kind 决定用哪个文件。
//   auto   —— 依次试 nnlm.bin（自训 WTNN）、nnlm_wechat.bin（微信 TFLite）
//   wtnn   —— 只试 nnlm.bin
//   wechat —— 只试 nnlm_wechat.bin
std::vector<std::string> NnlmFilter::ModelCandidates(const std::string& from_config) const {
  std::vector<std::string> list;
  auto add = [&list](const std::string& path) {
    if (!path.empty() && std::find(list.begin(), list.end(), path) == list.end()) {
      list.push_back(path);
    }
  };
  add(from_config);

  std::string root;
  // 只认 App 实际写入的位置：DataManager.sharedDataDir/nnlm（即 <shared>/nnlm/）。
  // 方案包启用时 user_data_dir 会变成 <base>/<packageId>，模型并不在那里，故不读。
  if (auto* api = rime_get_api(); api && api->get_shared_data_dir) {
    const char* dir = api->get_shared_data_dir();
    if (dir) {
      root = dir;
    }
  }
  if (!root.empty()) {
    const bool want_wtnn = model_kind_ != "wechat";
    const bool want_wechat = model_kind_ != "wtnn";
    if (want_wtnn) {
      add(root + "/nnlm/nnlm.bin");
    }
    if (want_wechat) {
      add(root + "/nnlm/nnlm_wechat.bin");
    }
  }
  return list;
}

bool NnlmFilter::EnsureModel() {
  if (model_) {
    return true;
  }
  const int64_t now = std::chrono::duration_cast<std::chrono::milliseconds>(
                          std::chrono::steady_clock::now().time_since_epoch())
                          .count();
  if (last_model_try_ms_ != 0 && now - last_model_try_ms_ < kModelRetryMs) {
    return false;
  }
  last_model_try_ms_ = now;

  for (const auto& path : ModelCandidates(model_path_)) {
    Model* raw = Load(path);
    if (raw) {
      model_.reset(raw, [](Model* m) { Free(m); });
      model_path_ = path;
      SetStatus("model loaded: " + path);
      return true;
    }
    SetStatus("model load failed: " + path + " (" + LastError() + ")");
  }
  model_path_.clear();
  return false;
}

namespace {

// 惰性重排：只预读前 window 条用于决策，剩下的候选继续从原 translation 一条一条拉。
// 绝不把原 translation 读干 —— 读干会让 Menu 分页 / 引擎缓存在下一次读取时拿不到候选。
class LazyReorderTranslation : public rime::Translation {
 public:
  LazyReorderTranslation(rime::an<rime::Translation> source,
                         std::vector<rime::an<rime::Candidate>> head,
                         int best_at)
      : source_(std::move(source)), head_(std::move(head)), best_at_(best_at) {
    const int n = static_cast<int>(head_.size());
    if (best_at_ > 0 && best_at_ < n) {
      order_.push_back(best_at_);
    }
    for (int i = 0; i < n; ++i) {
      if (i != best_at_) {
        order_.push_back(i);
      }
    }
  }

  bool Next() override {
    if (pos_ < order_.size()) {
      current_ = head_[order_[pos_++]];
      from_source_ = false;
      return current_ != nullptr;
    }
    if (source_ && source_->Next()) {
      current_ = source_->Peek();
      from_source_ = true;
      return current_ != nullptr;
    }
    current_.reset();
    from_source_ = false;
    set_exhausted(true);
    return false;
  }

  rime::an<rime::Candidate> Peek() override {
    if (from_source_ && source_) {
      return source_->Peek();
    }
    return current_;
  }

 private:
  rime::an<rime::Translation> source_;
  std::vector<rime::an<rime::Candidate>> head_;
  std::vector<int> order_;
  int best_at_ = -1;
  size_t pos_ = 0;
  bool from_source_ = false;
  rime::an<rime::Candidate> current_;
};

}  // namespace

// ── 汉字计数：一个汉字算 1，标点/字母/数字都不算 ────────────────────────
static int HanziCount(const std::string& text) {
  int count = 0;
  size_t i = 0;
  const size_t n = text.size();
  while (i < n) {
    const unsigned char c = static_cast<unsigned char>(text[i]);
    unsigned int cp = 0;
    size_t len = 1;
    if (c < 0x80) {
      cp = c;
    } else if ((c & 0xE0) == 0xC0) {
      len = 2;
      cp = c & 0x1F;
    } else if ((c & 0xF0) == 0xE0) {
      len = 3;
      cp = c & 0x0F;
    } else if ((c & 0xF8) == 0xF0) {
      len = 4;
      cp = c & 0x07;
    } else {
      ++i;
      continue;
    }
    if (i + len > n) break;
    for (size_t k = 1; k < len; ++k) {
      cp = (cp << 6) | (static_cast<unsigned char>(text[i + k]) & 0x3F);
    }
    i += len;
    const bool hanzi = (cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0x4E00 && cp <= 0x9FFF) ||
                       (cp >= 0xF900 && cp <= 0xFAFF) || (cp >= 0x20000 && cp <= 0x3FFFF);
    if (hanzi) ++count;
  }
  return count;
}

// 只截前 max_cp 个码点，供日志用
static std::string Shorten(const std::string& text, size_t max_cp) {
  size_t i = 0;
  size_t cp = 0;
  while (i < text.size() && cp < max_cp) {
    const unsigned char c = static_cast<unsigned char>(text[i]);
    size_t len = 1;
    if ((c & 0xE0) == 0xC0) len = 2;
    else if ((c & 0xF0) == 0xE0) len = 3;
    else if ((c & 0xF8) == 0xF0) len = 4;
    i += len;
    ++cp;
  }
  return text.substr(0, std::min(i, text.size()));
}

// ── 全量缓冲输出 ────────────────────────────────────────────────────────
// 照 rime-actions 的做法：先把候选全部收进自己的数组，之后只从数组输出，
// 绝不再回头调用源的 Next()（两套数据源混用是候选重复/丢失/翻页为空的根源）。
class BufferedTranslation : public rime::Translation {
 public:
  BufferedTranslation(std::vector<rime::an<rime::Candidate>> items,
                      std::vector<int> order,
                      rime::an<rime::Translation> source)
      : items_(std::move(items)),
        order_(std::move(order)),
        source_(std::move(source)) {}

  bool Next() override {
    if (pos_ < order_.size()) {
      current_ = items_[order_[pos_++]];
      return true;
    }
    // 缓冲用完后继续从源取（源只被我们消费，不存在两套数据源并存）
    if (source_ && source_->Next()) {
      current_ = source_->Peek();
      return true;
    }
    current_.reset();
    return false;
  }

  rime::an<rime::Candidate> Peek() override { return current_; }

 private:
  std::vector<rime::an<rime::Candidate>> items_;
  std::vector<int> order_;
  size_t pos_ = 0;
  rime::an<rime::Translation> source_;
  rime::an<rime::Candidate> current_;
};

// 调试日志（仅 debug 版）：<shared>/nnlm.log，追加写
static void WriteNnlmLog(bool enabled, const std::string& header,
                         const std::vector<std::string>& lines) {
  if (!enabled) return;
  auto* api = rime_get_api();
  if (!api || !api->get_shared_data_dir) return;
  const char* dir = api->get_shared_data_dir();
  if (!dir) return;
  std::ofstream out(std::string(dir) + "/nnlm.log", std::ios::app);
  if (!out) return;
  out << header << "\n";
  for (const auto& line : lines) out << line << "\n";
  out.flush();
}

rime::an<rime::Translation> NnlmFilter::Apply(
    rime::an<rime::Translation> translation, rime::CandidateList* candidates) {
  if (!enabled_ || !translation) {
    return translation;
  }
  const auto started = std::chrono::steady_clock::now();

  // 【nnlm21 回滚】全量收干会让标点键都卡死
  //  这条路走不通。这里无条件旁路：不读候选、不包装、不打分，候选流一个
  //  字节都不动，先把输入恢复到可用状态。
  if (true) {
    return translation;
  }

  // 进入即记账：即使后续卡住，也能从 nnlm.log 判断 Apply 到底有没有被调用
  if (debug_log_) {
    std::lock_guard<std::mutex> lock(g_context_mutex);
    WriteNnlmLog(true,
                  "NNLM> enter K=" + std::to_string(min_chars_) +
                      " N=" + std::to_string(window_) + " in=" + g_input +
                      " ctx_len=" + std::to_string(g_context.size()),
                  {});
  }

  // 【nnlm20】照 rime-actions 的做法：先把整条候选流收进自己的数组，之后
  //  只从数组输出，绝不回头调用源的 Next()（上次卡死就是"只读一部分 +
  //  把剩下的委派回源"两套数据源混用）。
  std::vector<rime::an<rime::Candidate>> all;
  const auto drain_begin = std::chrono::steady_clock::now();
  while (translation->Next()) {
    all.push_back(translation->Peek());
  }
  const auto drain_end = std::chrono::steady_clock::now();
  const long drain_ms = static_cast<long>(
      std::chrono::duration_cast<std::chrono::milliseconds>(drain_end -
                                                           drain_begin)
          .count());
  const int total = static_cast<int>(all.size());
  const int first_len = total > 0 ? HanziCount(all[0]->text()) : 0;
  std::vector<int> order;
  order.reserve(total);
  for (int m = 0; m < total; ++m) order.push_back(m);
  if (debug_log_) {
    std::lock_guard<std::mutex> lock(g_context_mutex);
    WriteNnlmLog(true,
                 "NNLM> drain total=" + std::to_string(total) +
                     " drain_ms=" + std::to_string(drain_ms) + " L0=" +
                     std::to_string(first_len) + " N=" +
                     std::to_string(window_) + " K=" +
                     std::to_string(min_chars_),
                 {});
  }

  std::string reason = total == 0 ? "skip: empty" : "skip: pass";
  int best_at = -1;
  float best_score = 0.0f;
  std::vector<std::pair<int, float>> scored;
  std::string context;

  if (total > 0) {
    const int limit = total;

    bool marked = false;
    for (int k = 0; k < limit; ++k) {
      if (all[k]->comment().find(kMark) != std::string::npos) {
        marked = true;
        break;
      }
    }

    if (marked) {
      reason = "skip: already-marked";
    } else if (first_len < min_chars_) {
      reason = "skip: first_len=" + std::to_string(first_len) +
               " lt K=" + std::to_string(min_chars_);
    } else {
      // ② 尺子 = 第一候选汉字数；前 N 个里只有汉字数完全相同的才参与打分
      std::vector<int> eligible;
      for (int k = 0; k < limit; ++k) {
        if (IsSentence(all[k]) && HanziCount(all[k]->text()) == first_len) {
          eligible.push_back(k);
        }
      }
      if (eligible.size() < 2) {
        reason = "skip: no-peer len=" + std::to_string(first_len) +
                 " n=" + std::to_string(limit);
      } else if (!EnsureModel()) {
        reason = "skip: no model";
      } else {
        {
          std::lock_guard<std::mutex> lock(g_context_mutex);
          context = g_context;
        }
        int picked = -1;
        for (int idx : eligible) {
          float score = 0.0f;
          if (!ScoreText(model_.get(), context, all[idx]->text(), &score)) {
            scored.emplace_back(idx, std::numeric_limits<float>::quiet_NaN());
            continue;
          }
          scored.emplace_back(idx, score);
          if (picked < 0 || score > best_score) {
            picked = idx;
            best_score = score;
          }
        }
        if (picked <= 0) {
          reason = "skip: first-is-best len=" + std::to_string(first_len) +
                   " sent=" + std::to_string(eligible.size());
        } else {
          // ③ 只把最高分那条挪到首位，其余原序后移
          best_at = picked;
          order.clear();
          order.push_back(picked);
          for (int m = 0; m < total; ++m) {
            if (m != picked) order.push_back(m);
          }
          if (auto* phrase = dynamic_cast<rime::Phrase*>(all[picked].get())) {
            const std::string previous = phrase->comment();
            phrase->set_comment(previous.empty() ? std::string(kMark)
                                                 : (std::string(kMark) + " " + previous));
          }
          char buf[192];
          snprintf(buf, sizeof(buf), "reorder len=%d sent=%d pick=%d score=%.3f",
                   first_len, static_cast<int>(eligible.size()), picked, best_score);
          reason = buf;
        }
      }
    }
  }

  SetStatus(reason);

  // ④ 调试日志（仅 debug 版）：每条都写
  if (debug_log_) {
    const auto finished = std::chrono::steady_clock::now();
    const double ms = std::chrono::duration<double, std::milli>(finished - started).count();
    std::string input;
    {
      std::lock_guard<std::mutex> lock(g_context_mutex);
      input = g_input;
    }
    char head[512];
    snprintf(head, sizeof(head),
             "NNLM# in=%s ctx=%s total=%d N=%d K=%d L0=%d sent=%d pick=%d ms=%.2f why=%s",
             input.c_str(), Shorten(context, 8).c_str(), total, window_, min_chars_,
             first_len, static_cast<int>(scored.size()), best_at, ms, reason.c_str());
    std::vector<std::string> lines;
    for (size_t k = 0; k < scored.size(); ++k) {
      const int idx = scored[k].first;
      const float sc = scored[k].second;
      const std::string sctext = std::isnan(sc) ? std::string("nan") : std::to_string(sc);
      char line[512];
      snprintf(line, sizeof(line), "  cand[%d] hz=%d %s score=%s <<%s>>", idx,
               HanziCount(all[idx]->text()), (idx == best_at ? "PICK" : "    "),
               sctext.c_str(), Shorten(all[idx]->text(), 24).c_str());
      lines.emplace_back(line);
    }
    if (g_debug_log) {
      WriteNnlmLog(true, head, lines);
      LOG(INFO) << head;
    }
  }

  // 源已被收干、且不再使用：只从自己的数组输出（不委派回源）
  return rime::New<BufferedTranslation>(std::move(all), std::move(order),
                                        nullptr);
}

}  // namespace nnlm
}  // namespace bamboo

// ---------------------------------------------------------------------------
// JNI：Kotlin 侧每次选区变化把「光标前上文」写进来，并顺手取回最近一次决策摘要
// （C++ 里没法调 Timber，所以由 Kotlin 拿到摘要后自己打日志）。
// ---------------------------------------------------------------------------
#include <jni.h>

extern "C" void bamboo_nnlm_set_context(const char* utf8);
extern "C" void bamboo_nnlm_set_input(const char* utf8);
extern "C" const char* bamboo_nnlm_get_status();

namespace {

// Java String（UTF-16，可能是代理对）→ 标准 UTF-8。
std::string Utf16ToUtf8(const jchar* chars, jsize length) {
  std::string out;
  out.reserve(static_cast<size_t>(length) * 3);
  for (jsize i = 0; i < length; ++i) {
    uint32_t cp = chars[i];
    if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < length) {
      const uint32_t low = chars[i + 1];
      if (low >= 0xDC00 && low <= 0xDFFF) {
        cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
        ++i;
      }
    }
    if (cp < 0x80) {
      out.push_back(static_cast<char>(cp));
    } else if (cp < 0x800) {
      out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else if (cp < 0x10000) {
      out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else {
      out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
  }
  return out;
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_NnlmContext_setEditorContextNative(JNIEnv* env,
                                                             jclass /*clazz*/,
                                                             jstring text) {
  std::string utf8;
  if (text != nullptr) {
    const jsize length = env->GetStringLength(text);
    const jchar* chars = env->GetStringChars(text, nullptr);
    if (chars != nullptr) {
      utf8 = Utf16ToUtf8(chars, length);
      env->ReleaseStringChars(text, chars);
    }
  }
  bamboo::nnlm::bamboo_nnlm_set_editor_context(utf8.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_osfans_trime_core_NnlmContext_setNative(JNIEnv* env, jclass /*clazz*/, jstring text) {
  std::string utf8;
  if (text != nullptr) {
    const jsize length = env->GetStringLength(text);
    const jchar* chars = env->GetStringChars(text, nullptr);
    if (chars != nullptr) {
      utf8 = Utf16ToUtf8(chars, length);
      env->ReleaseStringChars(text, chars);
    }
  }
  bamboo_nnlm_set_context(utf8.c_str());

  const char* status = bamboo_nnlm_get_status();
  return env->NewStringUTF(status ? status : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_osfans_trime_core_NnlmContext_setNative2(JNIEnv* env, jclass /*clazz*/,
                                                  jstring input, jstring context) {
  auto to_utf8 = [env](jstring text) {
    std::string out;
    if (text != nullptr) {
      const jsize length = env->GetStringLength(text);
      const jchar* chars = env->GetStringChars(text, nullptr);
      if (chars != nullptr) {
        out = Utf16ToUtf8(chars, length);
        env->ReleaseStringChars(text, chars);
      }
    }
    return out;
  };
  const std::string input_utf8 = to_utf8(input);
  const std::string context_utf8 = to_utf8(context);
  bamboo_nnlm_set_input(input_utf8.c_str());
  bamboo_nnlm_set_context(context_utf8.c_str());

  const char* status = bamboo_nnlm_get_status();
  return env->NewStringUTF(status ? status : "");
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_NnlmContext_setDebugNative(JNIEnv* /*env*/, jclass /*clazz*/,
                                                      jboolean on) {
  bamboo::nnlm::bamboo_nnlm_set_debug(on ? 1 : 0);
}
