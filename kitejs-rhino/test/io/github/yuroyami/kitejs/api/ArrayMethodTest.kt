/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The Array methods over holes, proxies, subclasses and lengths nobody can hold. */
class ArrayMethodTest {

    /** #271, #278 */
    @Test
    fun aBadArgumentIsAScriptError() = assertAnswers(
        "Array.join()" to "throws TypeError",
        "Array.push()" to "throws TypeError",
        "Array.join([1, 2], '-')" to "1-2",
        "Error.captureStackTrace()" to "throws TypeError",
        "var o = {}; Error.captureStackTrace(o, 1); typeof o.stack" to "string",
        "Object.apply(null, { length: 2 ** 32 })" to "throws RangeError",
        "Reflect.apply(Object, null, { length: 2 ** 53 - 1 })" to "throws RangeError",
        "Reflect.construct(Object, { length: 2 ** 31 - 2 })" to "throws RangeError",
        "Math.max.apply(null, new Array(2 ** 32 - 1))" to "throws RangeError",
        "Math.max.apply(null, { length: 3, 0: 1, 1: 5, 2: 2 })" to "5",
        "'1'.padStart(Infinity, 'ab')" to "throws RangeError",
        "'1'.padStart(6, 'ab') + '1'.padEnd(4, 'ab')" to "ababa11aba",
        "typeof Script === 'undefined' ? 'TypeError' : (() => { try { Script.prototype.apply(); return 'TypeError' } catch (e) { return e.name } })()" to "TypeError",
        "[].join.call({ length: 2 ** 31 - 2 })" to "throws RangeError",
        "[].join.call({ length: 2 ** 32 })" to "throws RangeError",
        "[].join.call({ length: 32769 }, 'x'.repeat(65536))" to "throws RangeError",
        "[].toString.call({ length: 2 ** 31 - 2 })" to "[object Object]",
        "[].toLocaleString.call({ length: 2 ** 31 - 2 })" to "throws RangeError",
        "[].sort.call({ length: 2 ** 32 })" to "throws RangeError",
    )

    /** #278: a claimed length costs steps, not memory. */
    @Test
    fun aClaimedLengthReachesTheBudget() {
        for (script in listOf(
            "new Array(1e8).join('')", "[].sort.call({ length: 2 ** 31 - 2 })", "[].join.call({ length: 2 ** 31 - 2 }, '')",
            "new Set([].values.call({ length: 1e15 }))", "Math.max(...[].values.call({ length: 1e15 }))", "Array.from([].values.call({ length: 1e15 }))",
            "[].every.call({ length: 1e15 }, x => x)", "[].reduce.call({ length: 1e15 }, x => x, 0)", "[].findLast.call({ length: 1e15 }, x => x)", "[].shift.call({ length: 1e15 })",
            "[].unshift.call({ length: 1e15 }, 1)", "[].splice.call({ length: 1e9 }, 0)", "[].slice.call({ length: 1e9 })", "[].concat.call(new Array(4e9))",
        )) {
            KiteJs(Rhino) { instructionBudget = 100_000 }.use { js ->
                val message = assertFailsWith<JsEngineError>(script) { js.evaluate(script) }.message
                assertTrue("more than 100000 instructions" in message.orEmpty(), "$script: $message")
            }
        }
    }

    /** #272, #275 */
    @Test
    fun aHoleAsksThePrototype() = assertAnswers(
        "Array.prototype[1] = 'P'; [1, , 3].join() + '|' + String([1, , 3]) + '|' + Object.keys([1, , 3].concat([4]))" to "1,P,3|1,P,3|0,1,2,3",
        "Object.keys([1, , 3].concat([4], [, 5])).join()" to "0,2,3,5",
        "[1, , 3].concat([4]).length" to "4",
        "var a = [1, 2, 3, 4, 5]; a[1] = { toString() { for (var i = 0; i < 100; i++) a.push(0); a[3] = 'NEW'; return 'E' } }; a.join()" to "1,E,3,NEW,5",
        "[1].flatMap(() => [1, , 2]).length" to "2",
        "[1, , 2].flat().length" to "2",
        "[1].flatMap(() => new Proxy([1, , 2], {})).length" to "2",
    )

    /** #273, #274 */
    @Test
    fun aSubclassIsMadeOnceWithTheRightLength() = assertAnswers(
        "var n; class A extends Array { constructor(x) { super(x); n = x } } var a = new A(3); [a.slice(1).length, n, a.slice(2, 1).length, n].join()" to "2,2,0,0",
        "var calls = 0; class A extends Array { constructor(...a) { super(...a); calls++ } } var nested = A.from([1, 2]); calls = 0; [nested, 3].flat().join() + calls" to "1,2,30",
        "[1, [2, [3, [4]]]].flat().length + '' + [1, [2, [3, [4]]]].flat(Infinity) + [[1]].flat(0).length + [[1]].flat(-1).length" to "31,2,3,411",
        "var a = [1]; a.flat({ valueOf() { a.push(2); return 1 } }).join()" to "1",
        "var a = []; for (var i = 0; i < 5000; i++) a = [a, i]; a.flat(Infinity).length" to "5000",
        "var a = [1]; a.push(a); a.flat(Infinity)" to "throws RangeError",
        "var set = 0; class O { constructor() { Object.defineProperty(this, 'length', { set() { set++ } }) } } var a = [[1]]; a.constructor = { [Symbol.species]: O }; a.flat(); a.flatMap(x => x); set" to "0",
        "var b = []; for (var i = 0; i < 20000; i++) b.push(i); var s = b.slice(1).map(x => x); [s.length, s[19998], Object.keys(s).length].join()" to "19999,19999,19999",
        "[].flatMap.call({ get length() { throw new RangeError() } })" to "throws RangeError",
    )

    /** #276 */
    @Test
    fun aProxyIsAskedWhatItHas() = assertAnswers(
        "var p = new Proxy([1, , 3], {}), seen = []; p.forEach(x => seen.push(x)); [seen.join(), p.indexOf(undefined), p.lastIndexOf(undefined), p.includes(undefined), p.filter(() => true).length, Object.keys(p.map(x => x)).join('')].join('|')" to "1,3|-1|-1|true|2|02",
        "var q = new Proxy([1, 2, 3], { has: (t, k) => k !== '1' && k in t }); [q.reduce((a, b) => a + b), q.slice().length, 1 in q.slice(), q.flat().join(), 1 in [].concat(q)].join('|')" to "4|3|false|1,3|false",
        "var log = []; new Proxy([1, , 2], { has(t, k) { log.push('has ' + k); return k in t }, get(t, k) { if (k !== 'length' && k !== 'forEach') log.push('get ' + k); return t[k] } }).forEach(() => {}); log.join()" to "has 0,get 0,has 1,has 2,get 2",
        "var log = []; new Proxy([1, 2], { has(t, k) { log.push('has ' + k); return k in t } }).find(() => false); [].join.call(new Proxy([1, 2], { has(t, k) { log.push('has ' + k); return k in t } })); log.length" to "0",
        "var o = Object.create(new Proxy([1, , 3], {})); var n = 0; [].forEach.call(o, () => n++); n" to "2",
        "new Proxy([3, , 1], {}).sort().join('-') + [3, , 1].sort().length" to "1-3-3",
    )

    /** #277 */
    @Test
    fun toStringCallsJoin() = assertAnswers(
        "var a = [1, 2]; a.join = () => 'joined'; String(a)" to "joined",
        "Array.prototype.toString.call({ join: () => 'x' }) + Array.prototype.toString.call({ join: 1 }) + Array.prototype.toString.call(true)" to "x[object Object][object Boolean]",
        "Uint8Array.prototype.toString === Array.prototype.toString" to "true",
        "var u = new Uint8Array(2), s = String(u); u.join = () => 'joined'; s + String(u)" to "0,0joined",
        "var a = [1]; a.push(a); [a.join(), String(a), [a, a].join('-')].join('|')" to "1,|1,|1,-1,",
        "var a = [1]; a.push({ toString() { throw 1 } }); try { a.join() } catch (e) { } a.pop(); a.join()" to "1",
        "Array.prototype.toString.call(null)" to "throws TypeError",
    )

    /** #281, #284 */
    @Test
    fun aTagThatIsNoStringLeavesTheBuiltInOne() = assertAnswers(
        "var m = new Map(); Object.defineProperty(m, Symbol.toStringTag, { value: undefined }); Object.prototype.toString.call(m)" to "[object Object]",
        "[new Proxy(new Date, {}), new Proxy([], {}), new Proxy(function () {}, {}), new Date, /a/, 1, 's', true, null, undefined, function () {}, new Error].map(v => Object.prototype.toString.call(v).slice(8, -1)).join()" to
            "Object,Array,Function,Date,RegExp,Number,String,Boolean,Null,Undefined,Function,Error",
        "(function () { return Object.prototype.toString.call(arguments) })()" to "[object Arguments]",
        "delete Promise.prototype[Symbol.toStringTag]; Object.prototype.toString.call(Promise.resolve())" to "[object Object]",
        "var r = Proxy.revocable([], {}); r.revoke(); Object.prototype.toString.call(r.proxy)" to "throws TypeError",
        "String(new Proxy(class A {}, {})).includes('[native code]')" to "true",
    )

    /** #296, #297, #298 */
    @Test
    fun builtInPropertiesHaveTheirShape() = assertAnswers(
        """var T = Object.getPrototypeOf(Uint8Array); [Object.hasOwn(T, Symbol.species), Object.hasOwn(Uint8Array, Symbol.species), Uint8Array[Symbol.species] === Uint8Array,
           Object.getOwnPropertyDescriptor(T, 'prototype').writable, T.prototype[Symbol.iterator] === T.prototype.values].join()""" to "true,false,true,false,true",
        "['' in [], Object.getOwnPropertyNames(Array.prototype).includes(''), Object.getPrototypeOf([][Symbol.unscopables]), Object.keys([][Symbol.unscopables]).length > 14].join()" to "false,false,,true",
        "var d = Object.getOwnPropertyDescriptor(Array.prototype, Symbol.unscopables); [d.writable, d.enumerable, d.configurable].join()" to "false,false,true",
        """var T = Object.getPrototypeOf(Uint8Array.prototype), g = Object.getOwnPropertyDescriptor(T, Symbol.toStringTag).get, i = Object.getOwnPropertyDescriptor(Iterator.prototype, Symbol.toStringTag);
           [g.name, i.get.name, i.set.name].join()""" to "get [Symbol.toStringTag],get [Symbol.toStringTag],set [Symbol.toStringTag]",
        "Object.getOwnPropertyDescriptor(Set.prototype, 'keys').writable" to "true",
        "var d = Object.getOwnPropertyDescriptor({ get x() { return 1 }, set x(v) {} }, 'x'); [[][Symbol.iterator]().next, (function* () {})().next, (function* () {})().throw, d.get, d.set, async function () {}].map(f => 'prototype' in f).join()" to "false,false,false,false,false,false",
        "[Object.getPrototypeOf(function* () {}).constructor.name, 'prototype' in function* () {}, 'prototype' in function () {}].join()" to "GeneratorFunction,true,true",
    )

    /** #299 */
    @Test
    fun anEmptyArrayLooksAtNoIndex() = assertAnswers(
        "var bad = { valueOf() { throw 1 } }; [[].indexOf(1, bad), [].lastIndexOf(1, bad), [].includes(1, bad)].join()" to "-1,-1,false",
        "var a = [1, 2, 3]; a.indexOf(3, { valueOf() { a.length = 0; return 0 } }) + '' + a.lastIndexOf(1)" to "-1-1",
    )
}
