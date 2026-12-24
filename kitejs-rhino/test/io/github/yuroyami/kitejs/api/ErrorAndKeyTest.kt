/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** Errors, bound functions, property keys that are objects, and the legacy accessor methods. */
class ErrorAndKeyTest {

    /** #282, #289, #290 */
    @Test
    fun errorsAndTheirPrototypes() = assertAnswers(
        "[Error, TypeError, AggregateError].map(E => Object.prototype.toString.call(E.prototype) + Error.isError(E.prototype)).join()" to
            "[object Object]false,[object Object]false,[object Object]false",
        "Object.prototype.toString.call(new TypeError()) + Error.isError(new TypeError())" to "[object Error]true",
        "var e; try { null.x } catch (x) { e = x } JSON.stringify(e) + Object.keys({ ...e }).length" to "{}0",
        "var n = 0; for (var k in new Error('x')) n++; n + Object.keys(Error.prototype).length + Object.keys(TypeError.prototype).length" to "0",
        "Object.keys(new Error('m', 'f', 3)).join() + new Error('m', 'f', 3).fileName + new Error('m', 'f', 3).lineNumber" to "f3",
        "String(new Proxy(new Error('a'), {}))" to "Error: a",
        "Error.prototype.toString.call([]) + Error.prototype.toString.call(function f() {})" to "Errorf",
        "Error.prototype.toString.call(Object(1))" to "Error",
        "Error.prototype.toString.call(1)" to "throws TypeError",
        "Error.prototype.toString.call(Symbol())" to "throws TypeError",
        "Error.prototype.toString.call(undefined)" to "throws TypeError",
        "String(Error.prototype) + String(RangeError.prototype)" to "ErrorRangeError",
    )

    /** #288 */
    @Test
    fun aCauseComesFromAnyObject() = assertAnswers(
        "var o = []; o.cause = 1; function f() {} f.cause = 2; [new Error('', o).cause, new Error('', f).cause].join()" to "1,2",
        "new Error('', new Proxy({ cause: 3 }, {})).cause" to "3",
        "var log = []; new Error('', new Proxy({}, { has(t, k) { log.push('has ' + k); return true }, get(t, k) { log.push('get ' + k) } })); log.join()" to "has cause,get cause",
        "'cause' in new Error('', {})" to "false",
        "new Error('', { cause: undefined }).hasOwnProperty('cause')" to "true",
        "new AggregateError([], '', Object.assign(() => 1, { cause: 4 })).cause" to "4",
    )

    /** #283 */
    @Test
    fun bindReadsLengthAndNameOnce() = assertAnswers(
        "function f(a, b, c) {} var g = f.bind(null, 1); [g.length, g.name, f.bind().bind().name].join()" to "2,bound f,bound bound f",
        "function f() {} Object.defineProperty(f, 'length', { value: 7.9 }); f.bind(null, 1).length" to "6",
        "function f() {} Object.defineProperty(f, 'length', { value: Infinity }); f.bind(null, 1).length" to "Infinity",
        "function f() {} Object.defineProperty(f, 'length', { value: -Infinity }); 1 / f.bind().length" to "Infinity",
        "function f() {} Object.defineProperty(f, 'length', { value: 2 ** 40 }); f.bind(null, 1).length" to "1099511627775",
        "function f() {} Object.defineProperty(f, 'length', { value: '5' }); f.bind().length" to "0",
        "function f(a) {} delete f.length; Object.setPrototypeOf(f, { length: 5, bind: f.bind }); f.bind().length" to "0",
        "function f() {} Object.defineProperty(f, 'name', { value: 'q' }); var g = f.bind(); Object.defineProperty(f, 'name', { value: 'z' }); g.name" to "bound q",
        "function f() {} Object.defineProperty(f, 'name', { value: 3 }); '[' + f.bind().name + ']'" to "[bound ]",
        "function f() {} Object.defineProperty(f, 'name', { get() { throw new RangeError() } }); f.bind()" to "throws RangeError",
        "Function.prototype.bind.call(new Proxy(function h(a, b) {}, {})).length" to "2",
        "var d = Object.getOwnPropertyDescriptor(function (a) {}.bind(), 'length'); [d.value, d.writable, d.enumerable, d.configurable].join()" to "1,false,false,true",
    )

    /** #285 */
    @Test
    fun theLegacyAccessorMethods() = assertAnswers(
        "Object.freeze({}).__defineGetter__('a', function () {})" to "throws TypeError",
        "var s = Symbol(), o = {}; o.__defineGetter__(s, () => 5); o[s] + String(o.__lookupGetter__(s)())" to "55",
        "Object.defineProperty({}, 'a', { value: 1 }).__defineGetter__('a', function () {})" to "throws TypeError",
        "Object.prototype.__defineGetter__.call(null, 'a', function () {})" to "throws TypeError",
        "Object.prototype.__lookupGetter__.call(undefined, 'a')" to "throws TypeError",
        "({}).__defineSetter__('a', 1)" to "throws TypeError",
        "new Proxy({}, { defineProperty() { throw new RangeError() } }).__defineGetter__('a', function () {})" to "throws RangeError",
        "new Proxy({}, { defineProperty() { return false } }).__defineGetter__('a', function () {})" to "throws TypeError",
        "new Proxy({}, { getOwnPropertyDescriptor() { throw new RangeError() } }).__lookupSetter__('a')" to "throws RangeError",
        "new Proxy({}, { getPrototypeOf() { throw new RangeError() } }).__lookupSetter__('a')" to "throws RangeError",
        "var o = {}; o.__defineGetter__('a', () => 1); o.__defineSetter__('a', function (v) { this.b = v }); o.a = 4; [o.a, o.b, Object.keys(o)].join()" to "1,4,a,b",
        "var p = { get a() { return 1 }, set b(v) {} }, o = Object.create(p); [typeof o.__lookupGetter__('a'), o.__lookupSetter__('a'), typeof o.__lookupSetter__('b')].join()" to "function,,function",
        "var o = Object.create({ get a() { return 1 } }, { a: { value: 2 } }); String(o.__lookupGetter__('a'))" to "undefined",
        "var a = [1, 2, 3]; a.__defineGetter__(1, () => 9); a.join()" to "1,9,3",
        "var log = []; try { ({}).__defineGetter__({ toString() { log.push('key') } }, 1) } catch (e) { log.push(e.name) } log.join()" to "TypeError",
    )

    /** #286, #287 */
    @Test
    fun hasOwnAndIsPrototypeOf() = assertAnswers(
        "[Object.hasOwn('ab', 'length'), Object.hasOwn('ab', 1), Object.hasOwn(5, 'x')].join()" to "true,true,false",
        "Object.hasOwn(null, { toString() { throw new RangeError() } })" to "throws TypeError",
        "Object.prototype.isPrototypeOf.call(null, 1)" to "false",
        "Object.prototype.isPrototypeOf.call(null)" to "false",
        "Object.prototype.isPrototypeOf.call(undefined, Symbol())" to "false",
        "Object.prototype.isPrototypeOf.call(null, {})" to "throws TypeError",
        "Array.prototype.isPrototypeOf([])" to "true",
    )

    /** #291 */
    @Test
    fun anObjectKeyMayConvertToASymbol() = assertAnswers(
        """var s = Symbol('s'), k = { [Symbol.toPrimitive]: () => s }, o = {};
           o[k] = 1; var r = [o[s], o[k], k in o]; o[k]++; r.push(o[s]); r.push(delete o[k], s in o);
           o[k] = function () { return this === o }; r.push(o[k](), o?.[k](), o[k]?.(), o[k](...[]));
           r.join()""" to "1,1,true,2,true,false,true,true,true,true",
        "var s = Symbol(), w = Object(s), o = { [w]: 4 }; [o[s], o[w], w in o].join()" to "4,4,true",
        "var s = Symbol(), k = { toString: () => s }, o = { get [k]() { return 6 }, set [k](v) { this.v = v } }; o[k] = 7; [o[s], o.v].join()" to "6,7",
        "var s = Symbol(), k = { toString: () => s }; class A { [k]() { return 1 } static get [k]() { return 2 } } [new A()[s](), A[k]].join()" to "1,2",
        "var s = Symbol(), k = { toString: () => s }; class A { get [s]() { return 1 } set [s](v) { this.v = v } } class B extends A { m() { super[k] = 1; return super[k] + this.v } } new B().m()" to "2",
        "var s = Symbol(), k = { toString: () => s }; var o = { __proto__: { [s]: 3 }, m() { return super[k] } }; o.m()" to "3",
        "var s = Symbol(), k = { toString: () => s }; Object.groupBy([1], () => k)[s].join() + Object.fromEntries([[k, 5]])[s]" to "15",
        "Object.keys(Object.groupBy(['a', 'b'], (x, i) => i)).join()" to "0,1",
        "var n = 0, k = { toString() { n++; return 'a' } }, o = { a: 1 }; o[k] += 1; o[k]++; delete o[k]; k in o; n" to "4",
        "var o = {}; o[[1]] = 2; o[{}] = 3; Object.keys(o).join()" to "1,[object Object]",
    )

    /** #292, #293 */
    @Test
    fun smallOnes() = assertAnswers(
        "Symbol.keyFor(Object(Symbol.for('a')))" to "throws TypeError",
        "Symbol.keyFor(Symbol.for('a'))" to "a",
        "decodeURIComponent('%EF%BF%BE%EF%BF%BF') === '\\uFFFE\\uFFFF'" to "true",
        "decodeURI(encodeURI('\\uFFFF')) === '\\uFFFF'" to "true",
    )

    /** #300 */
    @Test
    fun buffersLookAgainAfterThePrototypeOfNewTarget() = assertAnswers(
        targets + "Reflect.construct(DataView, [b], target(DataView, () => b.transfer()))" to "throws TypeError",
        targets + "Reflect.construct(DataView, [r, 6], target(DataView, () => r.resize(4)))" to "throws RangeError",
        targets + "Reflect.construct(DataView, [r, 2, 4], target(DataView, () => r.resize(4)))" to "throws RangeError",
        targets + "Reflect.construct(DataView, [r, 2], target(DataView, () => r.resize(4))).byteLength" to "2",
        targets + "Reflect.construct(ArrayBuffer, [7e15], target(ArrayBuffer, () => { throw new EvalError() }))" to "throws EvalError",
        targets + "Reflect.construct(SharedArrayBuffer, [7e15], target(SharedArrayBuffer, () => { throw new EvalError() }))" to "throws EvalError",
        "new ArrayBuffer(7e15)" to "throws RangeError",
        "class A extends ArrayBuffer {} [new A(5).byteLength, new A(5) instanceof A, new A(2, { maxByteLength: 4 }).resizable, new SharedArrayBuffer(3).byteLength].join()" to "5,true,true,3",
    )

    /** Calls whose result is assigned to, and labelled loops with a function in the head. */
    @Test
    fun spreadCallsAsTargetsAndLabelsAroundFunctions() = assertAnswers(
        "function f() {} --f(...[1])" to "throws ReferenceError",
        "function f() {} f(...[1])++" to "throws ReferenceError",
        "function f() {} f(...[1]) = 2" to "throws ReferenceError",
        "var r = []; outer: for (var x of [1, 2, 3].filter(function (y) { return y > 1 })) { for (;;) { r.push(x); continue outer } } r.join()" to "2,3",
        "var t = 0; outer: for (var i = 0, n = [1, 2].map(x => { return x }).length; i < n; i++) { t++; continue outer } t" to "2",
        "var t = 0; L: for (var k in { get x() { return 1 } }) { t++; continue L } t" to "1",
        "var t = 0; L: for (var i = 0, k = (function () { for (;;) break }); i < 3; i++) { t++; continue L } t" to "3",
        "var t = 0; L: for (var i = 0, k = class { static { for (;;) break } }; i < 3; i++) { t++; continue L } t" to "3",
        "L: for (var k = function () { for (;;) { continue L } }; false;) {}" to "throws SyntaxError",
    )

    private val targets = """var b = new ArrayBuffer(8), r = new ArrayBuffer(8, { maxByteLength: 8 });
        function target(C, f) { var t = function () {}.bind(); Object.defineProperty(t, 'prototype', { get() { f(); return C.prototype } }); return t } """
}
