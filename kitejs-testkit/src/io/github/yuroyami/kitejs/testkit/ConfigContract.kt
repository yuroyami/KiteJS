/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.testkit

import io.github.yuroyami.kitejs.api.ConsoleLevel
import io.github.yuroyami.kitejs.api.ConsoleMessage
import io.github.yuroyami.kitejs.api.ConsolePrinters
import io.github.yuroyami.kitejs.api.JsEngine
import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.KITEJS_VERSION
import io.github.yuroyami.kitejs.api.ConsolePrinter
import io.github.yuroyami.kitejs.api.JsThrow
import io.github.yuroyami.kitejs.api.JsValue
import io.github.yuroyami.kitejs.api.KiteJsConfig
import io.github.yuroyami.kitejs.api.newError
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestResult
import kotlinx.datetime.TimeZone

/**
 * What every engine's configuration does: the clock and the time zone, the console, sealed
 * built-ins, and the limits that stop a script. Budgets here are loose on purpose, since what one
 * unit of budget is belongs to the engine.
 */
public abstract class ConfigContract<C : KiteJsConfig>(engine: JsEngine<C>) : EngineContract<C>(engine) {

    @Test
    public fun theEngineKnowsWhatItIs(): TestResult = withEngine { js ->
        assertSame(engine, js.engine)
        assertTrue(js.version.startsWith("KiteJS $KITEJS_VERSION ("), js.version)
    }

    @Test
    public fun theEngineIsLoadedOnceLoadReturns(): TestResult = test {
        assertTrue(engine.isLoaded)
    }

    @Test
    public fun aThreadHoldsAsManyEnginesAsTheEngineSays(): TestResult = test {
        open().use { first ->
            if (engine.oneEnginePerThread) {
                assertFailsWith<JsEngineError> { open() }
            } else {
                open().use { second ->
                    first.evaluate("var x = 1")
                    second.evaluate("var x = 2")
                    assertEquals(1, first.evaluate("x").asInt())
                    assertEquals(2, second.evaluate("x").asInt())
                }
            }
        }
    }

    // ---- Time -------------------------------------------------------------------------------------

    @Test
    public fun aFixedClockMakesDateStable(): TestResult = withEngine({ clock = { 1_700_000_000_000.0 }; timeZone = TimeZone.UTC }) { js ->
        assertEquals(1_700_000_000_000.0, js.evaluate("Date.now()").asDouble())
        assertEquals("2023-11-14T22:13:20.000Z", js.evaluate("new Date().toISOString()").asString())
    }

    @Test
    public fun aClockIsMadeATimeADateCanHold(): TestResult = test {
        for ((time, expected) in listOf(
            1.7 to 1.0, -1.2 to -2.0, 8.64e15 to 8.64e15, 8.64e15 + 2 to Double.NaN, Double.NaN to Double.NaN,
            Double.POSITIVE_INFINITY to Double.NaN,
        )) {
            open { clock = { time } }.use { js ->
                assertEquals(expected, js.evaluate("Date.now()").asDouble(), "$time")
                assertEquals(expected, js.evaluate("new Date().getTime()").asDouble(), "$time")
            }
        }
    }

    @Test
    public fun aClockThatThrowsEndsTheScript(): TestResult = withEngine({ clock = { error("no clock") } }) { js ->
        for (read in listOf("Date.now()", "new Date()", "Date()")) {
            val e = assertFailsWith<JsEngineError>(read) { js.evaluate("a = 1; try { $read } catch (e) { a = 3 } a = 2") }
            assertContains(e.message ?: "", "no clock")
            assertEquals(1, js.global["a"].asInt(), read)
        }
    }

    @Test
    public fun theTimeZoneIsTheOneConfigured(): TestResult = withEngine({ clock = { 0.0 }; timeZone = TimeZone.of("Europe/Berlin") }) { js ->
        assertEquals(1.0, js.evaluate("new Date(0).getHours()").asDouble())
        // Summer time is the zone's rule, not a fixed offset.
        assertEquals(2.0, js.evaluate("new Date(Date.UTC(2024, 6, 1)).getHours()").asDouble())
        assertEquals(-60.0, js.evaluate("new Date(0).getTimezoneOffset()").asDouble())
        assertEquals(0.0, js.evaluate("new Date(1970, 0, 1, 1).getTime()").asDouble())
    }

    @Test
    public fun theYearMinusZeroIsNotADate(): TestResult = withEngine({ timeZone = TimeZone.UTC }) { js ->
        // ECMA-262 21.4.1.32.1: "The representation of the year 0 as -000000 is invalid."
        assertEquals(
            "NaN NaN NaN",
            js.evaluate(
                "[Date.parse('-000000-01-01T00:00:00Z'), Date.parse('-000000-01-01'), " +
                    "new Date('-000000-01-01T00:00:00.000Z').getTime()].join(' ')",
            ).asString(),
        )
        assertEquals(-62167219200000.0, js.evaluate("Date.parse('+000000-01-01T00:00:00Z')").asDouble())
        assertEquals(-62198755200000.0, js.evaluate("Date.parse('-000001-01-01T00:00:00Z')").asDouble())
    }

    @Test
    public fun anotherZoneOnTheOtherSide(): TestResult = withEngine({ timeZone = TimeZone.of("America/New_York") }) { js ->
        assertEquals(19.0, js.evaluate("new Date(Date.UTC(2024, 0, 2, 0)).getHours()").asDouble())
        assertEquals(240.0, js.evaluate("new Date(Date.UTC(2024, 6, 2)).getTimezoneOffset()").asDouble())
    }

    // ---- Console ----------------------------------------------------------------------------------

    @Test
    public fun consoleGoesWhereTheEmbedderSaid(): TestResult = test {
        val lines = mutableListOf<ConsoleMessage>()
        open { console = ConsolePrinters.collecting(lines) }.use { js ->
            js.evaluate("console.log('hello', 1, true)")
            js.evaluate("console.warn('careful')")
            js.evaluate("console.error('%s went wrong at %d', 'thing', 5)")
            js.evaluate("console.info('i'); console.debug('d')")
        }
        assertEquals(5, lines.size)
        assertEquals(ConsoleLevel.INFO, lines[0].level)
        assertEquals("hello 1 true", lines[0].text)
        assertEquals(ConsoleLevel.WARN, lines[1].level)
        assertEquals("careful", lines[1].text)
        assertEquals(ConsoleLevel.ERROR, lines[2].level)
        assertEquals("thing went wrong at 5", lines[2].text)
        assertEquals(ConsoleMessage(ConsoleLevel.INFO, "i"), lines[3])
        assertEquals(ConsoleMessage(ConsoleLevel.DEBUG, "d"), lines[4])
    }

    @Test
    public fun consoleFormatsTheWayABrowserDoes(): TestResult = test {
        val lines = mutableListOf<String>()
        open { console = ConsolePrinters.of { _, text -> lines += text } }.use { js ->
            js.evaluate("console.log('%i|%f|%%|%c', 4.7, 1.5, 'color: red')")
            js.evaluate("console.log({ a: 1, b: [1, 'x'] })")
            js.evaluate("console.log('%o', { n: null })")
            js.evaluate("console.log(undefined, null, 10n)")
            js.evaluate("console.log()")
        }
        assertEquals("4|1.5|%|", lines[0])
        assertEquals("{\"a\":1,\"b\":[1,\"x\"]}", lines[1])
        assertEquals("{\"n\":null}", lines[2])
        assertEquals("undefined null 10n", lines[3])
        assertEquals("", lines[4])
    }

    @Test
    public fun consoleCountsAndTimes(): TestResult = test {
        val lines = mutableListOf<ConsoleMessage>()
        open { console = ConsolePrinters.collecting(lines) }.use { js ->
            js.evaluate("console.count('a'); console.count('a'); console.count()")
            js.evaluate("console.time('t'); console.timeEnd('t')")
            js.evaluate("console.assert(false, 'nope'); console.assert(true, 'quiet')")
        }
        assertEquals("a: 1", lines[0].text)
        assertEquals("a: 2", lines[1].text)
        assertEquals("default: 1", lines[2].text)
        assertTrue(lines[3].text.startsWith("t: "), lines[3].text)
        assertEquals("Assertion failed: nope", lines[4].text)
        assertEquals(5, lines.size)
    }

    @Test
    public fun aPrinterCanThrowIntoTheScript(): TestResult = withEngine({ console = ConsolePrinter { _, text -> throw JsThrow(JsValue.of("no $text")) } }) { js ->
        assertEquals("no x", js.evaluate("try { console.log('x') } catch (e) { e }").asString())
    }

    @Test
    public fun withNoPrinterThereIsNoConsole(): TestResult = withEngine { js ->
        assertEquals("undefined", js.evaluate("typeof console").asString())
    }

    // ---- Sealed built-ins -------------------------------------------------------------------------

    @Test
    public fun sealedBuiltinsCannotBeRedefined(): TestResult = withEngine({ sealBuiltins = true }) { js ->
        js.evaluate("try { Array.prototype.push = null } catch (e) {}")
        assertEquals("function", js.evaluate("typeof Array.prototype.push").asString())
        js.evaluate("try { Math.max = null } catch (e) {}")
        assertEquals("function", js.evaluate("typeof Math.max").asString())
        // A definition replaces nothing either, and neither does another prototype.
        js.evaluate("try { Object.defineProperty(Array.prototype, 'map', { value: function () { return 'evil' } }) } catch (e) {}")
        assertEquals(1.0, js.evaluate("[1].map(function (x) { return x })[0]").asDouble())
        js.evaluate("try { Object.setPrototypeOf(Math, { evil: 1 }) } catch (e) {}")
        assertEquals("undefined", js.evaluate("typeof Math.evil").asString())
        // The script's own objects are its own.
        assertEquals(2.0, js.evaluate("var mine = {}; mine.x = 2; mine.x").asDouble())
    }

    @Test
    public fun aWriteToASealedBuiltinIsAsQuietAsToAFrozenObject(): TestResult = withEngine({ sealBuiltins = true }) { js ->
        val ways = listOf(
            "Array.prototype.x = 1", "Array.prototype[5] = 1", "Array.prototype.length = 7", "Array.prototype.push = null",
            "Math.max = null", "Math[Symbol.toStringTag] = 'x'", "Function.prototype.x = 1",
            "String.prototype[Symbol.iterator] = null",
        )
        for (way in ways) {
            assertEquals("done", js.evaluate("$way; 'done'").asString(), way)
            assertEquals("TypeError", js.evaluate("(function () { 'use strict'; try { $way } catch (e) { return e.name } })()").asString(), way)
        }
        assertEquals(0, js.evaluate("[].length + Array.prototype.length").asInt())
        assertEquals("undefined function", js.evaluate("typeof [].x + ' ' + typeof Math.max").asString())
        for (way in listOf("Array.prototype.push", "Math.max", "JSON.parse")) {
            assertEquals("false function", js.evaluate("(delete $way) + ' ' + typeof $way").asString(), way)
            assertEquals("TypeError", js.evaluate("(function () { 'use strict'; try { delete $way } catch (e) { return e.name } })()").asString(), way)
        }
        assertEquals("TypeError", js.evaluate("try { [].push.call(Array.prototype, 1) } catch (e) { e.name }").asString())
        assertEquals("TypeError", js.evaluate("try { Object.assign(Math, { x: 1 }) } catch (e) { e.name }").asString())
        for (call in listOf(
            "set(Math, 'x', 1)", "set(Math, 'abs', 1)", "set({}, 'abs', 1, Math)", "set(Math, Symbol.toStringTag, 1)",
            "deleteProperty(Math, 'abs')", "setPrototypeOf(Math, {})", "set(Array.prototype[Symbol.unscopables], 'at', 1)",
        )) {
            assertEquals("false", js.evaluate("String(Reflect.$call)").asString(), call)
            assertEquals("false", js.evaluate("(function () { 'use strict'; return String(Reflect.$call) })()").asString(), call)
        }
        assertEquals("function", js.evaluate("typeof Math.abs").asString())
    }

    @Test
    public fun printingAnErrorNeverThrows(): TestResult = test {
        val lines = mutableListOf<String>()
        open { console = ConsolePrinters.of { _, text -> lines += text } }.use { js ->
            for (broken in listOf(
                "Object.defineProperty(new Error('x'), 'message', { get() { throw 1 } })",
                "Object.defineProperty(new Error('x'), 'stack', { get() { throw 1 } })",
                "Object.assign(new Error('x'), { toString() { throw 1 } })",
                "(() => { var r = Proxy.revocable({}, {}); r.revoke(); return r.proxy })()",
                "(() => { Error.prototype.toString = null; return new Error('y') })()",
            )) {
                lines.clear()
                assertEquals("done", js.evaluate("console.log($broken); 'done'").asString(), broken)
                assertEquals(1, lines.size, broken)
            }
        }
    }

    @Test
    public fun anErrorKeepsItsMessageUnderAFrozenPrototype(): TestResult = withEngine { js ->
        js.evaluate("Object.freeze(Error.prototype); Object.freeze(TypeError.prototype); Object.freeze(AggregateError.prototype)")
        assertEquals("a b c", js.evaluate("[new Error('a'), new TypeError('b'), new AggregateError([], 'c')].map(e => e.message).join(' ')").asString())
        assertEquals("d", js.newError("Error", "d")["message"].asString())
        assertEquals("false", js.evaluate("String(Object.keys(new Error('a')).includes('message'))").asString())
    }

    @Test
    public fun unsealedBuiltinsCanBeRedefined(): TestResult = withEngine { js ->
        js.evaluate("Array.prototype.extra = function () { return 'mine' }")
        assertEquals("mine", js.evaluate("[].extra()").asString())
    }

    // ---- Limits -----------------------------------------------------------------------------------

    @Test
    public fun aRunawayScriptIsStopped(): TestResult = withEngine({ instructionBudget = 100_000 }) { js ->
        assertFailsWith<JsEngineError> { js.evaluate("while (true) {}") }
        assertFailsWith<JsEngineError> { js.evaluate("(function f() { for (;;) { [].map(function () {}) } })()") }
        // The engine is still usable afterwards.
        assertEquals(2.0, js.evaluate("1 + 1").asDouble())
    }

    @Test
    public fun theBudgetLeavesNormalScriptsAlone(): TestResult = withEngine({ instructionBudget = 5_000_000 }) { js ->
        assertEquals(499500.0, js.evaluate("var t = 0; for (var i = 0; i < 1000; i++) t += i; t").asDouble())
    }

    @Test
    public fun eachCallGetsTheBudgetAgain(): TestResult = withEngine({ instructionBudget = 500_000 }) { js ->
        repeat(20) {
            assertEquals(4950.0, js.evaluate("var t = 0; for (var i = 0; i < 100; i++) t += i; t").asDouble())
        }
    }

    @Test
    public fun theBudgetReachesPromiseReactions(): TestResult = withEngine({ instructionBudget = 100_000 }) { js ->
        val chain = "var n = 0; function spin() { n++; Promise.resolve().then(spin) } spin()"
        assertFailsWith<JsEngineError> { js.evaluate(chain) }
        val ran = js.evaluate("n").asDouble()
        // The abandoned chain is dropped, so nothing more runs.
        js.runMicrotasks()
        assertEquals(ran, js.evaluate("n").asDouble())
        // And new work runs as usual.
        js.evaluate("var m = 0; Promise.resolve().then(function () { m = 1 })")
        assertEquals(1.0, js.evaluate("m").asDouble())
    }

    @Test
    public fun theInterruptHookStopsAScript(): TestResult = test {
        var asked = 0
        open { interruptWhen = { ++asked > 2 } }.use { js ->
            assertFailsWith<JsEngineError> { js.evaluate("while (true) {}") }
            assertTrue(asked > 2, "the hook was asked $asked times")
        }
    }

    @Test
    public fun theInterruptHookStopsOneLongBuiltInCall(): TestResult = test {
        // A generic object may claim a length of 2**53 - 1, and each of these built-ins then loops
        // over every index. The call must end: through the hook, which an engine asks while one
        // call runs, or with an error of its own, as Rhino gives for a length past its capacity.
        // The hook stops the call the third time it is asked: Rhino asks it every 100,000 steps,
        // and fill and copyWithin write a property each step, so the 50 asks this waited for
        // grew the object by millions of entries and took 51 s on Linux and over the minute's
        // limit on Windows. Two asks already show the hook is reached inside one call.
        for (call in listOf(
            "Array.prototype.join.call({length: 2**53 - 1}, '')",
            "Array.prototype.reverse.call({length: 2**53 - 1})",
            "Array.prototype.fill.call({length: 2**53 - 1}, 0)",
            "Array.prototype.copyWithin.call({length: 2**53 - 1}, 1, 0)",
            "Array.prototype.indexOf.call({length: 2**53 - 1}, 1)",
            "Array.prototype.lastIndexOf.call({length: 2**53 - 1}, 1)",
            "Array.prototype.includes.call({length: 2**53 - 1}, 1)",
        )) {
            var asked = 0
            open { interruptWhen = { ++asked > 2 } }.use { js ->
                assertFails(call) { js.evaluate(call) }
            }
        }
    }

    @Test
    public fun theInterruptHookStopsShortMatchesThatRunOften(): TestResult = test {
        // No match here is long enough to ask on its own, and nothing between two of them runs a script.
        for (call in listOf(
            "'a'.repeat(1e5).replace(/(?=(a+))/g, '')",
            "'a'.repeat(1e5).replace(/(?=(a+))/g, 'b')",
            "new Uint8Array({ length: 3e7 })",
            "new Uint8Array(3e7).set({ length: 3e7 })",
            "Uint8Array.from({ length: 3e7 })",
            "Reflect.ownKeys(new Proxy({}, { ownKeys: () => new Array(3e7).fill('a') }))",
        )) {
            var asked = 0
            open { interruptWhen = { ++asked > 2 } }.use { js ->
                assertFailsWith<JsEngineError>(call) { js.evaluate(call) }
            }
        }
    }

    @Test
    public fun theBudgetStopsOneLongBuiltInCall(): TestResult = test {
        // These three read and never write, so nothing but the budget ends them on a generic object.
        for (call in listOf(
            "Array.prototype.indexOf.call({length: 2**53 - 1}, 1)",
            "Array.prototype.lastIndexOf.call({length: 2**53 - 1}, 1)",
            "Array.prototype.includes.call({length: 2**53 - 1}, 1)",
            "[].flat.call({length: 1e15})",
            "[].concat.call([], {length: 1e15, [Symbol.isConcatSpreadable]: true})",
            "[].values.call({length: 1e15}).drop(1e15).next()",
            // These run no code of the script while they go on.
            "new Set($ENDLESS)",
            "Math.max(...$ENDLESS)",
            "Array.from($ENDLESS)",
            "Iterator.from($ENDLESS).every(Object)",
            "new Set().union({ size: 1, has: Object, keys: () => ({ next: Object }) })",
            "var r = /a/g; r.exec = Object; 'a'.match(r)",
            "var s = /a/g; s.exec = Object; 'a'.replace(s, 'b')",
        )) {
            open { instructionBudget = 100_000 }.use { js ->
                assertFailsWith<JsEngineError>(call) { js.evaluate(call) }
            }
        }
    }

    @Test
    public fun noLengthKeepsStringRawGoing(): TestResult = withEngine({ instructionBudget = 100_000 }) { js ->
        assertFails { js.evaluate("String.raw({ raw: { length: 9e15 } })") }
        assertEquals("a1b", js.evaluate("String.raw({ raw: ['a', 'b'] }, 1)").asString())
    }

    @Test
    public fun theInterruptHookIsAskedWhenABudgetIsSet(): TestResult = test {
        // A budget far larger than the script reaches before the hook stops it: the hook keeps its own pace.
        var asked = 0
        open { instructionBudget = 1_000_000_000; interruptWhen = { ++asked > 2 } }.use { js ->
            val e = assertFailsWith<JsEngineError> { js.evaluate("for (;;) {}") }
            assertTrue(asked > 2, "the hook was asked $asked times: ${e.message}")
        }
        // And the budget still stops a script that the hook lets run.
        open { instructionBudget = 5_000_000; interruptWhen = { false } }.use { js ->
            assertFailsWith<JsEngineError> { js.evaluate("for (;;) {}") }
        }
    }

    @Test
    public fun anInterruptHookThatThrowsStopsTheScriptWithItsException(): TestResult = test {
        open { interruptWhen = { throw IllegalStateException("deadline") } }.use { js ->
            val e = assertFailsWith<Exception> { js.evaluate("while (true) {}") }
            val cause = if (e is JsEngineError) e.cause else e
            assertTrue(cause is IllegalStateException, "$e")
        }
    }

    private companion object {
        /** An iterable whose `next` is a built-in function that never says it is done. */
        const val ENDLESS = "{ [Symbol.iterator]: () => ({ next: Object }) }"
    }

    @Test
    public fun consoleGroupsIndentWhatIsInThem(): TestResult = test {
        val lines = mutableListOf<ConsoleMessage>()
        open { console = ConsolePrinters.collecting(lines) }.use { js ->
            js.evaluate("""
                console.groupEnd(); console.group('load %d', 1); console.log('x\ny'); console.groupCollapsed();
                console.warn('100%d'); console.count(); console.groupEnd(); console.trace('t'); console.groupEnd(); console.log('out');
                console.clear(); console.dir({ a: 1 }, 'options'); console.table([{ a: 1 }], ['a']); console.dir('%s'); console.dir();
            """)
            js.evaluate("for (var i = 0; i < 1000; i++) console.group(); for (var i = 0; i < 1000; i++) console.groupEnd(); console.log('back')")
        }
        assertEquals(
            listOf("load 1", "  x\n  y", "    100%d", "    default: 1", "  t", "out", "{\"a\":1}", "[{\"a\":1}]", "%s", "undefined", "back"),
            lines.map { it.text },
        )
        assertEquals(ConsoleLevel.WARN, lines[2].level)
        assertEquals(ConsoleLevel.TRACE, lines[4].level)
    }

    @Test
    public fun consoleShowsWhatJsonHasNoFormFor(): TestResult = test {
        val lines = mutableListOf<String>()
        open { console = ConsolePrinters.of { _, text -> lines += text } }.use { js ->
            val cases = listOf(
                "new Map([['a', { b: 1 }], [{}, new Set([1, 'x'])]])" to "Map(2) {\"a\" => {\"b\":1},{} => Set(2) {1,\"x\"}}",
                "{ r: /x\\/y/g, n: 10n, u: undefined, z: NaN, s: Symbol('q') }" to "{\"r\":/x\\/y/g,\"n\":10n,\"u\":undefined,\"z\":NaN,\"s\":Symbol(q)}",
                "[1, , 3]" to "[1,undefined,3]",
                "{ f: function g() {} }" to "{\"f\":\"function g() {...}\"}",
                "{ e: new TypeError('boom') }" to "{\"e\":TypeError: boom}",
                "(() => { var o = { a: [] }; o.a.push(o, o.a); return o })()" to "{\"a\":[[Circular],[Circular]]}",
                "(() => { var o = {}; return [o, o] })()" to "[{},{}]",
                "{ get bad() { throw new TypeError('no') }, ok: 1 }" to "{\"bad\":[Threw TypeError: no],\"ok\":1}",
                "{ get bad() { throw 5 } }" to "{\"bad\":[Threw 5]}",
                "{ get bad() { return null.x } , ok: 1 }" to null,
                "{ toJSON() { throw 'why' } }" to "[Threw why]",
                "{ toJSON() { return { b: 2n } } }" to "{\"b\":2n}",
                "new Date(0)" to "\"1970-01-01T00:00:00.000Z\"",
                "[new Number(5), new String('a'), Object(true), Object(1n)]" to "[5,\"a\",true,1n]",
                "new Proxy([1, 2], {})" to "[1,2]",
                "new Proxy({ a: 1 }, {})" to "{\"a\":1}",
                "(() => { var r = Proxy.revocable({}, {}); r.revoke(); return [r.proxy, 1].length })()" to "2",
                "{ a: 1, toJSON() { return this } }" to "{\"a\":1,\"toJSON\":\"function toJSON() {...}\"}",
                "new (class P { constructor() { this.a = 1 } toJSON() { return this } })" to "{\"a\":1}",
                "{ a: 1, toJSON() { return Object.assign({}, this) } }" to "{\"a\":1,\"toJSON\":\"function toJSON() {...}\"}",
                "{ a: { toJSON(k) { return 'key:' + k } } }" to "{\"a\":\"key:a\"}",
                "(() => { var o = {}; o.toJSON = () => [o]; return o })()" to "[\"[Circular]\"]".replace("\"", ""),
                "(() => { var r = Proxy.revocable(function () {}, {}); r.revoke(); return r.proxy })()" to "\"function () {...}\"",
                "new Proxy({}, { getPrototypeOf() { throw 7 } })" to "{}",
                "Object.create(null)" to "{}",
                "Object.create(Map.prototype)" to "{}",
                "Promise.resolve(1)" to "{}",
                "'text'" to "text",
                "{ q: 'a\"b\\n' }" to "{\"q\":\"a\\\"b\\n\"}",
            )
            for ((source, expected) in cases) {
                lines.clear()
                js.evaluate("console.log($source)")
                if (expected != null) assertEquals(listOf(expected), lines, source) else assertEquals(true, lines.single().endsWith("],\"ok\":1}"), lines.single())
            }
            lines.clear()
            js.evaluate("var deep = []; for (var i = 0; i < 5000; i++) deep = [deep]; console.log(deep)")
            assertEquals("[".repeat(50) + "[Array]" + "]".repeat(50), lines.single())
        }
    }

    @Test
    public fun aRecursiveFunctionCanLogANestedObject(): TestResult {
        val lines = mutableListOf<String>()
        return withEngine({ console = ConsolePrinters.of { _, text -> lines += text } }) { js ->
            js.evaluate("""
                var nested = {}; for (var i = 0; i < 40; i++) nested = { a: nested }
                function down(n) { if (n > 0) return down(n - 1); console.log(nested) }
                for (var n = 0; n < 200; n += 20) down(n)
            """)
            assertEquals(10, lines.size)
            for (line in lines) assertTrue(line.startsWith("{\"a\":{\"a\":") && line.endsWith("}}"), line)
        }
    }

    @Test
    public fun aRegularExpressionDoesNotStretchTheBudget(): TestResult = withEngine({ instructionBudget = 1_000_000 }) { js ->
        assertFailsWith<JsEngineError> { js.evaluate("var n = 0; for (;;) { n++; /a/.test('bca') }") }
        assertTrue(js.evaluate("n").asInt() < 1_000_000, "${js.evaluate("n").asInt()} rounds")
    }

    @Test
    public fun theBudgetStopsAnObjectThatNeverEndsInTheConsole(): TestResult =
        withEngine({ console = ConsolePrinters.of { _, _ -> }; instructionBudget = 200_000 }) { js ->
            assertFailsWith<JsEngineError> { js.evaluate("console.log({ get a() { for (;;); } })") }
        }
}
