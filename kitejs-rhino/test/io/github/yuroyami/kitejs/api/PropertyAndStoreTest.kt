/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** Changing the kind of a property, bytes of typed arrays, and what a new engine defines. */
class PropertyAndStoreTest {

    /** #317 */
    @Test
    fun aGetterThatBecomesAValueIsReadOnly() = assertAnswers(
        "var lazy = { get cfg() { Object.defineProperty(this, 'cfg', { value: 'computed' }); return this.cfg } }; lazy.cfg; lazy.cfg = 'changed'; lazy.cfg" to "computed",
        writable + "var o = { x: 1 }; Object.defineProperty(o, 'x', { get() { return 5 } }); Object.defineProperty(o, 'x', { value: 7 }); w(o, 'x')" to "false,true,true",
        writable + "var o = { get 0() { return 1 } }; Object.defineProperty(o, 0, { value: 7, writable: true }); w(o, 0)" to "true,true,true",
        writable + "var o = [1]; Object.defineProperty(o, 0, { get() {} }); Object.defineProperty(o, 0, { value: 7 }); w(o, 0)" to "false,true,true",
        writable + "var o = { x: 1 }; Object.defineProperty(o, 'x', { value: 7 }); w(o, 'x')" to "true,true,true",
        writable + "var o = { get x() { return 1 } }; Object.defineProperty(o, 'x', { writable: false }); w(o, 'x') + o.x" to "false,true,trueundefined",
    )

    /** #318 */
    @Test
    fun aPermanentPropertyKeepsItsKind() = assertAnswers(
        "var o = Object.freeze({ get x() { return 5 } }); Object.defineProperty(o, 'x', { value: 7 })" to "throws TypeError",
        """var out = [];
           var kinds = { getter: { get() { return 1 } }, value: { value: undefined, writable: true }, readOnly: { value: undefined } };
           var changes = [{ value: undefined }, { writable: false }, { value: 7 }, { get() {} }, { get: undefined }, { set: undefined }, { enumerable: false }, {}];
           for (var kind in kinds) for (var change of changes) for (var key of ['x', 3, Symbol()]) {
             var answers = [(o, d) => Object.defineProperty(o, key, d), (o, d) => Object.defineProperties(o, { [key]: d }), (o, d) => { if (!Reflect.defineProperty(o, key, d)) throw new TypeError() }].map(define => {
               var o = Object.defineProperty({}, key, kinds[kind]);
               try { define(o, change); return 'y' } catch (e) { return e instanceof TypeError ? 'n' : String(e) }
             });
             if (new Set(answers).size > 1) out.push(kind + String(key) + answers);
             if (key === 'x') out.push(answers[0]);
           }
           out.join('')""" to "nnnnnyyy" + "yyynnnyy" + "yynnnnyy",
    )

    /** #316 */
    @Test
    fun theGroupsOfGroupByCanBeReassigned() = assertAnswers(
        writable + "var g = Object.groupBy([3, 1, 2], x => x % 2 ? 'odd' : 2); g.odd = g.odd.toSorted(); g[2] = 0; [g.odd, g[2], w(g, 'odd'), w(g, 2)].join()" to "1,3,0,true,true,true,true,true,true",
    )

    /** #301 */
    @Test
    fun copiesOfTheSameTypeKeepEveryBit() = assertAnswers(
        bits + "hex(floats.slice())" to "7fc12345,ff812345,3f800000",
        bits + "hex(floats.slice(1, 2))" to "ff812345",
        bits + "var t = new Float32Array(4); t.set(floats, 1); hex(t)" to "0,7fc12345,ff812345,3f800000",
        bits + "floats.set(floats.subarray(0, 2), 1); hex(floats)" to "7fc12345,7fc12345,ff812345",
        bits + "floats.copyWithin(1, 0); hex(floats)" to "7fc12345,7fc12345,ff812345",
        bits + "floats.copyWithin(0, 1); hex(floats)" to "ff812345,3f800000,3f800000",
        "var a = new Uint8Array([1, 2, 3, 4, 5]); [a.copyWithin(1, 0, 3) + '', a.copyWithin(0, 2), a.slice(-2), a.slice(3, 1).length].join('|')" to "1,1,2,3,5|2,3,5,3,5|3,5|0",
        "var a = new Uint8Array([1, 2, 3, 4]); a.set(a.subarray(0, 3), 1); a.join()" to "1,1,2,3",
        "var r = new ArrayBuffer(8, { maxByteLength: 8 }), a = new Uint8Array(r); a.set([1, 2, 3, 4, 5, 6, 7, 8]); a.copyWithin(0, 2, { valueOf() { r.resize(4); return 8 } }).join()" to "3,4,3,4",
        "class A extends Uint8Array { static get [Symbol.species]() { return function () { return new Uint8Array(buffer, 1, 3) } } } var buffer = new Uint8Array([1, 2, 3, 4]).buffer; new A(buffer).slice(0, 3); new Uint8Array(buffer).join()" to "1,1,1,1",
    )

    /** #307 */
    @Test
    fun aNewEngineHasNoLeftOverGlobals() = assertAnswers(
        "['Call', 'With', 'Script', 'CallSite', 'JavaException', 'isXMLName'].filter(name => name in globalThis).join()" to "",
        "typeof InternalError + typeof uneval" to "functionfunction",
        "function With(x) { return x + 1 } class Script {} With(1) + typeof new Script" to "2object",
        "var With = function () { this.a = 1 }; new With(2).a" to "1",
        "Error.prepareStackTrace = (e, sites) => sites.length > 0 && typeof sites[0].getLineNumber() + sites[0].constructor.name; new Error().stack" to "numberObject",
        "with ({ a: 1 }) { a }" to "1",
    )

    /** #312: a walk of a built-in iterator takes a short cut that no script can see. */
    @Test
    fun aReplacedIteratorIsStillAsked() = assertAnswers(
        patched("Object.getPrototypeOf([][Symbol.iterator]())") + "new Uint8Array([1, 2]).join() + '|' + [...[1, 2]] + '|' + Array.from([1, 2]) + '|' + n" to "1,2|1,2|1,2|9",
        patched("Object.getPrototypeOf(new Map().entries())") + "new Map(new Map([[1, 2]])).get(1) + '|' + n" to "2|2",
        "var n = 0; Object.getPrototypeOf([][Symbol.iterator]()).return = function () { n++; return {} }; try { new Set([1, 2].values()).size; new Map([1]) } catch (e) { e.name + n }" to "TypeError1",
        "var a = [1, 2, 3], s = new Set(); s.add = function (v) { if (v < 3) a.push(v * 10); return this }; class S extends Set { add(v) { if (v < 3) a.push(v * 10); return super.add(v) } } [...new S(a)].join()" to "1,2,3,10,20",
        "var a = [1, , 3]; Array.prototype[1] = 'p'; var r = [...a].join() + new Set(a).size + Array.from(a); delete Array.prototype[1]; r" to "1,p,331,p,3",
        "var i = [1, 2, 3].values(); i.next(); [...i].join() + [...i].length + i.next().done" to "2,30true",
        "[...'a\\u{1F600}b'].length + [...new Set([1, 1, 2]).entries()].join('|')" to "31,1|2,2",
    )

    /** #308 */
    @Test
    fun aShorterArrayStaysAnArray() = assertAnswers(
        "var a = []; for (var i = 0; i < 1000; i++) a.push(i); while (a.length > 3) a.length--; a.push('x'); a[6] = 'y'; a.length = 9; a.join() + (4 in a) + (8 in a)" to "0,1,2,x,,,y,,falsefalse",
        "var a = []; for (var i = 0; i < 1000; i++) a.push(i); a.length = 0; a.length = 300; a.indexOf(undefined) + Object.keys(a).length" to "-1",
        "var a = [1, 2, 3]; a.length = 1; a.length = 3; 1 in a" to "false",
    )

    /** #311 */
    @Test
    fun anIndexOnAPrototypeIsNoticed() = assertAnswers(
        "var hits = 0, a = []; Object.defineProperty(Object.prototype, '0', { set(v) { hits++ }, configurable: true }); a.push(1); var r = hits + ':' + a.length + (0 in Object.keys(a)); delete Object.prototype[0]; a = []; a.push(2); r + a" to "1:1true2",
        "var a = [1]; a.length = 1; Object.prototype[1] = 'p'; a.length = 2; var r = a.pop(); delete Object.prototype[1]; r" to "p",
        "class L extends Array { m1() {} m2() {} } var l = new L(); l.push(1, 2); l.unshift(0); l.splice(1, 1); l.join() + l.length" to "0,22",
    )

    /** #308, #309, #310, #311, #313: each of these took minutes for this many. */
    @Test
    fun timeGrowsWithTheWork() = assertAnswers(
        "var a = []; for (var i = 0; i < 60000; i++) a.push(i); while (a.length > 1) a.length--; a.length" to "1",
        "var k = {}, n = 0; for (var i = 0; i < 20000; i++) { var m = new WeakMap(); m.set(k, i); n += m.get(k) === i } n" to "20000",
        "var k = {}, maps = []; for (var i = 0; i < 20000; i++) maps.push(new WeakMap([[k, i]])); maps.every((m, i) => m.get(k) === i) + '' + maps.filter(m => m.delete(k) && !m.has(k)).length" to "true20000",
        "var f = new FinalizationRegistry(() => {}), list = [], n = 0; for (var i = 0; i < 20000; i++) { var x = {}; list.push(x); f.register(x, i, x) } for (var x of list) n += f.unregister(x); n + '' + f.unregister(list[0])" to "20000false",
        "var f = new FinalizationRegistry(() => {}), t = {}; for (var i = 0; i < 1000; i++) f.register({}, i, t); [f.unregister(t), f.unregister(t)].join()" to "true,false",
        "Object.keys(new Uint8Array(50000)).length + Object.values(new Uint8Array(1000)).length" to "51000",
    )

    private val writable = "function w(o, k) { var d = Object.getOwnPropertyDescriptor(o, k); return [d.writable, d.enumerable, d.configurable].join() } "

    private val bits = "var floats = new Float32Array(new Uint32Array([0x7fc12345, 0xff812345, 0x3f800000]).buffer); function hex(a) { return Array.from(new Uint32Array(a.buffer, a.byteOffset, a.length), x => x.toString(16)).join() } "

    private fun patched(prototype: String) = "var n = 0, P = $prototype, next = P.next; P.next = function () { n++; return next.call(this) }; "
}
