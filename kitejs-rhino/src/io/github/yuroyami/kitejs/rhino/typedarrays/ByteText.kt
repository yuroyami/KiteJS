/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino.typedarrays

import io.github.yuroyami.kitejs.rhino.Context
import io.github.yuroyami.kitejs.rhino.EcmaError
import io.github.yuroyami.kitejs.rhino.LambdaConstructor
import io.github.yuroyami.kitejs.rhino.ScriptRuntime
import io.github.yuroyami.kitejs.rhino.Scriptable
import io.github.yuroyami.kitejs.rhino.ScriptableObject
import io.github.yuroyami.kitejs.rhino.SerializableCallable
import io.github.yuroyami.kitejs.rhino.Undefined

/** What decoding text gave: [size] bytes from the first [read] characters, and whether bad text ended it. */
internal class DecodedBytes(val bytes: ByteArray, val size: Int, val read: Int, val failed: Boolean)

/** The base64 of ECMAScript 2026 (23.3.4) and of the web's `atob`. */
internal object Base64 {

    private const val STANDARD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    enum class LastChunk { LOOSE, STRICT, STOP_BEFORE_PARTIAL }

    fun encode(bytes: ByteArray, url: Boolean, omitPadding: Boolean): String {
        val digits = if (url) URL else STANDARD
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var i = 0
        while (i < bytes.size) {
            val present = minOf(3, bytes.size - i)
            var group = 0
            for (k in 0 until 3) group = (group shl 8) or (if (k < present) bytes[i + k].toInt() and 0xFF else 0)
            for (k in 0..present) out.append(digits[(group shr (18 - 6 * k)) and 63])
            if (!omitPadding) for (k in present until 3) out.append('=')
            i += 3
        }
        return out.toString()
    }

    /** The value of [c] as a digit, or -1. */
    private fun digit(c: Char, url: Boolean): Int = when (c) {
        in 'A'..'Z' -> c - 'A'
        in 'a'..'z' -> c - 'a' + 26
        in '0'..'9' -> c - '0' + 52
        '+' -> if (url) -1 else 62
        '/' -> if (url) -1 else 63
        '-' -> if (url) 62 else -1
        '_' -> if (url) 63 else -1
        else -> -1
    }

    private fun isSpace(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\u000C' || c == '\r'

    /** FromBase64: at most [maxLength] bytes. Bad text keeps the bytes of the chunks before it. */
    fun decode(text: String, url: Boolean, lastChunk: LastChunk, maxLength: Int): DecodedBytes {
        val out = ByteArray(minOf(maxLength.toLong(), (text.length.toLong() + 3) / 4 * 3).toInt())
        var size = 0
        var read = 0
        var chunk = 0
        var chunkLength = 0
        var index = 0

        fun skipSpaces() {
            while (index < text.length && isSpace(text[index])) index++
        }

        /** The bytes of a chunk of two or three digits. False when [strict] finds bits left over. */
        fun finish(strict: Boolean): Boolean {
            val group = chunk shl (6 * (4 - chunkLength))
            if (strict && (group and (if (chunkLength == 2) 0xFFFF else 0xFF)) != 0) return false
            for (k in 0 until chunkLength - 1) out[size++] = (group shr (16 - 8 * k)).toByte()
            return true
        }

        fun result(failed: Boolean) = DecodedBytes(out, size, read, failed)

        if (maxLength == 0) return result(false)
        while (true) {
            skipSpaces()
            if (index == text.length) {
                if (chunkLength > 0) {
                    if (lastChunk == LastChunk.STOP_BEFORE_PARTIAL) return result(false)
                    if (lastChunk == LastChunk.STRICT || chunkLength == 1) return result(true)
                    finish(strict = false)
                }
                read = text.length
                return result(false)
            }
            val c = text[index++]
            if (c == '=') {
                if (chunkLength < 2) return result(true)
                skipSpaces()
                if (chunkLength == 2) {
                    if (index == text.length) return result(lastChunk != LastChunk.STOP_BEFORE_PARTIAL)
                    if (text[index] == '=') {
                        index++
                        skipSpaces()
                    }
                }
                if (index < text.length || !finish(lastChunk == LastChunk.STRICT)) return result(true)
                read = text.length
                return result(false)
            }
            val value = digit(c, url)
            if (value < 0) return result(true)
            val remaining = maxLength - size
            if (remaining == 1 && chunkLength == 2 || remaining == 2 && chunkLength == 3) return result(false)
            chunk = (chunk shl 6) or value
            chunkLength++
            if (chunkLength == 4) {
                for (k in 0 until 3) out[size++] = (chunk shr (16 - 8 * k)).toByte()
                chunk = 0
                chunkLength = 0
                read = index
                if (size == maxLength) return result(false)
            }
        }
    }

    /** The forgiving-base64 decode of the Infra Standard, or null when the text is not base64. */
    fun decodeForgiving(text: String): ByteArray? {
        var data = text.filterNot { isSpace(it) }
        if (data.length % 4 == 0) data = data.removeSuffix("=").let { if (it.length < data.length) it.removeSuffix("=") else it }
        if (data.length % 4 == 1 || data.any { digit(it, url = false) < 0 }) return null
        val decoded = decode(data, url = false, LastChunk.LOOSE, Int.MAX_VALUE)
        return decoded.bytes.copyOf(decoded.size)
    }
}

internal object Hex {

    private const val DIGITS = "0123456789abcdef"

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) out.append(DIGITS[(b.toInt() shr 4) and 15]).append(DIGITS[b.toInt() and 15])
        return out.toString()
    }

    private fun digit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    /** FromHex: at most [maxLength] bytes. */
    fun decode(text: String, maxLength: Int): DecodedBytes {
        if (text.length % 2 != 0) return DecodedBytes(ByteArray(0), 0, 0, true)
        val out = ByteArray(minOf(maxLength, text.length / 2))
        for (i in out.indices) {
            val high = digit(text[2 * i])
            val low = digit(text[2 * i + 1])
            if (high < 0 || low < 0) return DecodedBytes(out, i, 2 * i, true)
            out[i] = (high * 16 + low).toByte()
        }
        return DecodedBytes(out, out.size, 2 * out.size, false)
    }
}

/** The six methods of ECMAScript 2026 that turn the bytes of a `Uint8Array` into text and back. */
internal object ByteText {

    fun install(constructor: LambdaConstructor, scope: Scriptable) {
        constructor.defineConstructorMethod(scope, "fromBase64", 1, SerializableCallable { cx, s, _, args ->
            val text = text(args)
            val options = options(args, 1)
            create(cx, s, constructor, Base64.decode(text, isUrl(options), lastChunk(options), Int.MAX_VALUE))
        })
        constructor.defineConstructorMethod(scope, "fromHex", 1, SerializableCallable { cx, s, _, args ->
            create(cx, s, constructor, Hex.decode(text(args), Int.MAX_VALUE))
        })
        constructor.definePrototypeMethod(scope, "setFromBase64", 1, SerializableCallable { cx, s, thisObj, args ->
            val into = realThis(thisObj, "setFromBase64")
            val text = text(args)
            val options = options(args, 1)
            val url = isUrl(options)
            val lastChunk = lastChunk(options)
            store(cx, s, into, Base64.decode(text, url, lastChunk, into.validateAndGetLength().toInt()))
        })
        constructor.definePrototypeMethod(scope, "setFromHex", 1, SerializableCallable { cx, s, thisObj, args ->
            val into = realThis(thisObj, "setFromHex")
            val text = text(args)
            store(cx, s, into, Hex.decode(text, into.validateAndGetLength().toInt()))
        })
        constructor.definePrototypeMethod(scope, "toBase64", 0, SerializableCallable { _, _, thisObj, args ->
            val self = realThis(thisObj, "toBase64")
            val options = options(args, 0)
            val url = isUrl(options)
            val omitPadding = ScriptRuntime.toBoolean(option(options, "omitPadding"))
            val bytes = bytesOf(self)
            ScriptRuntime.checkStringLength((bytes.size + 2) / 3 * 4.0)
            Base64.encode(bytes, url, omitPadding)
        })
        constructor.definePrototypeMethod(scope, "toHex", 0, SerializableCallable { _, _, thisObj, _ ->
            val bytes = bytesOf(realThis(thisObj, "toHex"))
            ScriptRuntime.checkStringLength(bytes.size * 2.0)
            Hex.encode(bytes)
        })
    }

    private fun realThis(thisObj: Scriptable?, name: String): NativeUint8Array =
        thisObj as? NativeUint8Array ?: throw ScriptRuntime.typeErrorById("msg.incompat.call", "Uint8Array.prototype.$name")

    private fun text(args: Array<Any?>): String =
        (args.firstOrNull() as? CharSequence ?: throw ScriptRuntime.typeErrorById("msg.not.a.string")).toString()
            .also { Context.chargeLongWork(it.length) }

    private fun bytesOf(view: NativeUint8Array): ByteArray {
        val length = view.validateAndGetLength().toInt()
        Context.chargeLongWork(length)
        return view.backingBytes.copyOfRange(view.offset, view.offset + length)
    }

    private fun create(cx: Context, scope: Scriptable, constructor: LambdaConstructor, decoded: DecodedBytes): Scriptable {
        if (decoded.failed) throw badText()
        val view = constructor.construct(cx, scope, arrayOf(decoded.size)) as NativeUint8Array
        decoded.bytes.copyInto(view.backingBytes, view.offset, 0, decoded.size)
        return view
    }

    /** The bytes before bad text are stored before the error is thrown. */
    private fun store(cx: Context, scope: Scriptable, into: NativeUint8Array, decoded: DecodedBytes): Scriptable {
        decoded.bytes.copyInto(into.backingBytes, into.offset, 0, decoded.size)
        if (decoded.failed) throw badText()
        val result = cx.newObject(scope)
        ScriptableObject.defineProperty(result, "read", decoded.read, ScriptableObject.EMPTY)
        ScriptableObject.defineProperty(result, "written", decoded.size, ScriptableObject.EMPTY)
        return result
    }

    private fun badText(): EcmaError = ScriptRuntime.constructError("SyntaxError", ScriptRuntime.getMessageById("msg.bad.encoded.text"))

    private fun options(args: Array<Any?>, index: Int): Scriptable? {
        val value = if (args.size > index) args[index] else Undefined.instance
        if (Undefined.isUndefined(value)) return null
        if (!ScriptRuntime.isObject(value)) throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(value))
        return value as Scriptable
    }

    private fun option(options: Scriptable?, name: String): Any? {
        val value = if (options == null) Undefined.instance else ScriptableObject.getProperty(options, name)
        return if (value === Scriptable.NOT_FOUND) Undefined.instance else value
    }

    private fun isUrl(options: Scriptable?): Boolean = when (choice(options, "alphabet", "base64")) {
        "base64" -> false
        "base64url" -> true
        else -> throw ScriptRuntime.typeErrorById("msg.bad.option", "alphabet")
    }

    private fun lastChunk(options: Scriptable?): Base64.LastChunk = when (choice(options, "lastChunkHandling", "loose")) {
        "loose" -> Base64.LastChunk.LOOSE
        "strict" -> Base64.LastChunk.STRICT
        "stop-before-partial" -> Base64.LastChunk.STOP_BEFORE_PARTIAL
        else -> throw ScriptRuntime.typeErrorById("msg.bad.option", "lastChunkHandling")
    }

    /** The option as a string. It is not converted, so any other type is null. */
    private fun choice(options: Scriptable?, name: String, default: String): String? {
        val value = option(options, name)
        return if (Undefined.isUndefined(value)) default else (value as? CharSequence)?.toString()
    }
}
