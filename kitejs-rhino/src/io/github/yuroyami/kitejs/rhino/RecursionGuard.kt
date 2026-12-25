/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/**
 * Ends a recursion of the compiler with the error for source that is nested too deeply when the native
 * stack runs short. A long flat expression such as `1+1+1` is a tree as deep as it is long.
 */
internal class RecursionGuard {
    private var depth = 0

    inline fun <T> deeper(body: () -> T): T {
        enter()
        try {
            return body()
        } finally {
            leave()
        }
    }

    /** Out of line, so that every frame [deeper] is inlined into stays small. */
    fun enter() {
        if ((depth + 1) % STACK_CHECK_INTERVAL == 0) checkStack()
        depth++
    }

    fun leave() {
        depth--
    }

    internal companion object {
        private const val STACK_CHECK_INTERVAL = 16

        /** Throws when little of the native stack is left. */
        fun checkStack() {
            if (Context.getCurrentContext()?.hasNativeStackSpace() == false) throw tooDeep()
        }

        fun tooDeep(): EvaluatorException = Context.reportRuntimeError(ScriptRuntime.getMessageById("msg.too.deep.parser.recursion"))

        /** Runs [compile], and reports an overflow of the stack that the host can catch as [tooDeep]. */
        inline fun <T> compiling(compile: () -> T): T = try {
            compile()
        } catch (t: Throwable) {
            if (isHostStackOverflow(t)) throw tooDeep()
            throw t
        }
    }
}
