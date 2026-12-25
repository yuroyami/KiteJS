/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.quickjs

import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.JsException
import io.github.yuroyami.kitejs.api.JsSyntaxError
import io.github.yuroyami.kitejs.api.JsThrow
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.function
import io.github.yuroyami.kitejs.api.newError
import io.github.yuroyami.kitejs.rhino.Test262FrontMatter
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Runs one test262 file through the public API on an engine of its own, and says what happened in
 * the words that kitejs-rhino uses. Each engine gets what an application gets, with the prelude, so
 * what KiteJS adds to QuickJS is under test too.
 */
internal object QuickJsExecution {

    const val PASS: String = "passed"

    fun run(path: String, source: String, meta: Test262FrontMatter, strict: Boolean, harness: List<String>): String {
        val printed = StringBuilder()
        var isCompiled = false
        val started = TimeSource.Monotonic.markNow()
        val js = KiteJs(QuickJs) { interruptWhen = { started.elapsedNow() > 120.seconds } }
        try {
            js.global.function("print", 1) { args ->
                printed.append(args.joinToString(" ") { it.asString() }).append('\n')
                null
            }
            installHost(js)
            for (text in harness) js.evaluate(text, "harness")
            val script = js.compile(if (strict) "\"use strict\";\n$source" else source, path)
            isCompiled = true
            script.run()
            return when {
                meta.isNegative -> "expected ${meta.negativeType} at ${meta.negativePhase} but nothing was thrown"
                meta.hasFlag("async") -> asyncOutcome(printed.toString())
                else -> PASS
            }
        } catch (e: JsSyntaxError) {
            return judge(meta, "SyntaxError", isCompiled)
        } catch (e: JsError) {
            return judge(meta, errorName(e), isCompiled)
        } catch (e: JsException) {
            return "crashed with ${oneLine(e.message.orEmpty())}"
        } finally {
            js.close()
        }
    }

    private fun judge(meta: Test262FrontMatter, errorName: String, isCompiled: Boolean): String = when {
        !meta.isNegative -> "threw $errorName"
        meta.hasEarlyError && isCompiled -> "expected an early ${meta.negativeType}, got $errorName at runtime"
        errorName != meta.negativeType -> "expected ${meta.negativeType}, got $errorName"
        else -> PASS
    }

    private fun asyncOutcome(printed: String): String {
        val failure = printed.lineSequence().firstOrNull { it.startsWith("Test262:AsyncTestFailure:") }
        if (failure != null) return "threw " + oneLine(failure.removePrefix("Test262:AsyncTestFailure:").substringBefore(":"))
        if (printed.lineSequence().any { it == "Test262:AsyncTestComplete" }) return PASS
        return "async test never called \$DONE"
    }

    /** The error as a string up to its colon, since the `Test262Error` of the harness has no name to read. */
    private fun errorName(e: JsError): String = oneLine(
        try {
            e.value.asString().substringBefore(":")
        } catch (_: JsException) {
            e.name
        },
    )

    private fun oneLine(name: String): String = name.replace(Regex("[\\t\\n\\r]"), " ")

    /** `$262`, without `createRealm` and `agent`: the API has one realm and one thread for each engine. */
    private fun installHost(js: KiteJs) {
        val host = js.newObject()
        host.function("gc") { null }
        host.function("evalScript", 1) { args ->
            try {
                js.evaluate(args[0].asString(), "<evalScript>")
            } catch (e: JsSyntaxError) {
                throw JsThrow(js.newError("SyntaxError", e.message.orEmpty()).value)
            }
        }
        host["detachArrayBuffer"] = js.evaluate("(function (transfer) { return function (b) { transfer.call(b); return null; }; })(ArrayBuffer.prototype.transfer)")
        host["global"] = js.global
        js.global["\$262"] = host
    }
}
