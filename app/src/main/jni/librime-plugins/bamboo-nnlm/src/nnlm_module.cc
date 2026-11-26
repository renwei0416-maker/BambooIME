#include <rime/common.h>
#include <rime/component.h>
#include <rime/registry.h>
#include <rime_api.h>

#include "nnlm_filter.h"

namespace {

void rime_bamboo_nnlm_initialize() {
  // 长句重排的候选排序已改由 lua filter（bamboo_nnlm.lua）承担。
  // 这里**不再注册 nnlm_filter**：旧 custom 里若还残留 `nnlm_filter@nnlm`
  // 接线，librime 只会 warn 然后跳过，不会把 C++ filter 拉进管线。
  // 本模块现在只负责提供批量打分 C API：bamboo_nnlm_score_many()。
}

void rime_bamboo_nnlm_finalize() {}

}  // namespace

RIME_REGISTER_MODULE(bamboo_nnlm)
