#ifndef RIME_CALCULATOR_DIRECT_H_
#define RIME_CALCULATOR_DIRECT_H_

#include <rime/processor.h>
#include <rime/segmentor.h>
#include <rime/translator.h>

namespace rime {

class Context;

// 计算模式选项：前端切到计算器键盘时打开，离开键盘/输入法时关闭。
// 以 "_" 开头属于 librime 的临时选项，不会被写进用户配置，
// 切换方案时也会由 librime 自动清理。
constexpr char kCalculatorModeOption[] = "_bamboo_calc";

// 计算模式处理器：计算器键盘送来的数字、运算符、括号、字母在这里
// 写进 Rime 输入缓冲（不再依赖方案 alphabet 是否包含这些字符），
// 退格删除字符，回车/等号/空格把当前算式的结果直接上屏。
class CalculatorModeProcessor : public Processor {
 public:
  explicit CalculatorModeProcessor(const Ticket& ticket);
  ProcessResult ProcessKeyEvent(const KeyEvent& key_event) override;

 private:
  // 对输入缓冲里的整个算式求值并上屏；求值失败时只清空输入。
  void CommitExpression(Context* context);
};

// 计算模式分段器：选项打开时把整段输入作为一个未确定段，
// 让翻译器（包括直算翻译器）每次都能看到完整算式。
class CalculatorSegmentor : public Segmentor {
 public:
  explicit CalculatorSegmentor(const Ticket& ticket);
  bool Proceed(Segmentation* segmentation) override;
};

// 直算翻译器：选项打开时不做 V 前缀判断、也不要求 calculator 标签，
// 直接对整段输入求值，把结果作为候选实时显示。
class CalculatorDirectTranslator : public Translator {
 public:
  explicit CalculatorDirectTranslator(const Ticket& ticket);
  an<Translation> Query(const string& input,
                        const Segment& segment) override;
};

}  // namespace rime

#endif  // RIME_CALCULATOR_DIRECT_H_
