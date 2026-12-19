package com.itantra.app.core

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * "Ultra-compressed" text for the radio link.
 *
 * Indic text in UTF-8 costs 3 bytes per character. Every character of one message's script lies in a
 * 128-code-point Unicode block, so it is packed into ONE byte:
 *   0x00..0x7F  ASCII as is (spaces, digits, punctuation)
 *   0x80..0xFF  alphabet[b - 0x80]             (the language's 128-letter alphabet)
 *   0x1B, varint  any other code point        (escape; rare)
 * The packed bytes are then DEFLATE-compressed with a preset dictionary when that is smaller.
 * First byte of the result: 0 = packed only, 1 = packed + deflate.
 */
object TextPack {
    private const val ESC = 0x1B
    // Common bytes after packing (space, danda, matras, frequent consonants...) prime the deflater.
    private val DICT: ByteArray = buildList {
        repeat(4) { add(0x20) }
        for (b in 0x80..0xFF) add(b)
        add('.'.code); add(','.code); add('?'.code)
    }.map { it.toByte() }.toByteArray()

    fun pack(text: String, lang: Lang): ByteArray {
        val out = ByteArrayOutputStream(text.length + 4)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp < 0x80 && cp != ESC -> out.write(cp)
                lang.alphabetIndex[cp] != null -> out.write(0x80 + lang.alphabetIndex.getValue(cp))
                else -> {
                    out.write(ESC)
                    var v = cp
                    while (v >= 0x80) { out.write((v and 0x7F) or 0x80); v = v ushr 7 }
                    out.write(v)
                }
            }
        }
        return out.toByteArray()
    }

    fun unpack(bytes: ByteArray, lang: Lang): String {
        val sb = StringBuilder(bytes.size)
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            i++
            when {
                b == ESC -> {
                    var v = 0; var shift = 0
                    while (i < bytes.size) {
                        val x = bytes[i].toInt() and 0xFF; i++
                        v = v or ((x and 0x7F) shl shift); shift += 7
                        if (x and 0x80 == 0) break
                    }
                    sb.appendCodePoint(v)
                }
                b < 0x80 -> sb.append(b.toChar())
                else -> sb.appendCodePoint(lang.alphabet.getOrElse(b - 0x80) { 0xFFFD })
            }
        }
        return sb.toString()
    }

    fun encode(text: String, lang: Lang): ByteArray {
        val packed = pack(text, lang)
        val deflated = deflate(packed)
        return if (deflated.size < packed.size) byteArrayOf(1) + deflated else byteArrayOf(0) + packed
    }

    fun decode(bytes: ByteArray, lang: Lang): String {
        if (bytes.isEmpty()) return ""
        val body = bytes.copyOfRange(1, bytes.size)
        return unpack(if (bytes[0].toInt() == 1) inflate(body) else body, lang)
    }

    private fun deflate(data: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        d.setDictionary(DICT)
        d.setInput(data); d.finish()
        val buf = ByteArray(data.size + 64)
        val n = d.deflate(buf)
        d.end()
        return buf.copyOf(n)
    }

    private fun inflate(data: ByteArray): ByteArray {
        val inf = Inflater(true)
        inf.setDictionary(DICT)          // raw deflate: the dictionary is set up front, never requested
        inf.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(512)
        try {
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, n)
            }
        } finally {
            inf.end()
        }
        return out.toByteArray()
    }
}
