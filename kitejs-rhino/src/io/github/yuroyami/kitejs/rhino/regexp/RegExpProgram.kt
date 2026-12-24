/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.Characters
import io.github.yuroyami.kitejs.rhino.CodePointSet
import io.github.yuroyami.kitejs.rhino.Context

/** The numbers of the bytecode that [RegExpEmitter] writes and [RegExpMatcher] runs, with their operands. */
internal object RegExpOp {
    const val MATCH = 0

    /** Unit: one code unit, forward or backward. */
    const val CHAR = 1
    const val CHAR_BACK = 2

    /** Text number: several code units. */
    const val TEXT = 3
    const val TEXT_BACK = 4

    /** Set number: one character of the set. */
    const val SET = 5
    const val SET_BACK = 6

    /** Set, min, max, unit: a greedy run of the set, and the unit that must follow, or -1. */
    const val SPAN = 7

    /** Target: go on, and try the target later. */
    const val SPLIT = 8

    /** Target: go to the target, and try what follows later. */
    const val SPLIT_LAZY = 9

    /** Target, unit: like SPLIT when the input goes on with the unit, else a jump to the target. */
    const val SPLIT_UNIT = 10
    const val JUMP = 11

    /** Register: keep the position in it. */
    const val SAVE = 12

    /** First register, end register: no value. */
    const val RESET = 13

    /** Register: set a counter to 0. */
    const val ZERO = 14

    /** Counter, min, max, target: another turn, or out of the loop to the target. */
    const val LOOP = 15
    const val LOOP_LAZY = 16

    /** Counter, target: count a turn and jump back. */
    const val NEXT = 17

    /** Register: fail when the turn that began there consumed nothing. */
    const val ADVANCED = 18

    /** Register, counter, min: the same, where the first min turns may consume nothing. */
    const val ADVANCED_COUNTED = 19

    /** Register: start a lookaround, and keep the state in this register and the next. */
    const val LOOK = 20
    const val LOOK_MATCHED = 21

    /** Register, target: start a negative lookaround, which goes to the target when its body fails. */
    const val LOOK_NOT = 22
    const val LOOK_NOT_MATCHED = 23

    /** Whether each line start counts. */
    const val LINE_START = 24
    const val LINE_END = 25

    /** Set, whether negative. */
    const val WORD_BOUNDARY = 26

    /** Whether the case is ignored, whether backward, the number of groups, the groups. */
    const val BACK_REFERENCE = 27
}

/** The bytecode of a pattern, and what it refers to. Nothing here changes once it is built. */
internal class RegExpProgram(
    val code: IntArray,
    val texts: Array<String>,
    val sets: Array<CharacterTest>,
    /** The captures, two for each group and two for the whole match, then what the loops need. */
    val registerCount: Int,
    /** The characters a match can start with, or null when it can start with any, or be empty. */
    val first: CharacterTest?,
    /** The only unit that a match can start with, or -1. */
    val firstUnit: Int,
    /** Whether a match can only start at the start of the input. */
    val anchored: Boolean,
    val unicode: Boolean,
)

/** A set with a bitmap for the first 256 characters. */
internal class CharacterTest(private val set: CodePointSet) {
    private val low = IntArray(8)

    init {
        for (i in 0 until set.rangeCount) {
            if (set.rangeStart(i) > 0xFF) break
            for (c in set.rangeStart(i)..minOf(set.rangeEnd(i), 0xFF)) low[c shr 5] = low[c shr 5] or (1 shl (c and 31))
        }
    }

    operator fun contains(codePoint: Int): Boolean =
        if (codePoint < 0x100) (low[codePoint shr 5] ushr (codePoint and 31)) and 1 != 0 else codePoint in set
}

/** Turns the tree of [RegExpParser] into a [RegExpProgram]. */
internal class RegExpEmitter(private val unicode: Boolean, groupCount: Int) {

    private var code = IntArray(64)
    private var size = 0
    private val texts = ArrayList<String>()
    private val sets = ArrayList<CharacterTest>()
    private val setNumbers = HashMap<CodePointSet, Int>()
    private var registers = 2 * (groupCount + 1)
    private val case: RegExpCase get() = if (unicode) RegExpCase.folding else RegExpCase.upper

    fun emit(root: RegExpNode): RegExpProgram {
        emit(root, back = false)
        op(RegExpOp.MATCH)
        val starts = CodePointSet.Builder()
        val start = if (collectFirst(root, starts)) null else starts.build()
        var unit = -1
        if (start != null && start.rangeCount == 1 && start.rangeStart(0) == start.rangeEnd(0) && isUnit(start.rangeStart(0))) {
            unit = start.rangeStart(0)
        }
        return RegExpProgram(
            code.copyOf(size), texts.toTypedArray(), sets.toTypedArray(), registers,
            start?.let { CharacterTest(it) }, unit, isAnchored(root), unicode,
        )
    }

    /** Whether one code unit is the whole of this character wherever it appears. */
    private fun isUnit(codePoint: Int): Boolean = codePoint < 0x10000 && !(unicode && codePoint in 0xD800..0xDFFF)

    private fun op(vararg words: Int) {
        while (size + words.size > code.size) code = code.copyOf(code.size * 2)
        words.copyInto(code, size)
        size += words.size
    }

    /** Makes the last word written point here. */
    private fun hole(): Int = size - 1

    private fun fill(hole: Int) {
        code[hole] = size
    }

    private fun setNumber(set: CodePointSet): Int = setNumbers.getOrPut(set) {
        sets.add(CharacterTest(set))
        sets.size - 1
    }

    /** How many calls of [emit] are open. */
    private var depth = 0

    /**
     * The parser keeps its open groups in a list, but this recurses, and by more of the host's stack for
     * each level. The main thread of a Windows program has 1 MB of it, and running out ends the process.
     */
    private fun emit(node: RegExpNode, back: Boolean) {
        if (++depth % STACK_CHECK_INTERVAL == 0 && Context.getCurrentContext()?.hasNativeStackSpace() == false) throw RegExpParser.tooDeep()
        emitNode(node, back)
        depth--
    }

    /** Groups with nothing between them, as in `((((a))))`, take one level together. */
    private fun emitGroup(group: RegExpNode.Group, back: Boolean) {
        val open = ArrayList<RegExpNode.Group>()
        var node: RegExpNode = group
        while (node is RegExpNode.Group) {
            op(RegExpOp.SAVE, 2 * node.index + (if (back) 1 else 0))
            open.add(node)
            node = node.body
        }
        emit(node, back)
        for (i in open.indices.reversed()) op(RegExpOp.SAVE, 2 * open[i].index + (if (back) 0 else 1))
    }

    private fun emitNode(node: RegExpNode, back: Boolean) {
        when (node) {
            is RegExpNode.Empty -> {}
            is RegExpNode.Literal -> emitText(Characters.codePointToString(node.codePoint), back)
            is RegExpNode.CharacterSet -> op(if (back) RegExpOp.SET_BACK else RegExpOp.SET, setNumber(node.set))
            is RegExpNode.ClassStrings -> emitClassStrings(node, back)
            is RegExpNode.Sequence -> emitSequence(node.items, back)
            is RegExpNode.Alternation -> emitAlternation(node.alternatives, back)
            is RegExpNode.Group -> emitGroup(node, back)
            is RegExpNode.Quantifier -> emitQuantifier(node, back, -1)
            is RegExpNode.Look -> emitLook(node)
            is RegExpNode.LineStart -> op(RegExpOp.LINE_START, if (node.multiline) 1 else 0)
            is RegExpNode.LineEnd -> op(RegExpOp.LINE_END, if (node.multiline) 1 else 0)
            is RegExpNode.WordBoundary -> op(RegExpOp.WORD_BOUNDARY, setNumber(node.word), if (node.negative) 1 else 0)
            is RegExpNode.BackReference -> {
                op(RegExpOp.BACK_REFERENCE, if (node.ignoreCase) 1 else 0, if (back) 1 else 0, node.groups.size)
                op(*node.groups)
            }
        }
    }

    private fun emitText(text: String, back: Boolean) {
        if (text.length == 1) {
            op(if (back) RegExpOp.CHAR_BACK else RegExpOp.CHAR, text[0].code)
        } else {
            op(if (back) RegExpOp.TEXT_BACK else RegExpOp.TEXT, texts.size)
            texts.add(text)
        }
    }

    /** A lookbehind matches from right to left, so its terms run from the last to the first. */
    private fun emitSequence(items: List<RegExpNode>, back: Boolean) {
        val count = items.size
        var i = 0
        while (i < count) {
            val item = items[if (back) count - 1 - i else i]
            if (item is RegExpNode.Literal) {
                val run = ArrayList<Int>()
                while (i < count) {
                    val next = items[if (back) count - 1 - i else i] as? RegExpNode.Literal ?: break
                    run.add(next.codePoint)
                    i++
                }
                if (back) run.reverse()
                val text = StringBuilder(run.size)
                for (c in run) text.append(Characters.codePointToString(c))
                emitText(text.toString(), back)
                continue
            }
            i++
            if (item is RegExpNode.Quantifier) {
                val next = if (!back && i < count) items[i] as? RegExpNode.Literal else null
                emitQuantifier(item, back, if (next == null) -1 else Characters.codePointToString(next.codePoint)[0].code)
            } else {
                emit(item, back)
            }
        }
    }

    private fun emitAlternation(alternatives: List<RegExpNode>, back: Boolean) {
        val exits = IntArray(alternatives.size - 1)
        for (i in 0 until alternatives.size - 1) {
            val unit = if (back) -1 else firstUnit(alternatives[i])
            val next: Int
            if (unit >= 0) {
                op(RegExpOp.SPLIT_UNIT, unit, 0)
                next = hole()
            } else {
                op(RegExpOp.SPLIT, 0)
                next = hole()
            }
            emit(alternatives[i], back)
            op(RegExpOp.JUMP, 0)
            exits[i] = hole()
            fill(next)
        }
        emit(alternatives.last(), back)
        for (exit in exits) fill(exit)
    }

    /** The unit that every match of [node] starts with, or -1 when there is no such unit or it is not plain. */
    private tailrec fun firstUnit(node: RegExpNode): Int = when (node) {
        is RegExpNode.Literal -> Characters.codePointToString(node.codePoint)[0].code
        is RegExpNode.Sequence -> firstUnit(node.items[0])
        is RegExpNode.Group -> firstUnit(node.body)
        else -> -1
    }

    private fun emitLook(node: RegExpNode.Look) {
        val state = registers
        registers += 2
        if (node.negative) {
            op(RegExpOp.LOOK_NOT, state, 0)
            val after = hole()
            emit(node.body, node.behind)
            op(RegExpOp.LOOK_NOT_MATCHED, state)
            fill(after)
        } else {
            op(RegExpOp.LOOK, state)
            emit(node.body, node.behind)
            op(RegExpOp.LOOK_MATCHED, state)
        }
    }

    /** [next] is the unit that must follow the quantified term, or -1. */
    private fun emitQuantifier(node: RegExpNode.Quantifier, back: Boolean, next: Int) {
        if (node.max == 0) return
        val body = node.body
        if (node.min == 1 && node.max == 1) return emit(body, back)

        if (node.greedy && !back) {
            val set = when (body) {
                is RegExpNode.CharacterSet -> body.set
                is RegExpNode.Literal -> CodePointSet.of(body.codePoint, body.codePoint)
                else -> null
            }
            if (set != null) {
                op(RegExpOp.SPAN, setNumber(set), node.min, node.max, next)
                return
            }
        }

        val start = if (body.mayBeEmpty) registers++ else -1
        if (node.max == 1) {
            op(if (node.greedy) RegExpOp.SPLIT else RegExpOp.SPLIT_LAZY, 0)
            val exit = hole()
            if (start >= 0) op(RegExpOp.SAVE, start)
            emit(body, back)
            if (start >= 0) op(RegExpOp.ADVANCED, start)
            fill(exit)
            return
        }

        val counted = node.min != 0 || node.max != Int.MAX_VALUE
        val counter = if (counted) registers++ else -1
        if (counted) op(RegExpOp.ZERO, counter)
        val top = size
        if (counted) {
            op(if (node.greedy) RegExpOp.LOOP else RegExpOp.LOOP_LAZY, counter, node.min, node.max, 0)
        } else {
            op(if (node.greedy) RegExpOp.SPLIT else RegExpOp.SPLIT_LAZY, 0)
        }
        val exit = hole()
        if (node.endGroup > node.firstGroup) op(RegExpOp.RESET, 2 * node.firstGroup, 2 * node.endGroup)
        if (start >= 0) op(RegExpOp.SAVE, start)
        emit(body, back)
        if (start >= 0) {
            if (node.min == 0) op(RegExpOp.ADVANCED, start) else op(RegExpOp.ADVANCED_COUNTED, start, counter, node.min)
        }
        if (counted) op(RegExpOp.NEXT, counter, top) else op(RegExpOp.JUMP, top)
        fill(exit)
    }

    // ---- The strings of a class -----------------------------------------------------------------

    /** Strings that share their start, or in a lookbehind their end. */
    private class Trie {
        val children = LinkedHashMap<Int, Trie>()
        var ends = false
    }

    /**
     * The longest string that matches comes first (CompileAtom for a ClassUnion). The strings that match at
     * one place all start alike, so it is enough that each one comes after those that go on from it.
     */
    private fun emitClassStrings(node: RegExpNode.ClassStrings, back: Boolean) {
        val root = Trie()
        for (string in node.strings) {
            var at = root
            for (i in string.indices) at = at.children.getOrPut(string[if (back) string.size - 1 - i else i]) { Trie() }
            at.ends = true
        }
        val empty = root.ends
        root.ends = false
        // The set of single characters, and the empty string, come after the longer strings.
        val exits = ArrayList<Int>()
        if (root.children.isNotEmpty()) {
            val more = !node.set.isEmpty || empty
            if (more) op(RegExpOp.SPLIT, 0)
            val next = hole()
            emitTrie(root, node.ignoreCase, back)
            if (more) {
                op(RegExpOp.JUMP, 0)
                exits.add(hole())
                fill(next)
            }
        }
        if (!node.set.isEmpty || (root.children.isEmpty() && !empty)) {
            if (empty) op(RegExpOp.SPLIT, 0)
            val next = hole()
            op(if (back) RegExpOp.SET_BACK else RegExpOp.SET, setNumber(node.set))
            if (empty) fill(next)
        }
        for (exit in exits) fill(exit)
    }

    /** A node of a [Trie] whose alternatives are being emitted. */
    private class TrieLevel(val trie: Trie) {
        val children = trie.children.entries.toList()
        val count = children.size + (if (trie.ends) 1 else 0)
        var next = 0
        var split = -1
        val exits = ArrayList<Int>()
    }

    /** Emits the strings of [root] with a list of the open nodes, because a string can be very long. */
    private fun emitTrie(root: Trie, ignoreCase: Boolean, back: Boolean) {
        val open = ArrayList<TrieLevel>()
        open.add(TrieLevel(root))
        while (open.isNotEmpty()) {
            val level = open.last()
            if (level.next == level.count) {
                for (exit in level.exits) fill(exit)
                open.removeAt(open.lastIndex)
                continue
            }
            if (level.next > 0) {
                op(RegExpOp.JUMP, 0)
                level.exits.add(hole())
                fill(level.split)
            }
            // After the children there is only the end of a string, which matches nothing more.
            val (c, child) = level.children.getOrNull(level.next++) ?: continue
            val same = if (ignoreCase) case.close(c) else CodePointSet.of(c, c)
            val plain = same.rangeCount == 1 && same.rangeStart(0) == same.rangeEnd(0) && isUnit(c)
            if (level.next < level.count) {
                if (plain && !back) op(RegExpOp.SPLIT_UNIT, same.rangeStart(0), 0) else op(RegExpOp.SPLIT, 0)
                level.split = hole()
            }
            if (plain) {
                op(if (back) RegExpOp.CHAR_BACK else RegExpOp.CHAR, same.rangeStart(0))
            } else {
                op(if (back) RegExpOp.SET_BACK else RegExpOp.SET, setNumber(same))
            }
            if (child.children.isNotEmpty()) open.add(TrieLevel(child))
        }
    }

    // ---- What a match can start with ------------------------------------------------------------

    /** Adds the characters that [node] can start with to [out], and answers whether it can be empty. */
    private fun collectFirst(root: RegExpNode, out: CodePointSet.Builder): Boolean {
        var node = root
        while (node is RegExpNode.Group) node = node.body
        when (node) {
            is RegExpNode.Literal -> out.add(node.codePoint)
            is RegExpNode.CharacterSet -> out.add(node.set)
            is RegExpNode.ClassStrings -> {
                out.add(node.set)
                for (s in node.strings) if (s.isNotEmpty()) out.add(if (node.ignoreCase) case.close(s[0]) else CodePointSet.of(s[0], s[0]))
            }
            is RegExpNode.Sequence -> return node.items.all { collectFirst(it, out) }
            is RegExpNode.Alternation -> {
                var empty = false
                for (alternative in node.alternatives) if (collectFirst(alternative, out)) empty = true
                return empty
            }
            is RegExpNode.Quantifier -> return if (node.max == 0) true else collectFirst(node.body, out) || node.min == 0
            is RegExpNode.BackReference -> {
                // What its group matched, which can be anything, a lookahead before it included.
                out.add(CodePointSet.ALL)
                return true
            }
            else -> return true
        }
        return node.mayBeEmpty
    }

    private tailrec fun isAnchored(node: RegExpNode): Boolean = when (node) {
        is RegExpNode.LineStart -> !node.multiline
        is RegExpNode.Sequence -> isAnchored(node.items[0])
        is RegExpNode.Alternation -> node.alternatives.all { isAnchored(it) }
        is RegExpNode.Group -> isAnchored(node.body)
        else -> false
    }

    private companion object {
        /** How many levels go by between two checks of the native stack. */
        const val STACK_CHECK_INTERVAL = 16
    }
}
