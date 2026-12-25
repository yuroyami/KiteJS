/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.AbstractEcmaObjectOperations
import io.github.yuroyami.kitejs.rhino.AbstractEcmaStringOperations
import io.github.yuroyami.kitejs.rhino.Callable
import io.github.yuroyami.kitejs.rhino.Context
import io.github.yuroyami.kitejs.rhino.IdFunctionObject
import io.github.yuroyami.kitejs.rhino.IdScriptableObject
import io.github.yuroyami.kitejs.rhino.LimitedText
import io.github.yuroyami.kitejs.rhino.Messages
import io.github.yuroyami.kitejs.rhino.NativeArray
import io.github.yuroyami.kitejs.rhino.NativeObject
import io.github.yuroyami.kitejs.rhino.NativeProxy
import io.github.yuroyami.kitejs.rhino.RhinoInternals
import io.github.yuroyami.kitejs.rhino.ScriptRuntime
import io.github.yuroyami.kitejs.rhino.ScriptRuntimeES6
import io.github.yuroyami.kitejs.rhino.Scriptable
import io.github.yuroyami.kitejs.rhino.ScriptableObject
import io.github.yuroyami.kitejs.rhino.ScriptableObject.LambdaGetterFunction
import io.github.yuroyami.kitejs.rhino.Symbol
import io.github.yuroyami.kitejs.rhino.SymbolKey
import io.github.yuroyami.kitejs.rhino.TopLevel
import io.github.yuroyami.kitejs.rhino.Undefined
import io.github.yuroyami.kitejs.rhino.isHostStackOverflow

/**
 * The `RegExp` object. [RegExpParser] and [RegExpEmitter] compile the pattern, and [RegExpMatcher] runs it.
 *
 * Nothing here calls a platform regex engine, so JVM, JS, iOS and Wasm all answer the same thing.
 */
@RhinoInternals
public open class NativeRegExp : IdScriptableObject {

    internal var re: RECompiled? = null
    internal var lastIndex: Any? = ScriptRuntime.zeroObj
    private var lastIndexAttr: Int = DONTENUM or PERMANENT

    /**
     * Whether this is `RegExp.prototype`: it carries the methods, but is an ordinary object with
     * no pattern and no `lastIndex` (ECMAScript 2015, 21.2.5), so they throw on it.
     */
    internal var isPrototype: Boolean = false

    internal constructor() : super()

    internal constructor(scope: Scriptable, regexpCompiled: RECompiled) : super() {
        this.re = regexpCompiled
        setLastIndex(ScriptRuntime.zeroObj)
        ScriptRuntime.setBuiltinProtoAndParent(this, scope, TopLevel.Builtins.RegExp)
    }

    override val className: String
        get() = if (isPrototype) "Object" else "RegExp"

    override val typeOf: String
        get() = "object"

    /** `RegExp.prototype.compile` (ECMAScript 2025, B.2.4.1). */
    private fun js_compile(cx: Context, args: Array<Any?>): Scriptable {
        val pattern = if (args.isNotEmpty()) args[0] else Undefined.instance
        val flags = if (args.size > 1) args[1] else Undefined.instance
        if (pattern is NativeRegExp && isInstance(pattern)) {
            if (flags !== Undefined.instance) throw ScriptRuntime.typeErrorById("msg.bad.regexp.compile")
            re = pattern.re
            setLastIndex(ScriptRuntime.zeroObj)
        } else {
            initialize(cx, pattern, flags)
        }
        return this
    }

    /** RegExpInitialize (ECMAScript 2025, 22.2.3.3). */
    internal fun initialize(cx: Context, pattern: Any?, flags: Any?) {
        val source = if (pattern === Undefined.instance) "" else ScriptRuntime.toString(pattern)
        re = compileRE(cx, source, if (flags === Undefined.instance) null else ScriptRuntime.toString(flags), false)
        setLastIndex(ScriptRuntime.zeroObj)
    }

    override fun toString(): String {
        val re = re!!
        val buf = StringBuilder().append('/').append(re.escapedSource).append('/')
        for ((letter, flag) in FLAG_LETTERS) if ((re.flags and flag) != 0) buf.append(letter)
        return buf.toString()
    }

    internal val flags: Int get() = re!!.flags

    /** RegExpBuiltinExec (ECMAScript 2025, 22.2.7.2). */
    internal fun execSub(cx: Context, scopeObj: Scriptable, args: Array<Any?>, matchType: Int): Any? {
        val reImpl = getImpl(cx)
        val str: String = if (args.isEmpty() && cx.languageVersion < Context.VERSION_ES6) {
            reImpl.input ?: ScriptRuntime.toString(Undefined.instance)
        } else {
            ScriptRuntime.toString(args, 0)
        }

        // The conversion runs for every regexp, even one that then starts at 0, and a script can see it.
        val last = ScriptRuntime.toLength(lastIndex)
        val moves = (re!!.flags and (JSREG_GLOB or JSREG_STICKY)) != 0
        if (moves && last > str.length) {
            setLastIndex(ScriptRuntime.zeroObj)
            return if (matchType == PREFIX) Undefined.instance else null
        }

        val indexp = intArrayOf(if (moves) last.toInt() else 0)
        val rval = executeRegExp(cx, scopeObj, reImpl, str, indexp, matchType)
        if (moves) {
            setLastIndex(if (rval == null || rval === Undefined.instance) ScriptRuntime.zeroObj else indexp[0])
        }
        return rval
    }

    private fun setLastIndex(value: Any?) {
        if ((lastIndexAttr and READONLY) != 0) {
            throw ScriptRuntime.typeErrorById("msg.modify.readonly", "lastIndex")
        }
        lastIndex = value
    }

    // ---- Running a match ---------------------------------------------------------------------

    internal fun executeRegExp(cx: Context, scope: Scriptable, res: RegExpImpl, str: String, indexp: IntArray, matchType: Int): Any? {
        val result = executeRegExpInternal(cx, scope, res, str, indexp, matchType)

        if (result == null) {
            if (matchType != PREFIX) return null
            return Undefined.instance
        }
        if (matchType == TEST) {
            // A test only needs a yes, so no array is built.
            return true
        }

        val captures = result.captures
        val obj = cx.newArray(scope, captures.size + 1)
        obj.put(0, obj, result.match)
        for (i in captures.indices) {
            obj.put(i + 1, obj, captures[i] ?: Undefined.instance)
        }
        obj.put("index", obj, result.index)
        obj.put("input", obj, str)
        if (result.groups.isNotEmpty()) {
            obj.put("groups", obj, groupsObject(result))
        } else {
            obj.put("groups", obj, Undefined.instance)
        }
        if ((re!!.flags and JSREG_HAS_INDICES) != 0) obj.put("indices", obj, indicesArray(cx, scope, result))
        return obj
    }

    /** MakeMatchIndicesIndexPairArray (ECMAScript 2025, 22.2.7.8). */
    private fun indicesArray(cx: Context, scope: Scriptable, result: ExecResult): Scriptable {
        val pairs = arrayOfNulls<Any?>(result.captures.size + 1)
        for (i in pairs.indices) {
            val start = result.positions[2 * i]
            pairs[i] = if (start < 0) Undefined.instance else cx.newArray(scope, arrayOf<Any?>(start, result.positions[2 * i + 1]))
        }
        val indices = cx.newArray(scope, pairs)
        val names = re!!.groupNames
        if (names.isEmpty()) {
            indices.put("groups", indices, Undefined.instance)
        } else {
            val groups = NativeObject()
            for ((name, numbers) in names) {
                val number = numbers.firstOrNull { result.positions[2 * it + 2] >= 0 } ?: numbers[0]
                groups.put(name, groups, pairs[number + 1])
            }
            indices.put("groups", indices, groups)
        }
        return indices
    }

    private fun groupsObject(result: ExecResult): Scriptable {
        val groups = NativeObject()
        for ((name, value) in result.groups) groups.put(name, groups, value ?: Undefined.instance)
        return groups
    }

    /** [indexp] is one int in and one int out: where to start, then where the match ended. */
    internal fun executeRegExpInternal(
        cx: Context, scope: Scriptable, res: RegExpImpl, str: String, indexp: IntArray, matchType: Int,
        sticky: Boolean = (re!!.flags and JSREG_STICKY) != 0,
    ): ExecResult? {
        val re = re!!
        val from = minOf(indexp[0], str.length)
        val everyLine = res.multiline && cx.languageVersion < Context.VERSION_ES6
        cx.chargeElements(re.program.registerCount)
        val matcher = RegExpMatcher(cx, re.program, str, everyLine)
        if (!matcher.find(from, sticky)) return null

        val index = matcher.start(0)
        val end = matcher.end(0)
        indexp[0] = end

        val parens = arrayOfNulls<SubString>(re.parenCount)
        val positions = IntArray(2 * re.parenCount + 2)
        for (i in 0..re.parenCount) {
            val start = matcher.start(i)
            positions[2 * i] = start
            positions[2 * i + 1] = matcher.end(i)
            if (i > 0 && start >= 0) parens[i - 1] = SubString(str, start, matcher.end(i) - start)
        }
        val result = ExecResult(index, if (matchType == TEST) null else str.substring(index, end), positions)
        if (matchType != TEST) {
            for (paren in parens) result.captures.add(paren?.toString())
            // Of the groups that share a name, at most one took part.
            for ((name, numbers) in re.groupNames) {
                result.groups[name] = numbers.firstNotNullOfOrNull { result.captures[it] }
            }
        }

        res.input = str
        res.parens = if (parens.isEmpty()) null else parens
        // `RegExp.lastParen` is the last group of the pattern, or "" when that group took no part.
        res.lastParen = parens.lastOrNull() ?: SubString()
        res.lastMatch = SubString(str, index, end - index)
        // JS 1.2 defined $` as the left context of the last match, following perl4.
        val left = if (cx.languageVersion == Context.VERSION_1_2) minOf(from, index) else 0
        res.leftContext = SubString(str, left, index - left)
        res.rightContext = SubString(str, end, str.length - end)
        return result
    }

    // ---- The id-based property surface ---------------------------------------------------------

    override val maxInstanceId: Int get() = MAX_INSTANCE_ID

    override fun findInstanceIdInfo(s: String): Int {
        // source, flags and the flag booleans are accessors on RegExp.prototype.
        if (s == "lastIndex" && !isPrototype) return instanceIdInfo(lastIndexAttr, Id_lastIndex)
        return super.findInstanceIdInfo(s)
    }

    override fun getInstanceIdName(id: Int): String = when (id) {
        Id_lastIndex -> "lastIndex"
        else -> super.getInstanceIdName(id)
    }

    override fun getInstanceIdValue(id: Int): Any? = when (id) {
        Id_lastIndex -> lastIndex
        else -> super.getInstanceIdValue(id)
    }

    override fun setInstanceIdValue(id: Int, value: Any?) {
        if (id == Id_lastIndex) {
            setLastIndex(value)
            return
        }
        super.setInstanceIdValue(id, value)
    }

    override fun setInstanceIdAttributes(id: Int, attr: Int) {
        if (id == Id_lastIndex) {
            lastIndexAttr = attr
            return
        }
        super.setInstanceIdAttributes(id, attr)
    }

    override fun initPrototypeId(id: Int) {
        when (id) {
            SymbolId_match -> {
                initPrototypeMethod(REGEXP_TAG, id, SymbolKey.MATCH, "[Symbol.match]", 1)
                return
            }
            SymbolId_matchAll -> {
                initPrototypeMethod(REGEXP_TAG, id, SymbolKey.MATCH_ALL, "[Symbol.matchAll]", 1)
                return
            }
            SymbolId_search -> {
                initPrototypeMethod(REGEXP_TAG, id, SymbolKey.SEARCH, "[Symbol.search]", 1)
                return
            }
            SymbolId_replace -> {
                initPrototypeMethod(REGEXP_TAG, id, SymbolKey.REPLACE, "[Symbol.replace]", 2)
                return
            }
            SymbolId_split -> {
                initPrototypeMethod(REGEXP_TAG, id, SymbolKey.SPLIT, "[Symbol.split]", 2)
                return
            }
        }

        val s: String
        val arity: Int
        when (id) {
            Id_compile -> { arity = 2; s = "compile" }
            Id_toString -> { arity = 0; s = "toString" }
            Id_toSource -> { arity = 0; s = "toSource" }
            Id_exec -> { arity = 1; s = "exec" }
            Id_test -> { arity = 1; s = "test" }
            Id_prefix -> { arity = 1; s = "prefix" }
            else -> throw IllegalArgumentException(id.toString())
        }
        initPrototypeMethod(REGEXP_TAG, id, s, arity)
    }

    override fun execIdCall(f: IdFunctionObject, cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        if (!f.hasTag(REGEXP_TAG)) return super.execIdCall(f, cx, scope, thisObj, args)

        return when (f.methodId()) {
            Id_compile -> realThis(thisObj, f).js_compile(cx, args)
            Id_toString -> {
                // Generic: "/" + source + "/" + flags, read through the accessors or whatever
                // the object has, so RegExp.prototype prints /(?:)/ and a plain object works too.
                val r = requireObject(thisObj)
                val source = ScriptRuntime.toString(ScriptRuntime.getObjectProp(r, "source", cx, scope))
                val flags = ScriptRuntime.toString(ScriptRuntime.getObjectProp(r, "flags", cx, scope))
                "/$source/$flags"
            }
            Id_toSource -> realThis(thisObj, f).toString()
            Id_exec -> js_exec(cx, scope, thisObj, args)
            Id_test -> js_test(cx, scope, thisObj, args)
            Id_prefix -> realThis(thisObj, f).execSub(cx, scope, args, PREFIX)
            SymbolId_match -> js_SymbolMatch(cx, scope, thisObj, args)
            SymbolId_matchAll -> js_SymbolMatchAll(cx, scope, thisObj, args)
            SymbolId_search -> js_SymbolSearch(cx, scope, thisObj, args)
            SymbolId_replace -> js_SymbolReplace(cx, scope, thisObj, args)
            SymbolId_split -> js_SymbolSplit(cx, scope, thisObj, args)
            else -> throw IllegalArgumentException(f.methodId().toString())
        }
    }

    override fun findPrototypeId(k: Symbol): Int = when {
        SymbolKey.MATCH == k -> SymbolId_match
        SymbolKey.MATCH_ALL == k -> SymbolId_matchAll
        SymbolKey.SEARCH == k -> SymbolId_search
        SymbolKey.REPLACE == k -> SymbolId_replace
        SymbolKey.SPLIT == k -> SymbolId_split
        else -> 0
    }

    override fun findPrototypeId(name: String): Int = when (name) {
        "compile" -> Id_compile
        "toString" -> Id_toString
        "toSource" -> Id_toSource
        "exec" -> Id_exec
        "test" -> Id_test
        "prefix" -> Id_prefix
        else -> 0
    }

    // ---- The Symbol protocols String.prototype uses --------------------------------------------

    private fun js_SymbolMatch(cx: Context, scope: Scriptable, thisScriptable: Scriptable?, args: Array<Any?>): Any? {
        val thisObj = requireObject(thisScriptable)

        val string = ScriptRuntime.toString(if (args.isNotEmpty()) args[0] else Undefined.instance)
        val flags = ScriptRuntime.toString(ScriptRuntime.getObjectProp(thisObj, "flags", cx))
        val fullUnicode = flags.indexOf('u') != -1 || flags.indexOf('v') != -1

        if (flags.indexOf('g') == -1) return regExpExec(thisObj, string, cx, scope)

        setLastIndex(thisObj, ScriptRuntime.zeroObj)
        val result = cx.newArray(scope, 0)
        var i = 0
        while (true) {
            val match = regExpExec(thisObj, string, cx, scope) ?: return if (i == 0) null else result

            val matchStr = ScriptRuntime.toString(ScriptRuntime.getObjectIndex(match, 0.0, cx, scope))
            result.put(i++, result, matchStr)

            // An empty match would otherwise stall on the same index forever.
            if (matchStr.isEmpty()) {
                val thisIndex = getLastIndex(cx, thisObj)
                setLastIndex(thisObj, ScriptRuntime.advanceStringIndex(string, thisIndex, fullUnicode))
            }
        }
    }

    private fun js_test(cx: Context, scope: Scriptable, thisArg: Scriptable?, args: Array<Any?>): Boolean {
        val regexp = requireObject(thisArg)
        val string = ScriptRuntime.toString(if (args.isNotEmpty()) args[0] else Undefined.instance)
        val exec = ScriptRuntime.getObjectProp(regexp, "exec", cx, scope)
        if (regexp is NativeRegExp && !regexp.isPrototype && (exec !is Callable || isBuiltinExec(exec))) {
            return regexp.execSub(cx, scope, arrayOf<Any?>(string), TEST) == true
        }
        return execWithMethod(regexp, string, cx, scope, exec) != null
    }

    private fun js_SymbolSearch(cx: Context, scope: Scriptable, thisArg: Scriptable?, args: Array<Any?>): Any? {
        val thisObj = requireObject(thisArg)

        val string = ScriptRuntime.toString(if (args.isNotEmpty()) args[0] else Undefined.instance)
        // A search must not move lastIndex, so it is put back.
        val previousLastIndex = ScriptRuntime.getObjectProp(thisObj, "lastIndex", cx, scope)
        if (!ScriptRuntime.same(previousLastIndex, 0)) setLastIndex(thisObj, ScriptRuntime.zeroObj)

        val result = regExpExec(thisObj, string, cx, scope)

        val currentLastIndex = ScriptRuntime.getObjectProp(thisObj, "lastIndex", cx, scope)
        if (!ScriptRuntime.same(currentLastIndex, previousLastIndex)) setLastIndex(thisObj, previousLastIndex)

        return if (result == null) -1 else ScriptRuntime.getObjectProp(result, "index", cx, scope)
    }

    private fun js_SymbolMatchAll(cx: Context, scope: Scriptable, thisArg: Scriptable?, args: Array<Any?>): Any? {
        val thisObj = requireObject(thisArg)

        val s = ScriptRuntime.toString(if (args.isNotEmpty()) args[0] else Undefined.instance)

        val topLevelScope = getTopLevelScope(scope)
        val defaultConstructor = ScriptRuntime.getExistingCtor(cx, topLevelScope, "RegExp")
        val c = AbstractEcmaObjectOperations.speciesConstructor(cx, thisObj, defaultConstructor)

        val flags = ScriptRuntime.toString(ScriptRuntime.getObjectProp(thisObj, "flags", cx))
        val matcher = c.construct(cx, scope, arrayOf<Any?>(thisObj, flags))

        setLastIndex(matcher, getLastIndex(cx, thisObj))
        val global = flags.indexOf('g') != -1
        val fullUnicode = flags.indexOf('u') != -1 || flags.indexOf('v') != -1

        return NativeRegExpStringIterator(scope, matcher, s, global, fullUnicode)
    }

    private fun js_SymbolReplace(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        // The fast path only applies when nothing about this regexp has been replaced by a script.
        if (thisObj is NativeRegExp && isUntouched(thisObj)) return thisObj.js_SymbolReplaceFast(cx, scope, thisObj, args)
        return js_SymbolReplaceSlow(cx, scope, requireObject(thisObj), args)
    }

    private fun isUntouched(regexp: NativeRegExp): Boolean =
        !regexp.isPrototype && (regexp.lastIndexAttr and READONLY) == 0 &&
            // A lastIndex that is an object runs a script when it is read, which can change the regexp.
            regexp.lastIndex is Number && hasBuiltinExec(regexp)

    /** Looks at `exec` without running a script, since the specification reads `flags` first. */
    private fun hasBuiltinExec(regexp: NativeRegExp): Boolean {
        var holder: Scriptable? = regexp
        while (holder != null) {
            if (holder !is ScriptableObject || holder is NativeProxy) return false
            if (holder.has("exec", holder)) {
                val getter = holder.getGetterOrSetter("exec", 0, holder, false)
                return (getter == null || getter === Undefined.instance) && isBuiltinExec(holder.get("exec", holder))
            }
            holder = holder.prototype
        }
        return false
    }

    private fun js_SymbolReplaceFast(cx: Context, scope: Scriptable, thisObj: NativeRegExp, args: Array<Any?>): Any? {
        val s = ScriptRuntime.toString(if (args.isNotEmpty()) args[0] else Undefined.instance)
        val lengthS = s.length
        val replaceValue = if (args.size > 1) args[1] else Undefined.instance
        val functionalReplace = replaceValue is Callable
        val replaceOps: List<AbstractEcmaStringOperations.ReplacementOperation>
        val replaceFn: Callable?
        val replaceString = if (functionalReplace) null else ScriptRuntime.toString(replaceValue)
        if (!functionalReplace) {
            replaceFn = null
            replaceOps = AbstractEcmaStringOperations.buildReplacementList(replaceString!!)
        } else {
            replaceFn = replaceValue
            replaceOps = emptyList()
        }
        val flags = ScriptRuntime.toString(ScriptRuntime.getObjectProp(thisObj, "flags", cx))
        val fullUnicode = flags.indexOf('u') != -1 || flags.indexOf('v') != -1

        val global = (re!!.flags and JSREG_GLOB) != 0
        if ((flags.indexOf('g') != -1) != global || !isUntouched(thisObj)) {
            // A script changed what `flags` reports, or that read ran a script which changed the regexp,
            // so the spec's steps run with the flags it read.
            return js_SymbolReplaceSlow(cx, scope, thisObj, arrayOf(s, replaceFn ?: replaceString), flags)
        }

        val results = ArrayList<ExecResult>()
        val reImpl = getImpl(cx)
        val sticky = (re!!.flags and JSREG_STICKY) != 0
        val indexp = intArrayOf(0)
        if (global) {
            setLastIndex(ScriptRuntime.zeroObj)
            while (indexp[0] <= lengthS) {
                val result = executeRegExpInternal(cx, scope, reImpl, s, indexp, MATCH) ?: break
                results.add(result)
                if (result.match!!.isEmpty()) {
                    indexp[0] = ScriptRuntime.advanceStringIndex(s, indexp[0].toLong(), fullUnicode).toInt()
                }
            }
        } else {
            val last = if (sticky) ScriptRuntime.toLength(lastIndex) else 0L
            if (last <= lengthS) {
                indexp[0] = last.toInt()
                executeRegExpInternal(cx, scope, reImpl, s, indexp, MATCH)?.let { results.add(it) }
            }
            if (sticky) setLastIndex(if (results.isEmpty()) ScriptRuntime.zeroObj else indexp[0])
        }

        val accumulatedResult = LimitedText()
        var nextSourcePosition = 0
        for (result in results) {
            val matched = result.match!!
            val matchLength = matched.length
            val position = ScriptRuntime.clamp(result.index, 0, lengthS)

            val namedCaptures: Any? = if (result.groups.isNotEmpty()) groupsObject(result) else Undefined.instance

            val replacementString = if (functionalReplace) {
                makeComplexReplacement(cx, scope, matched, result.captures, position, s, namedCaptures, replaceFn!!)
            } else {
                makeSimpleReplacement(cx, scope, matched, result.captures, position, s, namedCaptures, replaceOps)
            }

            if (position >= nextSourcePosition) {
                accumulatedResult.append(s, nextSourcePosition, position)
                accumulatedResult.append(replacementString)
                nextSourcePosition = position + matchLength
            }
        }

        if (nextSourcePosition >= lengthS) return accumulatedResult.toString()
        accumulatedResult.append(s.substring(nextSourcePosition))
        return accumulatedResult.toString()
    }

    /** [flagsRead] is what the fast path already read from `flags`, so the getter does not run twice. */
    private fun js_SymbolReplaceSlow(cx: Context, scope: Scriptable, thisObj: Scriptable, args: Array<Any?>, flagsRead: String? = null): Any? {
        if (!ScriptRuntime.isObject(thisObj)) {
            throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(thisObj))
        }

        val s = ScriptRuntime.toString(if (args.isNotEmpty()) args[0] else Undefined.instance)
        val lengthS = s.length
        val replaceValue = if (args.size > 1) args[1] else Undefined.instance
        val functionalReplace = replaceValue is Callable
        val replaceOps: List<AbstractEcmaStringOperations.ReplacementOperation>
        val replaceFn: Callable?

        if (!functionalReplace) {
            replaceFn = null
            replaceOps = AbstractEcmaStringOperations.buildReplacementList(ScriptRuntime.toString(replaceValue))
        } else {
            replaceFn = replaceValue
            replaceOps = emptyList()
        }
        val flags = flagsRead ?: ScriptRuntime.toString(ScriptRuntime.getObjectProp(thisObj, "flags", cx))
        val global = flags.indexOf('g') != -1
        val fullUnicode = flags.indexOf('u') != -1 || flags.indexOf('v') != -1
        if (global) setLastIndex(thisObj, ScriptRuntime.zeroObj)

        val results = ArrayList<Any?>()
        var done = false
        while (!done) {
            val result = regExpExec(thisObj, s, cx, scope)
            if (result == null) {
                done = true
            } else {
                results.add(result)
                if (!global) {
                    done = true
                } else {
                    val matchStr = ScriptRuntime.toString(ScriptRuntime.getObjectIndex(result, 0.0, cx, scope))
                    if (matchStr.isEmpty()) {
                        val thisIndex = getLastIndex(cx, thisObj)
                        setLastIndex(thisObj, ScriptRuntime.advanceStringIndex(s, thisIndex, fullUnicode))
                    }
                }
            }
        }

        val accumulatedResult = LimitedText()
        var nextSourcePosition = 0
        for (result in results) {
            val resultLength = ScriptRuntime.toLength(ScriptRuntime.getObjectProp(result, "length", cx, scope))
            val nCaptures = if (resultLength - 1 > 0) resultLength - 1 else 0L
            val matched = ScriptRuntime.toString(ScriptRuntime.getObjectIndex(result, 0.0, cx, scope))
            val matchLength = matched.length
            val positionDbl = ScriptRuntime.toInteger(ScriptRuntime.getObjectProp(result, "index", cx, scope))
            val position = ScriptRuntime.clamp(positionDbl.toInt(), 0, lengthS)

            val captures = ArrayList<Any?>()
            var n = 1L
            while (n <= nCaptures) {
                cx.addInstructionCount(1)
                var capN = ScriptRuntime.getObjectElem(result, n.toDouble(), cx, scope)
                if (!Undefined.isUndefined(capN)) capN = ScriptRuntime.toString(capN)
                captures.add(capN)
                ++n
            }

            val namedCaptures = ScriptRuntime.getObjectProp(result, "groups", cx, scope)
            val replacementString = if (functionalReplace) {
                makeComplexReplacement(cx, scope, matched, captures, position, s, namedCaptures, replaceFn!!)
            } else {
                makeSimpleReplacement(cx, scope, matched, captures, position, s, namedCaptures, replaceOps)
            }

            if (position >= nextSourcePosition) {
                accumulatedResult.append(s, nextSourcePosition, position)
                accumulatedResult.append(replacementString)
                nextSourcePosition = position + matchLength
            }
        }

        if (nextSourcePosition >= lengthS) return accumulatedResult.toString()
        accumulatedResult.append(s.substring(nextSourcePosition))
        return accumulatedResult.toString()
    }

    private fun makeComplexReplacement(
        cx: Context,
        scope: Scriptable,
        matched: String,
        captures: List<Any?>,
        position: Int,
        s: String,
        namedCaptures: Any?,
        replaceFunction: Callable,
    ): String {
        val replacerArgs = arrayOfNulls<Any?>(1 + captures.size + (if (Undefined.isUndefined(namedCaptures)) 2 else 3))
        replacerArgs[0] = matched
        var i = 1
        while (i <= captures.size) {
            replacerArgs[i] = captures[i - 1] ?: Undefined.instance
            i++
        }
        replacerArgs[i++] = position
        replacerArgs[i++] = s
        if (!Undefined.isUndefined(namedCaptures)) replacerArgs[i++] = namedCaptures

        val callThis = ScriptRuntime.getApplyOrCallThis(cx, scope, null, 0, replaceFunction)
        return ScriptRuntime.toString(replaceFunction.call(cx, scope, callThis, replacerArgs))
    }

    private fun makeSimpleReplacement(
        cx: Context,
        scope: Scriptable,
        matched: String,
        captures: List<Any?>,
        position: Int,
        s: String,
        namedCapturesIn: Any?,
        replaceOps: List<AbstractEcmaStringOperations.ReplacementOperation>,
    ): String {
        var namedCaptures = namedCapturesIn
        if (!Undefined.isUndefined(namedCaptures)) namedCaptures = ScriptRuntime.toObject(scope, namedCaptures)
        return AbstractEcmaStringOperations.getSubstitution(
            cx, scope, matched, s, position, captures, namedCaptures, replaceOps,
        )
    }

    private fun js_SymbolSplit(cx: Context, scope: Scriptable, rxArg: Scriptable?, args: Array<Any?>): Any? {
        val rx = requireObject(rxArg)

        val s = ScriptRuntime.toString(if (args.isNotEmpty()) args[0] else Undefined.instance)

        val topLevelScope = getTopLevelScope(scope)
        val defaultConstructor = ScriptRuntime.getExistingCtor(cx, topLevelScope, "RegExp")
        val c = AbstractEcmaObjectOperations.speciesConstructor(cx, rx, defaultConstructor)

        val flags = ScriptRuntime.toString(ScriptRuntime.getObjectProp(rx, "flags", cx))
        val unicodeMatching = flags.indexOf('u') != -1 || flags.indexOf('v') != -1
        val a = cx.newArray(scope, 0) as NativeArray
        // The splitter always runs sticky, so each step starts exactly where the last one ended.
        val newFlags = if (flags.indexOf('y') != -1) flags else flags + "y"
        val splitter = c.construct(cx, scope, arrayOf<Any?>(rx, newFlags))

        val limit = if (args.size > 1) args[1] else Undefined.instance
        val lim = if (Undefined.isUndefined(limit)) Int.MAX_VALUE.toLong() else ScriptRuntime.toUint32(limit)
        if (lim == 0L) return a

        if (splitter is NativeRegExp && !splitter.isPrototype) {
            val exec = getProperty(splitter, "exec")
            if ((splitter.lastIndexAttr and READONLY) == 0 && isBuiltinExec(exec)) {
                return js_SymbolSplitFast(cx, scope, splitter, s, lim, unicodeMatching, a)
            }
        }
        return js_SymbolSplitSlow(cx, scope, splitter, s, lim, unicodeMatching, a)
    }

    private fun js_SymbolSplitSlow(
        cx: Context,
        scope: Scriptable,
        splitter: Scriptable,
        s: String,
        lim: Long,
        unicodeMatching: Boolean,
        a: NativeArray,
    ): Any? {
        var lengthA = 0

        if (s.isEmpty()) {
            if (regExpExec(splitter, s, cx, scope) != null) return a
            a.put(0, a, s)
            return a
        }

        val size = s.length
        var p = 0L
        var q = p
        while (q < size) {
            setLastIndex(splitter, q)
            val z = regExpExec(splitter, s, cx, scope)
            if (z == null) {
                q = ScriptRuntime.advanceStringIndex(s, q, unicodeMatching)
            } else {
                var e = getLastIndex(cx, splitter)
                if (e > size) e = size.toLong()
                if (e == p) {
                    q = ScriptRuntime.advanceStringIndex(s, q, unicodeMatching)
                } else {
                    a.put(a.length.toInt(), a, s.substring(p.toInt(), q.toInt()))
                    lengthA++
                    if (a.length == lim) return a

                    p = e
                    var numberOfCaptures = ScriptRuntime.toLength(ScriptRuntime.getObjectProp(z, "length", cx, scope))
                    numberOfCaptures = if (numberOfCaptures - 1 > 0) numberOfCaptures - 1 else 0L
                    var i = 1L
                    while (i <= numberOfCaptures) {
                        cx.addInstructionCount(1)
                        a.put(a.length.toInt(), a, ScriptRuntime.getObjectIndex(z, i.toDouble(), cx, scope))
                        i += 1
                        lengthA++
                        if (lengthA.toLong() == lim) return a
                    }
                    q = p
                }
            }
        }
        a.put(a.length.toInt(), a, s.substring(p.toInt(), size))
        return a
    }

    private fun js_SymbolSplitFast(
        cx: Context,
        scope: Scriptable,
        splitter: NativeRegExp,
        s: String,
        lim: Long,
        unicodeMatching: Boolean,
        a: NativeArray,
    ): Any? {
        var lengthA = 0
        val indexp = intArrayOf(0)
        val reImpl = getImpl(cx)

        if (s.isEmpty()) {
            if (splitter.executeRegExpInternal(cx, scope, reImpl, s, indexp, MATCH) != null) return a
            a.put(0, a, s)
            return a
        }

        val size = s.length
        var p = 0
        var q = 0
        while (q < size) {
            // The steps try each position with a sticky regexp. One search finds the same position.
            indexp[0] = q
            val result = splitter.executeRegExpInternal(cx, scope, reImpl, s, indexp, MATCH, sticky = false) ?: break
            q = result.index
            if (q >= size) break
            val e = indexp[0]
            if (e == p) {
                q = ScriptRuntime.advanceStringIndex(s, q.toLong(), unicodeMatching).toInt()
                continue
            }
            a.put(a.length.toInt(), a, s.substring(p, q))
            lengthA++
            if (a.length == lim) return a

            p = e
            for (capture in result.captures) {
                a.put(a.length.toInt(), a, capture ?: Undefined.instance)
                lengthA++
                if (lengthA.toLong() == lim) return a
            }
            q = p
        }
        a.put(a.length.toInt(), a, s.substring(p, size))
        return a
    }

    public companion object {
        internal val REGEXP_TAG: Any = Any()

        public const val JSREG_GLOB: Int = 0x1 // 'g', global
        public const val JSREG_FOLD: Int = 0x2 // 'i', fold case
        public const val JSREG_MULTILINE: Int = 0x4 // 'm'
        public const val JSREG_DOTALL: Int = 0x8 // 's'
        public const val JSREG_STICKY: Int = 0x10 // 'y'
        public const val JSREG_UNICODE: Int = 0x20 // 'u'
        public const val JSREG_HAS_INDICES: Int = 0x40 // 'd'
        public const val JSREG_UNICODE_SETS: Int = 0x80 // 'v'

        // What kind of answer the caller wants.
        public const val TEST: Int = 0
        public const val MATCH: Int = 1
        public const val PREFIX: Int = 2

        /** The flags, in the order in which `flags` lists them. */
        private val FLAG_LETTERS = listOf(
            'd' to JSREG_HAS_INDICES, 'g' to JSREG_GLOB, 'i' to JSREG_FOLD, 'm' to JSREG_MULTILINE,
            's' to JSREG_DOTALL, 'u' to JSREG_UNICODE, 'v' to JSREG_UNICODE_SETS, 'y' to JSREG_STICKY,
        )

        // ---- Setup ---------------------------------------------------------------------------

        internal fun init(cx: Context, scope: Scriptable, sealed: Boolean): Any {
            val proto = NativeRegExpInstantiator.withLanguageVersion(cx.languageVersion)
            proto.isPrototype = true
            proto.activatePrototypeMap(MAX_PROTOTYPE_ID)
            proto.parentScope = scope
            proto.prototype = getObjectPrototype(scope)
            defineAccessors(cx, proto)

            val ctor = NativeRegExpCtor.init(cx, scope, sealed)
            // The spec pins RegExp.prototype.constructor to the built-in constructor.
            proto.defineProperty("constructor", ctor, DONTENUM)

            ScriptRuntime.setFunctionProtoAndParent(ctor, cx, scope)
            ctor.setImmunePrototypeProperty(proto)

            if (sealed) {
                proto.sealObject()
                ctor.sealObject()
            }

            defineProperty(scope, "RegExp", ctor, DONTENUM)
            ScriptRuntimeES6.addSymbolSpecies(cx, scope, ctor)
            return ctor
        }

        /**
         * `source`, `flags` and the flag booleans, as the accessors ECMAScript 2015, 21.2.5 puts on
         * the prototype. On the prototype itself `source` is "(?:)" and a flag is undefined; on
         * any other object that is not a RegExp they throw.
         */
        private fun defineAccessors(cx: Context, proto: NativeRegExp) {
            fun getter(name: String, read: (NativeRegExp) -> Any?, onPrototype: Any?) = LambdaGetterFunction { self ->
                when {
                    self is NativeRegExp && !self.isPrototype -> read(self)
                    self === proto -> onPrototype
                    else -> throw ScriptRuntime.typeErrorById(
                        "msg.incompat.call.details",
                        "get $name",
                        if (self == null) "undefined" else self.className,
                        "NativeRegExp",
                    )
                }
            }
            proto.defineProperty(cx, "dotAll", getter("dotAll", { (it.flags and JSREG_DOTALL) != 0 }, Undefined.instance), null, DONTENUM)
            proto.defineProperty(cx, "flags", LambdaGetterFunction { self ->
                // Generic: whatever the object answers for each flag, in ECMAScript's order.
                val r = requireObject(self)
                val out = StringBuilder()
                for ((name, letter) in FLAG_PROPERTIES) {
                    if (ScriptRuntime.toBoolean(ScriptableObject.getProperty(r, name).let { if (it === Scriptable.NOT_FOUND) Undefined.instance else it })) {
                        out.append(letter)
                    }
                }
                out.toString()
            }, null, DONTENUM)
            proto.defineProperty(cx, "hasIndices", getter("hasIndices", { (it.flags and JSREG_HAS_INDICES) != 0 }, Undefined.instance), null, DONTENUM)
            proto.defineProperty(cx, "global", getter("global", { (it.flags and JSREG_GLOB) != 0 }, Undefined.instance), null, DONTENUM)
            proto.defineProperty(cx, "ignoreCase", getter("ignoreCase", { (it.flags and JSREG_FOLD) != 0 }, Undefined.instance), null, DONTENUM)
            proto.defineProperty(cx, "multiline", getter("multiline", { (it.flags and JSREG_MULTILINE) != 0 }, Undefined.instance), null, DONTENUM)
            proto.defineProperty(cx, "source", getter("source", { it.re!!.escapedSource }, "(?:)"), null, DONTENUM)
            proto.defineProperty(cx, "sticky", getter("sticky", { (it.flags and JSREG_STICKY) != 0 }, Undefined.instance), null, DONTENUM)
            proto.defineProperty(cx, "unicode", getter("unicode", { (it.flags and JSREG_UNICODE) != 0 }, Undefined.instance), null, DONTENUM)
            proto.defineProperty(cx, "unicodeSets", getter("unicodeSets", { (it.flags and JSREG_UNICODE_SETS) != 0 }, Undefined.instance), null, DONTENUM)
        }

        /** The spec's "this must be an object" step, answering a value the rest of the body can use. */
        private fun requireObject(value: Scriptable?): Scriptable {
            // A primitive `this` arrives wrapped and marked as a receiver (#78).
            val primitive = ScriptRuntime.takeReceiver(value)
            if (primitive != null || !ScriptRuntime.isObject(value)) {
                throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(primitive ?: value))
            }
            return value!!
        }

        /** The flag properties the `flags` getter reads, in ECMAScript 2024's order. */
        private val FLAG_PROPERTIES = listOf(
            "hasIndices" to 'd', "global" to 'g', "ignoreCase" to 'i', "multiline" to 'm',
            "dotAll" to 's', "unicode" to 'u', "unicodeSets" to 'v', "sticky" to 'y',
        )

        private fun getImpl(cx: Context): RegExpImpl = ScriptRuntime.getRegExpProxy(cx) as RegExpImpl

        internal fun compileRE(cx: Context, source: String, global: String?, flat: Boolean): RECompiled {
            var flags = 0
            for (c in global ?: "") {
                val flag = FLAG_LETTERS.firstOrNull { it.first == c }?.second ?: 0
                // u and v exclude each other, and neither exists before ES6.
                if (flag == 0 || (flags and flag) != 0 ||
                    (flag and UNICODE_MODES != 0 && (flags and UNICODE_MODES != 0 || cx.languageVersion < Context.VERSION_ES6))
                ) {
                    throw ScriptRuntime.constructError("SyntaxError", Messages.getMessageById("msg.invalid.re.flag", c.toString()))
                }
                flags = flags or flag
            }
            cx.chargeCompile(source.length)
            val parser = RegExpParser(cx, source, flags)
            val root = try {
                if (flat) parser.parseLiterally() else parser.parse()
            } catch (t: Throwable) {
                if (isHostStackOverflow(t)) throw RegExpParser.tooDeep()
                throw t
            }
            return RECompiled(source, flags, parser.groupCount, parser.groupNames, root)
        }

        private const val UNICODE_MODES = JSREG_UNICODE or JSREG_UNICODE_SETS

        // ---- Shared by the prototype's methods ---------------------------------------------------

        /** One match. [positions] holds the start and the end of the match and of each group, or -1. */
        internal class ExecResult(val index: Int, val match: String?, val positions: IntArray) {
            val captures: MutableList<String?> = ArrayList()
            val groups: LinkedHashMap<String, String?> = LinkedHashMap()
        }

        private fun getLastIndex(cx: Context, thisObj: Scriptable): Long =
            ScriptRuntime.toLength(ScriptRuntime.getObjectProp(thisObj, "lastIndex", cx))

        /** Set(thisObj, "lastIndex", value, true). */
        private fun setLastIndex(thisObj: Scriptable, value: Any?) {
            val cx = Context.getCurrentContext()!!
            if (thisObj is NativeRegExp) {
                AbstractEcmaObjectOperations.put(cx, thisObj, "lastIndex", value, true)
            } else if (!AbstractEcmaObjectOperations.set(cx, thisObj, "lastIndex", value, thisObj)) {
                throw ScriptRuntime.typeErrorById("msg.modify.readonly", "lastIndex")
            }
        }

        private fun realThis(thisObj: Scriptable?, f: IdFunctionObject): NativeRegExp =
            realThis(thisObj, f.functionName)

        private fun realThis(thisObj: Scriptable?, functionName: String): NativeRegExp {
            val r = ensureType<NativeRegExp>(thisObj, functionName)
            if (r.isPrototype) {
                throw ScriptRuntime.typeErrorById("msg.incompat.call.details", functionName, "Object", "NativeRegExp")
            }
            return r
        }

        /** A RegExp object with a pattern: any [NativeRegExp] but `RegExp.prototype`. */
        internal fun isInstance(o: Any?): Boolean = o is NativeRegExp && !o.isPrototype

        /** The spec's RegExpExec: call the object's own `exec` when it has one. */
        public fun regExpExec(regexp: Scriptable, string: String, cx: Context, scope: Scriptable): Any? {
            cx.addInstructionCount(1)
            val execMethod = ScriptRuntime.getObjectProp(regexp, "exec", cx, scope)
            return execWithMethod(regexp, string, cx, scope, execMethod)
        }

        private fun isBuiltinExec(exec: Any?): Boolean =
            exec is IdFunctionObject && exec.tag === REGEXP_TAG && exec.methodId() == Id_exec &&
                (exec.hasBuiltinMaster(NativeRegExp::class) || exec.hasBuiltinMaster(NativeRegExpCallable::class))

        private fun execWithMethod(
            regexp: Scriptable, string: String, cx: Context, scope: Scriptable, execMethod: Any?,
        ): Any? {
            if (execMethod is Callable) {
                val result = execMethod.call(cx, scope, regexp, arrayOf<Any?>(string))
                if (result != null && !ScriptRuntime.isObject(result)) {
                    throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(result))
                }
                return result
            }
            return js_exec(cx, scope, regexp, arrayOf<Any?>(string))
        }

        internal fun js_exec(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
            realThis(thisObj, "exec").execSub(cx, scope, args, MATCH)

        // Ids for the instance and prototype members.
        internal const val Id_lastIndex = 1
        internal const val MAX_INSTANCE_ID = 1

        internal const val Id_compile = 1
        internal const val Id_toString = 2
        internal const val Id_toSource = 3
        internal const val Id_exec = 4
        internal const val Id_test = 5
        internal const val Id_prefix = 6
        internal const val SymbolId_match = 7
        internal const val SymbolId_matchAll = 8
        internal const val SymbolId_search = 9
        internal const val SymbolId_replace = 10
        internal const val SymbolId_split = 11
        internal const val MAX_PROTOTYPE_ID = SymbolId_split
    }
}
