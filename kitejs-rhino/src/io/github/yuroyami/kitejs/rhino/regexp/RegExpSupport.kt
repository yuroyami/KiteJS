/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.LimitedText
import io.github.yuroyami.kitejs.rhino.RhinoInternals
import io.github.yuroyami.kitejs.rhino.isHostStackOverflow

/** A substring that is only cut out of its source when someone asks for it. */
@RhinoInternals
public class SubString {

    internal var str: String? = null
    internal var index: Int = 0
    internal var length: Int = 0

    public constructor()

    public constructor(str: String) {
        this.str = str
        this.index = 0
        this.length = str.length
    }

    public constructor(source: String, start: Int, len: Int) {
        this.str = source
        this.index = start
        this.length = len
    }

    override fun toString(): String {
        val s = str ?: return ""
        return s.substring(index, index + length)
    }
}

/** A compiled pattern. */
internal class RECompiled(
    /** The pattern, as the script gave it. */
    val source: String,
    val flags: Int,
    val parenCount: Int,
    /** Each name and its groups, counted from 0. Two alternatives can share a name. */
    val groupNames: Map<String, List<Int>>,
    root: RegExpNode,
) {
    /** The parser has reported every error, so the rest can wait for the first match. */
    val program: RegExpProgram by lazy {
        val unicode = (flags and (NativeRegExp.JSREG_UNICODE or NativeRegExp.JSREG_UNICODE_SETS)) != 0
        try {
            RegExpEmitter(unicode, parenCount).emit(root)
        } catch (t: Throwable) {
            if (isHostStackOverflow(t)) throw RegExpParser.tooDeep()
            throw t
        }
    }

    /**
     * EscapeRegExpPattern (ECMAScript 2025, 22.2.6.13.1): text that reads back as the same pattern
     * between two slashes. A slash in a class needs no backslash, and a line terminator becomes its escape.
     */
    val escapedSource: String by lazy {
        if (source.isEmpty()) return@lazy "(?:)"
        val out = LimitedText(source.length + 2)
        var escaped = false
        var inClass = false
        for (c in source) {
            val lineBreak = when (c) {
                '\n' -> "n"
                '\r' -> "r"
                '\u2028' -> "u2028"
                '\u2029' -> "u2029"
                else -> null
            }
            if (lineBreak != null) {
                if (!escaped) out.append('\\')
                out.append(lineBreak)
            } else {
                if (c == '/' && !escaped && !inClass) out.append('\\')
                out.append(c)
            }
            if (!escaped && c == '[') inClass = true
            if (!escaped && c == ']') inClass = false
            escaped = !escaped && c == '\\'
        }
        out.toString()
    }
}
