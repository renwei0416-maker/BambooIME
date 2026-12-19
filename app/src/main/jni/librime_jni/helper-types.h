#pragma once

#include <rime_api.h>
#include <utf8.h>

#include <cstdint>
#include <cstring>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

class SchemaItem {
 public:
  std::string schemaId;
  std::string name;

  explicit SchemaItem(const RimeSchemaListItem& item)
      : schemaId(item.schema_id), name(item.name ? item.name : "") {}

  static std::vector<SchemaItem> fromCList(const RimeSchemaList& list) {
    std::vector<SchemaItem> result;
    result.reserve(list.size);
    for (int i = 0; i < list.size; ++i) {
      const SchemaItem item{list.list[i]};
      result.emplace_back(item);
    }
    return std::move(result);
  }
};

class CommitProto {
 public:
  std::optional<std::string> text;

  CommitProto() = default;

  explicit CommitProto(const RimeCommit* commit) : text(commit->text) {}
};

class CandidateProto {
 public:
  std::string text;
  std::string comment;
  std::string type;
  std::string label;

  CandidateProto() = default;
  explicit CandidateProto(const RimeCandidate& c)
      : text(c.text),
        comment(c.comment ? c.comment : ""),
        type(c.type ? c.type : "") {}
};

class CompositionProto {
 public:
  int length = 0;
  int cursorPos = 0;
  int selStart = 0;
  int selEnd = 0;
  std::optional<std::string> preedit;
  std::optional<std::string> commitTextPreview;
  std::optional<std::string> sourcePreedit;
  int sourceCursorPos = 0;
  int sourceSelStart = 0;
  int sourceSelEnd = 0;
};

class MenuProto {
 public:
  int pageSize = 0;
  int pageNumber = 0;
  bool isLastPage = false;
  int highlightedCandidateIndex = 0;
  std::vector<CandidateProto> candidates;
  std::string selectKeys;
  std::vector<std::string> selectLabels;
};

// trime 的预编辑属性（length/cursor_pos/sel_start/sel_end）以 UTF-16 码元计
// （RimeProto.kt 与 PreeditUi 按下标操作），这里必须和 utf8::distance 的码点数区分开：
// 二者对 BMP 内字符相等，对扩展平面字符（如 U+26B99）会差 1，直接用码点数会错位。
static inline int utf16_distance(const char* start, const char* end) {
  // 不依赖 utf8cpp 的 unchecked::count（不同版本接口不一致），直接按首字节判断码点长度：
  // 4 字节 UTF-8 = 扩展平面码点（U+10000 以上），在 UTF-16 里占 2 个码元；其余占 1 个。
  int utf16_length = 0;
  for (const char* p = start; p < end;) {
    unsigned char c = static_cast<unsigned char>(*p);
    int len = (c < 0x80) ? 1 : (c < 0xE0) ? 2 : (c < 0xF0) ? 3 : 4;
    if (p + len > end) break;  // 防御：不完整的序列到此为止
    utf16_length += (len == 4) ? 2 : 1;
    p += len;
  }
  return utf16_length;
}

class ContextProto {
 public:
  CompositionProto composition;
  MenuProto menu;
  std::string input;
  int caretPos = 0;

  ContextProto() = default;

  ContextProto(const RimeContext* context, std::string_view input,
               int caretPos) {
    this->input = input;
    this->caretPos = caretPos;
    if (context->composition.length > 0) {
      auto& c = context->composition;
      auto t = c.preedit;
      composition.length = utf16_distance(t, t + c.length);
      composition.cursorPos = utf16_distance(t, t + c.cursor_pos);
      composition.selStart = utf16_distance(t, t + c.sel_start);
      composition.selEnd = utf16_distance(t, t + c.sel_end);
      composition.preedit = t;
      if (context->commit_text_preview) {
        composition.commitTextPreview = context->commit_text_preview;
      }
      if (context->source_preedit) {
        auto s = context->source_preedit;
        composition.sourcePreedit = s;
        composition.sourceCursorPos =
            utf16_distance(s, s + context->source_caret_pos);
        composition.sourceSelStart =
            utf16_distance(s, s + context->source_sel_start);
        composition.sourceSelEnd =
            utf16_distance(s, s + context->source_sel_end);
      }
    }
    if (context->menu.num_candidates > 0) {
      auto& m = context->menu;
      menu.pageSize = m.page_size;
      menu.pageNumber = m.page_no;
      menu.isLastPage = m.is_last_page;
      menu.highlightedCandidateIndex = m.highlighted_candidate_index;
      auto selectKeysSize = m.select_keys ? strlen(m.select_keys) : 0;
      auto& destCandidates = menu.candidates;
      destCandidates.reserve(m.num_candidates);
      for (int i = 0; i < m.num_candidates; ++i) {
        std::string label;
        if (i < m.page_size && RIME_PROVIDED(context, select_labels)) {
          label = context->select_labels[i];
        } else if (i < selectKeysSize) {
          label = std::string(1, m.select_keys[i]);
        } else {
          label = std::to_string((i + 1) % 10);
        }
        menu.selectLabels.emplace_back(label);
        const auto& candidate = m.candidates[i];
        destCandidates.emplace_back();
        destCandidates.back().text = candidate.text;
        if (candidate.comment) {
          destCandidates.back().comment = candidate.comment;
        }
        if (candidate.type) {
          destCandidates.back().type = candidate.type;
        }
        destCandidates.back().label = label;
      }
      menu.selectKeys = m.select_keys ? m.select_keys : "";
    }
  }
};

class StatusProto {
 public:
  std::string schemaId;
  std::string schemaName;
  bool isDisabled = false;
  bool isComposing = false;
  bool isAsciiMode = false;
  bool isFullShape = false;
  bool isSimplified = false;
  bool isTraditional = false;
  bool isAsciiPunct = false;

  StatusProto() = default;

  explicit StatusProto(const RimeStatus* status)
      : schemaId(status->schema_id),
        schemaName(status->schema_name ? status->schema_name : ""),
        isDisabled(status->is_disabled),
        isComposing(status->is_composing),
        isAsciiMode(status->is_ascii_mode),
        isFullShape(status->is_full_shape),
        isSimplified(status->is_simplified),
        isTraditional(status->is_traditional),
        isAsciiPunct(status->is_ascii_punct) {}
};
