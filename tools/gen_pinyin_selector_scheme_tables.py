# -*- coding: utf-8 -*-
"""从打字练习模块的双拼数据生成拼音选择器码表 PinyinSelectorSchemeTables.kt。

数据来源：app/src/main/assets/practice/dp/*.json（8 套双拼，键为「汉字|无调拼音」，
值为两键方案码；零声母两键音节另有「全拼」备选写法）。

生成内容：每套方案的声母表、韵母表、零声母表，以及「j/q/x/y 后的 u 是否按 ü 查表」
标记。练习数据没有覆盖到的韵母（van / vn / ii）和零声母（ei / eng）按同方案规则补齐。
改练习数据后重新运行本脚本即可。运行环境：Python 3，仅用标准库。
"""
import json
import os
import re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DP = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'practice', 'dp')
PINYIN_KT = os.path.join(
    ROOT, 'app', 'src', 'main', 'java', 'com', 'osfans', 'trime', 'ime', 'pinyinselector', 'PinyinSelectorPinYin.kt'
)
OUT = os.path.join(
    ROOT, 'app', 'src', 'main', 'java', 'com', 'osfans', 'trime', 'ime', 'pinyinselector', 'PinyinSelectorSchemeTables.kt'
)

# (Kotlin 常量名, 练习数据文件名, 方案显示名)
SCHEMES = [
    ('ZRM', 'zrm', '自然码'),
    ('FLYPY', 'flypy', '小鹤双拼'),
    ('SOGOU', 'sogou', '搜狗双拼'),
    ('MICROSOFT', 'mspy', '微软双拼'),
    ('ZHINENG_ABC', 'znabc', '智能ABC'),
    ('ZIGUANG', 'ziguang', '紫光双拼'),
    ('GUOBIAO', 'gbpy', '国标双拼'),
    ('SHOUDAO', 'sdpy', '首道双拼'),
]

INITIALS = [
    'zh', 'ch', 'sh', 'b', 'p', 'm', 'f', 'd', 't', 'n', 'l',
    'g', 'k', 'h', 'j', 'q', 'x', 'r', 'z', 'c', 's', 'y', 'w',
]
ZERO2 = ('ai', 'ei', 'ao', 'ou', 'an', 'en', 'er')
# 练习数据里只有这 10 个零声母音节；ei / eng 按规则补齐。
ZERO_PINYIN = ('a', 'ai', 'an', 'ang', 'ao', 'e', 'ei', 'en', 'eng', 'er', 'o', 'ou')


def split_pinyin(py):
    for ini in INITIALS:
        if py.startswith(ini):
            return ini, py[len(ini):]
    return '', py


def load_codes(slug):
    path = os.path.join(DP, slug + '.json')
    with open(path, encoding='utf-8') as f:
        raw = json.load(f)
    codes = {}
    for key, value in raw.items():
        if '|' not in key:
            continue
        py = key.split('|', 1)[1]
        vals = value if isinstance(value, list) else [value]
        vals = [v for v in vals if isinstance(v, str)]
        if not vals:
            continue
        if py in codes and codes[py] != vals:
            raise SystemExit('练习数据冲突: %s %s %r != %r' % (slug, py, codes[py], vals))
        codes[py] = vals
    return codes


def derive(slug, codes):
    # 判定 j/q/x/y 后的 u 用 ü 键：同一书写韵母 u 在 ju 与 bu 上的韵母键不同。
    if 'ju' not in codes or 'bu' not in codes:
        raise SystemExit('%s 缺少 ju / bu，无法判定 ü 键' % slug)
    jqxy_umlaut = codes['ju'][0][1] != codes['bu'][0][1]

    def final_key(initial, rest):
        # 只有单韵母 u 在 j/q/x/y 后才可能用 ü 键；ue / uan / un 在 8 套练习数据里
        # 均与同书写的韵母同键（jue 与 lve 在首道里各用各的键，所以不合并）。
        if jqxy_umlaut and initial[:1] in 'jqxy' and rest == 'u':
            return 'v'
        return rest

    initials, finals, zero = {}, {}, {}
    for py in sorted(codes):
        main = codes[py][0]
        ini, rest = split_pinyin(py)
        if ini == '':
            zero[py] = main
            continue
        if len(main) != 2:
            raise SystemExit('%s %s 双拼码不是两键: %r' % (slug, py, main))
        if ini in initials and initials[ini] != main[0]:
            raise SystemExit('%s 声母冲突 %s: %s vs %s' % (slug, ini, initials[ini], main[0]))
        initials[ini] = main[0]
        f = final_key(ini, rest)
        if f in finals and finals[f] != main[1]:
            raise SystemExit('%s 韵母冲突 %s: %s vs %s' % (slug, f, finals[f], main[1]))
        finals[f] = main[1]

    # 练习数据没出现的韵母：van / vn / ii 分别同 uan / un / i。
    for name, alias in (('van', 'uan'), ('vn', 'un'), ('ii', 'i')):
        if name not in finals and alias in finals:
            finals[name] = finals[alias]

    # 补齐零声母 ei / eng。
    def fill_zero(p):
        if slug == 'sdpy':
            # 首道双拼的零声母在练习数据里是逐条规则的结果；缺项按生成器回退规则补。
            return p if len(p) == 2 else p[:2]
        if slug in ('flypy', 'zrm', 'gbpy'):
            # a/e/o 以及 ai / ang 等：首字母 + 整音节韵母键；er 用 e + r。
            rest = 'r' if p == 'er' else p
            key = finals.get(rest)
            if key is None:
                raise SystemExit('%s 无法补零声母 %s' % (slug, p))
            return p[0] + key
        # sogou / mspy / znabc / ziguang：o + 韵母键；er 用练习数据里 er 的固定键。
        if p == 'er':
            if 'er' not in zero:
                raise SystemExit('%s 无法补零声母 er' % slug)
            return zero['er']
        key = finals.get(p)
        if key is None:
            raise SystemExit('%s 无法补零声母 %s' % (slug, p))
        return 'o' + key

    for p in ZERO_PINYIN:
        if p in zero:
            continue
        primary = fill_zero(p)
        if slug == 'sdpy' and p in ('er',):
            primary = 'er'
        zero[p] = primary

    # 校验练习数据自身可被推导规则复现（主码 + 零声母全拼备选）。
    for py, vals in codes.items():
        ini, rest = split_pinyin(py)
        if ini == '':
            primary = zero.get(py)
        elif py in zero:
            primary = zero[py]
        else:
            primary = initials.get(ini, '') + finals.get(final_key(ini, rest), '')
        expected = vals[0]
        if primary != expected:
            if len(py) == 1:
                continue
            raise SystemExit('%s %s 推导 %r != 练习 %r' % (slug, py, primary, expected))
        alt = pinyin_alt = None
        if py in ZERO2 and primary != py:
            alt = [primary, py]
        else:
            alt = [primary]
        if alt != vals:
            raise SystemExit('%s %s 备选 %r != 练习 %r' % (slug, py, alt, vals))

    return {
        'initials': {k: initials[k] for k in sorted(initials)},
        'finals': {k: finals[k] for k in sorted(finals)},
        'zero': {k: zero[k] for k in sorted(zero)},
        'jqxyUmlaut': jqxy_umlaut,
    }


def verify_all_pinyin(tables):
    src = open(PINYIN_KT, encoding='utf-8').read()
    m = re.search(r'val allPinyin\s*=\s*setOf\((.*?)\n\s*\)', src, re.S)
    if not m:
        raise SystemExit('无法解析 PinyinSelectorPinYin.allPinyin')
    syllables = re.findall(r'"([^"]+)"', m.group(1))
    for name, _, _ in SCHEMES:
        t = tables[name]
        for py in syllables:
            ini, rest = split_pinyin(py)
            if py in t['zero']:
                continue
            if len(py) == 1:
                continue
            f = rest
            if t['jqxyUmlaut'] and ini[:1] in 'jqxy' and rest == 'u':
                f = 'v'
            if ini not in t['initials'] or f not in t['finals']:
                raise SystemExit('%s 无法编码音节 %r (声母=%r 韵母=%r)' % (name, py, ini, f))


def fmt_char_map(m):
    items = ', '.join('"%s" to %s' % (k, "'%s'" % (v if v != "'" else "\\'")) for k, v in m.items())
    return 'mapOf(' + items + ')'


def fmt_str_map(m):
    items = ', '.join('"%s" to "%s"' % (k, v) for k, v in m.items())
    return 'mapOf(' + items + ')'


def emit(tables):
    lines = [
        'package com.osfans.trime.ime.pinyinselector',
        '',
        '// 本文件由 tools/gen_sidebar_scheme_tables.py 生成，请勿手动修改。',
        '// 数据来源：app/src/main/assets/practice/dp/*.json（打字练习模块的 8 套双拼数据）。',
        '// 声母 / 韵母 / 零声母从练习数据推导；练习数据未覆盖的 van / vn / ii 与零声母 ei / eng',
        '// 按同方案规则补齐。只覆盖有练习数据的 8 套方案（与 CorrectionPrefs.DOUBLE_SCHEMES 一致），',
        '// 其它方案（拼音加加 / 乱序17 / 蓝天 / 大牛 / 万象双拼）保持原样，不做编码转换。',
        '',
        '/** 一个双拼方案的编码表（不含全拼）。zero 为零声母整音节 → 主码。 */',
        'internal class DoublePinyinTable(',
        '    val initials: Map<String, Char>,',
        '    val finals: Map<String, Char>,',
        '    val zero: Map<String, String>,',
        '    /** j/q/x/y 后的单韵母 u 是否用 ü（v）键（ju 与 bu 的韵母键不同时为 true）。 */',
        '    val jqxyUmlaut: Boolean,',
        ')',
        '',
        'internal object PinyinSelectorSchemeTables {',
    ]
    for name, slug, label in SCHEMES:
        t = tables[name]
        lines += [
            '',
            '    /** %s（%s）。 */' % (label, slug),
            '    val %s = DoublePinyinTable(' % name,
            '        initials = %s,' % fmt_char_map(t['initials']),
            '        finals = %s,' % fmt_char_map(t['finals']),
            '        zero = %s,' % fmt_str_map(t['zero']),
            '        jqxyUmlaut = %s,' % ('true' if t['jqxyUmlaut'] else 'false'),
            '    )',
        ]
    lines += ['}', '']
    with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(lines))


def main():
    tables = {}
    for name, slug, label in SCHEMES:
        codes = load_codes(slug)
        tables[name] = derive(slug, codes)
        t = tables[name]
        print('%-12s %-8s pinyin=%-4d initials=%-2d finals=%-2d zero=%-2d jqxyUmlaut=%s' % (
            name, label, len(codes), len(t['initials']), len(t['finals']), len(t['zero']), t['jqxyUmlaut']))
    verify_all_pinyin(tables)
    emit(tables)
    print('written', os.path.relpath(OUT, ROOT))


if __name__ == '__main__':
    main()
