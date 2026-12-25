/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import io.github.yuroyami.kitejs.rhino.asmReports
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compiled integer code gives the numbers of ordinary JavaScript, or is not compiled. */
class AsmIntegerTypesTest {

    /** Runs [functions] compiled and as ordinary JavaScript. The two have to agree with [expected]. */
    private fun check(expected: String, functions: String, calls: String, compiled: Boolean, globals: String = "") {
        val names = Regex("function (\\w+)").findAll(functions).joinToString { "${it.groupValues[1]}: ${it.groupValues[1]}" }
        for (enabled in listOf(true, false)) KiteJs(Rhino) { asmJs = enabled }.use { js ->
            js.evaluate("var m = (function M() { \"use asm\"; $globals $functions return { $names }; })();")
            assertEquals(expected, js.evaluate("[$calls].join()").asString(), "$functions asmJs=$enabled")
            if (enabled) assertEquals(compiled, js.asmReports.single().compiled, "$functions ${js.asmReports}")
        }
    }

    @Test
    fun aVariableWithAnUnsignedNumberIsReadAsOne() {
        val y = "a = a | 0; var y = 0; y = a >>> 0;"
        check("0", "function f(a) { $y return (y < 5) | 0; }", "m.f(-1)", compiled = false)
        check("4294967295", "function f(a) { $y return +(+y); }", "m.f(-1)", compiled = false)
        check("2147483647", "function f(a) { $y return ((y / 2) | 0) | 0; }", "m.f(-2)", compiled = false)
        check("4294967295", "function f() { var y = 4294967295; return +(+y); }", "m.f()", compiled = false)
        check("4294967295", "function f(a) { a = a | 0; g = a >>> 0; return +(+g); }", "m.f(-1)", compiled = false, globals = "var g = 0;")
        check("4294967295", "function f() { return +(+g); }", "m.f()", compiled = false, globals = "var g = 4294967295;")
        // The value goes through a second variable, and through one that is read before it is written.
        check("4294967295", "function f(a) { $y return +(+(y = y)); }", "m.f(-1)", compiled = false)
        check("4294967295", "function f(a) { a = a | 0; var y = 0, z = 0, i = 0, r = 0.0; for (; (i | 0) < 3; i = (i + 1) | 0) { r = +y; y = z; z = a >>> 0; } return +r; }",
            "m.f(-1)", compiled = false)
        check("4294967295", "function get() { return +(+g); } function f(a) { a = a | 0; g = a >>> 0; return +get(); }", "m.f(-1)", compiled = false, globals = "var g = 0;")
    }

    @Test
    fun aVariableWithAnUnsignedNumberStaysCompiledWhereItsSignIsNotSeen() {
        check("4294967295,-1,0,1,-2", """
            function u(a) { a = a | 0; var y = 0; y = a >>> 0; return +(y >>> 0); }
            function s(a) { a = a | 0; var y = 0; y = a >>> 0; return y | 0; }
            function n(a) { a = a | 0; var y = 0; y = a >>> 0; return (!y) | 0; }
            function c(a) { a = a | 0; var y = 0; y = a >>> 0; if (y) return 1; return 0; }
            function t(a) { a = a | 0; var y = 0; y = a >>> 0; return (y * 2) | 0; }
        """, "m.u(-1), m.s(-1), m.n(-1), m.c(-1), m.t(-1)", compiled = true)
        check("1,0", "function f(a, b) { a = a | 0; b = b | 0; var i = 0, n = 0; i = a; n = b; return (i < n) | 0; }", "m.f(1, 2), m.f(2, 1)", compiled = true)
    }

    @Test
    fun aNotOrAProductOfUncoercedArithmeticIsNotCompiled() {
        check("7", "function f(a, b) { a = a | 0; b = b | 0; return ((a | 0) / (b | 0) * 2) | 0; }", "m.f(7, 2)", compiled = false)
        check("0", "function f(a) { a = a | 0; return !(a + a) | 0; }", "m.f(-2147483648)", compiled = false)
        check("0", "function f(a, b) { a = a | 0; b = b | 0; return !((a | 0) / (b | 0)) | 0; }", "m.f(1, 2)", compiled = false)
        check("1690025984", "function f(a) { a = a | 0; return (a * 1048575 * 1048575) | 0; }", "m.f(123456789)", compiled = false)
        check("-10,1", "function f(a) { a = a | 0; return (a * 5) | 0; } function n(a) { a = a | 0; return !a | 0; }", "m.f(-2), m.n(0)", compiled = true)
    }

    @Test
    fun aComparisonIsABooleanUntilItIsCoerced() {
        val ab = "a = a | 0; b = b | 0;"
        check("0", "function g(a, b) { $ab switch ((a | 0) < (b | 0)) { case 1: return 1; } return 0; }", "m.g(1, 2)", compiled = false)
        check("0", "function g(a, b) { $ab var y = 0; y = (a | 0) < (b | 0); switch (y) { case 1: return 1; } return 0; }", "m.g(1, 2)", compiled = false)
        check("0", "function g(a) { a = a | 0; switch (!a) { case 1: return 1; } return 0; }", "m.g(0)", compiled = false)
        check("1", "function g(a, b) { $ab switch (((a | 0) < (b | 0)) | 0) { case 1: return 1; } return 0; }", "m.g(1, 2)", compiled = true)
        for (value in listOf("!a", "(a | 0) < 5")) for (enabled in listOf(true, false)) KiteJs(Rhino) { asmJs = enabled }.use { js ->
            js.evaluate(
                "var seen = []; var m = (function M(stdlib, ffi) { \"use asm\"; var log = ffi.log;" +
                    " function g(a) { a = a | 0; log($value); } return { g: g }; })(this, { log: function (v) { seen.push(typeof v); } });",
            )
            assertEquals("boolean", js.evaluate("m.g(0); seen.join()").asString(), "$value asmJs=$enabled")
        }
    }

    @Test
    fun aSumOfUncoercedValuesIsNotCompiledUnlessTheyAreSums() {
        val ab = "a = a | 0; b = b | 0;"
        check("7", "function f(a, b) { $ab return ((a | 0) / (b | 0) + (a | 0) / (b | 0)) | 0; }", "m.f(7, 2)", compiled = false)
        check("0", "function f(a, b) { $ab return ((a | 0) % (b | 0) + 5) | 0; }", "m.f(7, 0)", compiled = false)
        check("2142240772", "function f(a) { a = a | 0; return (a * 1048575 + a * 1048575 + a * 1048575 + a * 1048575 + a * 1048575) | 0; }", "m.f(2147483647)", compiled = false)
        check("-2147483648,3", "function f(a, b) { $ab return (a + b + 1 - (-b)) | 0; }", "m.f(2147483645, 1), m.f(0, 1)", compiled = true)
        check("-1048597,64", "function f(a, b) { $ab return (a * 1048575 + b * 5 + 7 - (16 - a * 8)) | 0; } function g(a, b) { $ab return ((a * 4 + b) & 64) | 0; }",
            "m.f(2147483647, 2147483647) , m.g(16, 3)", compiled = true)
        val heap = "var H8 = new stdlib.Int8Array(heap), H32 = new stdlib.Int32Array(heap);"
        for ((body, expected, compiled) in listOf(
            Triple("(H32[a >> 2] + 5) | 0", "0", false),
            Triple("((H32[a >> 2] | 0) + 5) | 0", "5", true),
            Triple("H8[(a | 0) / 2] | 0", "0", false),
            Triple("H8[a + 1] | 0", "0", true),
            Triple("H8[!(a - 7)] | 0", "0", false),
            Triple("H8[(a | 0) == 7] | 0", "0", false),
            Triple("H32[1073741824] | 0", "0", false),
            Triple("H32[-1073741824] | 0", "0", false),
            Triple("H8[a * 1 - 4] | 0", "9", true),
        )) for (enabled in listOf(true, false)) KiteJs(Rhino) { asmJs = enabled }.use { js ->
            js.evaluate("var heap = new ArrayBuffer(65536); new Int8Array(heap)[3] = 9; var m = (function M(stdlib, ffi, heap) { \"use asm\"; $heap function f(a) { a = a | 0; return $body; } return { f: f }; })(this, {}, heap);")
            assertEquals(expected, js.evaluate("String(m.f(${if (body.startsWith("H8")) 7 else 99999999}))").asString(), "$body asmJs=$enabled")
            if (enabled) assertEquals(compiled, js.asmReports.single().compiled, "$body ${js.asmReports}")
        }
    }

    @Test
    fun aConditionalWithASignedAndAnUnsignedSideKeepsBoth() {
        check("-1", "function f(a, b) { a = a | 0; b = b | 0; return +(a ? a | 0 : b >>> 0); }", "m.f(-1, 0)", compiled = false)
        check("-1", "function f(a, b) { a = a | 0; b = b | 0; return (a ? a | 0 : b >>> 0) | 0; }", "m.f(-1, 0)", compiled = true)
    }

    @Test
    fun aSwitchFindsItsCaseWhateverTheOrderAndTheGaps() {
        check("3,3", "function f(a) { a = a | 0; switch (a | 0) { case 4294967296: return 1; case 4294967295: return 2; } return 3; }", "m.f(0), m.f(-1)", compiled = false)
        check("2,1,9,9,9", "function f(a) { a = a | 0; switch (a | 0) { case 5: return 1; case 4: return 2; case 5: return 3; case 6: break; default: return 9; } return 9; }",
            "m.f(4), m.f(5), m.f(6), m.f(3), m.f(-2147483648)", compiled = true)
        val labels = listOf(7, Int.MIN_VALUE, 100, Int.MAX_VALUE, -5, 0, 63)
        val cases = labels.joinToString(" ") { "case $it: r = (r + ${labels.indexOf(it) + 1}) | 0; break;" }
        check(labels.indices.joinToString(",") { "${it + 1}" } + ",0,0,0", "function f(a) { a = a | 0; var r = 0; switch (a | 0) { $cases } return r | 0; }",
            labels.joinToString { "m.f($it)" } + ", m.f(1), m.f(-6), m.f(2147483646)", compiled = true)
        check("6,5,3,0", "function f(a) { a = a | 0; var r = 0; switch (a | 0) { case 2: r = (r + 1) | 0; case 0: r = (r + 2) | 0; case 1: r = (r + 3) | 0; } return r | 0; }",
            "m.f(2), m.f(0), m.f(1), m.f(3)", compiled = true)
    }
}
