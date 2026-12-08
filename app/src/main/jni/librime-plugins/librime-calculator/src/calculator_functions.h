#ifndef RIME_CALCULATOR_FUNCTIONS_H_
#define RIME_CALCULATOR_FUNCTIONS_H_

#include <functional>
#include <map>
#include <string>
#include <vector>

namespace rime {

using CalcFunc = std::function<std::string(const std::vector<std::string>&)>;

struct FuncInfo {
  CalcFunc impl;
  std::string desc;
  std::string
      param_names;  // custom param names, e.g. "a1,q,n"; empty = auto a,b,c...
  int min_args;
  int max_args;     // -1 = variadic
  bool need_quote;  // auto-quote string params (base, unit)
};

extern const std::map<std::string, double> kConstants;
extern const std::map<std::string, FuncInfo> kCalcFunctions;

}  // namespace rime

#endif  // RIME_CALCULATOR_FUNCTIONS_H_
