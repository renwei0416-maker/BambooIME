#include <rime/component.h>
#include <rime/registry.h>
#include <rime_api.h>

#include "calculator_direct.h"
#include "calculator_translator.h"
#include "digit_catcher.h"

using namespace rime;

static void rime_calculator_initialize() {
  Registry& r = Registry::instance();
  r.Register("calculator_translator", new Component<CalculatorTranslator>);
  r.Register("digit_catcher", new Component<DigitCatcher>);
  // Bamboo：计算器面板的计算模式。这三个组件不写进任何方案配置，
  // 由 librime 在构建引擎时按名字挂载（见 engine.cc），
  // 只有临时选项 _bamboo_calc 打开（前端切到 calculator 键盘）时才工作。
  r.Register("bamboo_calc_processor", new Component<CalculatorModeProcessor>);
  r.Register("bamboo_calc_segmentor", new Component<CalculatorSegmentor>);
  r.Register("bamboo_calc_translator", new Component<CalculatorDirectTranslator>);
}

static void rime_calculator_finalize() {}

RIME_REGISTER_MODULE(calculator)
