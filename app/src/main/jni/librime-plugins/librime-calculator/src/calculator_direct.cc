#include <X11/keysym.h>

#include <rime/context.h>
#include <rime/engine.h>
#include <rime/key_event.h>
#include <rime/segmentation.h>
#include <rime/translation.h>

#include "calculator_direct.h"
#include "calculator_translator.h"

namespace rime {

namespace {

// 计算器键盘只会送出可见 ASCII 字符（0x20 除外，空格单独处理）。
bool IsExpressionKey(int ch) {
  return ch > 0x20 && ch < 0x7f;
}

// 复用已有的计算器翻译器求值：常量、函数、括号参数与数字格式化
// 全部沿用 V 模式的实现，保证计算模式与 V 模式结果一致。
an<Translation> EvaluateExpression(Engine* engine, const string& input) {
  CalculatorTranslator translator(Ticket(engine, "", "calculator_translator"));
  Segment segment;
  segment.start = 0;
  segment.end = input.length();
  segment.tags.insert("calculator");
  return translator.Query(input, segment);
}

}  // namespace

CalculatorModeProcessor::CalculatorModeProcessor(const Ticket& ticket)
    : Processor(ticket) {}

ProcessResult CalculatorModeProcessor::ProcessKeyEvent(
    const KeyEvent& key_event) {
  Context* context = engine_->context();
  if (!context || !context->get_option(kCalculatorModeOption))
    return kNoop;
  if (key_event.ctrl() || key_event.alt() || key_event.super() ||
      key_event.release())
    return kNoop;

  const int ch = key_event.keycode();
  switch (ch) {
    case XK_BackSpace:
      if (context->input().empty())
        return kNoop;
      context->PopInput();
      return kAccepted;
    case XK_Escape:
      if (context->input().empty())
        return kNoop;
      context->Clear();
      return kAccepted;
    case XK_Return:
    case XK_KP_Enter:
    case XK_equal:
    case XK_space:
      if (context->input().empty())
        return kNoop;
      CommitExpression(context);
      return kAccepted;
    default:
      break;
  }
  if (!IsExpressionKey(ch))
    return kNoop;
  context->PushInput(static_cast<char>(ch));
  return kAccepted;
}

void CalculatorModeProcessor::CommitExpression(Context* context) {
  const string input = context->input();
  string result;
  if (auto translation = EvaluateExpression(engine_, input)) {
    if (!translation->exhausted()) {
      if (auto candidate = translation->Peek())
        result = candidate->text();
    }
  }
  context->Clear();
  // 求值失败时翻译器会给出「解析失败/执行错误」之类的占位文本，
  // 这类文本不能当计算结果上屏。
  const bool is_error = result.empty() || result == "解析失败" ||
                        result.rfind("错误", 0) == 0 ||
                        result.rfind("函数", 0) == 0;
  if (!is_error)
    engine_->CommitText(result);
}

CalculatorSegmentor::CalculatorSegmentor(const Ticket& ticket)
    : Segmentor(ticket) {}

bool CalculatorSegmentor::Proceed(Segmentation* segmentation) {
  Context* context = engine_->context();
  if (!context || !context->get_option(kCalculatorModeOption))
    return true;
  if (segmentation->HasFinishedSegmentation())
    return true;
  const size_t start = segmentation->GetCurrentStartPosition();
  const string& input = segmentation->input();
  if (start >= input.length())
    return true;
  Segment segment(static_cast<int>(start), static_cast<int>(input.length()));
  // 用私有标签而不是 "calculator"：万象等方案自带的 lua 计算器会响应
  // "calculator" 标签并混进「解析失败」占位候选；直算翻译器并不依赖标签。
  segment.tags.insert("_bamboo_calc");
  segmentation->AddSegment(std::move(segment));
  return true;
}

CalculatorDirectTranslator::CalculatorDirectTranslator(const Ticket& ticket)
    : Translator(ticket) {}

an<Translation> CalculatorDirectTranslator::Query(const string& input,
                                                  const Segment& segment) {
  (void)segment;
  Context* context = engine_->context();
  if (!context || !context->get_option(kCalculatorModeOption))
    return nullptr;
  if (input.empty())
    return nullptr;
  return EvaluateExpression(engine_, input);
}

}  // namespace rime
