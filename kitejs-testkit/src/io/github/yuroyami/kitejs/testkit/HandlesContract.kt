/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.testkit

import io.github.yuroyami.kitejs.api.obj
import io.github.yuroyami.kitejs.api.accessor
import kotlin.test.assertNotNull
import io.github.yuroyami.kitejs.api.JsArray
import io.github.yuroyami.kitejs.api.property
import io.github.yuroyami.kitejs.api.getter
import io.github.yuroyami.kitejs.api.method
import io.github.yuroyami.kitejs.api.iterator
import io.github.yuroyami.kitejs.api.asSequence
import io.github.yuroyami.kitejs.api.JsEngine
import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.JsSymbol
import io.github.yuroyami.kitejs.api.JsScript
import io.github.yuroyami.kitejs.api.JsType
import io.github.yuroyami.kitejs.api.JsValue
import io.github.yuroyami.kitejs.api.KiteJsConfig
import io.github.yuroyami.kitejs.api.function
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestResult

/**
 * Objects, arrays, functions and scripts seen from Kotlin, and who owns them: a handle works only
 * while the engine that made it is open, and cannot be handed to another engine. The cases on
 * other threads need threads, so each engine keeps those in its own JVM tests.
 */
public abstract class HandlesContract<C : KiteJsConfig>(engine: JsEngine<C>) : EngineContract<C>(engine) {

    @Test
    public fun objectsReadAndWriteThrough(): TestResult = withEngine { js ->
        val o = js.evaluate("({ a: 1, b: 'two' })").asObject()
        assertEquals(1.0, o["a"].asDouble())
        assertEquals("two", o["b"].asString())
        assertEquals(JsType.UNDEFINED, o["missing"].type)
        assertEquals(listOf("a", "b"), o.keys)
        o["c"] = 3
        assertEquals(3.0, o["c"].asDouble())
        js.global["probe"] = o
        assertEquals("a,b,c", js.evaluate("Object.keys(probe).join()").asString())
        assertTrue(o.has("c"))
        o.delete("c")
        assertFalse(o.has("c"))
        // `has` is the `in` operator, so it sees inherited names too.
        assertTrue(o.has("toString"))
    }

    @Test
    public fun keysAreTheOwnEnumerableOnes(): TestResult = withEngine { js ->
        val o = js.evaluate(
            "var o = Object.create({ inherited: 1 }); o.own = 2; o[Symbol('s')] = 3;" +
                " Object.defineProperty(o, 'hidden', { value: 4, enumerable: false }); o",
        ).asObject()
        assertEquals(listOf("own"), o.keys)
    }

    @Test
    public fun accessorsAndProxiesRunWhenReadThroughAHandle(): TestResult = withEngine { js ->
        val o = js.evaluate("var reads = 0; ({ get n() { reads++; return 9 } })").asObject()
        assertEquals(9.0, o["n"].asDouble())
        assertEquals(1.0, js.evaluate("reads").asDouble())
        val p = js.evaluate("new Proxy({}, { get: function (t, k) { return 'trap:' + String(k) } })").asObject()
        assertEquals("trap:x", p["x"].asString())
    }

    @Test
    public fun arraysBehaveLikeLists(): TestResult = withEngine { js ->
        val a = js.evaluate("[1, 2, 3]").asArray()
        assertEquals(3, a.size)
        assertEquals(2.0, a[1].asDouble())
        a[1] = 20
        assertEquals(listOf(1.0, 20.0, 3.0), a.toList())
        a.add(4)
        assertEquals(4, a.size)
        assertEquals(listOf(1.0, 20.0, 3.0, 4.0), a.toList())
        assertEquals(listOf(1.0, 20.0, 3.0, 4.0), a.values().map { it.asDouble() })
        assertEquals(JsType.UNDEFINED, a[10].type)
    }

    @Test
    public fun functionsCallConstructAndBind(): TestResult = withEngine { js ->
        val add = js.evaluate("(function (a, b) { return a + b })").asFunction()
        assertEquals(3.0, add(1, 2).asDouble())
        assertEquals(2, add.arity)

        val addFive = add.bind(null, 5)
        assertEquals(9.0, addFive(4).asDouble())
        assertEquals(1, addFive.arity)

        val greet = js.evaluate("(function () { return 'hi ' + this.name })").asFunction()
        val who = js.evaluate("({ name: 'ada' })").asObject()
        assertEquals("hi ada", greet.callOn(who).asString())
        assertEquals("hi bob", greet.bind(js.valueOf(mapOf("name" to "bob")))().asString())

        val point = js.evaluate("(function Point(x) { this.x = x })").asFunction()
        val made = point.construct(7)
        assertEquals(7.0, made["x"].asDouble())
        js.global["made"] = made
        js.global["Point"] = point
        assertTrue(js.evaluate("made instanceof Point").asBoolean())

        val klass = js.evaluate("(class Box { constructor(v) { this.v = v } get twice() { return this.v * 2 } })").asFunction()
        assertEquals(6.0, klass.construct(3)["twice"].asDouble())
        assertFailsWith<JsError> { klass() }
    }

    @Test
    public fun aFunctionCalledWithNoThisSeesWhatAScriptCallWould(): TestResult = withEngine { js ->
        val sloppy = js.evaluate("(function () { return this === globalThis })").asFunction()
        val strict = js.evaluate("(function () { 'use strict'; return this === undefined })").asFunction()
        assertTrue(sloppy().asBoolean())
        assertTrue(strict().asBoolean())
        // A primitive `this` reaches the function as `f.call(5)` hands it over in that engine.
        val kind = js.evaluate("var kind = function () { 'use strict'; return typeof this }; kind").asFunction()
        assertEquals(js.evaluate("kind.call(5)").asString(), kind.callOn(5).asString())
    }

    @Test
    public fun nullAndUndefinedReceiversStayDistinctForStrictCallsAndBinds(): TestResult = withEngine { js ->
        val strict = js.evaluate(
            "var strictReceiver = function () { 'use strict'; return this === null ? 'null' : this === undefined ? 'undefined' : 'other' }; strictReceiver",
        ).asFunction()
        assertEquals("null", strict.callOn(JsValue.nullValue).asString())
        assertEquals("undefined", strict.callOn(JsValue.undefined).asString())
        assertEquals("null", strict.bind(JsValue.nullValue)().asString())
        assertEquals("undefined", strict.bind(JsValue.undefined)().asString())
        assertEquals("undefined", strict.bind(null)().asString())
        assertEquals("null", strict.bind(JsValue.nullValue).bind(JsValue.undefined)().asString())
        assertEquals("undefined", strict.bind(JsValue.undefined).bind(JsValue.nullValue)().asString())
        val proxied = js.evaluate("new Proxy(strictReceiver, {})").asFunction()
        assertEquals("null", proxied.bind(JsValue.nullValue)().asString())
        assertEquals("undefined", proxied.bind(JsValue.undefined)().asString())
        assertEquals("null,undefined,undefined,null", js.evaluate(
            "[strictReceiver.bind(null)(), strictReceiver.bind(undefined)(), strictReceiver.bind()(), strictReceiver.bind(null).bind(undefined)()].join()",
        ).asString())
    }

    @Test
    public fun sloppyCallsAndBindsSubstituteTheGlobalForNullishReceivers(): TestResult = withEngine { js ->
        val sloppy = js.evaluate("var sloppyReceiver = function () { return this === globalThis }; sloppyReceiver").asFunction()
        for (receiver in listOf(JsValue.nullValue, JsValue.undefined)) {
            assertTrue(sloppy.callOn(receiver).asBoolean())
            assertTrue(sloppy.bind(receiver)().asBoolean())
            assertTrue(sloppy.bind(receiver).bind(js.newObject())().asBoolean())
        }
        assertEquals("true,true,true", js.evaluate("[sloppyReceiver.bind(null)(), sloppyReceiver.bind(undefined)(), sloppyReceiver.bind()()].join()").asString())
        assertTrue(js.evaluate("new Proxy(sloppyReceiver, {}).bind(undefined)()").asBoolean())
    }

    @Test
    public fun somethingThatIsNotAConstructorRefusesNew(): TestResult = withEngine { js ->
        val arrow = js.evaluate("(() => 1)").asFunction()
        val e = assertFailsWith<JsError> { arrow.construct() }
        assertEquals("TypeError", e.name)
    }

    @Test
    public fun aMethodCanBeCalledByName(): TestResult = withEngine { js ->
        val o = js.evaluate("({ n: 3, twice: function () { return this.n * 2 } })").asObject()
        assertEquals(6.0, o.call("twice").asDouble())
        assertEquals("1,2", js.evaluate("[2, 1]").asObject().call("sort").asString())
        val e = assertFailsWith<JsError> { o.call("nope") }
        assertEquals("TypeError", e.name)
    }

    @Test
    public fun aCompiledScriptRunsMoreThanOnce(): TestResult = withEngine { js ->
        val script = js.compile("count = (typeof count === 'undefined' ? 0 : count) + 1")
        script.run()
        script.run()
        assertEquals(3.0, script.run().asDouble())
    }

    @Test
    public fun aClosedScriptRefusesToRunAndClosingItAgainDoesNothing(): TestResult = withEngine { js ->
        val script = js.compile("6 * 7")
        assertEquals(42, script.use { it.run().asInt() })
        assertFailsWith<JsEngineError> { script.run() }
        assertFailsWith<JsEngineError> { script.bytecode() }
        script.close()
        assertEquals(2, js.evaluate("1 + 1").asInt())
    }

    @Test
    public fun aScriptThatIsClosedWhileItRunsFinishesTheRun(): TestResult = withEngine { js ->
        lateinit var script: JsScript
        js.global.function("closeIt") { _ -> script.close() }
        script = js.compile("closeIt(); 'done'")
        assertEquals("done", script.run().asString())
        assertFailsWith<JsEngineError> { script.run() }
    }

    @Test
    public fun closingAScriptAfterItsEngineDoesNothing(): TestResult = test {
        val script = open().use { it.compile("1") }
        script.close()
    }

    @Test
    public fun compilingReportsBadSourceWithoutRunningAnything(): TestResult = withEngine { js ->
        assertFailsWith<io.github.yuroyami.kitejs.api.JsSyntaxError> { js.compile("ran = true; (", "bad.js") }
        assertEquals("undefined", js.evaluate("typeof ran").asString())
    }

    @Test
    public fun bytecodeRunsInAnotherEngineWithoutTheSource(): TestResult = test {
        val source = "var greet = function (n) { return 'héllo ' + n; };\n" +
            "function fail() { throw new Error('in a loaded script'); }\n" +
            "count = (typeof count === 'undefined' ? 0 : count) + 1;\n" +
            "greet('wörld') + ' ' + count"
        val bytes = open().use { first -> first.compile(source, "made.js").bytecode() }
        if (bytes == null) {
            // An engine without bytecode says so instead of loading anything.
            open().use { js -> assertFailsWith<JsEngineError> { js.loadBytecode(byteArrayOf(1, 2, 3)) } }
            return@test
        }
        open().use { js ->
            val script = js.loadBytecode(bytes)
            assertEquals("héllo wörld 1", script.run().asString())
            assertEquals("héllo wörld 2", script.run().asString())
            val e = assertFailsWith<JsError> { js.evaluate("fail()") }
            assertEquals("in a loaded script", e.errorMessage)
            // The bytecode keeps the file name and lines, so a stack still points at the source.
            assertTrue(e.scriptStack.any { it.fileName == "made.js" && it.lineNumber == 2 }, e.scriptStack.toString())
            // A loaded script writes the same bytecode again.
            assertEquals(bytes.size, script.bytecode()!!.size)
        }
    }

    @Test
    public fun bytesThatAreNotBytecodeAreRefused(): TestResult = withEngine { js ->
        assertFailsWith<JsEngineError> { js.loadBytecode(ByteArray(0)) }
        val bytes = js.compile("40 + 2").bytecode() ?: return@withEngine
        assertFailsWith<JsEngineError> { js.loadBytecode(bytes.copyOf(bytes.size / 2)) }
        // A value that is not a script, here a string, is refused as well.
        assertFailsWith<JsEngineError> { js.loadBytecode(byteArrayOf(2, 0)) }
        assertEquals(42.0, js.loadBytecode(bytes).run().asDouble())
    }

    // ---- Ownership ------------------------------------------------------------------------------

    @Test
    public fun handlesFromAClosedEngineRefuseToRun(): TestResult = test {
        val first = open()
        val f = first.evaluate("(function () { return 9 })").asFunction()
        val o = first.evaluate("({ n: 1 })").asObject()
        val a = first.evaluate("[1, 2]").asArray()
        val boxed = first.evaluate("({ valueOf: function () { return 4 } })")
        val script = first.compile("1")
        val global = first.global
        first.close()

        assertFailsWith<JsEngineError> { o["n"] }
        assertFailsWith<JsEngineError> { o["n"] = 2 }
        assertFailsWith<JsEngineError> { o.has("n") }
        assertFailsWith<JsEngineError> { o.keys }
        assertFailsWith<JsEngineError> { o.toMap() }
        assertFailsWith<JsEngineError> { o.call("toString") }
        assertFailsWith<JsEngineError> { f() }
        assertFailsWith<JsEngineError> { f.arity }
        assertFailsWith<JsEngineError> { f.construct() }
        assertFailsWith<JsEngineError> { f.bind(null) }
        assertFailsWith<JsEngineError> { a.size }
        assertFailsWith<JsEngineError> { boxed.asDouble() }
        assertFailsWith<JsEngineError> { script.run() }
        assertFailsWith<JsEngineError> { global["x"] }
        assertFailsWith<JsEngineError> { o.function("late") { 0 } }

        // A second engine does not bring them back.
        open().use {
            assertFailsWith<JsEngineError> { f() }
            assertFailsWith<JsEngineError> { o["n"] = 2 }
        }
    }

    @Test
    public fun aRefusedHandleRunsNoneOfItsScript(): TestResult = test {
        val first = open()
        val o = first.evaluate("var hits = 0; ({ get n() { hits++; return 1 }, toString: function () { hits++; return 'x' } })").asObject()
        first.close()
        assertFailsWith<JsEngineError> { o["n"] }
        // toString never throws, and where the engine is gone it prints the class without calling anything.
        assertEquals("[object Object]", o.toString())
        assertEquals("[object Object]", o.value.toString())
    }

    @Test
    public fun aRevokedProxyStillPrintsWhereItsEngineIsGone(): TestResult = test {
        val first = open()
        val revoked = first.evaluate("var r = Proxy.revocable({}, {}); r.revoke(); r.proxy")
        first.close()
        assertEquals("[object Object]", revoked.toString())
    }

    @Test
    public fun scalarsOutliveTheirEngine(): TestResult = test {
        val first = open()
        val n = first.evaluate("6 * 7")
        val s = first.evaluate("'kite'")
        val b = first.evaluate("true")
        val big = first.evaluate("2n ** 70n")
        first.close()
        assertEquals(42.0, n.asDouble())
        assertEquals("kite", s.asString())
        assertEquals(true, b.asBoolean())
        assertEquals("42", n.toString())
        assertEquals("1180591620717411303424", big.asBigInt().toString())
    }

    @Test
    public fun aHandleCannotMoveToAnotherEngine(): TestResult = test {
        val first = open()
        val o = first.evaluate("({ n: 1 })").asObject()
        val s = first.evaluate("Symbol('mine')")
        first.close()
        open().use { second ->
            assertFailsWith<JsEngineError> { second.global["borrowed"] = o }
            assertFailsWith<JsEngineError> { second.global["borrowed"] = s }
            assertFailsWith<JsEngineError> { second.valueOf(listOf(o)) }
            assertFailsWith<JsEngineError> { second.newArray(o.value) }
            assertEquals("undefined", second.evaluate("typeof borrowed").asString())
        }
    }

    @Test
    public fun aClosedEngineRefusesNewValuesAndClosesOnce(): TestResult = test {
        val js = open()
        js.close()
        assertFailsWith<JsEngineError> { js.newObject() }
        assertFailsWith<JsEngineError> { js.newArray(1, 2) }
        assertFailsWith<JsEngineError> { js.valueOf(mapOf("a" to 1)) }
        assertFailsWith<JsEngineError> { js.evaluate("1") }
        assertFailsWith<JsEngineError> { js.compile("1") }
        assertFailsWith<JsEngineError> { js.runMicrotasks() }
        js.close()
        // The thread is free for the next engine.
        open().use { assertEquals(2.0, it.evaluate("1 + 1").asDouble()) }
    }

    @Test
    public fun anEngineCannotCloseWhileItRunsAScript(): TestResult = withEngine { js ->
        js.global.function("closeMe") { js.close(); null }
        assertFailsWith<JsEngineError> { js.evaluate("closeMe()") }
        assertEquals(2.0, js.evaluate("1 + 1").asDouble())
    }

    @Test
    public fun handlesWorkWhileTheirEngineIsOpen(): TestResult = withEngine { js ->
        val o = js.evaluate("({ n: 1 })").asObject()
        o["n"] = 2
        js.global["kept"] = o
        assertEquals(2.0, js.evaluate("kept.n").asDouble())
        assertTrue(o.has("n"))
        assertEquals(listOf("n"), o.keys)
        assertTrue(o.isUsableHere())
    }

    @Test
    public fun aPausingScriptAnswersWhatEvaluateAnswers(): TestResult = withPausingEngine { js ->
        assertEquals(6.0, js.evaluatePausing("var s = 0; for (var i = 1; i <= 3; i++) s += i; s").asDouble())
        // The Promise jobs it queued have run when it returns.
        js.evaluatePausing("var done = false; Promise.resolve().then(function () { done = true; })")
        assertTrue(js.evaluate("done").asBoolean())
        val error = assertFailsWith<JsError> { js.evaluatePausing("throw new TypeError('no')", "thrown.js") }
        assertEquals("TypeError", error.name)
        assertEquals(2.0, js.evaluatePausing("1 + 1").asDouble())
        val script = js.compile("s * 2", "double.js")
        assertEquals(12.0, script.runPausing().asDouble())
        assertEquals(12.0, script.run().asDouble())
    }

    @Test
    public fun aPausingScriptStopsAtItsBudget(): TestResult = withPausingEngine({ instructionBudget = 100_000 }) { js ->
        assertFailsWith<JsEngineError> { js.evaluatePausing("for (;;) {}") }
        assertEquals(2.0, js.evaluatePausing("1 + 1").asDouble())
    }

    @Test
    public fun anArrayIsReadInBlocksAsItIsOneByOne(): TestResult = withEngine { js ->
        val array = js.evaluate(
            "var a = []; for (var i = 0; i < 300; i++) a.push([i, 'n' + i, { i: i }, i % 2 === 0, null, undefined, 10n][i % 7]);" +
                "a.length = 310; Object.defineProperty(a, 5, { get: function () { return 'got' } }); a",
        ).asArray()
        val values = array.values()
        assertEquals(310, values.size)
        assertEquals((0 until 310).map { array[it].toString() }, values.map { it.toString() })
        assertEquals("got", values[5].asString())
        assertEquals(2.0, values[2].asObject()["i"].asDouble())
        js.evaluate("Object.defineProperty(a, 200, { get: function () { throw new RangeError('no') } })")
        assertEquals("RangeError", assertFailsWith<JsError> { array.values() }.name)
        assertEquals("RangeError", assertFailsWith<JsError> { array.toList() }.name)
    }

    @Test
    public fun aWriteThatIsRefusedIsSilentAndASetterThatThrowsIsNot(): TestResult = withEngine { js ->
        val o = js.evaluate("Object.freeze({ a: 1, 0: 'zero' })").asObject()
        o["a"] = 2
        o[0] = 2
        o[-1] = 2
        o["b"] = 2
        o.delete("a")
        assertEquals("""{"0":"zero","a":1}""", js.evaluate("JSON.stringify").asFunction()(o).asString())
        val throwing = js.evaluate("({ set a(v) { throw new RangeError(v) } })").asObject()
        assertEquals("5", assertFailsWith<JsError> { throwing["a"] = 5 }.errorMessage)
        val proxy = js.evaluate("new Proxy({}, { has: function (t, k) { return k === 'x' }, deleteProperty: function () { throw new TypeError('kept') } })").asObject()
        assertTrue(proxy.has("x"))
        assertFalse(proxy.has("y"))
        assertFailsWith<JsError> { proxy.delete("x") }
        val array = js.newArray(1, 2)
        array[3] = "three"
        array[-1] = "minus"
        assertEquals("1,2,,three minus", js.evaluate("(function (a) { return a.join() + ' ' + a[-1] })").asFunction()(array).asString())
        assertEquals("minus", array[-1].asString())
    }

    // ---- Symbols as keys, and iteration (#207) ---------------------------------------------------

    @Test
    public fun aSymbolIsAKey(): TestResult = withEngine { js ->
        js.evaluate("var s = Symbol('s'), o = { [s]: 1, get [Symbol.toStringTag]() { return 'Tag' }, [Symbol.iterator]() { return this } }")
        val s = js.global["s"].asSymbol()
        val o = js.global["o"].asObject()
        assertEquals(1.0, o[s].asDouble())
        assertEquals("Tag", o[js.symbols.toStringTag].asString())
        assertEquals(o, o.call(js.symbols.iterator).asObject())
        assertTrue(o.has(s))
        o[s] = "x"
        assertEquals("x", js.evaluate("o[s]").asString())
        assertTrue(o.delete(s))
        assertFalse(o.has(s))
        assertTrue(o[s].isUndefined)
        assertFailsWith<JsError> { o.call(s) }
        // An array and a function are objects too.
        assertTrue(js.newArray(1).has(js.symbols.iterator))
        assertTrue(js.evaluate("(function () {})").asObject().has(js.symbols.hasInstance))
    }

    @Test
    public fun theWellKnownSymbolsAreTheEngines(): TestResult = withEngine { js ->
        val iterator = js.evaluate("Symbol.iterator").asSymbol()
        js.evaluate("Symbol = null")
        assertEquals(iterator, js.symbols.iterator)
        with(js.symbols) {
            val all = listOf(iterator, asyncIterator, toPrimitive, toStringTag, hasInstance, species, isConcatSpreadable, unscopables,
                match, matchAll, replace, search, split)
            assertEquals(13, all.toSet().size)
            assertTrue(all.all { it.description!!.startsWith("Symbol.") })
        }
    }

    @Test
    public fun hostMembersGoUnderASymbol(): TestResult = withEngine { js ->
        val rows = js.newObject()
        js.global["rows"] = rows
        rows.method(js.symbols.iterator) { _, _ -> js.newArray("a", "b").call(js.symbols.iterator) }
        rows.getter(js.symbols.toStringTag) { "Rows" }
        rows.property(js.symbols.isConcatSpreadable, false)
        assertEquals("ab", js.evaluate("var t = ''; for (const row of rows) t += row; t").asString())
        assertEquals("[object Rows]", js.evaluate("String(rows)").asString())
        assertEquals("[Symbol.iterator]false", js.evaluate("rows[Symbol.iterator].name + rows[Symbol.isConcatSpreadable]").asString())
        js.global["plain"] = js.evaluate("Symbol()")
        rows.getter(js.global["plain"].raw as JsSymbol) { 1 }
        assertEquals("get ", js.evaluate("Object.getOwnPropertyDescriptor(rows, plain).get.name").asString())
        assertEquals("get [Symbol.toStringTag]", js.evaluate("Object.getOwnPropertyDescriptor(rows, Symbol.toStringTag).get.name").asString())
    }

    @Test
    public fun aHostAccessorIsNamedAsAScriptsIs(): TestResult = withEngine { js ->
        val o = js.global.obj("o")
        o.accessor("x", read = { 1 }, write = {})
        o.method(js.evaluate("Symbol()").asSymbol()) { _, _ -> null }
        assertEquals("get x,set x", js.evaluate("var d = Object.getOwnPropertyDescriptor(o, 'x'); d.get.name + ',' + d.set.name").asString())
        assertEquals("[]", js.evaluate("JSON.stringify(Object.getOwnPropertySymbols(o).map(s => o[s].name).filter(n => n))").asString())
        assertEquals(js.evaluate("Symbol.dispose").asSymbol(), js.symbols.dispose)
        assertEquals(js.evaluate("Symbol.asyncDispose").asSymbol(), js.symbols.asyncDispose)
    }

    @Test
    public fun deleteSaysWhetherThePropertyIsGone(): TestResult = withEngine { js ->
        val o = js.evaluate("Object.defineProperty({ a: 1, [Symbol.iterator]: 1 }, 'fixed', { value: 1 })").asObject()
        assertTrue(o.delete("a"))
        assertTrue(o.delete("never there"))
        assertFalse(o.delete("fixed"))
        assertTrue(o.delete(js.symbols.iterator))
        assertFalse(js.evaluate("Object.freeze({ [Symbol.iterator]: 1 })").asObject().delete(js.symbols.iterator))
    }

    @Test
    public fun anIterableIsReadFromKotlin(): TestResult = withEngine { js ->
        val seen = ArrayList<Any?>()
        for (entry in js.evaluate("new Map([['a', 1], ['b', 2]])").asObject()) seen += entry.toKotlin()
        assertEquals(listOf<Any?>(listOf("a", 1.0), listOf("b", 2.0)), seen)
        val iterator = js.newArray(1).iterator()
        assertEquals(1.0, iterator.nextOrNull()?.asDouble())
        assertEquals(null, iterator.nextOrNull())
        assertEquals(listOf(1.0, 2.0), js.evaluate("new Set([1, 2])").asSequence().map { it.asDouble() }.toList())
        assertEquals(listOf(0.0, 1.0, 2.0), js.evaluate("(function* () { for (let i = 0; ; i++) yield i })()").asSequence().take(3).map { it.asDouble() }.toList())
        assertEquals(listOf("a", "\uD83D\uDE00", "\uD800"), JsValue.of("a\uD83D\uDE00\uD800").asSequence().map { it.asString() }.toList())
        assertEquals("TypeError", assertFailsWith<JsError> { js.newObject().iterator() }.name)
        assertEquals("TypeError", assertFailsWith<JsError> { JsValue.of(1).asSequence() }.name)
        assertFailsWith<JsError> { js.evaluate("({ [Symbol.iterator]() { return { next() { return 1 } } } })").asSequence().toList() }
    }

    @Test
    public fun anIterationThatEndsEarlyCanBeClosed(): TestResult = withEngine { js ->
        js.evaluate("var log = ''; function* g() { try { yield 1; yield 2 } finally { log += 'closed' } }")
        js.evaluate("g()").asObject().iterator().use { for (value in it) if (value.asInt() == 1) break }
        assertEquals("closed", js.global["log"].asString())
        // One that finished, or that threw, is not closed again.
        js.evaluate("log = ''; var it = { n: 0, [Symbol.iterator]() { return this }, next() { if (this.n++) throw 'x'; return { value: 1 } }, return() { log += 'closed' } }")
        val iterator = js.global["it"].asObject().iterator()
        assertFailsWith<JsError> { iterator.use { for (value in it) value.asInt() } }
        iterator.close()
        assertFalse(iterator.hasNext())
        assertEquals("", js.global["log"].asString())
    }
}
