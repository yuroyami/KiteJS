/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** Map, Set, their weak relatives and the Promise combinators. */
class CollectionTest {

    /** #266 */
    @Test
    fun aStoredNullComesBackAsNull() = assertAnswers(
        "var m = new Map([['a', null]]); [String(m.get('a')), m.has('a'), String(m.get('b'))].join()" to "null,true,undefined",
        "var k = {}, m = new WeakMap([[k, null]]); String(m.get(k))" to "null",
    )

    /** #268, #269, #294 */
    @Test
    fun theConstructorsFillThroughTheirOwnMethod() = assertAnswers(
        "var queue = [[1, 1], [2, 2]]; new Map({ [Symbol.iterator]() { var b = queue; queue = []; return b[Symbol.iterator]() } }).size" to "2",
        "var n = 0, i = { [Symbol.iterator]() { n++; return [][Symbol.iterator]() } }; for (var C of [Map, Set, WeakMap, WeakSet]) new C(i); n" to "4",
        "class Lower extends Set { add(v) { return super.add(v.toLowerCase()) } } [...new Lower(['A'])].join()" to "a",
        "class M extends Map { set(k, v) { return super.set(k, v * 2) } } new M([[1, 2]]).get(1)" to "4",
        "class P extends Set { add(v) { if (v < 0) throw new RangeError('negative'); return super.add(v) } } new P([-1])" to "throws RangeError",
        "class P extends WeakSet { add(v) { n++; return super.add(v) } } var n = 0; new P([{}, {}]); n" to "2",
        "class S extends Set { #x = 1; add(v) { return super.add(v + this.#x) } } [...new S([1])].join()" to "throws TypeError",
        "var OldSet = Set, OldMap = Map; Set = Map = 5; [new OldSet([1]).size, new OldMap([[1, 2]]).size, new OldSet([1]).union(new OldSet([2])).size].join()" to "1,1,2",
        "var OldSet = Set; Set = Object; new OldSet([1]).union(new OldSet([2])).size" to "2",
        "class A extends Set { } var u = new A([1]).union(new A([2])); [u.constructor === Set, u instanceof A].join()" to "true,false",
        "Set.prototype.add = 5; new Set([1])" to "throws TypeError",
        "Set.prototype.add = 5; new Set().size" to "0",
        "new Map({ [Symbol.iterator]() {} })" to "throws TypeError",
        "new Map([1])" to "throws TypeError",
        "class Pair { constructor(k, v) { this.k = k; this.v = v } get 0() { return this.k } get 1() { return this.v } } JSON.stringify([...new Map([new Pair('a', 1)]), Object.fromEntries([new Pair('a', 1)])])" to "[[\"a\",1],{\"a\":1}]",
        "[Symbol.species in Map, Symbol.species in Set, Symbol.species in WeakMap, Symbol.species in WeakSet].join()" to "true,true,false,false",
        "[Reflect.construct(Set, [[1]], Array) instanceof Array, Reflect.construct(Set, [], Object).add].join()" to "throws TypeError",
    )

    /** #270 */
    @Test
    fun anIteratorReachesWhatIsAddedAfterTheLastEntryWasDeleted() = assertAnswers(
        "var seen = [], todo = new Set([1, 2]); for (var n of todo) { seen.push(n); todo.delete(n); if (n < 5) todo.add(n + 1) } seen.join()" to "1,2,3,4,5",
        "var m = new Map([[1], [2]]), keys = []; for (var k of m.keys()) { keys.push(k); if (k === 2) { m.delete(2); m.set(3) } } keys.join()" to "1,2,3",
        "var s = new Set([1]), seen = []; s.forEach(v => { seen.push(v); s.delete(v); if (v < 4) s.add(v + 1) }); seen.join() + s.size" to "1,2,3,40",
        "var m = new Map([[1, 1]]), seen = []; for (var [k] of m.entries()) { seen.push(k); m.delete(k); if (k < 3) { m.set(9); m.delete(9); m.set(k + 1) } } seen.join()" to "1,2,3",
        "var s = new Set([1, 2, 3]), i = s.values(); i.next(); s.delete(3); s.delete(2); s.add(4); s.delete(1); s.add(5); [...i].join() + '|' + [...s].join()" to "4,5|4,5",
        "var s = new Set([1, 2]), i = s.values(); i.next(); s.clear(); s.add(3); s.delete(3); s.add(4); [...i].join() + '|' + [...s].join()" to "4|4",
        "var s = new Set([1]), i = s.values(); s.delete(1); i.next().done + ',' + (s.add(2), i.next().done)" to "true,true",
    )

    /** #279, #280 */
    @Test
    fun theSetMethodsFollowTheSetRecord() = assertAnswers(
        """var like = { size: 1, has: v => v === 3, keys() { var done = false; return { next() { var r = { value: 3, done }; done = true; return r } } } };
           var s = new Set([1, 2]); [[...s.union(like)], [...s.intersection(like)], [...s.difference(like)], [...s.symmetricDifference(like)], s.isSubsetOf(like), s.isSupersetOf(like), s.isDisjointFrom(like)].join('|')""" to
            "1,2,3||1,2|1,2,3|false|false|true",
        "new Set([1]).union({ size: -1, has() {}, keys() {} })" to "throws RangeError",
        "new Set([1]).union({ size: NaN, has() {}, keys() {} })" to "throws TypeError",
        "new Set([1]).union({ size: 1, has() {}, keys: () => 5 })" to "throws TypeError",
        "new Set([1]).union([1])" to "throws TypeError",
        "new Set([1]).isSupersetOf({ size: 5, has() {}, keys() { return { next() { return { value: 1, done: false } } } } })" to "false",
        "new Set([1]).isSupersetOf({ size: Infinity, has() {}, keys() { throw 1 } })" to "false",
        "var log = []; new Set([1]).union({ get size() { log.push('size'); return { valueOf() { log.push('valueOf'); return 1 } } }, get has() { log.push('has'); return () => 1 }, get keys() { log.push('keys'); return () => ({ get next() { log.push('next'); return () => ({ done: log.push('step') > 6 }) } }) } }); log.join()" to "size,valueOf,has,keys,next,step,step",
        "new Set([1, 2]).symmetricDifference({ size: 9, has() { throw 1 }, keys: () => [2, 3, 3][Symbol.iterator]() }).size" to "2",
        "var s = new Set([1, 2, 3]); [...s.intersection({ size: 5, has(v) { s.delete(v); return true }, keys() {} })].join() + '|' + s.size" to "1,2,3|0",
        "var s = new Set([1, 2, 3]); [...s.difference({ size: 5, has(v) { s.delete(v); return false }, keys() {} })].join() + '|' + s.size" to "1,2,3|0",
        "[...new Set([0, 1]).difference(new Set([-0]))].join() + Object.is([...new Set().union(new Set([-0]))][0], 0)" to "1true",
    )

    /** #267, #295 */
    @Test
    fun thePromiseCombinatorsCheckResolveFirst() = assertAnswers(
        settled("Promise.allSettled([1, Promise.reject(2)])") to "ok [{\"status\":\"fulfilled\",\"value\":1},{\"status\":\"rejected\",\"reason\":2}]",
        settled("(C.resolve = 1, Promise.all.call(C, []))") to "TypeError",
        settled("(C.resolve = 1, Promise.race.call(C, { get [Symbol.iterator]() { throw new RangeError() } }))") to "TypeError",
        settled("(C.resolve = 1, Promise.any.call(C, []))") to "TypeError",
        settled("Promise.all.call(C, [])") to "TypeError",
        settled("(C.resolve = () => { throw new RangeError('orig') }, Promise.all.call(C, { [Symbol.iterator]: () => ({ next: () => ({ value: 1, done: false }), return: 5 }) }))") to "RangeError",
        settled("(C.resolve = () => { throw new RangeError('orig') }, Promise.race.call(C, { [Symbol.iterator]: () => ({ next: () => ({ value: 1, done: false }), return() { throw 1 } }) }))") to "RangeError",
        settled("Promise.all([1, Promise.resolve(2)])") to "ok [1,2]",
        settled("Promise.any([Promise.reject(1), 2])") to "ok 2",
        settled("Promise.any([])") to "AggregateError",
        settled("Promise.race([1, 2])") to "ok 1",
    )

    private fun settled(promise: String) =
        "function C(executor) { return new Promise(executor) } var out = 'pending'; ($promise).then(v => { out = 'ok ' + JSON.stringify(v) }, e => { out = e.name }); ({ toString: () => out })"
}
