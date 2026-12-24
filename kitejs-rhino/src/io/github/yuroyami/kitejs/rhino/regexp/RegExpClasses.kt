/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.regexp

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

        ctor.defineProperty(
            cx, "multiline",
            ScriptableObject.LambdaGetterFunction { impl.multiline },
            ScriptableObject.LambdaSetterFunction { _, v -> impl.multiline = ScriptRuntime.toBoolean(v) },
            ScriptableObject.PERMANENT,
        )
        ctor.defineProperty(
            cx, "\$*",
            ScriptableObject.LambdaGetterFunction { impl.multiline },
            ScriptableObject.LambdaSetterFunction { _, v -> impl.multiline = ScriptRuntime.toBoolean(v) },
            ScriptableObject.PERMANENT,
        )
        ctor.defineProperty(
            cx, "input",
            ScriptableObject.LambdaGetterFunction { toStr(impl.input) },
            ScriptableObject.LambdaSetterFunction { _, v -> impl.input = ScriptRuntime.toString(v) },
            ScriptableObject.PERMANENT,
        )
        ctor.defineProperty(
            cx, "\$_",
            ScriptableObject.LambdaGetterFunction { toStr(impl.input) },
            ScriptableObject.LambdaSetterFunction { _, v -> impl.input = ScriptRuntime.toString(v) },
            ScriptableObject.PERMANENT,
        )
        ctor.defineProperty(cx, "lastMatch", ScriptableObject.LambdaGetterFunction { toStr(impl.lastMatch) }, ScriptableObject.PERMANENT)
        ctor.defineProperty(cx, "\$&", ScriptableObject.LambdaGetterFunction { toStr(impl.lastMatch) }, ScriptableObject.PERMANENT)
        ctor.defineProperty(cx, "lastParen", ScriptableObject.LambdaGetterFunction { toStr(impl.lastParen) }, ScriptableObject.PERMANENT)
        ctor.defineProperty(cx, "\$+", ScriptableObject.LambdaGetterFunction { toStr(impl.lastParen) }, ScriptableObject.PERMANENT)
        ctor.defineProperty(cx, "leftContext", ScriptableObject.LambdaGetterFunction { toStr(impl.leftContext) }, ScriptableObject.PERMANENT)
        ctor.defineProperty(cx, "\$`", ScriptableObject.LambdaGetterFunction { toStr(impl.leftContext) }, ScriptableObject.PERMANENT)
        ctor.defineProperty(cx, "rightContext", ScriptableObject.LambdaGetterFunction { toStr(impl.rightContext) }, ScriptableObject.PERMANENT)
        ctor.defineProperty(cx, "\$'", ScriptableObject.LambdaGetterFunction { toStr(impl.rightContext) }, ScriptableObject.PERMANENT)

        for (i in 1 until 10) {
            val c = i - 1
            ctor.defineProperty(
                cx, "\$$i",
                ScriptableObject.LambdaGetterFunction { toStr(impl.getParenSubString(c)) },
                null,
                ScriptableObject.PERMANENT,
            )
        }
        return ctor
    }

    private fun toStr(subStr: String?): String = subStr ?: ""

    private fun toStr(subStr: SubString?): String = subStr?.toString() ?: ""

    private fun js_constructCall(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        // RegExp(re) with no new flags hands back the same object.
        if (args.isNotEmpty() && NativeRegExp.isInstance(args[0]) && (args.size == 1 || args[1] === Undefined.instance)) {
            return args[0] as Scriptable
        }
        // So does RegExp(x) for any other x that IsRegExp counts, whose constructor is RegExp
        // (ECMAScript 2015, 21.2.3.1 step 4), RegExp.prototype among them.
        if (args.isNotEmpty() && (args.size == 1 || args[1] === Undefined.instance) &&
            !NativeRegExp.isInstance(args[0]) && AbstractEcmaObjectOperations.isRegExp(cx, scope, args[0])
        ) {
            val pattern = args[0] as Scriptable
            val ctor = ScriptRuntime.getObjectProp(pattern, "constructor", cx, scope)
            if (ctor === ScriptableObject.getProperty(ScriptableObject.getTopLevelScope(scope), "RegExp")) return pattern
        }
        return js_construct(cx, scope, args)
    }

    private fun js_construct(cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable {
        val re = NativeRegExpInstantiator.withLanguageVersion(cx.languageVersion)
        var actual = args
        // A pattern IsRegExp counts but that has no pattern of its own lends its source and flags.
        if (args.isNotEmpty() && !NativeRegExp.isInstance(args[0]) && AbstractEcmaObjectOperations.isRegExp(cx, scope, args[0])) {
            val pattern = args[0] as Scriptable
            val source = ScriptRuntime.getObjectProp(pattern, "source", cx, scope)
            val flags = if (args.size < 2 || args[1] === Undefined.instance) {
                ScriptRuntime.getObjectProp(pattern, "flags", cx, scope)
            } else {
                args[1]
            }
            actual = arrayOf(source, flags)
        }
        re.compile(cx, scope, actual)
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
