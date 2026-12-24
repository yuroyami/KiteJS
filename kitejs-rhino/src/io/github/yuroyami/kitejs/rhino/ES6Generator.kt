/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/**
 * The ES6 generator object: `next`, `return`, `throw` and `Symbol.iterator`.
 *
 * A generator is a frozen interpreter frame plus a state. [resumeLocal] runs the generator's own
 * body; when the body hits `yield*` it hands back a [YieldStarResult] and everything from then on
 * is forwarded to the delegee until that iterator is done.
 */
@RhinoInternals
public class ES6Generator : ScriptableObject {

    private var function: JSFunction? = null
    private var savedState: Any? = null
    private var lineSource: String? = null
    private var lineNumber: Int = 0
    private var state: State = State.SUSPENDED_START

    /** The iterator of the `yield*` the body is in, and its `next`, which is read only once. */
    private var delegee: Scriptable? = null
    private var delegeeNext: Any? = null

    /** Only for building the prototype object. */
    private constructor() : super()

    public constructor(scope: Scriptable, function: JSFunction, savedState: Any?) : super() {
        this.function = function
        this.savedState = savedState
        val top = getTopLevelScope(scope)
        this.parentScope = top
        // The spec wants the generator function's own .prototype; anything else falls back to the
        // intrinsic %GeneratorPrototype% kept on the scope.
        val functionPrototype = getProperty(function, "prototype")
        this.prototype = functionPrototype as? Scriptable
            ?: getTopScopeValue(top, GENERATOR_TAG) as? Scriptable
    }

    override val className: String
        get() = "Generator"

    // ---- The delegee side, which is everything after a yield* ---------------------------------

    private fun resumeDelegee(cx: Context, scope: Scriptable, value: Any?): Scriptable =
        delegateCall(cx, scope, NativeGenerator.GENERATOR_SEND) {
            val next = delegeeNext as? Callable
                ?: throw ScriptRuntime.typeErrorById("msg.isnt.function", ES6Iterator.NEXT_METHOD, ScriptRuntime.typeOf(delegeeNext))
            next.call(cx, scope, delegee, arrayOf(value))
        }

    private fun resumeDelegeeThrow(cx: Context, scope: Scriptable, value: Any?): Scriptable =
        delegateCall(cx, scope, NativeGenerator.GENERATOR_SEND) {
            val method = delegeeMethod(cx, scope, "throw")
            if (method == null) {
                // The iterator cannot take the error, so it is closed, and the body gets an error of its own.
                delegeeMethod(cx, scope, ES6Iterator.RETURN_METHOD)?.let { requireResult(it.call(cx, scope, delegee, ScriptRuntime.emptyArgs)) }
                throw ScriptRuntime.typeErrorById("msg.iterator.no.throw")
            }
            method.call(cx, scope, delegee, arrayOf(value))
        }

    private fun resumeDelegeeReturn(cx: Context, scope: Scriptable, value: Any?): Scriptable {
        checkNotRunning()
        val method = try {
            whileDelegating { delegeeMethod(cx, scope, ES6Iterator.RETURN_METHOD) }
        } catch (re: RhinoException) {
            delegee = null
            return resumeAbruptLocal(cx, scope, NativeGenerator.GENERATOR_THROW, re)
        }
        if (method == null) {
            delegee = null
            return resumeAbruptLocal(cx, scope, NativeGenerator.GENERATOR_CLOSE, value)
        }
        return delegateCall(cx, scope, NativeGenerator.GENERATOR_CLOSE) { method.call(cx, scope, delegee, arrayOf(value)) }
    }

    /**
     * Makes a [call] of the inner iterator (ECMA-262, 15.5.5, `yield*`). A result that is not
     * done goes to the caller as it is. The value of one that is done resumes the body with [doneOperation], and
     * an error is thrown into the body.
     */
    private inline fun delegateCall(cx: Context, scope: Scriptable, doneOperation: Int, call: () -> Any?): Scriptable {
        checkNotRunning()
        val value = try {
            whileDelegating {
                val result = requireResult(call())
                if (!ScriptRuntime.isIteratorDone(cx, result)) return result
                ScriptRuntime.getObjectPropNoWarn(result, ES6Iterator.VALUE_PROPERTY, cx, scope)
            }
        } catch (re: RhinoException) {
            delegee = null
            return resumeAbruptLocal(cx, scope, NativeGenerator.GENERATOR_THROW, re)
        }
        delegee = null
        return if (doneOperation == NativeGenerator.GENERATOR_SEND) resumeLocal(cx, scope, value)
        else resumeAbruptLocal(cx, scope, doneOperation, value)
    }

    /** The generator counts as running while the inner iterator does. */
    private inline fun <T> whileDelegating(body: () -> T): T {
        state = State.EXECUTING
        try {
            return body()
        } finally {
            state = State.SUSPENDED_YIELD
        }
    }

    private fun checkNotRunning() {
        if (state == State.EXECUTING) throw ScriptRuntime.typeErrorById("msg.generator.executing")
    }

    private fun requireResult(result: Any?): Scriptable {
        if (result !is Scriptable || !ScriptRuntime.isObject(result)) {
            throw ScriptRuntime.typeErrorById("msg.iterator.result.not.object", ScriptRuntime.toString(result))
        }
        return result
    }

    /** GetMethod: null for a method that is undefined or null. */
    private fun delegeeMethod(cx: Context, scope: Scriptable, name: String): Callable? {
        val method = ScriptRuntime.getObjectPropNoWarn(delegee, name, cx, scope)
        if (method == null || Undefined.isUndefined(method)) return null
        return method as? Callable ?: throw ScriptRuntime.typeErrorById("msg.isnt.function", name, ScriptRuntime.typeOf(method))
    }

    // ---- The generator's own body --------------------------------------------------------------

    private fun resumeLocal(cx: Context, scope: Scriptable, value: Any?): Scriptable {
        if (state == State.COMPLETED) return ES6Iterator.makeIteratorResult(cx, scope, true)
        if (state == State.EXECUTING) throw ScriptRuntime.typeErrorById("msg.generator.executing")

        val result = ES6Iterator.makeIteratorResult(cx, scope, false)
        var delegation: YieldStarResult? = null
        state = State.EXECUTING

        try {
            val r = function!!.resumeGenerator(cx, scope, NativeGenerator.GENERATOR_SEND, savedState, value)

            if (r is YieldStarResult) delegation = r else putProperty(result, ES6Iterator.VALUE_PROPERTY, r)
            state = State.SUSPENDED_YIELD
        } catch (gce: NativeGenerator.GeneratorClosedException) {
            // A return() whose finally block yielded ends once the block does, with its value.
            state = State.COMPLETED
            putProperty(result, ES6Iterator.VALUE_PROPERTY, gce.value)
        } catch (jse: JavaScriptException) {
            state = State.COMPLETED
            val thrown = jse.value
            if (thrown is NativeIterator.StopIteration) {
                putProperty(result, ES6Iterator.VALUE_PROPERTY, thrown.value)
            } else {
                lineNumber = jse.lineNumber
                lineSource = jse.lineSource
                if (thrown is RhinoException) throw thrown
                throw jse
            }
        } catch (re: RhinoException) {
            // An engine error ends the body as a script throw does.
            state = State.COMPLETED
            lineNumber = re.lineNumber
            lineSource = re.lineSource
            throw re
        } finally {
            // Any other exit, such as a stop of the host, ends the body as well.
            if (state != State.SUSPENDED_YIELD) {
                state = State.COMPLETED
                putProperty(result, ES6Iterator.DONE_PROPERTY, true)
            }
        }
        return delegation?.let { delegate(cx, scope, it) } ?: result
    }

    private fun resumeAbruptLocal(cx: Context, scope: Scriptable, op: Int, value: Any?): Scriptable {
        if (state == State.EXECUTING) throw ScriptRuntime.typeErrorById("msg.generator.executing")
        if (state == State.SUSPENDED_START) {
            // Never started, so there is nothing to resume into.
            state = State.COMPLETED
        }

        val result = ES6Iterator.makeIteratorResult(cx, scope, false)
        if (state == State.COMPLETED) {
            if (op == NativeGenerator.GENERATOR_THROW) throw JavaScriptException(value, lineSource, lineNumber)
            putProperty(result, ES6Iterator.VALUE_PROPERTY, value)
            putProperty(result, ES6Iterator.DONE_PROPERTY, true)
            return result
        }

        var delegation: YieldStarResult? = null
        state = State.EXECUTING

        var throwValue = value
        if (op == NativeGenerator.GENERATOR_CLOSE) {
            if (value !is NativeGenerator.GeneratorClosedException) {
                throwValue = NativeGenerator.GeneratorClosedException(value)
            }
        } else {
            if (value is JavaScriptException) {
                throwValue = value.value
            } else if (value is RhinoException) {
                throwValue = ScriptRuntime.wrapException(value, scope, cx)
            }
        }

        try {
            val r = function!!.resumeGenerator(cx, scope, op, savedState, throwValue)
            if (r is YieldStarResult) delegation = r else putProperty(result, ES6Iterator.VALUE_PROPERTY, r)
            // No exception means the generator can still run.
            state = State.SUSPENDED_YIELD
        } catch (gce: NativeGenerator.GeneratorClosedException) {
            state = State.COMPLETED
            putProperty(result, ES6Iterator.VALUE_PROPERTY, gce.value)
        } catch (jse: JavaScriptException) {
            state = State.COMPLETED
            val thrown = jse.value
            if (thrown is NativeIterator.StopIteration) {
                putProperty(result, ES6Iterator.VALUE_PROPERTY, thrown.value)
            } else {
                lineNumber = jse.lineNumber
                lineSource = jse.lineSource
                if (thrown is RhinoException) throw thrown
                throw jse
            }
        } catch (re: RhinoException) {
            state = State.COMPLETED
            lineNumber = re.lineNumber
            lineSource = re.lineSource
            throw re
        } finally {
            // An abrupt completion always ends the generator, delegee included.
            if (state != State.SUSPENDED_YIELD) {
                state = State.COMPLETED
                delegee = null
                putProperty(result, ES6Iterator.DONE_PROPERTY, true)
            }
        }
        return delegation?.let { delegate(cx, scope, it) } ?: result
    }

    /**
     * The body reached a `yield *`, whichever way it was resumed. Everything after this goes to
     * the delegee, until it ends and the body goes on. Upstream did this for a plain `next` only,
     * so a `yield *` that a throw or a return ran into was lost.
     */
    private fun delegate(cx: Context, scope: Scriptable, request: YieldStarResult): Scriptable {
        try {
            whileDelegating {
                val iterator = requireResult(ScriptRuntime.callIterator(request.result, cx, scope))
                delegeeNext = ScriptRuntime.getObjectPropNoWarn(iterator, ES6Iterator.NEXT_METHOD, cx, scope)
                delegee = iterator
            }
        } catch (re: RhinoException) {
            return resumeAbruptLocal(cx, scope, NativeGenerator.GENERATOR_THROW, re)
        }
        // The spec says the first value handed to the delegee is undefined.
        return resumeDelegee(cx, scope, Undefined.instance)
    }

    private enum class State {
        SUSPENDED_START,
        SUSPENDED_YIELD,
        EXECUTING,
        COMPLETED,
    }

    /** Marks a value yielded by `yield*`, which the generator forwards rather than wraps. */
    public class YieldStarResult(public val result: Any?)

    public companion object {
        /** The key `%GeneratorPrototype%` is cached under on the top scope. */
        internal val GENERATOR_TAG: Any = "Generator"

        internal fun init(scope: ScriptableObject, sealed: Boolean): ES6Generator {
            val prototype = ES6Generator()
            prototype.parentScope = scope
            // %GeneratorPrototype% inherits %IteratorPrototype% and its [Symbol.iterator].
            prototype.prototype = ES6Iterator.iteratorPrototype(scope, sealed)

            defineProperty(prototype, "next", LambdaFunction(scope, "next", 1, SerializableCallable { cx, s, thisObj, args -> js_next(cx, s, thisObj, args) }), DONTENUM)
            defineProperty(prototype, "return", LambdaFunction(scope, "return", 1, SerializableCallable { cx, s, thisObj, args -> js_return(cx, s, thisObj, args) }), DONTENUM)
            defineProperty(prototype, "throw", LambdaFunction(scope, "throw", 1, SerializableCallable { cx, s, thisObj, args -> js_throw(cx, s, thisObj, args) }), DONTENUM)
            prototype.defineProperty(SymbolKey.TO_STRING_TAG, "Generator", DONTENUM or READONLY)
            // Not sealed yet: BaseFunction.initAsGeneratorFunction adds the `constructor` that
            // points back at %GeneratorFunction.prototype%, and seals it then.

            // Generator instances find this prototype through the scope, since there is no
            // constructor to read it from.
            scope.associateValue(GENERATOR_TAG, prototype)
            return prototype
        }

        private fun realThis(thisObj: Scriptable?): ES6Generator =
            LambdaConstructor.convertThisObject<ES6Generator>(thisObj)

        /** Delegation can recurse after the interpreter returns, so its native calls stay counted. */
        private inline fun <T> withGeneratorCall(cx: Context, body: () -> T): T {
            cx.checkInterpreterInvocation()
            cx.interpreterInvocationDepth++
            return try { body() } finally { cx.interpreterInvocationDepth-- }
        }

        private fun js_next(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? = withGeneratorCall(cx) {
            val generator = realThis(thisObj)
            val value = if (args.isNotEmpty()) args[0] else Undefined.instance
            if (generator.delegee == null) {
                generator.resumeLocal(cx, scope, value)
            } else {
                generator.resumeDelegee(cx, scope, value)
            }
        }

        private fun js_return(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? = withGeneratorCall(cx) {
            val generator = realThis(thisObj)
            val value = if (args.isNotEmpty()) args[0] else Undefined.instance
            if (generator.delegee == null) {
                generator.resumeAbruptLocal(cx, scope, NativeGenerator.GENERATOR_CLOSE, value)
            } else {
                generator.resumeDelegeeReturn(cx, scope, value)
            }
        }

        private fun js_throw(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? = withGeneratorCall(cx) {
            val generator = realThis(thisObj)
            val value = if (args.isNotEmpty()) args[0] else Undefined.instance
            if (generator.delegee == null) {
                generator.resumeAbruptLocal(cx, scope, NativeGenerator.GENERATOR_THROW, value)
            } else {
                generator.resumeDelegeeThrow(cx, scope, value)
            }
        }
    }
}
