/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.Characters
import io.github.yuroyami.kitejs.rhino.CodePointSet
import io.github.yuroyami.kitejs.rhino.Context
import io.github.yuroyami.kitejs.rhino.EcmaError
import io.github.yuroyami.kitejs.rhino.Messages
import io.github.yuroyami.kitejs.rhino.ScriptRuntime

/**
 * Reads a pattern (ECMAScript 2025, 22.2.1) into a tree of [RegExpNode], and throws a SyntaxError for
 * each early error. Without the flags `u` and `v` it takes the wider syntax of annex B.1.2.
 */
internal class RegExpParser(private val cx: Context, private val source: String, flags: Int) {

    private val sets = (flags and NativeRegExp.JSREG_UNICODE_SETS) != 0
    private val unicode = sets || (flags and NativeRegExp.JSREG_UNICODE) != 0
    private var ignoreCase = (flags and NativeRegExp.JSREG_FOLD) != 0
    private var multiline = (flags and NativeRegExp.JSREG_MULTILINE) != 0
    private var dotAll = (flags and NativeRegExp.JSREG_DOTALL) != 0

    private val end = source.length
    private var at = 0
    private var depth = 0

    /** The groups of the whole pattern, counted before the parse, since `\2` can come before group 2. */
    private var totalGroups = 0
    private var hasNamedGroups = false

    /** The groups read so far. */
    var groupCount = 0
        private set

    /** Each name, in the order of the source, and the groups that have it, counted from 0. */
    val groupNames: LinkedHashMap<String, MutableList<Int>> = LinkedHashMap()

    /** For each name, where its groups are, to tell whether two of them can both take part. */
    private val groupPlaces = HashMap<String, MutableList<Alternative?>>()
    private var place: Alternative? = null
    private val namedReferences = ArrayList<RegExpNode.BackReference>()

    private val case: RegExpCase get() = if (unicode) RegExpCase.folding else RegExpCase.upper

    /** One alternative of a disjunction, and the alternative around it. */
    private class Alternative(val parent: Alternative?, val disjunction: Any, val index: Int)

    fun parse(): RegExpNode {
        countGroups()
        val node = parseDisjunction()
        if (at < end) error("msg.re.unmatched.right.paren", "")
        for (reference in namedReferences) {
            val groups = groupNames[reference.name!!] ?: error("msg.invalid.named.backref", "")
            reference.groups = IntArray(groups.size) { groups[it] + 1 }
        }
        return node
    }

    /** The tree of a pattern whose every character stands for itself. */
    fun parseLiterally(): RegExpNode {
        val items = ArrayList<RegExpNode>(end)
        while (at < end) items.add(literal(next()))
        return sequence(items)
    }

    // ---- Reading characters ---------------------------------------------------------------------

    private fun peek(offset: Int = 0): Char = if (at + offset < end) source[at + offset] else END

    private fun take(text: String): Boolean {
        if (!source.startsWith(text, at)) return false
        at += text.length
        return true
    }

    /** The next character: a code point with `u` or `v`, else a code unit. */
    private fun next(): Int {
        if (!unicode) return source[at++].code
        val c = Characters.codePointAt(source, at)
        at += Characters.charCount(c)
        return c
    }

    private fun error(id: String, argument: String): Nothing =
        throw ScriptRuntime.constructError("SyntaxError", Messages.getMessageById(id, argument))

    private fun countGroups() {
        var i = 0
        var brackets = 0
        while (i < end) {
            when (source[i++]) {
                '\\' -> i++
                '[' -> if (brackets == 0 || sets) brackets++
                ']' -> if (brackets > 0) brackets--
                '(' -> if (brackets == 0) {
                    if (i >= end || source[i] != '?') {
                        totalGroups++
                    } else if (source.startsWith("?<", i) && !source.startsWith("?<=", i) && !source.startsWith("?<!", i)) {
                        totalGroups++
                        hasNamedGroups = true
                    }
                }
            }
        }
    }

    // ---- Disjunctions and terms -----------------------------------------------------------------

    private fun enter() {
        if (++depth > MAX_DEPTH || (depth % 32 == 0 && !cx.hasNativeStackSpace())) error("msg.re.too.deep", "")
    }

    /** A `(` whose `)` has not come yet, with what stands before it, or the pattern itself. */
    private inner class Level(
        /** Makes the node of the group from what is in it. Null for the whole pattern. */
        val close: ((RegExpNode) -> RegExpNode)?,
        /** The number of groups before this one. */
        val firstGroup: Int,
    ) {
        val outer = place
        val disjunction = Any()
        val alternatives = ArrayList<RegExpNode>(1)
        var items = ArrayList<RegExpNode>()

        fun startAlternative() {
            place = Alternative(outer, disjunction, alternatives.size)
        }

        fun endAlternative() {
            alternatives.add(sequence(items))
            items = ArrayList()
        }
    }

    /** Keeps the open groups in a list, so that their nesting takes none of the host's stack. */
    private fun parseDisjunction(): RegExpNode {
        val open = ArrayList<Level>()
        enter()
        var level = Level(null, groupCount)
        level.startAlternative()
        while (true) {
            if (at < end && peek() == '(') {
                val firstGroup = groupCount
                val close = parseGroupStart()
                enter()
                open.add(level)
                level = Level(close, firstGroup)
                level.startAlternative()
                continue
            }
            if (at < end && peek() != '|' && peek() != ')') {
                level.items.add(parseTerm())
                continue
            }
            level.endAlternative()
            if (take("|")) {
                level.startAlternative()
                continue
            }
            place = level.outer
            depth--
            val body = if (level.alternatives.size == 1) level.alternatives[0] else RegExpNode.Alternation(level.alternatives)
            val close = level.close ?: return body
            if (!take(")")) error("msg.unterm.paren", "")
            val group = close(body)
            val firstGroup = level.firstGroup
            level = open.removeAt(open.lastIndex)
            // Annex B lets a lookahead take a quantifier. Nothing lets a lookbehind take one.
            level.items.add(
                if (group is RegExpNode.Look && (group.behind || unicode)) {
                    if (startsQuantifier()) error("msg.bad.quant", "")
                    group
                } else {
                    parseQuantifier(group, firstGroup)
                },
            )
        }
    }

    private fun sequence(items: List<RegExpNode>): RegExpNode = when (items.size) {
        0 -> RegExpNode.Empty
        1 -> items[0]
        else -> RegExpNode.Sequence(items)
    }

    /** A term that is no group. */
    private fun parseTerm(): RegExpNode {
        val firstGroup = groupCount
        val atom: RegExpNode
        when (val c = source[at]) {
            '^' -> {
                at++
                return RegExpNode.LineStart(multiline)
            }
            '$' -> {
                at++
                return RegExpNode.LineEnd(multiline)
            }
            '\\' -> {
                if (peek(1) == 'b' || peek(1) == 'B') {
                    at += 2
                    return RegExpNode.WordBoundary(source[at - 1] == 'B', wordCharacters())
                }
                atom = parseAtomEscape()
            }
            '.' -> {
                at++
                atom = RegExpNode.CharacterSet(if (dotAll) CodePointSet.ALL else NOT_LINE_TERMINATORS)
            }
            '[' -> atom = parseClass()
            '*', '+', '?' -> error("msg.bad.quant", c.toString())
            '{' -> {
                if (unicode) error("msg.lone.quantifier.bracket", "")
                if (startsQuantifier()) error("msg.bad.quant", "{")
                atom = literal(next())
            }
            else -> {
                if (unicode && (c == '}' || c == ']')) error("msg.lone.quantifier.bracket", "")
                atom = literal(next())
            }
        }
        return parseQuantifier(atom, firstGroup)
    }

    private fun literal(codePoint: Int): RegExpNode {
        if (ignoreCase) {
            val same = case.close(codePoint)
            if (same.rangeCount != 1 || same.rangeStart(0) != same.rangeEnd(0)) return RegExpNode.CharacterSet(same)
        }
        // With `u`, half of a pair in the pattern does not match half of a pair in the input. A set reads
        // whole code points, and so does the matcher of one.
        if (unicode && codePoint in 0xD800..0xDFFF) return RegExpNode.CharacterSet(CodePointSet.of(codePoint, codePoint))
        return RegExpNode.Literal(codePoint)
    }

    private fun startsQuantifier(): Boolean = when (peek()) {
        '*', '+', '?' -> true
        '{' -> {
            var i = at + 1
            val first = i
            while (i < end && source[i].isDigit) i++
            if (i > first && i < end && source[i] == ',') {
                i++
                while (i < end && source[i].isDigit) i++
            }
            i > first && i < end && source[i] == '}'
        }
        else -> false
    }

    private fun parseQuantifier(atom: RegExpNode, firstGroup: Int): RegExpNode {
        if (!startsQuantifier()) return atom
        var min = 0
        var max = Int.MAX_VALUE
        when (source[at++]) {
            '+' -> min = 1
            '?' -> max = 1
            '{' -> {
                val minStart = at
                min = decimal()
                val minText = source.substring(minStart, at)
                if (take(",")) {
                    if (peek() != '}') {
                        val maxStart = at
                        max = decimal()
                        val maxText = source.substring(maxStart, at)
                        if (isLess(maxText, minText)) {
                            throw ScriptRuntime.constructError("SyntaxError", Messages.getMessageById("msg.max.lt.min", maxText, minText))
                        }
                    }
                } else {
                    max = min
                }
                at++
            }
        }
        val greedy = !take("?")
        return RegExpNode.Quantifier(atom, min, max, greedy, firstGroup + 1, groupCount + 1)
    }

    /** Whether the decimal text [a] is a smaller number than [b], of any length. */
    private fun isLess(a: String, b: String): Boolean {
        val x = a.trimStart('0')
        val y = b.trimStart('0')
        return if (x.length != y.length) x.length < y.length else x < y
    }

    /** Reads digits. A number that an Int cannot hold is [Int.MAX_VALUE], which no string is as long as. */
    private fun decimal(): Int {
        var value = 0L
        while (at < end && source[at].isDigit) {
            value = minOf(value * 10 + (source[at++] - '0'), Int.MAX_VALUE.toLong())
        }
        return value.toInt()
    }

    // ---- Groups ---------------------------------------------------------------------------------

    /** Reads `(` and what belongs to it, and gives what makes the node out of the body. */
    private fun parseGroupStart(): (RegExpNode) -> RegExpNode {
        at++
        if (!take("?")) {
            val index = ++groupCount
            return { RegExpNode.Group(index, it) }
        }
        when {
            take(":") -> return ::groupAround
            take("=") -> return { RegExpNode.Look(it, behind = false, negative = false) }
            take("!") -> return { RegExpNode.Look(it, behind = false, negative = true) }
            take("<=") -> return { RegExpNode.Look(it, behind = true, negative = false) }
            take("<!") -> return { RegExpNode.Look(it, behind = true, negative = true) }
            peek() == '<' -> {
                val name = parseGroupName() ?: error("msg.invalid.group.name", "")
                val index = ++groupCount
                val places = groupPlaces.getOrPut(name) { ArrayList(1) }
                if (places.any { !excludes(it, place) }) error("msg.duplicate.group.name", name)
                places.add(place)
                groupNames.getOrPut(name) { ArrayList(1) }.add(index - 1)
                return { RegExpNode.Group(index, it) }
            }
            else -> return parseModifiers()
        }
    }

    /** A lookaround in `(?:` and `)` is a group, which takes a quantifier. */
    private fun groupAround(body: RegExpNode): RegExpNode =
        if (body is RegExpNode.Look) RegExpNode.Sequence(listOf(body)) else body

    /** `(?ims-ims:`, after the question mark. */
    private fun parseModifiers(): (RegExpNode) -> RegExpNode {
        var removing = false
        var added = 0
        var removed = 0
        while (true) {
            val c = peek()
            if (c == ':') break
            if (c == '-' && !removing) {
                removing = true
                at++
                continue
            }
            val flag = when (c) {
                'i' -> NativeRegExp.JSREG_FOLD
                'm' -> NativeRegExp.JSREG_MULTILINE
                's' -> NativeRegExp.JSREG_DOTALL
                else -> error("msg.bad.quant", "?")
            }
            if (((added or removed) and flag) != 0) error("msg.invalid.re.flag", c.toString())
            if (removing) removed = removed or flag else added = added or flag
            at++
        }
        if (added == 0 && removed == 0) error("msg.bad.quant", "?")
        at++
        val outer = Triple(ignoreCase, multiline, dotAll)
        val all = added or removed
        if ((all and NativeRegExp.JSREG_FOLD) != 0) ignoreCase = (added and NativeRegExp.JSREG_FOLD) != 0
        if ((all and NativeRegExp.JSREG_MULTILINE) != 0) multiline = (added and NativeRegExp.JSREG_MULTILINE) != 0
        if ((all and NativeRegExp.JSREG_DOTALL) != 0) dotAll = (added and NativeRegExp.JSREG_DOTALL) != 0
        return {
            ignoreCase = outer.first
            multiline = outer.second
            dotAll = outer.third
            groupAround(it)
        }
    }

    /** Whether [a] and [b] are in two alternatives of one disjunction, so that at most one takes part. */
    private fun excludes(a: Alternative?, b: Alternative?): Boolean {
        var x = a
        while (x != null) {
            var y = b
            while (y != null) {
                if (x.disjunction === y.disjunction) {
                    if (x.index != y.index) return true
                    break
                }
                y = y.parent
            }
            x = x.parent
        }
        return false
    }

    /** `<name>`, or null, with the position unchanged, when there is no valid name. */
    private fun parseGroupName(): String? {
        val start = at
        if (!take("<")) return null
        val name = StringBuilder()
        while (at < end && source[at] != '>') {
            var c = Characters.codePointAt(source, at)
            at += Characters.charCount(c)
            if (c == '\\'.code) {
                c = if (take("u")) parseUnicodeEscape(whole = true) else -1
                if (c < 0) error("msg.invalid.escape", "")
            }
            val valid = c == '$'.code || c == '_'.code ||
                if (name.isEmpty()) {
                    Characters.isUnicodeIdentifierStart(c)
                } else {
                    Characters.isUnicodeIdentifierPart(c) || c == 0x200C || c == 0x200D
                }
            if (!valid) {
                at = start
                return null
            }
            name.append(Characters.codePointToString(c))
        }
        if (name.isEmpty() || !take(">")) {
            at = start
            return null
        }
        return name.toString()
    }

    // ---- Escapes --------------------------------------------------------------------------------

    private fun parseAtomEscape(): RegExpNode {
        at++
        if (at >= end) error("msg.trail.backslash", "")
        val c = source[at]
        if (c in '1'..'9') {
            val start = at
            val group = decimal()
            if (group <= totalGroups) return RegExpNode.BackReference(null, intArrayOf(group), ignoreCase)
            if (unicode) error("msg.invalid.escape", "")
            // Annex B: not a group, so an octal escape, or the digit itself for 8 and 9.
            if (cx.hasFeature(Context.FEATURE_STRICT_MODE)) Context.reportWarning(Messages.getMessageById("msg.bad.backref", ""))
            at = start
        }
        if (c == 'k' && (unicode || hasNamedGroups)) {
            at++
            val name = parseGroupName() ?: error("msg.invalid.named.backref", "")
            return RegExpNode.BackReference(name, NO_GROUPS, ignoreCase).also { namedReferences.add(it) }
        }
        val value = parseClassEscape()
        if (value != null) {
            if (value.strings.isNotEmpty()) return classStrings(value)
            return RegExpNode.CharacterSet(if (ignoreCase) case.close(value.set) else value.set)
        }
        return literal(parseCharacterEscape(inClass = false))
    }

    /** `\d`, `\w`, `\s`, `\p{...}` and their opposites, after the backslash, or null for anything else. */
    private fun parseClassEscape(): ClassValue? {
        val set = when (peek()) {
            'd' -> DIGITS
            'D' -> negate(DIGITS)
            's' -> SPACES
            'S' -> negate(SPACES)
            'w' -> fold(wordCharacters())
            'W' -> negate(wordCharacters())
            'p', 'P' -> return if (unicode) parsePropertyEscape() else null
            else -> return null
        }
        at++
        return ClassValue(set)
    }

    private fun parsePropertyEscape(): ClassValue {
        val negative = source[at++] == 'P'
        if (!take("{")) error("msg.invalid.property", "")
        val close = source.indexOf('}', at)
        if (close < 0) error("msg.invalid.property", "")
        val property = UnicodeProperties.find(source.substring(at, close), allowStrings = sets) ?: error("msg.invalid.property", "")
        at = close + 1
        val strings = property.strings
        if (strings != null) {
            if (negative) error("msg.invalid.property", "")
            return ClassValue(fold(property.set), LinkedHashMap<String, IntArray>().also { for (s in strings) addString(it, s) }, true)
        }
        return ClassValue(if (negative) negate(fold(property.set)) else fold(property.set))
    }

    /** With `v` and `i`, the operands of a class are sets of folded characters (MaybeSimpleCaseFolding). */
    private fun fold(set: CodePointSet): CodePointSet = if (sets && ignoreCase) case.canonicalize(set) else set

    /** CharacterComplement: what is not in [set], of the characters that [fold] leaves. */
    private fun negate(set: CodePointSet): CodePointSet = if (sets && ignoreCase) case.fixed subtract set else set.complement()

    /** WordCharacters: with `i` and a Unicode mode, also the two that fold to `k` and `s`. */
    private fun wordCharacters(): CodePointSet = if (ignoreCase && unicode) FOLDED_WORD else WORD

    /** The character that an escape stands for, after the backslash. */
    private fun parseCharacterEscape(inClass: Boolean): Int {
        val c = next()
        when (c.toChar().takeIf { c < 0x80 } ?: END) {
            'f' -> return 0x0C
            'n' -> return 0x0A
            'r' -> return 0x0D
            't' -> return 0x09
            'v' -> return 0x0B
            'c' -> {
                val letter = peek()
                if (letter in 'a'..'z' || letter in 'A'..'Z' || (inClass && !unicode && (letter.isDigit || letter == '_'))) {
                    at++
                    return letter.code and 0x1F
                }
                if (unicode) error("msg.invalid.escape", "")
                // Annex B: the backslash stands for itself, and the c follows it.
                at--
                return '\\'.code
            }
            '0', '1', '2', '3', '4', '5', '6', '7' -> {
                if (c == '0'.code && !peek().isDigit) return 0
                if (unicode) error("msg.invalid.escape", "")
                var value = c - '0'.code
                if (peek() in '0'..'7') {
                    value = value * 8 + (source[at++] - '0')
                    if (value < 32 && peek() in '0'..'7') value = value * 8 + (source[at++] - '0')
                }
                return value
            }
            'x' -> {
                val value = hexDigits(2)
                if (value >= 0) return value
                if (unicode) error("msg.invalid.escape", "")
                return c
            }
            'u' -> {
                val value = parseUnicodeEscape(whole = unicode)
                if (value >= 0) return value
                if (unicode) error("msg.invalid.escape", "")
                return c
            }
            '^', '$', '\\', '.', '*', '+', '?', '(', ')', '[', ']', '{', '}', '|', '/' -> return c
            '-' -> if (!unicode || inClass) return c
            'k' -> if (hasNamedGroups) error("msg.invalid.escape", "")
            else -> {}
        }
        if (unicode) error("msg.invalid.escape", "")
        return c
    }

    /** `\u`, after the u: the character, or -1 when the digits are not there. [whole] reads pairs and braces. */
    private fun parseUnicodeEscape(whole: Boolean): Int {
        val start = at
        if (whole && take("{")) {
            var value = 0
            val first = at
            while (at < end && hexValue(source[at]) >= 0) {
                value = value * 16 + hexValue(source[at++])
                if (value > CodePointSet.MAX) error("msg.invalid.escape", "")
            }
            if (at > first && take("}")) return value
            at = start
            return -1
        }
        val high = hexDigits(4)
        if (whole && high in 0xD800..0xDBFF) {
            val between = at
            if (take("\\u")) {
                val low = hexDigits(4)
                if (low in 0xDC00..0xDFFF) return Characters.toCodePoint(high.toChar(), low.toChar())
            }
            at = between
        }
        return high
    }

    /** Exactly [count] hexadecimal digits, or -1 with the position unchanged. */
    private fun hexDigits(count: Int): Int {
        if (at + count > end) return -1
        var value = 0
        for (i in at until at + count) {
            val digit = hexValue(source[i])
            if (digit < 0) return -1
            value = value * 16 + digit
        }
        at += count
        return value
    }

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    // ---- Classes --------------------------------------------------------------------------------

    /** What a class holds: characters, and with `v` also strings, by their text. */
    private class ClassValue(
        val set: CodePointSet,
        val strings: Map<String, IntArray> = emptyMap(),
        /** Whether the syntax allows strings, so that the class takes no `^`, even if it holds none. */
        val mayContainStrings: Boolean = false,
    )

    private fun parseClass(): RegExpNode {
        at++
        val negative = take("^")
        if (sets) {
            val value = parseSetsClass(negative)
            if (value.strings.isNotEmpty()) return classStrings(value)
            return RegExpNode.CharacterSet(if (ignoreCase) case.close(value.set) else value.set)
        }
        val out = CodePointSet.Builder()
        while (true) {
            if (at >= end) error("msg.unterm.class", "")
            if (take("]")) break
            val first = parseClassAtom(out)
            if (peek() != '-' || peek(1) == ']' || at + 1 >= end) {
                if (first >= 0) out.add(first)
                continue
            }
            at++
            val last = parseClassAtom(out)
            if (first < 0 || last < 0) {
                // Annex B: a set at either end, so the hyphen is one more member.
                if (unicode) error("msg.invalid.class", "")
                if (first >= 0) out.add(first)
                if (last >= 0) out.add(last)
                out.add('-'.code)
            } else {
                if (last < first) error("msg.bad.range", "")
                out.add(first, last)
            }
        }
        var set = out.build()
        if (ignoreCase) set = case.close(set)
        return RegExpNode.CharacterSet(if (negative) set.complement() else set)
    }

    /** One member of a class: its character, or -1 when it is a set, which goes to [out]. */
    private fun parseClassAtom(out: CodePointSet.Builder): Int {
        if (at >= end) error("msg.unterm.class", "")
        if (source[at] != '\\') return next()
        at++
        if (at >= end) error("msg.trail.backslash", "")
        if (take("b")) return 0x08
        val value = parseClassEscape() ?: return parseCharacterEscape(inClass = true)
        out.add(value.set)
        return -1
    }

    // ---- Classes of the v flag ------------------------------------------------------------------

    private fun classStrings(value: ClassValue): RegExpNode =
        RegExpNode.ClassStrings(if (ignoreCase) case.close(value.set) else value.set, value.strings.values.toList(), ignoreCase)

    /** ClassContents, after `[` and `^`, to the bracket that closes it. */
    private fun parseSetsClass(negative: Boolean): ClassValue {
        enter()
        var value: ClassValue
        if (take("]")) {
            value = ClassValue(CodePointSet.EMPTY)
        } else {
            val first = parseSetsOperand()
            value = when {
                source.startsWith("&&", at) -> parseSetsOperation(first.value(), "&&", ::intersect)
                source.startsWith("--", at) -> parseSetsOperation(first.value(), "--", ::subtract)
                else -> parseSetsUnion(first)
            }
        }
        depth--
        if (negative) {
            if (value.mayContainStrings) error("msg.invalid.class", "")
            value = ClassValue(negate(value.set))
        }
        return value
    }

    /** One operand: a character, or anything else. */
    private inner class Operand(val character: Int, private val other: ClassValue?) {
        fun value(): ClassValue = other ?: ClassValue(fold(CodePointSet.of(character, character)))
    }

    private fun parseSetsUnion(firstOperand: Operand): ClassValue {
        val out = CodePointSet.Builder()
        val strings = LinkedHashMap<String, IntArray>()
        var mayContainStrings = false
        var operand = firstOperand
        while (true) {
            if (operand.character >= 0 && peek() == '-') {
                if (peek(1) == '-') error("msg.invalid.class", "")
                at++
                val last = parseSetsOperand().character
                if (last < 0) error("msg.invalid.class", "")
                if (last < operand.character) error("msg.bad.range", "")
                out.add(fold(CodePointSet.of(operand.character, last)))
            } else {
                val value = operand.value()
                out.add(value.set)
                strings.putAll(value.strings)
                mayContainStrings = mayContainStrings || value.mayContainStrings
            }
            if (take("]")) return ClassValue(out.build(), strings, mayContainStrings)
            if (source.startsWith("&&", at) || source.startsWith("--", at)) error("msg.invalid.class", "")
            operand = parseSetsOperand()
        }
    }

    private fun parseSetsOperation(first: ClassValue, operator: String, apply: (ClassValue, ClassValue) -> ClassValue): ClassValue {
        var value = first
        while (!take("]")) {
            if (!take(operator)) error(if (at >= end) "msg.unterm.class" else "msg.invalid.class", "")
            if (operator == "&&" && peek() == '&') error("msg.invalid.class", "")
            value = apply(value, parseSetsOperand().value())
        }
        return value
    }

    private fun intersect(a: ClassValue, b: ClassValue) =
        ClassValue(a.set intersect b.set, a.strings.filterKeys { it in b.strings }, a.mayContainStrings && b.mayContainStrings)

    private fun subtract(a: ClassValue, b: ClassValue) =
        ClassValue(a.set subtract b.set, a.strings.filterKeys { it !in b.strings }, a.mayContainStrings)

    private fun parseSetsOperand(): Operand {
        if (at >= end) error("msg.unterm.class", "")
        if (take("[")) return Operand(-1, parseSetsClass(take("^")))
        if (source[at] != '\\') return Operand(parseSetsCharacter(), null)
        at++
        if (at >= end) error("msg.trail.backslash", "")
        if (take("q{")) return Operand(-1, parseStringDisjunction())
        parseClassEscape()?.let { return Operand(-1, it) }
        return Operand(parseSetsEscape(), null)
    }

    /** ClassSetCharacter without a backslash. */
    private fun parseSetsCharacter(): Int {
        val c = peek()
        if (c in "()[]{}/-|" || (c == peek(1) && c in "&!#$%*+,.:;<=>?@^`~")) error("msg.invalid.class", "")
        return next()
    }

    /** ClassSetCharacter after its backslash. */
    private fun parseSetsEscape(): Int {
        if (take("b")) return 0x08
        if (peek() in "&-!#%,:;<=>@`~") return next()
        return parseCharacterEscape(inClass = true)
    }

    /** `\q{a|bc}`, after the brace. */
    private fun parseStringDisjunction(): ClassValue {
        val single = CodePointSet.Builder()
        val strings = LinkedHashMap<String, IntArray>()
        var mayContainStrings = false
        val current = ArrayList<Int>()
        while (true) {
            if (at >= end) error("msg.unterm.class", "")
            val c = source[at]
            if (c == '|' || c == '}') {
                at++
                if (current.size == 1) {
                    single.add(current[0])
                } else {
                    mayContainStrings = true
                    addString(strings, current.toIntArray())
                }
                current.clear()
                if (c == '}') return ClassValue(fold(single.build()), strings, mayContainStrings)
            } else if (c == '\\') {
                at++
                if (at >= end) error("msg.trail.backslash", "")
                current.add(parseSetsEscape())
            } else {
                current.add(parseSetsCharacter())
            }
        }
    }

    private fun addString(strings: MutableMap<String, IntArray>, string: IntArray) {
        val folded = if (ignoreCase) IntArray(string.size) { case.canonicalize(string[it]) } else string
        val key = StringBuilder()
        for (c in folded) key.append(Characters.codePointToString(c))
        strings[key.toString()] = folded
    }

    private val Char.isDigit: Boolean get() = this in '0'..'9'

    companion object {
        /** What [peek] answers at the end. No pattern character is compared with it but by accident of one rule. */
        private const val END = '\uFFFF'

        /** Each level of parentheses or brackets is a level of recursion here and in the compiler. */
        private const val MAX_DEPTH = 1000

        fun tooDeep(): EcmaError =
            ScriptRuntime.constructError("SyntaxError", Messages.getMessageById("msg.re.too.deep", ""))

        private val NO_GROUPS = IntArray(0)

        val LINE_TERMINATORS: CodePointSet = CodePointSet.of(0x0A, 0x0A, 0x0D, 0x0D, 0x2028, 0x2029)
        private val NOT_LINE_TERMINATORS = LINE_TERMINATORS.complement()
        private val DIGITS = CodePointSet.of('0'.code, '9'.code)
        private val WORD = CodePointSet.of('0'.code, '9'.code, 'A'.code, 'Z'.code, '_'.code, '_'.code, 'a'.code, 'z'.code)
        private val FOLDED_WORD = WORD union CodePointSet.of(0x17F, 0x17F, 0x212A, 0x212A)
        private val SPACES = CodePointSet.of(
            0x09, 0x0D, 0x20, 0x20, 0xA0, 0xA0, 0x1680, 0x1680, 0x2000, 0x200A, 0x2028, 0x2029, 0x202F, 0x202F,
            0x205F, 0x205F, 0x3000, 0x3000, 0xFEFF, 0xFEFF,
        )
    }
}
