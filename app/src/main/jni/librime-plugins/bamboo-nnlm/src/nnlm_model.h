// 字级神经网络语言模型：给整句候选打分。
//
// 支持两种模型文件，结构与权重完全一致，只有容器不同：
//   - WTNN（自家训练导出，权重为 f16）
//   - 微信输入法 nlrgpt2_nnlm.bin（TFLite flatbuffer，权重为 f32）
//
// 结构：3 层 GPT-2，d=256，4 头，FF=1024，最长 512 位置，词表按模型文件自带。
#ifndef BAMBOO_NNLM_MODEL_H_
#define BAMBOO_NNLM_MODEL_H_

#include <string>
#include <vector>

namespace bamboo {
namespace nnlm {

struct Model;

// 读取模型文件；失败返回 nullptr（原因可通过 LastError() 取得）。
Model* Load(const std::string& path);
void Free(Model* model);

// 上一次 Load 失败的原因，供日志使用。
const std::string& LastError();

int VocabSize(const Model* model);

// 给定光标前的上下文和候选文本，算出该文本的对数似然之和（越大越通顺）。
// 序列按 [BOS] + context（最多 24 字）+ text 喂入，只累加 text 每个字的 logP；
// 上下文只作为条件，不参与计分。UTF-8 输入，模型不认识的字按 UNK 处理。
// 成功返回 true 并写入 *score；模型不可用 / 文本为空 / 序列超长返回 false。
bool ScoreText(const Model* model, const std::string& context,
               const std::string& text, float* score);

// 批量打分：同一段上文 + 多条候选。上文前缀只前向一次，随后每条候选各自续算。
// texts 与 scores 一一对应；返回 false 表示模型不可用或输入非法。
bool ScoreMany(const Model* model, const std::string& context,
               const std::vector<std::string>& texts,
               std::vector<float>* scores);

}  // namespace nnlm
}  // namespace bamboo

#endif  // BAMBOO_NNLM_MODEL_H_
