/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.quickjs.contract

import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.function
import io.github.yuroyami.kitejs.quickjs.QuickJs
import io.github.yuroyami.kitejs.quickjs.QuickJsConfig
import io.github.yuroyami.kitejs.testkit.EngineContract
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** What only QuickJS does, on top of the contract every engine keeps. */
class QuickJsOnlyTest : EngineContract<QuickJsConfig>(QuickJs) {

    @Test
    fun theEngineReportsItsVersion() = withEngine { js ->
        assertContains(js.version, "KiteJS")
        assertContains(js.version, "QuickJS-ng")
        assertEquals("QuickJS", js.engine.name)
    }

    @Test
    fun aSealedEngineKeepsTheStackTextOfErrors() = withEngine({ sealBuiltins = true }) { js ->
        js.evaluate("Error.prepareStackTrace = function () { return 'mine' }; Error.stackTraceLimit = 0")
        assertContains(js.evaluate("new Error('x').stack").asString(), "at ")
        assertEquals("TypeError", js.evaluate("(function () { 'use strict'; try { Error.stackTraceLimit = 0 } catch (e) { return e.name } })()").asString())
    }

    @Test
    fun twoEnginesOnOneThreadWorkSideBySide() = test {
        KiteJs(QuickJs).use { a ->
            KiteJs(QuickJs).use { b ->
                a.evaluate("var x = 'a'")
                b.evaluate("var x = 'b'")
                assertEquals("a", a.evaluate("x").asString())
                assertEquals("b", b.evaluate("x").asString())
            }
        }
    }

    @Test
    fun aMemoryLimitStopsAScriptThatOutgrowsIt() = withEngine({ memoryLimit = 8L * 1024 * 1024 }) { js ->
        assertFailsWith<JsEngineError> {
            js.evaluate("(() => { const a = []; for (;;) a.push(new Array(1024).fill(1)) })()")
        }
        assertEquals(2, js.evaluate("1 + 1").asInt())
    }

    /** The room left for the compile changes from pass to pass, so that it runs out in different places. */
    @Test
    fun aCompileThatOutgrowsTheMemoryLimitStopsAndDoesNotCrash() = test {
        val strict = "function F(){'use strict';" + "try{f()}catch(e){g(e)}try{f()}catch({a,b}){g(a)}finally{h()}".repeat(200) + "}"
        val brands = "[" + "class{#m(){}get #g(){return 1}},".repeat(200) + "]"
        val limit = 4 shl 20
        // What an engine holds before it runs anything differs between platforms, so find the room.
        fun fits(pad: Int): Boolean = open { memoryLimit = limit.toLong() }.use { js ->
            try {
                js.evaluate("var pad = new Uint8Array($pad); 0")
                true
            } catch (e: JsEngineError) {
                false
            }
        }
        val largest = (limit downTo 0 step 20_000).first(::fits)
        for (source in listOf(strict, brands)) {
            var stopped = 0
            for (room in 0..700_000 step 20_000) {
                open { memoryLimit = limit.toLong() }.use { js ->
                    js.evaluate("var pad = new Uint8Array(${largest - room}); 0")
                    try {
                        js.evaluate(source)
                    } catch (e: JsEngineError) {
                        stopped++
                    }
                }
            }
            assertTrue(stopped > 0, "no compile ran out of memory")
        }
    }

    /** The limits of the `v` flag on punctuation hold inside a class only. */
    @Test
    fun theVFlagAllowsPunctuationOutsideAClass() = withEngine { js ->
        assertEquals("true,true,true,true", js.evaluate("[/a-b/v.test('a-b'), /x!!y/v.test('x!!y'), RegExp('a/b', 'v').test('a/b'), /::&&~~/v.test('::&&~~')].join()").asString())
        for (invalid in listOf("[a-]", "[(]", "[a&&&b]", "[!!]", "[a/]")) {
            assertEquals("SyntaxError", js.evaluate("try { RegExp('$invalid', 'v'); 'no error' } catch (e) { e.name }").asString(), invalid)
        }
    }

    /** Annex B: a `-` after or before a class escape is a character, and the atom after it starts no range. */
    @Test
    fun aClassEscapeInARangeIsNoRange() = withEngine { js ->
        for ((source, expected) in listOf(
            "/[\\w--a]/.test('/')" to "false", "/[\\w--a]/.test('-')" to "true", "/[\\d-a-z]/.test('b')" to "false",
            "/[\\d-a-z]/.test('z')" to "true", "/[a-\\d-b-z]/.test('c')" to "true", "/[a-\\d]/.test('5')" to "true",
            "/[A-\\d]/i.test('a')" to "true", "/[a-\\d]/.test('b')" to "false", "/[\\s-\\d-x]/.test('-')" to "true",
        )) assertEquals(expected, js.evaluate("String($source)").asString(), source)
        assertEquals("SyntaxError", js.evaluate("try { RegExp('[\\\\d-a]', 'u'); 'no error' } catch (e) { e.name }").asString())
    }

    @Test
    fun runningOutOfMemoryEndsTheCallEvenWhenTheScriptCatchesIt() = withEngine({ memoryLimit = 8L * 1024 * 1024 }) { js ->
        assertFailsWith<JsEngineError> {
            js.evaluate("(() => { try { const a = []; for (;;) a.push(new Array(1024).fill(1)) } catch (e) {} return 'swallowed' })()")
        }
        assertEquals(2, js.evaluate("1 + 1").asInt())
    }

    @Test
    fun theStackTraceSettingsHoldOnToNoOldValue() = withEngine({ memoryLimit = 30_000_000 }) { js ->
        js.evaluate("for (var i = 0; i < 3000; i++) Error.stackTraceLimit = { big: 'x'.repeat(50000) + i }")
        js.evaluate("for (var i = 0; i < 3000; i++) { Error.prepareStackTrace = { big: 'x'.repeat(50000) + i }; try { null.x } catch (e) {} }")
        assertEquals(2, js.evaluate("1 + 1").asInt())
    }

    @Test
    fun aStringThatCannotBeCopiedStopsTheCallBeforeTheHostRuns() = withEngine({ memoryLimit = 8L shl 20 }) { js ->
        var length = -1
        js.global.function("save") { args -> length = args[0].asString().length; length }
        assertFailsWith<JsEngineError> { js.evaluate("var s = 'x'.repeat(3000000); save(s)") }
        assertEquals(-1, length)
        assertEquals(5, js.evaluate("save('small')").asInt())
        assertEquals(3000000, js.evaluate("s.length").asInt())
    }

    @Test
    fun everyEngineAfterTheFirstStartsFromTheSamePrelude() = test {
        repeat(3) {
            for (limit in listOf(0L, 8L shl 20)) open { memoryLimit = limit }.use { js ->
                assertEquals("a 1", js.evaluate("['a', 1].join(' ')").asString())
                assertEquals("1,234", js.evaluate("(1234).toLocaleString()").asString())
            }
        }
    }

    /** Without close, the dead scripts fill the limit before the host's collector takes them, near run 190. */
    @Test
    fun aClosedScriptGivesItsMemoryBackAtOnce() = withEngine({ memoryLimit = 16L shl 20 }) { js ->
        val source = "(function () { var x = 0; " + "x += 1; ".repeat(8000) + "return x })()"
        val bytes = js.compile(source).use { it.bytecode()!! }
        repeat(600) { assertEquals(8000, js.loadBytecode(bytes).use { it.run() }.asInt()) }
    }

    @Test
    fun aFailedCollectionConversionReleasesItsTemporaryHandles() = withEngine({ memoryLimit = 4L * 1024 * 1024 }) { js ->
        val refused = listOf("x".repeat(128 * 1024), object {})
        repeat(80) {
            val error = assertFailsWith<JsEngineError> { js.valueOf(refused) }
            assertContains(error.message!!, "has no JavaScript form")
        }
        assertEquals(2, js.evaluate("1 + 1").asInt())
    }

    /**
     * A FinalizationRegistry holds its unregister token weakly (ECMA-262, 26.2.3.2: the cell's
     * [[UnregisterToken]] does not keep it alive), so a target that is its own token still goes.
     * QuickJS held the token strongly, and the common `register(o, v, o)` kept every `o`.
     */
    @Test
    fun aRegistryHoldsItsUnregisterTokenWeakly() = withEngine { js ->
        js.evaluate(
            """
            var fired = [];
            var registry = new FinalizationRegistry(function (v) { fired.push(v); });
            var keptToken = {};
            (function () {
              var a = {}; registry.register(a, 'its own token', a);
              var b = {}, t = {}; registry.register(b, 'a token that went first', t); t = null;
              var c = {}; registry.register(c, 'unregistered', c); registry.unregister(c);
              var d = {}; registry.register(d, 'a token still held', keptToken);
            })();
            """.trimIndent(),
        )
        assertEquals(
            "a token still held,a token that went first,its own token",
            js.evaluate("fired.sort().join()").asString(),
        )
        assertEquals(false, js.evaluate("registry.unregister(keptToken)").asBoolean())
    }

    @Test
    fun asyncIterationRuns() = withEngine { js ->
        js.evaluate(
            """
            var out = [];
            (async () => {
                async function* gen() { yield 1; yield 2; yield 3 }
                for await (const x of gen()) out.push(x * 2);
            })();
            """.trimIndent(),
        )
        assertEquals("2,4,6", js.evaluate("out.join()").asString())
    }

    /** QuickJS-ng marks the frames of async functions that wait, and that is not a part of the name. */
    @Test
    fun theFrameOfAWaitingFunctionHasItsName() = withEngine { js ->
        js.evaluate("var err; async function f() { await 1; throw new Error('x') }\nasync function g() { await f() }\ng().catch(e => { err = e })")
        val names = assertFailsWith<JsError> { js.evaluate("throw err") }.scriptStack.map { it.functionName }
        assertEquals(listOf<String?>("f", "g"), names.take(2))
    }
}
