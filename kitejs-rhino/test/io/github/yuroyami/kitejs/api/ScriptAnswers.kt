/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import io.github.yuroyami.kitejs.rhino.RhinoConfig
import kotlin.test.assertEquals

/**
 * Runs each script in a Rhino engine of its own and compares `String(answer)` with the expected text. An
 * error that leaves the script counts as the answer `throws <name>`. Reports every difference at once.
 */
internal fun assertAnswers(vararg cases: Pair<String, String>, configure: RhinoConfig.() -> Unit = {}) {
    val wrong = cases.mapNotNull { (script, expected) ->
        val answer = answerOf(script, configure)
        if (answer == expected) null else "$script\n    expected: $expected\n    answered: $answer"
    }
    assertEquals("", wrong.joinToString("\n"))
}

private fun answerOf(script: String, configure: RhinoConfig.() -> Unit): String =
    KiteJs(Rhino) { configure() }.use { js ->
        try {
            js.global["answer"] = js.evaluate(script)
            js.evaluate("String(answer)").asString()
        } catch (e: JsSyntaxError) {
            "throws SyntaxError"
        } catch (e: JsError) {
            "throws ${e.name}"
        }
    }
