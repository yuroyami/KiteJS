/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.testkit

import io.github.yuroyami.kitejs.api.JsEngine
import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.JsFunction
import io.github.yuroyami.kitejs.api.JsThrow
import io.github.yuroyami.kitejs.api.JsType
import io.github.yuroyami.kitejs.api.JsValue
import io.github.yuroyami.kitejs.api.KiteJsConfig
import io.github.yuroyami.kitejs.api.PropertyFlags
import io.github.yuroyami.kitejs.api.accessor
import io.github.yuroyami.kitejs.api.bind
import io.github.yuroyami.kitejs.api.constant
import io.github.yuroyami.kitejs.api.constructor
import io.github.yuroyami.kitejs.api.convertTo
import io.github.yuroyami.kitejs.api.function
import io.github.yuroyami.kitejs.api.getter
import io.github.yuroyami.kitejs.api.method
import io.github.yuroyami.kitejs.api.newError
import io.github.yuroyami.kitejs.api.obj
import io.github.yuroyami.kitejs.api.property
import io.github.yuroyami.kitejs.api.setter
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestResult

/** What the host puts in front of a script: functions, properties, constructors, bound objects. */
public abstract class HostBindingContract<C : KiteJsConfig>(engine: JsEngine<C>) : EngineContract<C>(engine) {

    @Test
    public fun aHostFunctionIsCallableFromScript(): TestResult = withEngine { js ->
        val shout = js.global.function("shout") { args -> args.first().asString().uppercase() }
        assertEquals("HI", js.evaluate("shout('hi')").asString())
        assertEquals("function", js.evaluate("typeof shout").asString())
        assertEquals("shout", js.evaluate("shout.name").asString())
        // Host functions are not enumerable, as built-ins are not.
        assertEquals("false", js.evaluate("Object.keys(globalThis).indexOf('shout') >= 0").asString())
        // And it can be called from Kotlin too.
        assertEquals("YO", shout("yo").asString())
    }

    @Test
    public fun aHostFunctionGetsTheArgumentsAsTheyCame(): TestResult = withEngine { js ->
        var seen: List<JsValue> = emptyList()
        js.global.function("probe", 3) { args -> seen = args; args.size }
        assertEquals(3.0, js.evaluate("probe.length").asDouble())
        assertEquals(4.0, js.evaluate("probe(1, 'two', null, undefined)").asDouble())
        assertEquals(listOf(JsType.NUMBER, JsType.STRING, JsType.NULL, JsType.UNDEFINED), seen.map { it.type })
        assertEquals(0.0, js.evaluate("probe()").asDouble())
    }

    @Test
    public fun whatAHostFunctionAnswersIsConverted(): TestResult = withEngine { js ->
        js.global.function("answer") { args ->
            when (args.first().asString()) {
                "unit" -> Unit
                "null" -> null
                "list" -> listOf(1, "a")
                "map" -> mapOf("k" to listOf(true))
                "long" -> Long.MAX_VALUE
                "same" -> args[1]
                else -> args.first().asString().length
            }
        }
        assertEquals("undefined", js.evaluate("typeof answer('unit')").asString())
        assertEquals("undefined", js.evaluate("typeof answer('null')").asString())
        assertEquals("1,a", js.evaluate("answer('list').join()").asString())
        assertEquals(true, js.evaluate("answer('map').k[0]").asBoolean())
        assertEquals("bigint", js.evaluate("typeof answer('long')").asString())
        assertEquals(true, js.evaluate("var o = {}; answer('same', o) === o").asBoolean())
        assertEquals(5.0, js.evaluate("answer('fives')").asDouble())
    }

    @Test
    public fun typedHostFunctionsConvertBothWays(): TestResult = withEngine { js ->
        js.global.function<Double, Double, Double>("hypot") { a, b -> sqrt(a * a + b * b) }
        js.global.function<String, Int>("len") { s -> s.length }
        js.global.function<List<Any?>, Double>("total") { xs -> xs.sumOf { it as Double } }
        js.global.function<Int, Int, Int, Int>("sum3") { a, b, c -> a + b + c }
        assertEquals(5.0, js.evaluate("hypot(3, 4)").asDouble())
        assertEquals(3.0, js.evaluate("len('abc')").asDouble())
        assertEquals(6.0, js.evaluate("total([1, 2, 3])").asDouble())
        assertEquals(6.0, js.evaluate("sum3(1, 2, 3)").asDouble())
    }

    @Test
    public fun aHostMethodSeesTheThisItWasCalledOn(): TestResult = withEngine { js ->
        js.global.method("describe") { self, _ -> "n=" + self.asObject()["n"].asString() }
        assertEquals("n=4", js.evaluate("var o = { n: 4, d: describe }; o.d()").asString())
        assertEquals("n=5", js.evaluate("describe.call({ n: 5 })").asString())
    }

    @Test
    public fun propertiesGettersAndSettersWork(): TestResult = withEngine { js ->
        var stored = "start"
        var written: JsValue = JsValue.undefined
        js.global.obj("document") {
            property("title", "Untitled")
            getter("readyState") { "complete" }
            setter("sink") { v -> written = v }
            accessor("body", read = { stored }, write = { v -> stored = v.asString() })
            function("getElementById") { args -> mapOf("id" to args.first().asString()) }
        }
        assertEquals("Untitled", js.evaluate("document.title").asString())
        assertEquals("complete", js.evaluate("document.readyState").asString())
        assertEquals("start", js.evaluate("document.body").asString())
        js.evaluate("document.body = 'changed'")
        assertEquals("changed", stored)
        js.evaluate("document.sink = 42")
        assertEquals(42.0, written.asDouble())
        assertEquals("undefined", js.evaluate("typeof document.sink").asString())
        assertEquals("x1", js.evaluate("document.getElementById('x1').id").asString())
    }

    @Test
    public fun propertyFlagsAreTheDescriptor(): TestResult = withEngine { js ->
        val o = js.newObject()
        o.property("hidden", 1, PropertyFlags(writable = false, enumerable = false, configurable = false))
        js.global["o"] = o
        assertEquals(
            "false,false,false",
            js.evaluate("var d = Object.getOwnPropertyDescriptor(o, 'hidden'); [d.writable, d.enumerable, d.configurable].join()").asString(),
        )
        assertEquals("", js.evaluate("Object.keys(o).join()").asString())
    }

    @Test
    public fun aConstantCannotBeWrittenOver(): TestResult = withEngine { js ->
        js.global.constant("VERSION", "1.0")
        js.evaluate("VERSION = 'nope'")
        assertEquals("1.0", js.evaluate("VERSION").asString())
        assertFailsWith<JsError> { js.evaluate("'use strict'; VERSION = 'nope'") }
    }

    @Test
    public fun aHostConstructorWorksWithNew(): TestResult = withEngine { js ->
        js.global.constructor("Point", 2) { obj, args ->
            obj["x"] = args.getOrElse(0) { JsValue.undefined }.asDouble()
            obj["y"] = args.getOrElse(1) { JsValue.undefined }.asDouble()
        }
        assertEquals(7.0, js.evaluate("new Point(3, 4).x + new Point(0, 0).x + 4").asDouble())
        assertEquals(4.0, js.evaluate("new Point(3, 4).y").asDouble())
        assertEquals("function", js.evaluate("typeof Point").asString())
    }

    @Test
    public fun aKotlinObjectBindsByItsMembers(): TestResult = withEngine { js ->
        val counter = Counter()
        js.global.bind("counter", counter) {
            property("value", Counter::value)
            property("label", Counter::label)
            method("bump") { by -> value += (by.firstOrNull() ?: JsValue.undefined).asInt(); value }
        }
        assertEquals(0.0, js.evaluate("counter.value").asDouble())
        assertEquals(5.0, js.evaluate("counter.bump(5)").asDouble())
        assertEquals(5, counter.value)
        assertEquals(5.0, js.evaluate("counter.value").asDouble())
        js.evaluate("counter.label = 'renamed'")
        assertEquals("renamed", counter.label)
    }

    // ---- Exceptions from the host ---------------------------------------------------------------

    @Test
    public fun aHostExceptionIsNotCatchableByScript(): TestResult = withEngine { js ->
        js.global.function("fail") { throw IllegalStateException("host broke") }
        val e = assertFailsWith<JsEngineError> { js.evaluate("try { fail() } catch (e) { 'caught' }") }
        assertTrue(e.cause is IllegalStateException, "${e.cause}")
        // The engine carries on.
        assertEquals(2.0, js.evaluate("1 + 1").asDouble())
    }

    @Test
    public fun aHostFunctionThrowsAnErrorTheScriptCanCatch(): TestResult = withEngine { js ->
        js.global.function("fail") { throw JsThrow(js.newError("TypeError", "bad").value) }
        assertTrue(js.evaluate("try { fail(); false } catch (e) { e instanceof TypeError && e.message === 'bad' }").asBoolean())
        assertEquals(2, js.evaluate("1 + 1").asInt())
    }

    @Test
    public fun aJsThrowThatNoTryCatchesComesOutAsAJsError(): TestResult = withEngine { js ->
        js.global.function("fail") { throw JsThrow(js.newError("RangeError", "far").value) }
        val e = assertFailsWith<JsError> { js.evaluate("fail()") }
        assertEquals("RangeError", e.name)
        assertEquals("far", e.errorMessage)
    }

    @Test
    public fun aHostThrowsAnyValueAndAnErrorOfAConstructorTheScriptDefined(): TestResult = withEngine { js ->
        js.evaluate("function NotFound(message) { this.name = 'NotFoundError'; this.message = message }")
        js.global.function("missing") { throw JsThrow(js.newError("NotFound", "gone").value) }
        js.global.function("seven") { throw JsThrow(JsValue.of(7)) }
        assertEquals("NotFoundError: gone", js.evaluate("try { missing() } catch (e) { e instanceof NotFound && e.name + ': ' + e.message }").asString())
        assertEquals(7, js.evaluate("try { seven() } catch (e) { e }").asInt())
    }

    @Test
    public fun aGetterAndAConstructorThrowWhatTheScriptCanCatch(): TestResult = withEngine { js ->
        js.global.getter("broken") { throw JsThrow(js.newError("TypeError", "no read").value) }
        js.global.constructor("Picky") { _, _ -> throw JsThrow(js.newError("RangeError", "no build").value) }
        assertEquals("no read", js.evaluate("try { broken } catch (e) { e.message }").asString())
        assertEquals("no build", js.evaluate("try { new Picky() } catch (e) { e.message }").asString())
    }

    @Test
    public fun anErrorIsTheSameObjectOnBothSidesOfAHostFunction(): TestResult = withEngine { js ->
        js.global.function("mark") { args ->
            try {
                args[0].asFunction()()
            } catch (e: JsError) {
                e.value.asObjectOrNull()?.set("host", "seen")
                throw e
            }
        }
        for (failure in listOf("null.x", "nope", "new Array(-1)", "JSON.parse('{')", "throw new TypeError()")) {
            assertEquals("seen", js.evaluate("try { mark(() => { $failure }) } catch (e) { e.host }").asString(), failure)
        }
        assertEquals("symbol", js.evaluate("try { mark(() => { throw Symbol('q') }) } catch (e) { typeof e }").asString())
        js.global.function("typed") { n: Int -> n }
        assertFalse("prelude" in js.evaluate("try { typed('x') } catch (e) { e.stack }").asString())
    }

    @Test
    public fun aVarOfATypeWithNoConversionStaysReadOnly(): TestResult = withEngine({ convert { if (it is Money) it.cents else null } }) { js ->
        val wallet = Wallet()
        js.global.bind("wallet", wallet) { property("money", Wallet::money) }
        assertEquals(5, js.evaluate("wallet.money = 7; wallet.money").asInt())
    }

    private class Money(val cents: Int)

    private class Wallet {
        var money: Money = Money(5)
    }

    @Test
    public fun aMethodSeesThePrimitiveItIsCalledOn(): TestResult = withEngine { js ->
        js.global.method("who") { self, _ -> self.type.name }
        for ((source, type) in listOf(
            "who.call(1)" to "NUMBER", "'use strict'; who.call('s')" to "STRING", "who.call(true)" to "BOOLEAN", "who.call(1n)" to "BIGINT",
            "who.call(Symbol())" to "SYMBOL", "who.bind(1)()" to "NUMBER", "who.apply('s', [])" to "STRING", "Reflect.apply(who, 1, [])" to "NUMBER",
            "who.call(null)" to "NULL", "who.call(new Number(1))" to "OBJECT", "who.call({})" to "OBJECT", "who()" to "UNDEFINED",
        )) assertEquals(type, js.evaluate(source).asString(), source)
        js.global["String"].asObject()["prototype"].asObject().method("shout") { self, _ -> self.toKotlin().toString().uppercase() }
        assertEquals("AB", js.evaluate("'ab'.shout()").asString())
    }

    @Test
    public fun anObjectThatCannotTakeABindingSaysSo(): TestResult = withEngine { js ->
        fun refused(what: String, bind: () -> Unit) = assertEquals("TypeError", assertFailsWith<JsError>(what) { bind() }.name, what)
        val frozen = js.evaluate("globalThis.f = Object.freeze({ x: 1 }); f").asObject()
        refused("frozen, new") { frozen.property("y", 2) }
        refused("frozen, old") { frozen.property("x", 2) }
        refused("frozen, function") { frozen.function("m") { 1 } }
        refused("frozen, accessor") { frozen.accessor("z", read = { 1 }, write = {}) }
        assertEquals("{\"x\":1} true", js.evaluate("JSON.stringify(f) + ' ' + Object.isFrozen(f)").asString())
        js.global.constant("P", 1)
        refused("constant") { js.global.constant("P", 2) }
        assertEquals(1, js.evaluate("P").asInt())
        val fixed = js.evaluate("Object.defineProperty({}, 'k', { get() { return 1 } })").asObject()
        refused("accessor") { fixed.property("k", 9) }
        assertEquals(1, fixed["k"].asInt())
        // A global that a script declared keeps its flags and takes a value.
        js.evaluate("var declared = 1")
        js.global.property("declared", 5)
        assertEquals("5 false", js.evaluate("declared + ' ' + (delete globalThis.declared)").asString())
    }

    @Test
    public fun aConstructorNeedsNewAndIsNativeCode(): TestResult = withEngine { js ->
        js.global.constructor("C", 1) { self, args -> self["v"] = args.firstOrNull(); self["has"] = self.has("inherited") }
        assertEquals("TypeError", js.evaluate("try { C(5) } catch (e) { e.name }").asString())
        assertEquals(5, js.evaluate("new C(5).v").asInt())
        assertEquals("C 1 true true", js.evaluate("[C.name, C.length, new C instanceof C, /\\[native code\\]/.test(String(C))].join(' ')").asString())
        assertEquals("true true", js.evaluate("C.prototype.inherited = 1; class D extends C {} var d = new D(1); (d instanceof D) + ' ' + d.has").asString())
    }

    @Test
    public fun aJsErrorFromTheHostIsAScriptError(): TestResult = withEngine { js ->
        val thrown = JsError(JsValue.of("why"), "HostError", "said no", emptyList(), null)
        js.global.function("refuse") { throw thrown }
        assertEquals("caught why", js.evaluate("try { refuse() } catch (e) { 'caught ' + e }").asString())
        assertEquals("why", assertFailsWith<JsError> { js.evaluate("refuse()") }.value.asString())
        // Any other exception is not one.
        js.global.function("broken") { throw JsEngineError("no") }
        assertEquals("no", assertFailsWith<JsEngineError> { js.evaluate("try { broken() } catch (e) { 'caught' }") }.message)
    }

    @Test
    public fun whatACallbackThrowsGoesOnInTheScript(): TestResult = withEngine { js ->
        js.global.function("each") { args -> args[0].asFunction()() }
        assertEquals(true, js.evaluate("var mine = new TypeError('in'); try { each(function () { throw mine }) } catch (e) { e === mine }").asBoolean())
        assertEquals("undefined", js.evaluate("try { each(function () { throw undefined }) } catch (e) { 'undefined' === typeof e ? typeof e : 'other' }").asString())
        assertEquals("ran", js.evaluate("var log = ''; try { try { each(() => null.x) } finally { log = 'ran' } } catch (e) {} log").asString())
        assertEquals("in", assertFailsWith<JsError> { js.evaluate("each(function () { throw mine })") }.errorMessage)
        // One the API made for a wrong reader is a real error in the script.
        assertEquals("TypeError true", js.evaluate("try { each(5) } catch (e) { e.name + ' ' + (e instanceof TypeError) }").asString())
    }

    @Test
    public fun aScriptCatchesAWrongArgument(): TestResult = withEngine { js ->
        js.global.function<Map<String, Any?>, Unit>("save") { }
        js.global.function<Double, Double>("twice") { it * 2 }
        assertEquals("TypeError", js.evaluate("try { save(5) } catch (e) { e instanceof TypeError && e.name }").asString())
        assertEquals("mine", js.evaluate("try { twice({ valueOf() { throw new RangeError('mine') } }) } catch (e) { e.message }").asString())
        assertEquals("TypeError", assertFailsWith<JsError> { js.evaluate("save(5)") }.name)
    }

    @Test
    public fun aNullableParameterIsNullForAMissingArgument(): TestResult = withEngine { js ->
        js.global.function<String?, String>("greet") { "hello ${it ?: "stranger"}" }
        js.global.function<Int?, String>("int") { "$it" }
        js.global.function<Boolean?, String>("flag") { "$it" }
        js.global.function<Map<String, Any?>?, List<Any?>?, JsFunction?, String>("three") { a, b, c -> "$a $b $c" }
        js.global.function<String, String>("text") { it }
        for (call in listOf("greet()", "greet(null)", "greet(undefined)")) assertEquals("hello stranger", js.evaluate(call).asString(), call)
        assertEquals("null null 0 false", js.evaluate("[int(), int(null), int(0), flag(false)].join(' ')").asString())
        assertEquals("null null null", js.evaluate("three(null)").asString())
        assertEquals("undefined", js.evaluate("text()").asString())
    }

    @Test
    public fun aParameterTypeConvertsOrIsRefusedWhenItIsBound(): TestResult = withEngine { js ->
        js.global.function<Short, Byte, Char, String>("small") { a, b, c -> "$a $b $c" }
        js.global.function<Set<String>, IntArray, ByteArray, String>("many") { a, b, c -> "$a ${b.toList()} ${c.toList()}" }
        js.global.function<List<Int>, Map<String, List<Long?>>, Int>("typed") { a, b -> a.sum() + b.getValue("k").sumOf { it?.toInt() ?: 100 } }
        js.global.function<Map<Int, String>, Any, List<*>, String>("rest") { a, b, c -> "$a $b $c" }
        assertEquals("300 -7 é", js.evaluate("small(300, -7, 'é')").asString())
        assertEquals("[a, b] [1, 2] [1, -1]", js.evaluate("many(['a', 'b', 'a'], [1, 2], new Uint8Array([1, 255]))").asString())
        assertEquals("[] [] [3]", js.evaluate("many([], [], [3])").asString())
        assertEquals(106, js.evaluate("typed([1, 2], { k: [3, null] })").asInt())
        assertEquals("{1=a} true [x]", js.evaluate("rest({ 1: 'a' }, true, ['x'])").asString())
        for (call in listOf("small(1, 200, 'a')", "small(1, 2, 'ab')", "many(['a'], [1.5], [])", "typed(['x'], {})", "rest({}, null, [])", "typed(1, 2)")) {
            assertFailsWith<JsError>(call) { js.evaluate(call) }
        }
        val refused = assertFailsWith<JsEngineError> { js.global.function<Array<String>, Unit>("array") { } }
        assertContains(refused.message ?: "", "Array")
        assertFailsWith<JsEngineError> { js.global.function<List<PropertyFlags>, Unit>("flags") { } }
        assertTrue(!js.global.has("array"))
    }

    @Test
    public fun anIntParameterRefusesWhatDoesNotFit(): TestResult = withEngine { js ->
        js.global.function<Int, Int>("charge") { it }
        assertEquals(-2147483648, js.evaluate("charge(-2147483648)").asInt())
        assertEquals(5, js.evaluate("charge('5')").asInt())
        for (value in listOf("4294967297", "3e9", "2.9", "NaN", "", "'12abc'", "{}", "Infinity")) {
            assertEquals("RangeError", js.evaluate("try { charge($value) } catch (e) { e.name }").asString(), value)
        }
        assertFailsWith<JsError> { JsValue.of(2.5).convertTo<Int>() }
        // The reader that names ToInt32 still wraps.
        assertEquals(1, JsValue.of(4294967297L).asInt())
    }

    @Test
    public fun aScriptWritesATypedVar(): TestResult = withEngine { js ->
        val target = Bound()
        js.global.bind("o", target) {
            property("user", Bound::user)
            property("n", Bound::n)
            property("tags", Bound::tags)
            property("made", Bound::made)
        }
        js.evaluate("o.user = 'bob'; o.n = 7; o.tags = ['a', 'b']; o.made = 5")
        assertEquals("bob 7 [a, b] 1", "${target.user} ${target.n} ${target.tags} ${target.made}")
        js.evaluate("o.tags = null")
        assertEquals(null, target.tags)
        assertEquals("RangeError 7", js.evaluate("try { o.n = 1.5 } catch (e) { e.name + ' ' + o.n }").asString())
    }

    private class Bound {
        var user: String = "ada"
        var n: Int = 1
        var tags: List<String>? = emptyList()
        val made: Int = 1
    }

    @Test
    public fun aScriptErrorInsideAHostCallbackReachesTheHost(): TestResult = withEngine { js ->
        var seen: JsError? = null
        js.global.function("callBack") { args ->
            try {
                args.first().asFunction()()
            } catch (e: JsError) {
                seen = e
                "recovered"
            }
        }
        assertEquals("recovered", js.evaluate("callBack(function () { throw new RangeError('inner') })").asString())
        assertEquals("RangeError", seen?.name)
        assertEquals("inner", seen?.errorMessage)
    }

    @Test
    public fun aHostCallbackCanCallBackIntoTheEngine(): TestResult = withEngine { js ->
        js.global.function("twice") { args -> args.first().asFunction()(21).asDouble() * 2 }
        js.global.function("evalInside") { args -> js.evaluate(args.first().asString()) }
        assertEquals(84.0, js.evaluate("twice(function (x) { return x * 2 })").asDouble())
        assertEquals(3.0, js.evaluate("evalInside('1 + 2')").asDouble())
    }

    @Test
    public fun whatAScriptPutsOnObjectPrototypeBreaksNoBinding(): TestResult = withEngine { js ->
        js.evaluate("for (var k of ['get', 'set', 'value', 'writable', 'enumerable', 'configurable', 'apply', 'has']) Object.prototype[k] = 1")
        js.global.function("f") { 1 }
        js.global.getter("g") { 2 }
        js.global.property("p", 3)
        js.global.constructor("C") { self, _ -> self["x"] = 4 }
        assertEquals("1 2 3 4", js.evaluate("[f(), g, p, new C().x].join(' ')").asString())
        assertEquals("1,234", js.evaluate("(1234).toLocaleString()").asString())
    }

    @Test
    public fun aBindingTakesTheNameOfAVar(): TestResult = withEngine { js ->
        js.evaluate("var h; function k() {}")
        js.global.function("h") { 5 }
        js.global.function("k") { 6 }
        assertEquals(11, js.evaluate("h() + k()").asInt())
    }

    private class Counter {
        var value: Int = 0
        var label: Any? = "counter"
    }
}
