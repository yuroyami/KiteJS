/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/**
 * Drives a script iterator from Kotlin: `next()` until `done`, and `return()` on close when the
 * walk stopped early. Close it when done, or hand it to `use`.
 *
 * An iterator that ended or threw by itself is not closed (ECMA-262, 7.4). Upstream reads `return`
 * before the first step and calls it after every walk.
 */
@RhinoInternals
public class IteratorLikeIterable(
    private val cx: Context,
    private val scope: Scriptable,
    private val target: Any?,
) : Iterable<Any?>, AutoCloseable {

    private val next: Callable
    private val iterator: Scriptable?
    private var closed = false

    /** The built-in iterator behind [target], when its own `next` drives it. */
    private val direct: ES6Iterator?

    init {
        val nextCall = ScriptRuntime.getPropAndThis(target, ES6Iterator.NEXT_METHOD, cx, scope)!!
        next = nextCall.callable
        iterator = nextCall.thisObj
        direct = ES6Iterator.direct(target, next, scope)
    }

    override fun close() {
        if (closed) return
        closed = true
        if (cx.stop != null) return
        val method = ScriptRuntime.getObjectPropNoWarn(target, ES6Iterator.RETURN_PROPERTY, cx, scope)
        if (method == null || Undefined.isUndefined(method)) return
        if (method !is Callable) throw ScriptRuntime.notFunctionError(target, method, ES6Iterator.RETURN_PROPERTY)
        requireObject(method.call(cx, scope, iterator, ScriptRuntime.emptyArgs))
    }

    private fun requireObject(result: Any?): Scriptable {
        if (result !is Scriptable || !ScriptRuntime.isObject(result)) {
            throw ScriptRuntime.typeErrorById("msg.iterator.result.not.object", ScriptRuntime.toString(result))
        }
        return result
    }

    override fun iterator(): Itr = Itr()

    public inner class Itr : Iterator<Any?> {
        private var nextVal: Any? = null
        public var isDone: Boolean = false

        override fun hasNext(): Boolean {
            if (isDone) return false
            // Whatever goes wrong from here on is the iterator's own end.
            closed = true
            // A `next` that is a built-in runs no instruction, and the iterator can be endless.
            cx.addInstructionCount(1)
            if (direct != null) {
                nextVal = direct.step(cx, scope)
                isDone = nextVal === Scriptable.NOT_FOUND
                closed = isDone
                return !isDone
            }
            val result = requireObject(next.call(cx, scope, iterator, ScriptRuntime.emptyArgs))
            var doneval = ScriptableObject.getProperty(result, ES6Iterator.DONE_PROPERTY)
            if (doneval === Scriptable.NOT_FOUND) doneval = Undefined.instance
            if (ScriptRuntime.toBoolean(doneval)) {
                isDone = true
                return false
            }
            nextVal = ScriptRuntime.getObjectPropNoWarn(result, ES6Iterator.VALUE_PROPERTY, cx, scope)
            closed = false
            return true
        }

        override fun next(): Any? {
            if (isDone) throw NoSuchElementException()
            return nextVal
        }
    }
}
