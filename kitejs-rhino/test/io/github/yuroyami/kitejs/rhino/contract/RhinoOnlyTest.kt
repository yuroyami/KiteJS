/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.contract

import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsSyntaxError
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.rhino.BaseFunction
import io.github.yuroyami.kitejs.rhino.CompilerEnvirons
import io.github.yuroyami.kitejs.rhino.Context
import io.github.yuroyami.kitejs.rhino.EvaluatorException
import io.github.yuroyami.kitejs.rhino.LanguageVersion
import io.github.yuroyami.kitejs.rhino.Parser
import io.github.yuroyami.kitejs.rhino.Rhino
import io.github.yuroyami.kitejs.rhino.ScriptRuntime
import io.github.yuroyami.kitejs.rhino.Undefined
import io.github.yuroyami.kitejs.rhino.asmReports
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** What only Rhino does, on top of the contract every engine keeps. */
class RhinoOnlyTest {

    @Test
    fun twoEnginesOnOneThreadAreRefusedClearly() {
        KiteJs(Rhino).use {
            val e = assertFailsWith<JsEngineError> { KiteJs(Rhino) }
            assertContains(e.message ?: "", "this thread already has an open engine")
        }
    }

    @Test
    fun theEngineReportsItsVersion() {
        KiteJs(Rhino).use { js ->
            assertContains(js.version, "KiteJS")
            assertContains(js.version, "Rhino")
            assertEquals("Rhino", js.engine.name)
        }
    }

    @Test
    fun anOlderLanguageVersionLeavesOutTheNewSyntax() {
        KiteJs(Rhino) { languageVersion = LanguageVersion.ES5 }.use { js ->
            assertFailsWith<JsSyntaxError> { js.evaluate("class A {}") }
        }
    }

    @Test
    fun whatIsNotAFunctionIsNamedAsAScriptPrintsIt() = KiteJs(Rhino).use { js ->
        for ((call, name) in listOf("(void 0)()" to "undefined", "var u; u()" to "u", "(5)()" to "5", "(2.5)()" to "2.5", "null()" to "null")) {
            val message = js.evaluate("try { $call } catch (e) { e.message }").asString()
            assertTrue(message.startsWith("$name is not a function"), "$call: $message")
        }
        assertEquals("true 1", js.evaluate("var n = 0; class A { x() { n++ } } class B extends A { y() { return delete super.x() } } new B().y() + ' ' + n").asString())
    }

    @Test
    fun safeBuiltinsTakeAwayCodeFromStringsAndRhinosGlobals() {
        val ways = listOf(
            "eval('1')", "(0, eval)('1')", "Function('return 1')", "new Function()", "(function () {}).constructor('')",
            "(function* () {}).constructor('')", "(async function () {}).constructor('')", "(async function* () {}).constructor('')",
        )
        KiteJs(Rhino) { safeBuiltins = true }.use { js ->
            for (way in ways) assertEquals("EvalError", js.evaluate("try { $way } catch (e) { e.name }").asString(), way)
            assertEquals("undefined undefined object 5", js.evaluate("[typeof global, typeof uneval, typeof globalThis, eval(5)].join(' ')").asString())
            assertEquals(true, js.evaluate("(function () {}) instanceof Function").asBoolean())
            assertEquals(2, js.compile("1 + 1").use { it.run() }.asInt())
        }
        KiteJs(Rhino).use { js -> for (way in ways) js.evaluate(way) }
    }

    @Test
    fun compilingAStandaloneAnonymousFunctionRemainsValid() {
        KiteJs(Rhino).use { js ->
            val cx = Context.getContext()
            val scope = cx.initStandardObjects()
            for (source in listOf(
                "function (a) { return a + 1 }", "function* (a) { yield a }", "async function (a) { return a }",
            )) {
                val compiled = cx.compileFunction(scope, source, "standalone-function.js", 1)
                assertEquals("", (compiled as BaseFunction).functionName, source)
            }
            val compiled = cx.compileFunction(scope, "function (a) { return a + 1 }", "standalone-function.js", 1)
            assertEquals(5.0, ScriptRuntime.toNumber(compiled.call(cx, scope, Undefined.SCRIPTABLE_UNDEFINED, arrayOf(4))))
            assertEquals(2, js.evaluate("1 + 1").asInt())
        }
    }

    @Test
    fun aDeclarationStillNeedsANameWhenMemberNamesAreEnabled() {
        val env = CompilerEnvirons().apply {
            languageVersion = Context.VERSION_ES6
            allowMemberExprAsFunctionName = true
        }
        val error = assertFailsWith<EvaluatorException> { Parser(env).parse("function () {}", "member-name.js", 1) }
        assertContains(error.message, "Function statements require a function name")
        assertTrue(Parser(env).parse("(function () {})", "member-name.js", 1).firstChild != null)
    }

    @Test
    fun asmReportsListEachModule() {
        KiteJs(Rhino).use { js ->
            js.evaluate("function M() { 'use asm'; function f() { return 1 } return { f: f } } M().f()")
            assertEquals(1, js.asmReports.size)
            assertTrue(js.asmReports.single().compiled, js.asmReports.single().toString())
        }
    }
}
