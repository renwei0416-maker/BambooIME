#ifndef BAMBOO_NNLM_FILTER_H_
#define BAMBOO_NNLM_FILTER_H_

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

#include <rime/common.h>
#include <rime/filter.h>

namespace bamboo {
namespace nnlm {

struct Model;

// 用神经网络语言模型在「前 window_ 条候选」里挑一条最通顺的挪到第一位。
// 只重排，不增删候选、不改候选文本、不改 quality；不重排时原样返回原 translation 对象。
class NnlmFilter : public rime::Filter {
 public:
  explicit NnlmFilter(const rime::Ticket& ticket);
  ~NnlmFilter() override;

  rime::an<rime::Translation> Apply(rime::an<rime::Translation> translation,
                                   rime::CandidateList* candidates) override;

  bool AppliesToSegment(rime::Segment* segment) override { return true; }

 private:
  bool EnsureModel();
  // 按 model_kind_ 决定尝试哪些模型文件（auto / wtnn / wechat）。
  std::vector<std::string> ModelCandidates(const std::string& from_config) const;

  bool enabled_ = true;      // 缺省开：custom 里没写 nnlm/enabled 时按启用处理
  bool debug_log_ = true;    // 是否把每次决策写进 rime 日志（custom: nnlm/debug_log）
  int min_chars_ = 4;        // 少于这么多字不重排（custom: nnlm/min_chars）
  int window_ = 6;           // 只看前 N 条候选（取自 translator/max_sentences）
  std::string model_kind_;   // auto / wtnn / wechat（custom: nnlm/model_kind）
  std::string model_path_;   // 实际加载成功的模型路径
  std::shared_ptr<Model> model_;
  int64_t last_model_try_ms_ = 0;  // 模型加载失败后的退避重试时间戳
};

}  // namespace nnlm
}  // namespace bamboo

#endif  // BAMBOO_NNLM_FILTER_H_
