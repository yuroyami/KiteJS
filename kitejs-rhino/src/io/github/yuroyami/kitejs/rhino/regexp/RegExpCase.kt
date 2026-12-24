/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.CaseMapping
import io.github.yuroyami.kitejs.rhino.CodePointSet
import io.github.yuroyami.kitejs.rhino.UnicodeData

/**
 * Canonicalize (ECMAScript 2025, 22.2.2.7.3), the form that two characters share when they match under
 * the `i` flag. With `u` or `v` it is the simple case folding, else the upper case of one code unit.
 *
 * The compiler adds to each set the characters that match its members, with [close]. So the matcher
 * tests membership alone, and asks [canonicalize] only for a back reference.
 */
internal class RegExpCase private constructor(private val keys: IntArray, private val values: IntArray, private val unicode: Boolean) {

    /** The keys that share each canonical form. */
    private val sources: Map<Int, IntArray> by lazy {
        val groups = HashMap<Int, MutableList<Int>>()
        for (i in keys.indices) groups.getOrPut(values[i]) { ArrayList() }.add(keys[i])
        groups.mapValues { it.value.toIntArray() }
    }

    private val keySet: CodePointSet by lazy {
        val out = CodePointSet.Builder(keys.size)
        for (key in keys) out.add(key)
        out.build()
    }

    /** The code points that are their own canonical form. */
    val fixed: CodePointSet by lazy { keySet.complement() }

    fun canonicalize(codePoint: Int): Int {
        if (codePoint < 0x80) {
            return when {
                unicode -> if (codePoint in 'A'.code..'Z'.code) codePoint + 32 else codePoint
                else -> if (codePoint in 'a'.code..'z'.code) codePoint - 32 else codePoint
            }
        }
        var lo = 0
        var hi = keys.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            when {
                codePoint < keys[mid] -> hi = mid - 1
                codePoint > keys[mid] -> lo = mid + 1
                else -> return values[mid]
            }
        }
        return codePoint
    }

    /** The canonical forms of the members of [set]. */
    fun canonicalize(set: CodePointSet): CodePointSet {
        val out = CodePointSet.Builder(set.rangeCount + 16)
        out.add(set subtract keySet)
        for (i in keys.indices) if (keys[i] in set) out.add(values[i])
        return out.build()
    }

    /** Every character that matches [codePoint]. */
    fun close(codePoint: Int): CodePointSet {
        val canonical = canonicalize(codePoint)
        val out = CodePointSet.Builder()
        if (canonicalize(canonical) == canonical) out.add(canonical)
        sources[canonical]?.let { for (source in it) out.add(source) }
        return out.build()
    }

    /** Every character that matches a member of [set]. */
    fun close(set: CodePointSet): CodePointSet {
        if (set.rangeCount == 0 || (set.rangeCount == 1 && set.rangeStart(0) == 0 && set.rangeEnd(0) == CodePointSet.MAX)) return set
        val forms = canonicalize(set)
        val out = CodePointSet.Builder(forms.rangeCount + 16)
        out.add(forms subtract keySet)
        for (i in keys.indices) if (values[i] in forms) out.add(keys[i])
        return out.build()
    }

    companion object {
        /** With `u` or `v`: the simple case folding. */
        val folding: RegExpCase by lazy { RegExpCase(UnicodeData.foldingKeys(), UnicodeData.foldingValues(), unicode = true) }

        /** Without them: the upper case of a code unit, where it is one unit and does not leave ASCII's outside. */
        val upper: RegExpCase by lazy {
            val keys = ArrayList<Int>(1400)
            val values = ArrayList<Int>(1400)
            for ((from, to) in CaseMapping.singleUpperCases()) {
                if (from < 0x10000 && to < 0x10000 && !(from >= 0x80 && to < 0x80)) {
                    keys.add(from)
                    values.add(to)
                }
            }
            RegExpCase(keys.toIntArray(), values.toIntArray(), unicode = false)
        }
    }
}
