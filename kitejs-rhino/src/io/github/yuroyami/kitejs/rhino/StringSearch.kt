/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/**
 * Finds [needle] in strings for the built-ins that search. The time grows with the length of the text
 * alone, also when the needle repeats itself, and the search is charged to the instruction budget.
 */
internal class StringSearch(private val cx: Context, private val needle: String) {

    /** For each prefix of the needle, the length of its longest proper prefix that is also its suffix. */
    private var forward: IntArray? = null

    /** The first index of the needle in [text] at [from] or later, or -1. */
    fun indexOf(text: String, from: Int = 0): Int {
        if (needle.length > text.length - from) return -1
        if (needle.length <= SHORT) {
            val found = text.indexOf(needle, from)
            cx.chargeWork((if (found == -1) text.length else found) - from)
            return found
        }
        val fallback = forward ?: borders { needle[it] }.also { forward = it }
        val end = scan(text.length - from, fallback, { text[from + it] }, { needle[it] })
        return if (end == -1) -1 else from + end - needle.length
    }

    /** The last index of the needle in [text] at [from] or earlier, or -1. */
    fun lastIndexOf(text: String, from: Int): Int {
        if (needle.length > text.length) return -1
        val start = minOf(from, text.length - needle.length)
        if (needle.length <= SHORT) {
            val found = text.lastIndexOf(needle, start)
            cx.chargeWork(start - found)
            return found
        }
        // The same search on both strings read backwards.
        val length = start + needle.length
        val last = needle.length - 1
        val end = scan(length, borders { needle[last - it] }, { text[length - 1 - it] }, { needle[last - it] })
        return if (end == -1) -1 else length - end
    }

    private inline fun borders(needleAt: (Int) -> Char): IntArray {
        cx.chargeWork(needle.length)
        val table = IntArray(needle.length)
        var matched = 0
        for (i in 1 until needle.length) {
            val c = needleAt(i)
            while (matched > 0 && needleAt(matched) != c) matched = table[matched - 1]
            if (needleAt(matched) == c) matched++
            table[i] = matched
        }
        return table
    }

    /** Knuth, Morris and Pratt's search: how many of [length] characters were read when the needle was found, or -1. */
    private inline fun scan(length: Int, fallback: IntArray, textAt: (Int) -> Char, needleAt: (Int) -> Char): Int {
        var matched = 0
        for (i in 0 until length) {
            if (i and BLOCK_MASK == BLOCK_MASK) cx.chargeWork(BLOCK_MASK + 1)
            val c = textAt(i)
            while (matched > 0 && needleAt(matched) != c) matched = fallback[matched - 1]
            if (needleAt(matched) == c) matched++
            if (matched == needle.length) return i + 1
        }
        return -1
    }

    private companion object {
        /** A needle up to this length goes to the search of the platform, which is faster for it. */
        const val SHORT = 16

        /** One less than the characters read between two charges, which is a power of two. */
        const val BLOCK_MASK = 0xFFFF
    }
}
