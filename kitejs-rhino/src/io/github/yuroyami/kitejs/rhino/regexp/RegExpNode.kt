/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.CodePointSet

/**
 * One node of the tree that [RegExpParser] builds. The parser has applied the flags `i`, `s` and `m`
 * already, for a modifier such as `(?i:a)` changes them inside one pattern.
 */
internal sealed class RegExpNode {

    /** Whether the node can match without consuming a character. */
    abstract val mayBeEmpty: Boolean

    object Empty : RegExpNode() {
        override val mayBeEmpty get() = true
    }

    /** One character that matches only itself. */
    class Literal(val codePoint: Int) : RegExpNode() {
        override val mayBeEmpty get() = false
    }

    /** One character out of [set]. */
    class CharacterSet(val set: CodePointSet) : RegExpNode() {
        override val mayBeEmpty get() = false
    }

    /** A class of the `v` flag that also holds [strings], of several characters or of none. */
    class ClassStrings(val set: CodePointSet, val strings: List<IntArray>, val ignoreCase: Boolean) : RegExpNode() {
        override val mayBeEmpty = strings.any { it.isEmpty() }
    }

    class Sequence(val items: List<RegExpNode>) : RegExpNode() {
        override val mayBeEmpty = items.all { it.mayBeEmpty }
    }

    class Alternation(val alternatives: List<RegExpNode>) : RegExpNode() {
        override val mayBeEmpty = alternatives.any { it.mayBeEmpty }
    }

    /** Group [index], counted from 1. */
    class Group(val index: Int, val body: RegExpNode) : RegExpNode() {
        override val mayBeEmpty = body.mayBeEmpty
    }

    /** [max] is [Int.MAX_VALUE] for no limit. The groups in [body] are [firstGroup] up to but not [endGroup]. */
    class Quantifier(
        val body: RegExpNode, val min: Int, val max: Int, val greedy: Boolean, val firstGroup: Int, val endGroup: Int,
    ) : RegExpNode() {
        override val mayBeEmpty = min == 0 || body.mayBeEmpty
    }

    class Look(val body: RegExpNode, val behind: Boolean, val negative: Boolean) : RegExpNode() {
        override val mayBeEmpty get() = true
    }

    class LineStart(val multiline: Boolean) : RegExpNode() {
        override val mayBeEmpty get() = true
    }

    class LineEnd(val multiline: Boolean) : RegExpNode() {
        override val mayBeEmpty get() = true
    }

    class WordBoundary(val negative: Boolean, val word: CodePointSet) : RegExpNode() {
        override val mayBeEmpty get() = true
    }

    /** `\1`, or `\k<name>`, which stands for whichever group of that name took part. */
    class BackReference(val name: String?, var groups: IntArray, val ignoreCase: Boolean) : RegExpNode() {
        override val mayBeEmpty get() = true
    }
}
