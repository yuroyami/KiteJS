/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** Calls with a spread argument. The expected answers are those of Node 26, except where a test says so. */
class SpreadCallTest {

    /** #343: the method runs with the `this` of the caller, not with the parent's prototype. */
    @Test
    fun superWithASpreadKeepsThis() = assertAnswers(
        "$BASE class B extends A { get(...a) { return super.get(...a) } } new B().get(1)" to "6",
        "$BASE class B extends A { get(...a) { return super['get'](...a) } } new B().get(1)" to "6",
        "$BASE class B extends A { [s](...a) { return super[s](...a) } } new B()[s](1)" to "7",
        "$BASE class B extends A { get(...a) { return super.get?.(...a) } } new B().get(1)" to "6",
        "$BASE class B extends A { get(...a) { return (() => super.get(...a))() } } new B().get(1)" to "6",
        "$BASE class B extends A { get(...a) { return super.get(...a) + 0 } } new B().get(1)" to "6",
        "$BASE class B extends A { static make(...a) { return super.make(...a) } } B.make(1) === B" to "true",
        "var o = { __proto__: { m(x) { return this.v + x } }, v: 5, m(...a) { return super.m(...a) } }; o.m(1)" to "6",
        "class RE extends RegExp { [Symbol.replace](...a) { return super[Symbol.replace](...a) } } 'aab'.replaceAll(new RE('(a)', 'g'), 'z')" to "zzb",
    )

    /** #344: such a call takes a frame of the interpreter, not one of the host's stack. */
    @Test
    fun recursionThroughASpreadGoesDeep() = assertAnswers(
        "function f(n, ...a) { return n == 0 ? a.length : 0 + f(n - 1, ...a) } f(5000, 1, 2, 3)" to "3",
        "function f(...a) { return a[0] == 0 ? 'end' : f(...[a[0] - 1, 1]) } f(5000)" to "end",
        "function N(n, ...a) { if (n) this.next = new N(n - 1, ...a) } var d = 0; for (var o = new N(5000, 1); o; o = o.next) d++; d" to "5001",
        "class C { constructor(n, ...a) { this.n = n ? new C(n - 1, ...a).n + 1 : 0 } } new C(2000, 1).n" to "2000",
        "function f(...a) { return f(...a) } try { f(1) } catch (e) { e.name }" to "RangeError",
    )

    /** The arguments of `apply`, `bind` and a spread reach a rest parameter. */
    @Test
    fun aRestParameterTakesTheArgumentsOfABoundCall() = assertAnswers(
        "function f(a, ...r) { return a + ':' + r.join() } f.apply(null, [1, 2, 3])" to "1:2,3",
        "function f(a, ...r) { return a + ':' + r.join() } f.bind(null, 1, 2)(3, 4.5)" to "1:2,3,4.5",
        "function f(a, ...r) { return a + ':' + r.join() } f.bind(null, 1, 2).apply(null, [3, 4])" to "1:2,3,4",
        "function f(a, ...r) { return a + ':' + r.join() } f.call(...[null, 1, 2, 3])" to "1:2,3",
        "function f(a, ...r) { return a + ':' + r.join() } f.apply(...[null, [1, 2, 3]])" to "1:2,3",
        "function f(a, ...r) { return a + ':' + r.join() } f(...[])" to "undefined:",
        "((...r) => r.join()).bind(null, 1)(...[2], 3)" to "1,2,3",
        "function f(a, b) { return this.v + a + b } f.call(...[{ v: 1 }, 2, 3])" to "6",
        "(function () { return arguments.length })(...'abc', ...[4])" to "4",
        "Math.max(...[1, 5, 3], 4)" to "5",
        "function f() { return new.target === f } new f(...[1])" to "[object Object]",
    )

    @Test
    fun evalWithASpreadIsStillADirectEval() = assertAnswers(
        "var x = 'global'; (function () { var x = 'local'; return eval(...['x']) })()" to "local",
        "var x = 'global'; (function () { var x = 'local'; return eval?.(...['x']) })()" to "global",
        "var x = 'global'; (function () { var x = 'local'; return eval(...[]) })()" to "undefined",
    )

    @Test
    fun aCalleeThatIsNoFunctionIsATypeError() = assertAnswers(
        "var o = {}; o.m(...[1])" to "throws TypeError",
        "var o = {}; new o.m(...[1])" to "throws TypeError",
        "var o = {}; o.m?.(...[1])" to "undefined",
        "class A {} A(...[1])" to "throws TypeError",
        "f(...null); function f() {}" to "throws TypeError",
    )

    private companion object {
        const val BASE = "var s = Symbol(); class A { constructor() { this.v = 5 } get(x) { return this.v + x } " +
            "[s](x) { return this.v + x + 1 } static make() { return this } }"
    }
}
