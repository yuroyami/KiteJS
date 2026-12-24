/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Sealed built-ins, `super` with a `this` that is no object, and grammar and limits of the same review. */
class SealedAndSuperTest {

    private fun refused(change: String, check: String) =
        "var refused = false; try { $change } catch (e) { refused = true } refused + ',' + ($check)"

    @Test
    fun aSealedBuiltInTakesNoDefinition() = assertAnswers(
        refused("Object.defineProperty(Array.prototype, 'map', {value: () => 'evil'})", "[1].map(x => x)[0]") to "true,1",
        refused("Reflect.defineProperty(JSON, 'parse', {value: 1})", "typeof JSON.parse") to "false,function",
        refused("Object.defineProperties(Math, {abs: {value: 1}})", "Math.abs(-1)") to "true,1",
        refused("Object.defineProperty(Math, 'mine', {get() { return 1 }})", "Math.mine") to "true,undefined",
        refused("Object.setPrototypeOf(Map.prototype, {evil: 1})", "new Map().evil") to "true,undefined",
        refused("Reflect.setPrototypeOf(Map.prototype, {evil: 1})", "new Map().evil") to "true,undefined",
        refused("Math.__proto__ = {zz: 1}", "Math.zz") to "true,undefined",
        refused("(function () { 'use strict'; Map.prototype.get.x = 1 })()", "Map.prototype.get.x") to "true,undefined",
        refused("(function () { 'use strict'; Array.prototype.push.x = 1 })()", "[].push.x") to "true,undefined",
        refused("(function () { 'use strict'; Object.getOwnPropertyDescriptor(Map.prototype, 'size').get.x = 1 })()", "Object.getOwnPropertyDescriptor(Map.prototype, 'size').get.x") to "true,undefined",
        configure = { sealBuiltins = true },
    )

    /** Every object a script can reach from the built-ins, by property, accessor and prototype. */
    @Test
    fun nothingTheBuiltInsLeadToIsOpen() = assertAnswers(
        """
        (function () {
          var seen = new Set([globalThis]), queue = [], open = [];
          function add(o, path) {
            if (o === null || typeof o !== 'object' && typeof o !== 'function' || seen.has(o)) return;
            seen.add(o); queue.push([o, path]);
          }
          function follow(o, path) {
            for (var key of Reflect.ownKeys(o)) {
              var d = Object.getOwnPropertyDescriptor(o, key), name = path + '.' + String(key);
              add(d.value, name); add(d.get, name + ' get'); add(d.set, name + ' set');
            }
            add(Object.getPrototypeOf(o), path + ' proto');
          }
          follow(globalThis, '');
          [function* () {}, async function* () {}, async function () {}, [].values(), new Map().keys(),
            new Set().keys(), ''[Symbol.iterator](), 'a'.matchAll(/a/g), Iterator.from({ next() {} }), [1].values().map(x => x)
          ].forEach((o, i) => add(Object.getPrototypeOf(o), '#' + i));
          for (var i = 0; i < queue.length; i++) {
            var [o, path] = queue[i];
            if (Reflect.isExtensible(o)) {
              try { o.zz = 1 } catch (e) {}
              if (Object.hasOwn(o, 'zz')) open.push(path);
            }
            follow(o, path);
          }
          return open.join() + (queue.length > 600);
        })()
        """ to "true",
        configure = { sealBuiltins = true },
    )

    @Test
    fun sealedBuiltInsLeaveTheRestAlone() = assertAnswers(
        "var o = {}; Object.defineProperty(o, 'x', {value: 1}); Object.setPrototypeOf(o, {y: 2}); o.x + o.y" to "3",
        "class A extends Map { get(k) { return super.get(k) + 1 } } new A([[1, 1]]).get(1)" to "2",
        "function f() {} f.x = 1; f.prototype.y = 2; f.x + new f().y" to "3",
        "var a = [1]; a.push(2); a.x = 1; Object.freeze(a); a.length" to "2",
        configure = { sealBuiltins = true },
    )

    @Test
    fun aSuperPropertySeesThisAsItIs() = assertAnswers(
        "var o = {__proto__: {get x() { 'use strict'; return this }}, m() { 'use strict'; return super.x }}; [null, undefined, 1].map(v => o.m.call(v) === v).join()" to "true,true,true",
        "var o = {__proto__: {get x() { 'use strict'; return this }}, m(k) { 'use strict'; return super[k] }}; [null, undefined, 1].map(v => o.m.call(v, 'x') === v).join()" to "true,true,true",
        "var seen = 0; var o = {__proto__: {set x(v) { 'use strict'; seen = [this, v] }}, m() { 'use strict'; super.x = 1 }}; o.m.call(undefined); seen.map(String).join()" to "undefined,1",
        "var seen = 0; var o = {__proto__: {set x(v) { 'use strict'; seen = [this, v] }}, m() { 'use strict'; super.x = 1 }}; o.m.call(null); seen.map(String).join()" to "null,1",
        "var o = {m() { 'use strict'; super.x = 1 }}; o.m.call(undefined)" to "throws TypeError",
        "var o = {__proto__: new Proxy({}, {get(t, k, r) { return typeof r }}), m() { 'use strict'; return super.x }}; o.m.call(1) + o.m.call('') + o.m.call(undefined)" to "numberstringundefined",
    )

    @Test
    fun aSuperCallReadsTheMethodWithThisAsItIs() {
        val sees = "{__proto__: {get x() { 'use strict'; var q = typeof this; return () => q }}, m() { 'use strict'; return CALL }}"
        for (call in listOf("super.x()", "super['x']()", "super.x?.()", "super.x``", "super.x(...[])")) {
            assertAnswers("var o = ${sees.replace("CALL", call)}; [1, '', undefined, null, {}, Symbol()].map(v => o.m.call(v)).join()" to "number,string,undefined,object,object,symbol")
        }
        assertAnswers(
            "({m() { return super.x() }}).m()" to "throws TypeError",
            "({m() { return super.x?.() }}).m()" to "undefined",
            "var o = {__proto__: {f() { 'use strict'; return this }}, m() { 'use strict'; return super.f() }}; o.m.call(7)" to "7",
            "var o = {__proto__: {1() { return 'one' }}, m() { return super[1]() }}; o.m()" to "one",
        )
    }

    @Test
    fun strictPatternsBindNeitherEvalNorArguments() = assertAnswers(
        *listOf(
            "try{}catch([eval]){}", "try{}catch({arguments}){}", "([eval])=>1", "({eval})=>1", "(function([eval]){})", "(...[eval])=>1",
            "(function(...[eval]){})", "([eval]=[])=>1", "(function([eval]=[]){})", "async ([eval])=>1", "var [eval]=[]", "let {a:arguments}={}",
        ).map { "\"use strict\";$it" to "throws SyntaxError" }.toTypedArray(),
        "try { throw [1] } catch ([eval]) { eval }" to "1",
        "(([arguments]) => arguments)([2])" to "2",
    )

    @Test
    fun oneStarMakesAGenerator() = assertAnswers(
        "({* *d(){}})" to "throws SyntaxError",
        "({async * *d(){}})" to "throws SyntaxError",
        "class A {* *d(){}}" to "throws SyntaxError",
        "for (let {x} of []) { var x }" to "throws SyntaxError",
        "switch (1) { case 0: var x; case 1: let {x} = {} }" to "throws SyntaxError",
        "switch (1) { case 0: let [x] = []; case 1: var x }" to "throws SyntaxError",
        "({*d(){ yield 1 }}).d().next().value" to "1",
    )

    @Test
    fun whatAScriptPutsOnObjectPrototypeDoesNotReachTheBuiltIns() = assertAnswers(
        "Object.prototype.value = 1; new Map([[1, 2]]).size" to "1",
        "Object.prototype.value = 1; new Set([1]).size" to "1",
        "Object.prototype.set = 1; Object.prototype.writable = true; new Map().size + new Set().size" to "0",
        "Object.prototype.get = 1; new Map().size + new Set().size + Object.keys(new WeakMap()).length" to "0",
    )

    @Test
    fun aSumPastTheLargestNumberIsInfinite() = assertAnswers(
        "Math.sumPrecise(Array(4).fill(Number.MAX_VALUE))" to "Infinity",
        "Math.sumPrecise(Array(9).fill(-Number.MAX_VALUE))" to "-Infinity",
        "Math.sumPrecise(Array(1000).fill(1e308))" to "Infinity",
        "Math.sumPrecise([Number.MAX_VALUE, 1e291]) === Number.MAX_VALUE" to "true",
        "Math.sumPrecise([Number.MAX_VALUE, 2 ** 970])" to "Infinity",
        "Math.sumPrecise([Number.MAX_VALUE, Number.MAX_VALUE, -Number.MAX_VALUE]) === Number.MAX_VALUE" to "true",
    )

    @Test
    fun aCallbackThatIsNoFunctionRunsNoScript() = assertAnswers(
        "new Map().getOrInsertComputed(1, {toString() { throw 4 }})" to "throws TypeError",
        "new WeakMap().getOrInsertComputed({}, {toString() { throw 4 }})" to "throws TypeError",
        "Object.prototype.toString.call(Reflect.construct(DisposableStack, [], Object))" to "[object Object]",
    )

    @Test
    fun theBudgetReachesEveryListOfClaimedLength() {
        for (script in listOf(
            "Promise.race([].values.call({length: 1e15}))",
            "Array.from({length: 1e9})",
            "[].toSpliced.call({length: 4e8}, 0, 1)",
            "[].with.call({length: 4e8}, 0, 1)",
        )) KiteJs(Rhino) { instructionBudget = 200_000 }.use { js ->
            assertFailsWith<JsEngineError>(script) { js.evaluate(script) }
            assertEquals(2, js.evaluate("1 + 1").asInt())
        }
    }
}
