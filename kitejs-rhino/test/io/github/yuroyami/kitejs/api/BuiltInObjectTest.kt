/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import io.github.yuroyami.kitejs.rhino.asmReports
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Properties of the built-in objects: arguments, functions, and the prototypes of Date, RegExp and Error. */
class BuiltInObjectTest {

    /** #389 */
    @Test
    fun aSuperWriteRunsSetOnTheParent() = assertAnswers(
        """var log = [], p = new Proxy({}, { set(t, k) { log.push('set ' + k); return true }, has(t, k) { log.push('has ' + k); return false } });
           var o = { __proto__: Object.create(p), m() { super.x = 1; super['y'] = 2; super[3] = 4 } }; o.m(); log.push(Object.keys(o).length); log.join()""" to "set x,set y,set 3,1",
        "var hits = 0, q = { set x(v) { hits++ }, m() { 'use strict'; super.x = 1 } }; try { q.m() } catch (e) { e.name + hits }" to "TypeError0",
        "var q = { set x(v) { }, m() { return super.x = 1 } }; q.m()" to "1",
        "var o = { __proto__: Object.create(new Uint8Array(2)), m() { super[7] = 1 } }; o.m(); o.hasOwnProperty(7)" to "false",
        "class A { set x(v) { this.y = v } } class B extends A { m() { super.x = 3; super.z = 4; return [this.y, this.z, Object.keys(this)].join() } } new B().m()" to "3,4,y,z",
        "class A { static m() { 'use strict'; super.x = 1 } } A.m(); A.x" to "1",
        "var o = { m() { 'use strict'; super.x = 1 } }; o.m.call(5)" to "throws TypeError",
        "var o = { __proto__: { set x(v) { 'use strict'; last = typeof this } }, m() { 'use strict'; super.x = 1 } }, last; o.m.call(5); last" to "number",
        "var o = Object.freeze({ m() { 'use strict'; super.x = 1 } }); o.m()" to "throws TypeError",
        "var o = { m() { 'use strict'; super.x = 1 } }; Object.setPrototypeOf(o, null); o.m()" to "throws TypeError",
    )

    /** #390, #391, #392 */
    @Test
    fun argumentsIsAnOrdinaryObjectApartFromItsMapping() = assertAnswers(
        "(function (a) { var o = Object.create(arguments); o[0] = 9; return [a, arguments[0], o.hasOwnProperty(0), o[0]].join() })(1)" to "1,1,true,9",
        "(function (a) { 'use strict'; var o = Object.create(arguments); o[0] = 9; return [a, arguments[0]].join() })(1)" to "1,1",
        "(function (a) { arguments[0] = 9; return a })(1)" to "9",
        "(function (a) { return ['', '01', '1.0', ' 0 ', '-0'].map(k => Object.getOwnPropertyDescriptor(arguments, k)).join('|') })(1, 2)" to "||||",
        "(function (a) { Object.defineProperty(arguments, '', { value: 9 }); return a + '|' + arguments[''] })(1)" to "1|9",
        "(function (a) { Object.defineProperty(arguments, '0', { value: 9 }); return a })(1)" to "9",
        "(function () { delete arguments[0]; return Object.getOwnPropertyNames(arguments).join() })(1, 2)" to "1,length,callee",
        "(function () { delete arguments[0]; arguments[0] = 5; return Reflect.ownKeys(arguments).length + Object.keys(arguments).join() })(1, 2)" to "50,1",
        "(function () { delete arguments[0]; Object.defineProperty(arguments, 0, { value: 1 }); return Object.keys(arguments).join() + Object.getOwnPropertyNames(arguments).join() })(1, 2)" to "10,1,length,callee",
    )

    /** #395 */
    @Test
    fun anAccessorCanReplaceABuiltInMethod() = assertAnswers(
        """var R = [];
           for (var [P, k, make] of [[Date.prototype, 'getYear', () => new Date()], [RegExp.prototype, 'exec', () => /a/], [Error.prototype, 'toString', () => new Error()], [RegExp.prototype, Symbol.search, () => /a/]]) {
             Object.defineProperty(P, k, { get() { return 5 }, set(v) { this.seen = v }, configurable: true, enumerable: true });
             var d = make(); d[k] = 9;
             R.push(P[k], k in P, P.hasOwnProperty(k), Object.keys(P).includes(String(k)), d.seen, d.hasOwnProperty(k), Object.getOwnPropertyDescriptor(P, k).enumerable, delete P[k], P[k] === k || typeof P[k], k in P);
           }
           R.join()""" to
            "5,true,true,true,9,false,true,true,undefined,false,5,true,true,true,9,false,true,true,undefined,false," +
            "5,true,true,true,9,false,true,true,function,true,5,true,true,false,9,false,true,true,undefined,false",
        "Object.defineProperty(Date.prototype, 'getYear', { get() { return 5 } }); var d = Object.getOwnPropertyDescriptor(Date.prototype, 'getYear'); [d.configurable, d.enumerable].join()" to "true,false",
        "Object.freeze(Date.prototype); Object.defineProperty(Date.prototype, 'getYear', { get() {} })" to "throws TypeError",
        "Object.defineProperty(/a/, 'lastIndex', { get() {} })" to "throws TypeError",
        "Object.preventExtensions(Date.prototype); Object.defineProperty(Date.prototype, 'getYear', { get() { return 6 } }); Date.prototype.getYear" to "6",
    )

    /** #396, #397 */
    @Test
    fun aBuiltInMethodIsDeletedAndRedefinedAsAnyProperty() = assertAnswers(
        "delete Date.prototype.setYear; Object.getOwnPropertyDescriptor(Date.prototype, 'setYear')" to "undefined",
        "delete Date.prototype.setYear; Date.prototype.setYear = 3; var d = Object.getOwnPropertyDescriptor(Date.prototype, 'setYear'); [d.value, d.enumerable, d.writable].join()" to "3,true,true",
        "delete RegExp.prototype[Symbol.split]; Object.getOwnPropertyDescriptor(RegExp.prototype, Symbol.split)" to "undefined",
        "delete Date.prototype.setYear; Object.preventExtensions(Date.prototype); Object.defineProperty(Date.prototype, 'setYear', { value: 1 })" to "throws TypeError",
        "Object.defineProperty(Date.prototype, 'getHours', { writable: false }); Object.defineProperty(Date.prototype, 'getHours', { value: 9 }); Date.prototype.getHours" to "9",
        "Object.freeze(Date.prototype); Object.defineProperty(Date.prototype, 'getHours', { value: 9 })" to "throws TypeError",
    )

    /** #398 */
    @Test
    fun messagesAreSentences() = assertAnswers(
        "try { ({ m() { delete super.x } }).m() } catch (e) { e.name + ': ' + e.message }" to "ReferenceError: Cannot delete a super property",
        "try { BigInt(1.5) } catch (e) { e.name + ': ' + e.message }" to "RangeError: Cannot convert 1.5 to a BigInt. It isn't an integer.",
    )

    /** #400 */
    @Test
    fun functionToStringWantsAFunction() = assertAnswers(
        "var n = 0; try { Function.prototype.toString.call({ valueOf() { n++; return function q() {} } }) } catch (e) { e.name + n }" to "TypeError0",
        "Function.prototype.toString.call(class A {})" to "class A {}",
        "Function.prototype.toString.call(new Proxy(function () {}, {})).includes('[native code]')" to "true",
    )

    /** #394 */
    @Test
    fun anArrowFunctionHasNoPrototype() = assertAnswers(
        "var f = () => 1; [f.hasOwnProperty('prototype'), String(f.prototype), Reflect.ownKeys(f)].join()" to "false,undefined,length,name",
        "({}) instanceof (() => 1)" to "throws TypeError",
        "var f = () => 1; f.prototype = 3; f.prototype" to "3",
    )

    /** #388 */
    @Test
    fun anAsmModuleIsLinkedByEveryKindOfCall() {
        val module = """
            var S = { Math: Math };
            function M(stdlib) { "use asm";
              function g(n) { n = n | 0; return (n + 1) | 0; }
              return { g: g };
            }"""
        for (call in listOf("M(S)", "M.call(null, S)", "Reflect.apply(M, null, [S])", "[S].map(M)[0]", "M(...[S])", "M.bind(null, S)()")) {
            KiteJs(Rhino).use { js ->
                assertEquals(6, js.evaluate("$module; $call.g(5)").asInt())
                assertTrue(js.asmReports.single().linked, call)
            }
        }
        KiteJs(Rhino).use { js ->
            js.evaluate(module)
            assertEquals(6, js.evaluate("M").asFunction().invoke(js.evaluate("S")).asObject().call("g", 5).asInt())
            assertTrue(js.asmReports.single().linked)
        }
    }
}
