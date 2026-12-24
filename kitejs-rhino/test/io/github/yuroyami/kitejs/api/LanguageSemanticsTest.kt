/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Runtime semantics of statements, assignments, literals and generators, one case per answer. */
class LanguageSemanticsTest {

    /** #230 */
    @Test
    fun aFinallyBlockCanEndAGenerator() = assertAnswers(
        "function* g() { try { yield 1 } finally { return 5 } } var i = g(); i.next(); JSON.stringify([i.return(9), i.next()])" to
            """[{"value":5,"done":true},{"done":true}]""",
        "function* h() { for (;;) { try { yield 1 } finally { break } } return 6 } var j = h(); j.next(); JSON.stringify([j.return(9), j.next()])" to
            """[{"value":6,"done":true},{"done":true}]""",
        "function* h() { for (;;) { try { yield 1 } finally { break } } } var j = h(); j.next(); JSON.stringify([j.return(9), j.next()])" to
            """[{"done":true},{"done":true}]""",
        "function* h() { for (;;) { try { yield 1 } finally { break } } yield 7 } var j = h(); j.next(); JSON.stringify([j.return(9), j.next()])" to
            """[{"value":7,"done":false},{"done":true}]""",
    )

    /** #231 */
    @Test
    fun yieldStarFollowsTheProtocol() = assertAnswers(
        """var log = [], n = 0;
           var it = { [Symbol.iterator]() { return this }, get next() { log.push('get'); return (...a) => { log.push(a.length); return { value: 1, done: ++n > 3 } } } };
           function* g() { yield* it } [...g()]; log.join()""" to "get,1,1,1,1",
        """var it = { [Symbol.iterator]() { return this }, next() { return { done: false } }, return(...a) { return a.length ? null : {} } };
           function* g() { yield* it } var i = g(); i.next(); try { i.return() } catch (e) { e.name }""" to "TypeError",
        """var log = [], it = { [Symbol.iterator]() { return this }, next() { return { done: false } }, throw(e) { log.push(e); return { done: true, value: 4 } }, return() { log.push('return'); return {} } };
           function* g() { return yield* it } var i = g(); i.next(); log.push(i.throw('x').value); log.join()""" to "x,4",
        """var i, it = { [Symbol.iterator]() { return this }, next() { return i.next() } };
           function* g() { yield* it } i = g(); try { i.next() } catch (e) { e.name }""" to "TypeError",
        """var log = [], it = { [Symbol.iterator]() { return this }, next() { return { done: false } }, return(...a) { log.push('return' + a.length); return {} } };
           function* g() { try { yield* it } catch (e) { log.push(e.name) } } var i = g(); i.next(); i.throw(1); log.join()""" to "return0,TypeError",
        """var it = { [Symbol.iterator]() { return this }, next() { return { done: false } }, return(v) { return { done: true, value: v + 1 } } };
           function* g() { try { yield* it } finally { yield 'f' } } var i = g(); i.next(); [i.return(3).value, i.next().value].join()""" to "f,4",
        """function* a() { yield 1; return 2 } function* g() { yield* yield* (function* () { yield 0; return a() })() } [...g()].join()""" to "0,1",
        "function* g() { yield* { [Symbol.iterator]() { return 1 } } } try { g().next() } catch (e) { e.name }" to "TypeError",
        "function* g() { try { yield* { [Symbol.iterator]() { return {} } } } catch (e) { yield e.name } } g().next().value" to "TypeError",
        "function* g() { yield* 'abc' } [...g()].join()" to "a,b,c",
    )

    /** #232 */
    @Test
    fun aLogicalAssignmentThatShortCircuitsDoesNotWrite() = assertAnswers(
        "var w = 0, o = { get a() { return 1 }, set a(v) { w++ } }; [o.a ||= 2, o.a ??= 2, o['a'] ||= 2, w].join()" to "1,1,1,0",
        "'use strict'; var f = Object.freeze({ a: 1, b: 0 }); [f.a ??= 2, f.b &&= 3, f['a'] ||= 4].join()" to "1,0,1",
        "class A { get #y() { return 1 } t() { return this.#y ||= 3 } } new A().t()" to "1",
        "class A { #y = 0; t() { return [this.#y ||= 3, this.#y &&= 4, this.#y ??= 5, this.#y].join() } } new A().t()" to "3,4,4,4",
        "new Proxy({ a: 1 }, { set() { throw 'no' } }).a ||= 2" to "1",
        "var o = {}; [o.a ??= 1, o.a &&= 2, o['b'] ||= 3, o.a, o.b].join()" to "1,2,3,2,3",
        "class A { get n() { return this._n } set n(v) { this._n = v } } class B extends A { t() { return [super.n ??= 1, super['n'] &&= 2, super.n ||= 3, super.n += 4].join() } } new B().t()" to "1,2,2,6",
        "var o = { a: 1 }, n = 0; function f() { n++; return o } f().a ||= n++; n" to "1",
        "var n = 0, k = { toString() { n++; return 'x' } }, o = { x: 1 }; o[k] += 1; o[k] ??= 1; o[k]++; [o.x, n].join()" to "3,3",
        "var k = { toString() { throw 'key' } }; try { null[k] += 1 } catch (e) { e.name }" to "TypeError",
        "var s = Symbol(), o = { [s]: 1 }; o[s] += 1; o[Object(s)] += 1; o[s]" to "3",
    )

    /** #233 */
    @Test
    fun incrementOfASuperProperty() = assertAnswers(
        """class A { get n() { return this._n || 0 } set n(v) { this._n = v } }
           class B extends A { f() { var k = 'n'; return [super[k]++, ++super[k], this._n] } }
           var b = new B(); b.f().join() + Object.keys(b)""" to "0,2,2_n",
        "class C { get n() { return '5' } set n(v) { this.w = v } } class D extends C { f() { return [super.n++, this.w].join() } } new D().f()" to "5,6",
        "class E { get n() { return 5n } set n(v) { this.w = v } } class F extends E { f() { return [super.n--, this.w].join() } } new F().f()" to "5,4",
        "var n = 0; class A {} class B extends A { f() { super[{ toString() { n++; return 'z' } }]++; return n + ',' + this.z } } new B().f()" to "1,NaN",
    )

    /** #234 */
    @Test
    fun aLoopInitialiserSeesTheLoopVariables() = assertAnswers(
        "var r = []; for (let i = 0, get = () => i; i < 3; i++) r.push(get()); r.join()" to "0,0,0",
        "(function () { var r = []; for (let i = 0, get = () => i; i < 3; i++) r.push(get()); return r.join() })()" to "0,0,0",
        "(function () { var n = 0; for (let i = 0, inc = () => i++; n < 3; inc()) n += i + 1; return n })()" to "3",
        "var f = []; for (let i = 0; i < 3; i++) f.push(() => i); f.map(g => g()).join()" to "0,1,2",
        "(function () { var f = []; for (let i = 0, j = 5; i < 3; i++, j++) f.push(() => i + j); return f.map(g => g()).join() })()" to "5,7,9",
        "(function () { var f = []; for (let [i] = [0]; i < 3; i++) f.push(() => i); return f.map(g => g()).join() })()" to "0,1,2",
        "var i = 'outer'; try { for (let i = i; ;) break } catch (e) { e.name }" to "ReferenceError",
        "for (let [a, b] = [1, 2]; ;) { a + b; break }" to "3",
        "(function () { for (let { a, b = () => a } = { a: 1 }; ;) { a = 2; return b() } })()" to "1",
        "for (let i = 0; i < 2; i++) { let i = 7; i }" to "7",
        "(function () { var s = 0; for (let i = 0; i < 4; i++) { if (i == 1) continue; s += i } return s })()" to "5",
        "(function* () { for (let i = 0, g = () => i; i < 3; i++) yield g() + i })().next().value" to "0",
    )

    /** #238 */
    @Test
    fun onlyAPlainProtoKeySetsThePrototype() = assertAnswers(
        "var c = { ...JSON.parse('{\"__proto__\": {\"admin\": true}}') }; [c.admin, Object.keys(c)].join()" to ",__proto__",
        "var p = { admin: true }, o = { ['__proto__']: p }; [o.admin, Object.keys(o)].join()" to ",__proto__",
        "(function () { var __proto__ = { admin: true }; var o = { __proto__ }; return [o.admin, Object.keys(o)].join() })()" to ",__proto__",
        "var o = { __proto__: { a: 1 } }; [o.a, Object.keys(o).length].join()" to "1,0",
        "var o = { '__proto__': { a: 1 }, ...{ b: 2 } }; [o.a, Object.keys(o)].join()" to "1,b",
        "Object.getPrototypeOf({ __proto__: null })" to "null",
        "Object.getPrototypeOf({ __proto__: 5 }) === Object.prototype" to "true",
        "typeof Object.getPrototypeOf({ __proto__: function () {} })" to "function",
        "var o = { __proto__() {} }; Object.keys(o).join()" to "__proto__",
        "var o = { get __proto__() { return 1 } }; Object.keys(o).join() + o.__proto__" to "__proto__1",
        "({ __proto__: null, '__proto__': null })" to "throws SyntaxError",
        "({ __proto__: null, ['__proto__']: 1, __proto__() {} }) ? 1 : 0" to "1",
        "var a, b; ({ __proto__: a, __proto__: b } = {}); a === b" to "true",
        "(({ __proto__: a, __proto__: b }) => a === b)({})" to "true",
    )

    /** #239 */
    @Test
    fun theLastEntryOfALiteralWins() = assertAnswers(
        "({ get x() { return 1 }, x: 2 }).x" to "2",
        "var hit = 0; ({ set x(v) { hit++ }, x: 2 }); hit" to "0",
        "'use strict'; ({ get x() { return 1 }, x: 2 }).x" to "2",
        "var o = { get x() { return 1 }, y: 1, x: 2 }; Object.keys(o).join()" to "x,y",
        "var o = { x: 1, get x() { return 3 } }; o.x" to "3",
        "var o = { get x() { return 1 }, x: 2, set x(v) {} }; String(o.x)" to "undefined",
        "var o = { get x() { return 1 }, ...{ x: 4 } }; o.x" to "4",
        "var o = { get 1() { return 1 }, 1: 2, get ['a']() { return 1 }, a: 5 }; o[1] + o.a" to "7",
    )

    /** #240 */
    @Test
    fun aGeneratorMethodHasAPrototype() = assertAnswers(
        """var P = Object.getPrototypeOf(function* () {}).prototype;
           class C { *h() {} static *s() {} }
           [({ *g() {} }).g.hasOwnProperty('prototype'), Object.getPrototypeOf({ *g() {} }.g.prototype) === P, Object.getPrototypeOf(C.s.prototype) === P,
            Object.getPrototypeOf(new C().h.prototype) === P].join()""" to "true,true,true,true",
        "({ async *g() {} }).g.hasOwnProperty('prototype')" to "true",
        "({ g() {} }).g.hasOwnProperty('prototype') || ({ async g() {} }).g.hasOwnProperty('prototype')" to "false",
        "try { new ({ *g() {} }).g } catch (e) { e.name }" to "TypeError",
        "var o = { *g() { yield 1 } }; o.g() instanceof o.g" to "true",
    )

    /** #241 */
    @Test
    fun evalWithASpreadIsDirect() = assertAnswers(
        "var v = 'global'; (function () { var v = 'local'; return eval(...['v']) })()" to "local",
        "var v = 'global'; (function () { var v = 'local'; return eval(...[], 'v', ...[1]) })()" to "local",
        "var v = 'global'; (function () { var v = 'local'; return (0, eval)(...['v']) })()" to "global",
    )

    /** #243 */
    @Test
    fun aStatementWithoutAValueGivesUndefined() = assertAnswers(
        "1; if (false) {}" to "undefined",
        "1; for (;;) { break }" to "undefined",
        "1; switch (1) { case 1: }" to "undefined",
        "4; try { } catch (e) { }" to "undefined",
        "1; with ({}) {}" to "undefined",
        "1; if (true) { 2 }" to "2",
        "1; if (false) 2; else 3" to "3",
        "1; { }" to "1",
        "1; var x = 2" to "1",
        "1; function f() {}" to "1",
        "1; ;" to "1",
        "1; l: { 2 }" to "2",
        "1; do { 2; if (true) { break } 3 } while (0)" to "undefined",
        "1; do { 2; break } while (0)" to "2",
        "1; do { 2; continue } while (0)" to "2",
        "1; while (false) ;" to "undefined",
        "1; for (var i = 0; i < 3; i++) i" to "2",
        "1; for (var i = 0; i < 3; i++) { if (i == 0) 5 }" to "undefined",
        "1; for (var i of []) i" to "undefined",
        "1; for (var i in { a: 1 }) i" to "a",
        "1; try { 39 } finally { 42 }" to "39",
        "1; do { try { 39 } finally { 42; break } } while (0)" to "42",
        "1; do { try { 39 } finally { break } } while (0)" to "undefined",
        "1; do { 5; try { 6; break } finally { 7 } } while (0)" to "6",
        "1; try { 5; throw 1 } catch (e) { }" to "undefined",
        "1; try { 5; throw 1 } catch ({ a }) { }" to "undefined",
        "1; try { throw 1 } catch (e) { 8 } finally { 9 }" to "8",
        "1; switch (2) { case 1: 3; case 2: 4; break; default: 5 }" to "4",
        "1; switch (2) { default: 5; case 1: }" to "5",
        "var o = 1; l: for (;;) { 3; for (;;) { break l } }" to "undefined",
        "1; l: do { 2; { 3; continue l } } while (0)" to "3",
        "if (1) { 7 } var a = 2; function g() { 8 }" to "7",
        "5; if (0) {} 6" to "6",
        "for (let i = 0; i < 2; i++) { try { i } finally { if (i) { 9 } } }" to "1",
        "1; class A {}" to "1",
        "1; let z = 3" to "1",
        "1; for (let k = 0; k < 1; k++) { }" to "undefined",
        "1; try { 2; l: try { 3 } finally { 4 } } finally { 5 }" to "3",
        "eval('1; if (false) {}')" to "undefined",
        "(function () { return eval('1; for (;;) { break }') })()" to "undefined",
    )

    /** #251 */
    @Test
    fun nullIsAssignedToTheNameItself() = assertAnswers(
        "function poll(poll) { poll = null; return poll } poll(3)" to "null",
        "function t() { var t = 5; t = null; return t } t()" to "null",
        "function u() { let u = 5; u = null; return u } u()" to "null",
        "function outer() { function inner() { outer = null } inner.call({}); return outer } outer()" to "null",
        "'use strict'; function init() { init = null; return 1 } init() + String(init)" to "1null",
        "var f = function g() { g = null; return typeof g }; f()" to "function",
        "'use strict'; var f = function g() { g = null }; f()" to "throws TypeError",
    )

    /** #252 */
    @Test
    fun subtractionKeepsTheSignOfZero() = assertAnswers(
        "var x = 0; 1 / (0 - x)" to "Infinity",
        "var y = -0; [1 / (y - -0), 1 / (y - 0), 1 / (0 - y), 1 / (-0 - 0)].join()" to "Infinity,-Infinity,Infinity,-Infinity",
        "0 - 1n" to "throws TypeError",
        "1n - 0" to "throws TypeError",
        "var s = '7'; [0 - s, s - 0].join()" to "-7,7",
    )

    /** #258 */
    @Test
    fun aCatchParameterHasItsOwnScope() = assertAnswers(
        "var q = 'outer'; try { throw {} } catch ({ a = () => q }) { let q = 'inner'; a() }" to "outer",
        "(function () { var q = 'outer'; try { throw {} } catch ({ a = q }) { let q = 'inner'; return a + q } })()" to "outerinner",
        "try { throw [1, 2] } catch ([a, b]) { var c = a + b } c" to "3",
        "(function () { var f; try { throw { x: 1 } } catch ({ x }) { f = () => x; x = 5 } return f() })()" to "5",
        "try {} catch ({ a }) { let a }" to "throws SyntaxError",
        "try {} catch ({ a }) { const a = 1 }" to "throws SyntaxError",
        "try {} catch ({ a }) { var a }" to "throws SyntaxError",
        "try {} catch ([a]) { { var a } }" to "throws SyntaxError",
        "try {} catch ([a]) { function a() {} }" to "throws SyntaxError",
        "try {} catch ([a, a]) { }" to "throws SyntaxError",
        "try { throw [1] } catch ([a]) { { let a = 2 } a }" to "1",
    )

    /** #263 */
    @Test
    fun aSetterReachedThroughAPrimitiveGetsThePrimitive() = assertAnswers(
        """var last; Object.defineProperty(String.prototype, 'tag', { set(v) { 'use strict'; last = typeof this + v }, configurable: true });
           'a'.tag = 2; var r = [last];
           (function () { 'use strict'; 'a'.tag = 3; r.push(last); 'a'['tag'] = 4; r.push(last); 'a'.tag += 1; r.push(last); ['a'.tag] = [9]; r.push(last) })(); r.join()""" to
            "string2,string3,string4,stringNaN,string9",
        "'use strict'; (5).__proto__ = null; 1" to "1",
        "'use strict'; 'a'.x = 1" to "throws TypeError",
        "'use strict'; 'a'.length = 1" to "throws TypeError",
        "'use strict'; 'a'[0] = 1" to "throws TypeError",
        "'use strict'; Symbol().x = 1" to "throws TypeError",
        "'a'.x = 1; 'a'.length = 5; (5)[3] = 1; true[Symbol.iterator] = 1; 'a'.x" to "undefined",
        "undefined.x = 1" to "throws TypeError",
        """var seen; var P = new Proxy({}, { set(t, k, v, r) { seen = typeof r; return true } });
           Object.setPrototypeOf(Number.prototype, P); (5).foo = 1; Object.setPrototypeOf(Number.prototype, Object.prototype); seen""" to "number",
    )

    /** #264 */
    @Test
    fun aStoredFunctionKeepsItsName() = assertAnswers(
        "var list = [function () {}, () => 1]; function options(cb) { return { handler: cb } } options(list[1]); list[1].name" to "",
        "var o = { a: function () {} }; delete o.a.name; ({ b: o.a }); o.a.name" to "",
        "var s = Symbol(), o = { [s]: () => 1 }; ({ x: o[s] }).x.name" to "",
        "[{ b: (0, function () {}) }.b.name, { b: 1 && function () {} }.b.name, { b: true ? function () {} : 0 }.b.name].join()" to ",,",
        "var x = 1 && function () {}; var y = true ? function () {} : 0; x.name + y.name" to "",
        "var k = 'c'; ({ a: function () {}, b: () => 1, [k]: class {}, d: (function () {}) }).a.name + ({ [k + 1]: () => 1 }).c1.name" to "ac1",
    )

    /** #265 */
    @Test
    fun onlyAnIteratorLeftEarlyIsClosed() {
        val make = """
            function make(step, ret) {
              log = [];
              return { [Symbol.iterator]() { return { next: step, get return() { log.push('read'); return ret === undefined ? () => { log.push('called'); return {} } : ret } } } };
            }
            var log, consumers = {
              spread: i => [...i], args: i => Math.max(...i), from: i => Array.from(i), set: i => new Set(i), map: i => new Map(i), weak: i => new WeakSet(i),
              entries: i => Object.fromEntries(i), group: i => Object.groupBy(i, x => x), mgroup: i => Map.groupBy(i, x => x), error: i => new AggregateError(i),
            };
            function run(step, ret) {
              var out = new Set();
              for (var name in consumers) { var i = make(step(), ret); try { consumers[name](i); } catch (e) { log.push(e && e.name ? e.name : 'threw ' + e) } out.add(log.join()) }
              return [...out].join('|');
            }
        """
        assertAnswers(
            "$make run(() => () => ({ done: true }))" to "",
            "$make run(() => () => ({ done: true }), 5)" to "",
            "$make run(() => () => { throw 'N' })" to "threw N",
            "$make run(() => () => 5)" to "TypeError",
            "$make run(() => () => ({ get done() { throw 'D' } }))" to "threw D",
            "$make run(() => () => ({ get value() { throw 'V' } }))" to "threw V",
            "$make var i = make(() => ({ value: 1 })); try { new Map(i) } catch (e) { log.push(e.name) } log.join()" to "read,called,TypeError",
            "$make var i = make(() => ({ value: 1 })); try { Array.from(i, () => { throw 'M' }) } catch (e) { log.push(e) } log.join()" to "read,called,M",
            "$make var i = make(() => ({ value: 1 }), 5); try { Array.from(i, () => { throw 'M' }) } catch (e) { log.push(e) } log.join()" to "read,M",
        )
    }

    /** #256 */
    @Test
    fun aStoppedGeneratorIsFinished() {
        KiteJs(Rhino) { instructionBudget = 100_000 }.use { js ->
            runCatching { js.evaluate("function* g() { yield 1; for (;;); } var i = g(); i.next(); i.next()") }
            assertEquals("""{"done":true}""", js.evaluate("JSON.stringify(i.next())").asString())
            assertEquals("""{"value":4,"done":true}""", js.evaluate("JSON.stringify(i.return(4))").asString())
            runCatching { js.evaluate("function* h() { try { yield 1 } finally { for (;;); } } var j = h(); j.next(); j.return(1)") }
            assertEquals("""{"done":true}""", js.evaluate("JSON.stringify(j.next())").asString())
            runCatching { js.evaluate("async function* k() { yield 1; for (;;); } var a = k(); a.next(); a.next()") }
            js.evaluate("var got; a.next().then(r => { got = r.done })")
            assertEquals("true", js.evaluate("String(got)").asString())
        }
    }

    /** #255 */
    @Test
    fun aLineAbove65535IsReported() {
        val lines = "\n".repeat(70_000)
        KiteJs(Rhino).use { js ->
            for ((source, line) in listOf(
                "null.x" to 70_001,
                "\nthrow new Error('x')" to 70_002,
                "function f() {\n  null.x\n}\nf()" to 70_002,
                "function* g() {\n yield 1;\n null.x }\n[...g()]" to 70_003,
            )) {
                val e = assertFailsWith<JsError> { js.evaluate(lines + source, "big.js") }
                assertEquals(line, e.scriptStack.first().lineNumber, source)
            }
            assertEquals("true", js.evaluate(lines + "try { null.x } catch (e) { String(/big.js:70001/.test(e.stack)) }", "big.js").asString())
        }
    }
}
