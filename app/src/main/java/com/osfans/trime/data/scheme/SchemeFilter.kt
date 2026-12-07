/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

/**
 * L1 噪音过滤：决定远端/本地快照里哪些路径参与同步。
 *
 * 规则见 `docs/scheme-sync-design.md` §5。远端与本地必须用同一过滤器，
 * 否则「本地有、远端无」会被误判成删除。
 */
class SchemeFilter(
    extraExcludes: List<String> = emptyList(),
) {
    private val extras: List<Glob> = extraExcludes.mapNotNull { Glob.compile(it) }

    /** [path] 为相对包根的路径，使用 `/` 分隔。 */
    fun keep(path: String): Boolean {
        val normalized = path.replace('\\', '/').trim('/')
        if (normalized.isBlank()) return false
        val segments = normalized.split('/')
        // 隐藏文件/目录：.git、.github、.bamboo-scheme.json、.staging 等一律不动
        if (segments.any { it.startsWith(".") }) return false
        val name = segments.last()
        // 本应用的方案选择文件由应用自己维护，永不被上游覆盖
        if (name == "default.custom.yaml") return false
        val dirs = segments.dropLast(1)
        if (dirs.any { it in EXCLUDED_DIRS }) return false
        if (GLOBAL_FILE_GLOBS.any { it.matches(name, name) }) return false
        // others/ 里只保留 yaml（其余是语料和图片，体积最大）
        if (dirs.contains("others") && !name.endsWith(".yaml")) return false
        if (extras.any { it.matches(normalized, name) }) return false
        return true
    }

    private class Glob private constructor(
        private val regex: Regex,
        private val basenameOnly: Boolean,
    ) {
        fun matches(path: String, name: String): Boolean =
            regex.matches(if (basenameOnly) name else path)

        companion object {
            fun compile(glob: String): Glob? {
                val trimmed = glob.trim()
                if (trimmed.isEmpty()) return null
                val basenameOnly = !trimmed.contains('/')
                return Glob(Regex(toRegex(trimmed)), basenameOnly)
            }

            private fun toRegex(glob: String): String {
                val builder = StringBuilder()
                var i = 0
                while (i < glob.length) {
                    val c = glob[i]
                    when (c) {
                        '*' -> {
                            if (i + 1 < glob.length && glob[i + 1] == '*') {
                                builder.append(".*")
                                i++
                            } else {
                                builder.append("[^/]*")
                            }
                        }
                        '?' -> builder.append("[^/]")
                        '.', '(', ')', '+', '|', '^', '$', '@', '%', '{', '}', '[', ']', '\\' ->
                            builder.append('\\').append(c)
                        else -> builder.append(c)
                    }
                    i++
                }
                return builder.toString()
            }
        }
    }

    companion object {
        private val EXCLUDED_DIRS = setOf(
            ".github", ".git", "build", "sync", "docs", "doc", "md", "readmeimg",
            "images", "img", "screenshots", "program", "scripts", "tools",
            "test", "tests", "recipes",
        )

        private val GLOBAL_FILE_GLOBS: List<Glob> = listOf(
            "*.md", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.webp", "*.svg", "*.ico",
            "*.exe", "*.msi", "*.dmg", "*.pkg", "*.zip", "*.7z", "*.tar.*",
            "*.ps1", "*.py", "*.js", "*.ts", "*.cs",
            "LICENSE", ".gitignore", "AGENTS.md", "CHANGELOG*",
            "weasel*.yaml", "squirrel*.yaml", "fcitx5.yaml", "user.yaml",
            "installation.yaml", "*.userdb",
        ).mapNotNull { Glob.compile(it) }
    }
}
