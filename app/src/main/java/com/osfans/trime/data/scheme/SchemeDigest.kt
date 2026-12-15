/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** 快照里 sha 的算法：git 仓库用 blob sha1，Release 资产用 sha256。 */
enum class ShaKind(
    val id: String,
) {
    GIT_BLOB_SHA1("git-sha1"),
    SHA256("sha256"),
    ;

    companion object {
        fun fromId(id: String?): ShaKind? = entries.firstOrNull { it.id == id }
    }
}

/**
 * 文件摘要计算。
 *
 * git 的 blob id 是 `sha1("blob " + 十进制大小 + "\0" + 文件原始字节)`，
 * 与 `git hash-object <file>` 结果一致，用来和 GitHub tree API 返回的 sha 直接比对。
 */
object SchemeDigest {
    private const val BUFFER_SIZE = 64 * 1024

    fun of(file: File, kind: ShaKind): String = when (kind) {
        ShaKind.GIT_BLOB_SHA1 -> gitBlobSha1(file)
        ShaKind.SHA256 -> sha256(file)
    }

    fun gitBlobSha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(("blob " + file.length() + "\u0000").toByteArray(Charsets.UTF_8))
        updateFromFile(digest, file)
        return digest.digest().toHex()
    }

    fun gitBlobSha1(bytes: ByteArray): String = blobDigest("SHA-1", bytes).toHex()

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        updateFromFile(digest, file)
        return digest.digest().toHex()
    }

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes)
        return digest.digest().toHex()
    }

    /** 从流计算 SHA-256；不关闭 [input]，由调用方负责释放。 */
    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        updateFromStream(digest, input)
        return digest.digest().toHex()
    }

    private fun blobDigest(algorithm: String, bytes: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance(algorithm)
        digest.update(("blob " + bytes.size + "\u0000").toByteArray(Charsets.UTF_8))
        digest.update(bytes)
        return digest.digest()
    }

    private fun updateFromFile(digest: MessageDigest, file: File) {
        file.inputStream().buffered(BUFFER_SIZE).use { input ->
            updateFromStream(digest, input)
        }
    }

    private fun updateFromStream(digest: MessageDigest, input: InputStream) {
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }

    private fun ByteArray.toHex(): String {
        val hex = "0123456789abcdef"
        val chars = CharArray(size * 2)
        for (i in indices) {
            val value = this[i].toInt() and 0xff
            chars[i * 2] = hex[value ushr 4]
            chars[i * 2 + 1] = hex[value and 0x0f]
        }
        return String(chars)
    }
}
