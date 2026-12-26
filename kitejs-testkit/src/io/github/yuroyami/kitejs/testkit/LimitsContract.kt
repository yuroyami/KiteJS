/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.testkit

import io.github.yuroyami.kitejs.api.JsEngine
import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsException
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.KiteJsConfig
import io.github.yuroyami.kitejs.api.function
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlinx.coroutines.test.TestResult

/**
 * The limits hold against a script that looks for a way around them. Every loop here ends on its own,
 * so a limit that no longer works fails a test instead of hanging the suite.
 */
public abstract class LimitsContract<C : KiteJsConfig>(engine: JsEngine<C>) : EngineContract<C>(engine) {

    private fun KiteJs.assertUsable() = assertEquals(2, evaluate("1 + 1").asInt())

    /**
     * [work] costs a few calls, so only a count of what it does inside reaches the budget. The first loop
     * makes as many calls that do nothing, and shows that the calls alone stay under it.
     */
    protected fun assertCounted(setUp: String, vararg work: String): TestResult =
        withEngine({ instructionBudget = 50_000 }) { js ->
            fun repeated(code: String) = js.evaluate("for (var i = 0; i < 100; i++) { $code } 1")
            js.evaluate(setUp)
            assertEquals(1, repeated("try { Math.abs(1); Math.abs(1); Math.abs(1) } catch (e) {}").asInt())
            for (code in work) {
                assertFailsWith<JsEngineError>(code) { repeated(code) }
                js.assertUsable()
            }
        }

    @Test
    fun the_budget_counts_the_work_of_a_string_function(): TestResult = assertCounted(
        "var s = 'x'.repeat(200000), t = s + 'a', u = s + 'b';",
        "s.indexOf('y')", "s.lastIndexOf('y')", "s.includes('y')", "s.replaceAll('y', '')", "s.split('y')",
        "s.toUpperCase()", "s.normalize('NFD')", "t == u", "t < u", "parseFloat(s)", "encodeURIComponent(s)", "/b/.test(s)",
        "Symbol(s).toString()", "String.raw({ raw: [s, s] }, s)", "RegExp.escape(s)", "'a'.anchor(s)",
    )

    @Test
    fun the_budget_counts_the_work_of_an_array_function(): TestResult = assertCounted(
        "var a = new Array(20000).fill(7), b = new Uint8Array(80000);",
        "a.indexOf(1)", "a.includes(1)", "a.concat(a)", "a.slice()", "a.fill(7)", "a.reverse()", "a.join()",
        "[...a]", "b.indexOf(1)", "b.slice()", "b.fill(1)", "b.sort()", "Object.keys(a)", "JSON.stringify(a)",
        "Object.getOwnPropertyDescriptors(a)",
    )

    @Test
    fun the_budget_counts_the_entries_of_a_collection(): TestResult = assertCounted(
        "var s = new Set(new Array(2000).keys()), t = new Set(s), m = new Map(new Array(2000).entries());",
        "s.isSubsetOf(t)", "s.intersection(t)", "s.difference(t)", "s.union(t)", "s.forEach(Math.abs)", "m.forEach(Math.abs)",
    )

    @Test
    fun the_budget_counts_the_digits_of_a_big_integer(): TestResult = assertCounted(
        "var k, n = 1n << 400000n, m = 3n ** 20000n;",
        "n + 1n", "n - 1n", "k = n; k++", "-n", "n ^ 1n", "m * m", "String(m)", "m.toLocaleString()",
        "BigInt.asIntN(390000, n)", "BigInt.asUintN(390000, n)",
    )

    @Test
    fun the_budget_counts_source_text(): TestResult = assertCounted(
        "var s = 'function f() {' + 'x = 1;'.repeat(1000) + '}';", "new Function(s)",
    )

    @Test
    fun a_script_cannot_hold_on_to_a_stop(): TestResult = withEngine({ instructionBudget = 100_000 }) { js ->
        val scripts = listOf(
            "for (var i = 0; i < 1e7; i++) { try { for (var j = 0; j < 1e7; j++); } finally { continue } }",
            "for (var i = 0; i < 1e7; i++) { try { for (var j = 0; j < 1e7; j++); } catch (e) {} }",
            "function f() { try { for (var j = 0; j < 1e7; j++); } finally { return 1 } } for (var i = 0; i < 1e7; i++) f()",
            "Array.from({ [Symbol.iterator]() { return { next() { for (var j = 0; j < 1e7; j++); }, return() { return {} } } } })",
            "throw { get name() { for (var j = 0; j < 1e7; j++); return 'x' } }",
        )
        for (script in scripts) {
            assertFailsWith<JsEngineError>(script) { js.evaluate(script) }
            js.assertUsable()
        }
    }

    @Test
    fun a_search_takes_linear_time(): TestResult = withEngine({ instructionBudget = 1_000_000 }) { js ->
        js.evaluate("var h = 'a'.repeat(400000), n = 'a'.repeat(200000) + 'b'")
        assertEquals(-1, js.evaluate("h.indexOf(n)").asInt())
        assertEquals(400_000, js.evaluate("h.replace(n, '').length").asInt())
        assertEquals(200_000, js.evaluate("(h + 'b').indexOf(n)").asInt())
        assertEquals(2, js.evaluate("(h + 'b' + h).split(n).length").asInt())
    }

    @Test
    fun an_object_met_twice_is_converted_once(): TestResult = withEngine({ instructionBudget = 1_000_000 }) { js ->
        val top = js.evaluate("var o = { v: 1 }; for (var i = 0; i < 64; i++) o = { a: o, b: o }; o").toKotlin() as Map<*, *>
        assertSame(top["a"], top["b"])
        js.assertUsable()
    }

    @Test
    fun a_conversion_counts_the_holes_of_an_array(): TestResult = withEngine({ instructionBudget = 100_000 }) { js ->
        js.global.function<List<Any?>, Int>("save") { it.size }
        assertFailsWith<JsEngineError> { js.evaluate("new Array(2147483647)").toKotlin() }
        assertFailsWith<JsEngineError> { js.evaluate("save(new Array(2147483647))") }
        assertEquals(3, js.evaluate("save(new Array(3))").asInt())
    }

    @Test
    fun a_value_that_nests_too_deeply_is_an_error(): TestResult = withEngine { js ->
        val deep = js.evaluate("var a = []; for (var i = 0; i < 20000; i++) a = [a]; a")
        assertFailsWith<JsEngineError> { deep.toKotlin() }
        js.assertUsable()
    }

    @Test
    fun deep_recursion_in_built_ins_leaves_the_engine_usable(): TestResult = withEngine { js ->
        js.evaluate("var a = []; for (var i = 0; i < 20000; i++) a = [a]; var t = {}; Object.setPrototypeOf(t, new Proxy(t, {}))")
        val scripts = listOf(
            "String(a)", "JSON.stringify(a)", "a.flat(Infinity)", "t.foo", "t.foo = 1", "'foo' in t",
            "var f = function () {}; for (var i = 0; i < 20000; i++) f = f.bind(null); f()",
        )
        for (script in scripts) {
            // Only that it ends, in a value or in an error that a script can catch.
            js.evaluate("try { $script; 1 } catch (e) { 2 }")
            js.assertUsable()
        }
    }

    @Test
    fun a_long_or_deep_expression_leaves_the_engine_usable(): TestResult = withEngine { js ->
        val sources = listOf(
            "1" + "+1".repeat(20_000), "1" + ",1".repeat(20_000), "1" + "&&1".repeat(20_000), "1" + "||1".repeat(20_000),
            "1" + "**1".repeat(20_000), "null" + "??1".repeat(20_000), "({})" + ".a".repeat(20_000),
            "function f() {".repeat(5_000) + "}".repeat(5_000), "(".repeat(20_000) + "1" + ")".repeat(20_000),
        )
        for (source in sources) {
            try {
                js.evaluate(source)
            } catch (_: JsException) {
            }
            js.assertUsable()
        }
        // The main thread of a Windows program has a stack of 1 MB, which ends near 500 terms in a debug build.
        assertEquals(251, js.evaluate("1" + "+1".repeat(250)).asInt())
    }

    @Test
    fun a_long_stack_text_is_read_quickly(): TestResult = withEngine { js ->
        assertFailsWith<JsException> { js.evaluate("throw { stack: 'at ' + ' ('.repeat(500000) }") }
        js.assertUsable()
    }
}
