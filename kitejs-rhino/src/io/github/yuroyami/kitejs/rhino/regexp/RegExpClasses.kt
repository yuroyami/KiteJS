/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.LimitedText
import io.github.yuroyami.kitejs.rhino.RhinoInternals
import io.github.yuroyami.kitejs.rhino.AbstractEcmaObjectOperations
import io.github.yuroyami.kitejs.rhino.Context
import io.github.yuroyami.kitejs.rhino.ES6Iterator
import io.github.yuroyami.kitejs.rhino.Function
import io.github.yuroyami.kitejs.rhino.LambdaConstructor
import io.github.yuroyami.kitejs.rhino.ScriptRuntime
import io.github.yuroyami.kitejs.rhino.Scriptable
import io.github.yuroyami.kitejs.rhino.ScriptableObject
import io.github.yuroyami.kitejs.rhino.SerializableCallable
import io.github.yuroyami.kitejs.rhino.SerializableConstructable
import io.github.yuroyami.kitejs.rhino.TopLevel
import io.github.yuroyami.kitejs.rhino.Undefined

/**
 * Before ES6 a regexp was callable, so `/x/("axb")` did the same thing as `exec`. That behaviour is
 * kept for scripts running at an older language version.
 */
internal class NativeRegExpCallable : NativeRegExp, Function {

    constructor(scope: Scriptable, compiled: RECompiled) : super(scope, compiled)

    constructor() : super()

    override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
        cx.withRealm(parentScope ?: scope) { execSub(cx, scope, args, MATCH) }

    override fun construct(cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable =
        cx.withRealm(parentScope ?: scope) { execSub(cx, scope, args, MATCH) as Scriptable }
}

/** Picks the callable or the plain regexp object, depending on the language version. */
internal object NativeRegExpInstantiator {

    fun withLanguageVersion(languageVersion: Int): NativeRegExp =
        if (languageVersion < Context.VERSION_ES6) NativeRegExpCallable() else NativeRegExp()

    fun withLanguageVersionScopeCompiled(languageVersion: Int, scope: Scriptable, compiled: RECompiled): NativeRegExp =
        if (languageVersion < Context.VERSION_ES6) {
            NativeRegExpCallable(scope, compiled)
        } else {
            NativeRegExp(scope, compiled)
        }
}

/**
 * The `RegExp` constructor, including the legacy statics `RegExp.$1` through `$9`, `input`,
 * `lastMatch`, `lastParen`, `leftContext` and `rightContext`.
 */
internal object NativeRegExpCtor {

    fun init(cx: Context, scopeArg: Scriptable, sealed: Boolean): LambdaConstructor {
        val scope = scopeArg as ScriptableObject

        val ctor = LambdaConstructor(
            scope,
            "RegExp",
            2,
            SerializableCallable { icx, s, thisObj, args -> js_constructCall(icx, s, thisObj, args) },
            SerializableConstructable { icx, s, args -> js_construct(icx, s, args) },
        )

        if (cx.languageVersion < Context.VERSION_ES6) {
            for (name in listOf("multiline", "\$*")) {
                ctor.defineProperty(
                    cx, name,
                    ScriptableObject.LambdaGetterFunction { impl.multiline },
                    ScriptableObject.LambdaSetterFunction { _, v -> impl.multiline = ScriptRuntime.toBoolean(v) },
                    ScriptableObject.PERMANENT,
                )
            }
        } else {
            ctor.defineProperty(
                scope, "escape", 1,
                SerializableCallable { _, _, _, args -> js_escape(if (args.isEmpty()) Undefined.instance else args[0]) },
            )
        }
        val statics = Statics(cx, ctor)
        statics.define(listOf("input", "\$_"), { toStr(impl.input) }) { impl.input = ScriptRuntime.toString(it) }
        statics.define(listOf("lastMatch", "\$&"), { toStr(impl.lastMatch) })
        statics.define(listOf("lastParen", "\$+"), { toStr(impl.lastParen) })
        statics.define(listOf("leftContext", "\$`"), { toStr(impl.leftContext) })
        statics.define(listOf("rightContext", "\$'"), { toStr(impl.rightContext) })
        for (i in 1 until 10) statics.define(listOf("\$$i"), { toStr(impl.getParenSubString(i - 1)) })
        return ctor
    }

    /**
     * The accessors of the last match. From ES6 on they follow the legacy features proposal, which test262
     * checks: they are not enumerable, and answer only for `RegExp` itself, not for a class that extends it.
     */
    private class Statics(private val cx: Context, private val ctor: LambdaConstructor) {
        private val modern = cx.languageVersion >= Context.VERSION_ES6
        private val attributes = if (modern) ScriptableObject.DONTENUM else ScriptableObject.PERMANENT

        fun define(names: List<String>, get: () -> Any?, set: ((Any?) -> Unit)? = null) {
            for (name in names) {
                ctor.defineProperty(
                    cx, name,
                    ScriptableObject.LambdaGetterFunction { self ->
                        check(name, self)
                        get()
                    },
                    set?.let {
                        ScriptableObject.LambdaSetterFunction { self, value ->
                            check(name, self)
                            it(value)
                        }
                    },
                    attributes,
                )
            }
        }

        private fun check(name: String, self: Scriptable?) {
            if (modern && self !== ctor) {
                throw ScriptRuntime.typeErrorById("msg.incompat.call.details", name, self?.className ?: "undefined", "RegExp")
            }
        }
    }

    /** `RegExp.escape` (ECMAScript 2025, 22.2.5.1): a pattern that matches the string itself. */
    private fun js_escape(value: Any?): String {
        if (value !is CharSequence) throw ScriptRuntime.typeErrorById("msg.arg.not.string", ScriptRuntime.typeOf(value))
        val text = value.toString()
        Context.chargeLongWork(text.length)
        val out = LimitedText(text.length + 8)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                out.append(c).append(text[i + 1])
                i += 2
                continue
            }
            when {
                i > 0 && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9') -> out.append(c)
                // A digit or a letter at the start could go on from an escape before it, such as \1 or \c.
                i == 0 && (c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z') -> appendHex(out, c)
                c in "^$\\.*+?()[]{}|/" -> out.append('\\').append(c)
                c == '\t' -> out.append("\\t")
                c == '\n' -> out.append("\\n")
                c == '\u000B' -> out.append("\\v")
                c == '\u000C' -> out.append("\\f")
                c == '\r' -> out.append("\\r")
                c in ",-=<>#&!%:;@~'`\"" || c.isSurrogate() || ScriptRuntime.isJSWhitespaceOrLineTerminator(c.code) -> appendHex(out, c)
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    private fun appendHex(out: LimitedText, c: Char) {
        val hex = c.code.toString(16)
        if (c.code <= 0xFF) out.append("\\x").append(hex.padStart(2, '0')) else out.append("\\u").append(hex.padStart(4, '0'))
    }

    private fun toStr(subStr: String?): String = subStr ?: ""

    private fun toStr(subStr: SubString?): String = subStr?.toString() ?: ""

    private fun js_constructCall(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        // RegExp(x) answers x itself when IsRegExp counts it, no flags are given, and its constructor is
        // this function (ECMAScript 2025, 22.2.4.1, step 2).
        if (args.isNotEmpty() && (args.size == 1 || args[1] === Undefined.instance) &&
            AbstractEcmaObjectOperations.isRegExp(cx, scope, args[0])
        ) {
            val pattern = args[0] as Scriptable
            val ctor = ScriptRuntime.getObjectProp(pattern, "constructor", cx, scope)
            if (ctor === ScriptableObject.getProperty(ScriptableObject.getTopLevelScope(scope), "RegExp")) return pattern
            return create(cx, scope, args, isRegExp = true)
        }
        return js_construct(cx, scope, args)
    }

    private fun js_construct(cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable =
        create(cx, scope, args, args.isNotEmpty() && AbstractEcmaObjectOperations.isRegExp(cx, scope, args[0]))

    private fun create(cx: Context, scope: Scriptable, args: Array<Any?>, isRegExp: Boolean): Scriptable {
        var pattern = if (args.isNotEmpty()) args[0] else Undefined.instance
        var flags = if (args.size > 1) args[1] else Undefined.instance
        if (NativeRegExp.isInstance(pattern)) {
            val from = pattern as NativeRegExp
            if (flags === Undefined.instance) {
                return NativeRegExpInstantiator.withLanguageVersionScopeCompiled(cx.languageVersion, scope, from.re!!)
            }
            // A regexp plus flags is allowed from ES6 on, and rejected before it.
            if (cx.languageVersion < Context.VERSION_ES6) throw ScriptRuntime.typeErrorById("msg.bad.regexp.compile")
            pattern = from.re!!.source
        } else if (isRegExp) {
            // An object that only acts as a regexp lends its source and flags.
            val from = pattern as Scriptable
            pattern = ScriptRuntime.getObjectProp(from, "source", cx, scope)
            if (flags === Undefined.instance) flags = ScriptRuntime.getObjectProp(from, "flags", cx, scope)
        }
        val re = NativeRegExpInstantiator.withLanguageVersion(cx.languageVersion)
        re.initialize(cx, pattern, flags)
        ScriptRuntime.setBuiltinProtoAndParent(re, scope, TopLevel.Builtins.RegExp)
        return re
    }

    private val impl: RegExpImpl get() = ScriptRuntime.getRegExpProxy(Context.getCurrentContext()!!) as RegExpImpl
}

/** What `String.prototype.matchAll` hands back: one `exec` result per step. */
@RhinoInternals
public class NativeRegExpStringIterator : ES6Iterator {

    private var regexp: Scriptable? = null
    private var string: String = ""
    private var global: Boolean = false
    private var fullUnicode: Boolean = false
    private var nextDone: Boolean = false
    private var next: Any? = null

    /** Only for building the prototype object. */
    private constructor() : super()

    public constructor(scope: Scriptable, regexp: Scriptable, string: String, global: Boolean, fullUnicode: Boolean) :
        super(scope, ITERATOR_TAG) {
        this.regexp = regexp
        this.string = string
        this.global = global
        this.fullUnicode = fullUnicode
        this.nextDone = false
    }

    override val className: String
        get() = "RegExp String Iterator"

    override fun isDone(cx: Context, scope: Scriptable): Boolean {
        // The base class asks isDone before nextValue, so the next match is computed here and
        // simply handed over afterwards.
        if (nextDone) return true

        next = NativeRegExp.regExpExec(regexp!!, string, cx, scope)
        if (next == null) {
            next = Undefined.instance
            nextDone = true
            return true
        }
        if (!global) {
            // A non-global pattern yields one match and is done on the step after.
            nextDone = true
            return false
        }

        // An empty match would otherwise stall on the same index forever.
        val matchStr = ScriptRuntime.toString(ScriptRuntime.getObjectIndex(next, 0.0, cx, scope))
        if (matchStr.isEmpty()) {
            val thisIndex = ScriptRuntime.toLength(ScriptRuntime.getObjectProp(regexp!!, "lastIndex", cx))
            val nextIndex = ScriptRuntime.advanceStringIndex(string, thisIndex, fullUnicode)
            ScriptRuntime.setObjectProp(regexp!!, "lastIndex", nextIndex, cx)
        }
        return false
    }

    override fun nextValue(cx: Context, scope: Scriptable): Any? = next

    override val tag: String get() = ITERATOR_TAG

    public companion object {
        private const val ITERATOR_TAG = "RegExpStringIterator"

        public fun init(scope: ScriptableObject, sealed: Boolean) {
            ES6Iterator.init(scope, sealed, NativeRegExpStringIterator(), ITERATOR_TAG)
        }
    }
}
