/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/**
 * Builds a string that a script gets. An append that would take it past
 * [ScriptRuntime.MAX_STRING_LENGTH] throws the RangeError of V8, before the memory is taken.
 */
internal class LimitedText(capacity: Int = 16) {
    private val text = StringBuilder(minOf(capacity, ScriptRuntime.MAX_STRING_LENGTH))

    val length: Int get() = text.length

    fun append(c: Char): LimitedText {
        room(1)
        text.append(c)
        return this
    }

    fun append(s: CharSequence): LimitedText {
        room(s.length)
        text.append(s)
        return this
    }

    fun append(s: CharSequence, start: Int, end: Int): LimitedText {
        room(end - start)
        text.append(s, start, end)
        return this
    }

    override fun toString(): String = text.toString()

    private fun room(more: Int) {
        Context.chargeLongWork(more)
        if (more > ScriptRuntime.MAX_STRING_LENGTH - text.length) throw ScriptRuntime.rangeError("Invalid string length")
    }
}
