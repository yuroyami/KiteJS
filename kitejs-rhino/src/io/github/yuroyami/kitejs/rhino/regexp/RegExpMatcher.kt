/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.Characters
import io.github.yuroyami.kitejs.rhino.Context
import io.github.yuroyami.kitejs.rhino.ScriptRuntime

/**
 * One search of a [RegExpProgram] in [input]: a backtracking matcher with no recursion of its own.
 *
 * What it can go back to is a stack of pairs of numbers. A pair is either a choice, a position and the
 * address to go on from, or the old value of a register. A choice therefore costs the same however many
 * groups the pattern has, and going back undoes only what changed (#375).
 */
internal class RegExpMatcher(
    private val cx: Context,
    private val program: RegExpProgram,
    private val input: String,
    /** `RegExp.multiline` of the language versions before ES6: each `^` and `$` acts as with the `m` flag. */
    private val everyLine: Boolean,
) {
    private val end = input.length
    private val unicode = program.unicode
    private val registers = IntArray(program.registerCount).also { it.fill(-1) }
    private var stack = IntArray(64)
    private var top = 0

    /** The steps left before the matcher reports to the context's instruction count. */
    private var steps = STEPS

    /** Where group [index] starts, or -1 when it took no part. Group 0 is the whole match. */
    fun start(index: Int): Int = if (registers[2 * index + 1] < 0) -1 else registers[2 * index]

    fun end(index: Int): Int = registers[2 * index + 1]

    /** Looks for a match that starts at [from] or, unless [sticky], after it. */
    fun find(from: Int, sticky: Boolean): Boolean {
        var at = from
        // With `u` the input is a list of code points, so a match does not start inside a pair.
        if (unicode && at in 1 until end && input[at].isLowSurrogate() && input[at - 1].isHighSurrogate()) at--
        try {
            if (sticky) return match(at)
            if (program.anchored && !everyLine) return at == 0 && match(0)
            while (true) {
                at = nextStart(at)
                if (at < 0) return false
                if (match(at)) return true
                if (at >= end) return false
                at += width(at)
            }
        } finally {
            if (steps != STEPS) report()
        }
    }

    /** The next position at or after [from] where the first character fits, or -1. */
    private fun nextStart(from: Int): Int {
        val first = program.first ?: return from
        var at = from
        if (program.firstUnit >= 0) {
            at = input.indexOf(program.firstUnit.toChar(), from)
            count((if (at < 0) end - from else at - from) shr 3)
            return at
        }
        while (at < end) {
            val c = if (unicode) Characters.codePointAt(input, at) else input[at].code
            if (c in first) {
                count((at - from) shr 3)
                return at
            }
            at += if (c > 0xFFFF) 2 else 1
        }
        count((at - from) shr 3)
        return -1
    }

    private fun width(at: Int): Int =
        if (unicode && at + 1 < end && input[at].isHighSurrogate() && input[at + 1].isLowSurrogate()) 2 else 1

    private fun count(cost: Int) {
        steps -= cost
        if (steps <= 0) report()
    }

    private fun report() {
        val used = STEPS - steps
        steps = STEPS
        if (cx.instructionThreshold != 0) ScriptRuntime.addInstructionCount(cx, minOf(used.toLong() * STEP_COST, Int.MAX_VALUE.toLong()).toInt())
    }

    private fun push(value: Int, tag: Int) {
        if (top == stack.size) {
            if (top >= MAX_STACK) throw ScriptRuntime.rangeErrorById("msg.re.too.complex")
            stack = stack.copyOf(top * 2)
        }
        stack[top] = value
        stack[top + 1] = tag
        top += 2
    }

    private fun set(register: Int, value: Int) {
        push(registers[register], -1 - register)
        registers[register] = value
    }

    /** Undoes everything down to [height]. */
    private fun unwind(height: Int) {
        while (top > height) {
            top -= 2
            val tag = stack[top + 1]
            if (tag < 0 && tag != SPAN_END) registers[-1 - tag] = stack[top]
        }
    }

    /** Drops the choices above [height], and keeps the old values of the registers. */
    private fun dropChoices(height: Int) {
        var to = height
        for (from in height until top step 2) {
            val tag = stack[from + 1]
            if (tag < 0 && tag != SPAN_END) {
                stack[to] = stack[from]
                stack[to + 1] = tag
                to += 2
            }
        }
        top = to
    }

    private fun match(from: Int): Boolean {
        val code = program.code
        val sets = program.sets
        val input = input
        val end = end
        var pc = 0
        var at = from
        top = 0
        set(0, from)
        while (true) {
            if (--steps <= 0) report()
            var ok = true
            when (code[pc]) {
                RegExpOp.MATCH -> {
                    registers[1] = at
                    return true
                }
                RegExpOp.CHAR -> {
                    ok = at < end && input[at].code == code[pc + 1]
                    at++
                    pc += 2
                }
                RegExpOp.CHAR_BACK -> {
                    at--
                    ok = at >= 0 && input[at].code == code[pc + 1]
                    pc += 2
                }
                RegExpOp.TEXT -> {
                    val text = program.texts[code[pc + 1]]
                    count(text.length shr 3)
                    ok = input.startsWith(text, at)
                    at += text.length
                    pc += 2
                }
                RegExpOp.TEXT_BACK -> {
                    val text = program.texts[code[pc + 1]]
                    count(text.length shr 3)
                    at -= text.length
                    ok = at >= 0 && input.startsWith(text, at)
                    pc += 2
                }
                RegExpOp.SET -> {
                    if (at >= end) {
                        ok = false
                    } else {
                        val c = if (unicode) Characters.codePointAt(input, at) else input[at].code
                        ok = c in sets[code[pc + 1]]
                        at += if (c > 0xFFFF) 2 else 1
                    }
                    pc += 2
                }
                RegExpOp.SET_BACK -> {
                    if (at <= 0) {
                        ok = false
                    } else {
                        val c = before(at)
                        ok = c in sets[code[pc + 1]]
                        at -= if (c > 0xFFFF) 2 else 1
                    }
                    pc += 2
                }
                RegExpOp.SPAN -> {
                    val test = sets[code[pc + 1]]
                    val min = code[pc + 2]
                    val max = code[pc + 3]
                    val start = at
                    var least = at
                    var n = 0
                    while (n < max && at < end) {
                        val c = if (unicode) Characters.codePointAt(input, at) else input[at].code
                        if (c !in test) break
                        at += if (c > 0xFFFF) 2 else 1
                        n++
                        if (n == min) least = at
                    }
                    if (at - start >= 8) count((at - start) shr 3)
                    ok = n >= min
                    pc += 5
                    if (ok && at > least) {
                        // Whatever follows gets the longest run first, then each shorter one.
                        push(at, pc)
                        push(least, SPAN_END)
                        ok = false
                    }
                }
                RegExpOp.SPLIT -> {
                    push(at, code[pc + 1])
                    pc += 2
                }
                RegExpOp.SPLIT_LAZY -> {
                    push(at, pc + 2)
                    pc = code[pc + 1]
                }
                RegExpOp.SPLIT_UNIT -> {
                    if (at < end && input[at].code == code[pc + 1]) {
                        push(at, code[pc + 2])
                        pc += 3
                    } else {
                        pc = code[pc + 2]
                    }
                }
                RegExpOp.JUMP -> pc = code[pc + 1]
                RegExpOp.SAVE -> {
                    set(code[pc + 1], at)
                    pc += 2
                }
                RegExpOp.RESET -> {
                    count((code[pc + 2] - code[pc + 1]) shr 3)
                    for (register in code[pc + 1] until code[pc + 2]) if (registers[register] >= 0) set(register, -1)
                    pc += 3
                }
                RegExpOp.ZERO -> {
                    set(code[pc + 1], 0)
                    pc += 2
                }
                RegExpOp.LOOP, RegExpOp.LOOP_LAZY -> {
                    val turns = registers[code[pc + 1]]
                    when {
                        turns < code[pc + 2] -> pc += 5
                        turns >= code[pc + 3] && code[pc + 3] != Int.MAX_VALUE -> pc = code[pc + 4]
                        code[pc] == RegExpOp.LOOP -> {
                            push(at, code[pc + 4])
                            pc += 5
                        }
                        else -> {
                            push(at, pc + 5)
                            pc = code[pc + 4]
                        }
                    }
                }
                RegExpOp.NEXT -> {
                    val counter = code[pc + 1]
                    set(counter, registers[counter] + 1)
                    pc = code[pc + 2]
                }
                RegExpOp.ADVANCED -> {
                    ok = registers[code[pc + 1]] != at
                    pc += 2
                }
                RegExpOp.ADVANCED_COUNTED -> {
                    if (registers[code[pc + 1]] == at) {
                        val counter = code[pc + 2]
                        val min = code[pc + 3]
                        ok = registers[counter] < min
                        // Each further turn that the minimum asks for finds the same nothing again.
                        if (min - registers[counter] > MAX_EMPTY_TURNS) set(counter, min - 1)
                    }
                    pc += 4
                }
                RegExpOp.LOOK -> {
                    registers[code[pc + 1]] = top
                    registers[code[pc + 1] + 1] = at
                    pc += 2
                }
                RegExpOp.LOOK_MATCHED -> {
                    dropChoices(registers[code[pc + 1]])
                    at = registers[code[pc + 1] + 1]
                    pc += 2
                }
                RegExpOp.LOOK_NOT -> {
                    registers[code[pc + 1]] = top
                    push(at, code[pc + 2])
                    pc += 3
                }
                RegExpOp.LOOK_NOT_MATCHED -> {
                    unwind(registers[code[pc + 1]])
                    ok = false
                }
                RegExpOp.LINE_START -> {
                    ok = at == 0 || ((code[pc + 1] != 0 || everyLine) && input[at - 1].code in RegExpParser.LINE_TERMINATORS)
                    pc += 2
                }
                RegExpOp.LINE_END -> {
                    ok = at == end || ((code[pc + 1] != 0 || everyLine) && input[at].code in RegExpParser.LINE_TERMINATORS)
                    pc += 2
                }
                RegExpOp.WORD_BOUNDARY -> {
                    // No word character is above U+FFFF, so half of a pair is as good as the whole.
                    val word = sets[code[pc + 1]]
                    val left = at > 0 && input[at - 1].code in word
                    val right = at < end && input[at].code in word
                    ok = (left != right) != (code[pc + 2] != 0)
                    pc += 3
                }
                RegExpOp.BACK_REFERENCE -> {
                    val groups = code[pc + 3]
                    for (i in 0 until groups) {
                        val group = code[pc + 4 + i]
                        val length = end(group) - start(group)
                        if (start(group) < 0 || length == 0) continue
                        val back = code[pc + 2] != 0
                        at = if (code[pc + 1] != 0) repeatIgnoringCase(group, at, back) else repeat(group, at, back)
                        // With u the text is a list of code points, so the copy cannot end inside a pair.
                        ok = at >= 0 && !(unicode && at in 1 until end && input[at].isLowSurrogate() && input[at - 1].isHighSurrogate())
                        count(length shr 3)
                        break
                    }
                    pc += 4 + groups
                }
            }
            if (ok) continue

            // Go back to the last choice.
            while (true) {
                if (top == 0) return false
                top -= 2
                val tag = stack[top + 1]
                val value = stack[top]
                if (tag >= 0) {
                    pc = tag
                    at = value
                    break
                }
                if (tag != SPAN_END) {
                    registers[-1 - tag] = value
                    continue
                }
                // A run: go on from its longest end that the next unit allows, and keep the shorter ones.
                pc = stack[top - 1]
                at = stack[top - 2]
                val next = code[pc - 1]
                if (next >= 0) {
                    while (at >= value && (at >= end || input[at].code != next)) {
                        at--
                        steps--
                    }
                    if (at < value) {
                        top -= 2
                        continue
                    }
                }
                if (at > value) {
                    stack[top - 2] = at - (if (unicode && at - 2 >= value && before(at) > 0xFFFF) 2 else 1)
                    top += 2
                } else {
                    top -= 2
                }
                break
            }
        }
    }

    /** The character that ends at [at]. */
    private fun before(at: Int): Int {
        val c = input[at - 1]
        if (unicode && at >= 2 && c.isLowSurrogate() && input[at - 2].isHighSurrogate()) return Characters.toCodePoint(input[at - 2], c)
        return c.code
    }

    /** The position after the text of [group] again, or -1 when it does not come again. */
    private fun repeat(group: Int, at: Int, back: Boolean): Int {
        val length = end(group) - start(group)
        val from = if (back) at - length else at
        if (from < 0 || !input.regionMatches(from, input, start(group), length)) return -1
        return if (back) from else at + length
    }

    private fun repeatIgnoringCase(group: Int, at: Int, back: Boolean): Int {
        val case = if (unicode) RegExpCase.folding else RegExpCase.upper
        val start = start(group)
        val length = end(group) - start
        if (!unicode) {
            val from = if (back) at - length else at
            if (from < 0 || from + length > end) return -1
            for (i in 0 until length) {
                val a = input[start + i].code
                val b = input[from + i].code
                if (a != b && case.canonicalize(a) != case.canonicalize(b)) return -1
            }
            return if (back) from else from + length
        }
        // Two characters that fold together can differ in width.
        var here = at
        if (back) {
            var i = end(group)
            while (i > start) {
                if (here <= 0) return -1
                val a = before(i)
                val b = before(here)
                if (a != b && case.canonicalize(a) != case.canonicalize(b)) return -1
                i -= Characters.charCount(a)
                here -= Characters.charCount(b)
            }
        } else {
            var i = start
            while (i < end(group)) {
                if (here >= end) return -1
                val a = Characters.codePointAt(input, i)
                val b = Characters.codePointAt(input, here)
                if (a != b && case.canonicalize(a) != case.canonicalize(b)) return -1
                i += Characters.charCount(a)
                here += Characters.charCount(b)
            }
        }
        return here
    }

    private companion object {
        /** How many steps pass between two reports, and what each counts for, as an opcode of a script. */
        const val STEPS = 256
        const val STEP_COST = 5

        /** Marks the pair that holds the shortest end of a run. The pair under it is the longest and the address. */
        const val SPAN_END = Int.MIN_VALUE

        /** The numbers on the stack, 128 MB of them. V8 stops with an error of its own at 64 MB. */
        const val MAX_STACK = 1 shl 25

        const val MAX_EMPTY_TURNS = 1000
    }
}
