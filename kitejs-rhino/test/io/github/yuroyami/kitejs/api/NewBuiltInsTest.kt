/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import kotlin.test.Test
import kotlin.test.assertEquals

/** The built-ins of ECMAScript 2026 and the web's text and microtask globals. The answers are V8's. */
class NewBuiltInsTest {

    @Test
    fun mapsInsertWhatIsMissing() = assertAnswers(
        "var m = new Map([['a', 1]]); [m.getOrInsert('a', 2), m.getOrInsert('b', 3), m.get('b'), m.size].join()" to "1,3,3,2",
        "var m = new Map(); [m.getOrInsertComputed('k', k => k + '!'), m.getOrInsertComputed('k', () => { throw 1 })].join()" to "k!,k!",
        "var m = new Map(); var seen; m.getOrInsertComputed(-0, k => { seen = 1 / k; return 1 }); [seen, 1 / [...m.keys()][0]].join()" to "Infinity,Infinity",
        "var m = new Map(); m.getOrInsertComputed('k', () => { m.set('k', 'inner'); return 'outer' }) + m.get('k') + m.size" to "outerouter1",
        "new Map([['a', 1]]).getOrInsertComputed('a', 5)" to "throws TypeError",
        "var m = new Map([['u', undefined]]); String(m.getOrInsert('u', 1)) + m.getOrInsert('n') + m.has('n')" to "undefinedundefinedtrue",
        "Map.prototype.getOrInsert.length + ',' + Map.prototype.getOrInsertComputed.length + Map.prototype.getOrInsert.name" to "2,2getOrInsert",
        "Map.prototype.getOrInsert.call(new WeakMap(), {}, 1)" to "throws TypeError",
        "var k = {}, w = new WeakMap(); [w.getOrInsert(k, 1), w.getOrInsert(k, 2), w.getOrInsertComputed({}, x => typeof x)].join()" to "1,1,object",
        "var ran = 0; try { new WeakMap().getOrInsertComputed(1, () => ran++) } catch (e) { e.name + ran }" to "TypeError0",
        "var k = {}, w = new WeakMap([[k, null]]); String(w.getOrInsert(k, 2))" to "null",
    )

    @Test
    fun bytesBecomeText() = assertAnswers(
        "new Uint8Array([72, 101, 108, 108, 111]).toBase64()" to "SGVsbG8=",
        "new Uint8Array([251, 255]).toBase64({ alphabet: 'base64url', omitPadding: true }) + new Uint8Array([251, 255]).toBase64()" to "-_8+/8=",
        "new Uint8Array([0, 15, 255]).toHex() + new Uint8Array().toHex() + new Uint8Array().toBase64()" to "000fff",
        "new Uint8Array([1,2,3,4]).subarray(1, 3).toHex()" to "0203",
        "new Uint8Array(1).toBase64({ alphabet: 'other' })" to "throws TypeError",
        "Uint8Array.prototype.toHex.call(new Int8Array(1))" to "throws TypeError",
        "'toBase64' in Int8Array.prototype" to "false",
        "Uint8Array.fromBase64('SGVsbG8=').join() + '|' + Uint8Array.fromBase64(' S G\\nVsbG8 ').join()" to "72,101,108,108,111|72,101,108,108,111",
        "Uint8Array.fromBase64('-_8', { alphabet: 'base64url' }).join()" to "251,255",
        "Uint8Array.fromBase64('SGVsbG9=', { lastChunkHandling: 'strict' })" to "throws SyntaxError",
        "Uint8Array.fromBase64('SGVsbG9=').join()" to "72,101,108,108,111",
        "Uint8Array.fromBase64('SGVsbG8', { lastChunkHandling: 'strict' })" to "throws SyntaxError",
        "Uint8Array.fromBase64('SGVsbG8', { lastChunkHandling: 'stop-before-partial' }).join()" to "72,101,108",
        "Uint8Array.fromBase64('SGVsbG8=', { lastChunkHandling: 'stop-before-partial' }).join()" to "72,101,108,108,111",
        "Uint8Array.fromBase64('SGVsbA=', { lastChunkHandling: 'stop-before-partial' }).join()" to "72,101,108",
        "Uint8Array.fromBase64('A')" to "throws SyntaxError",
        "Uint8Array.fromBase64('AA==A')" to "throws SyntaxError",
        "Uint8Array.fromBase64('=')" to "throws SyntaxError",
        "Uint8Array.fromBase64('AA=')" to "throws SyntaxError",
        "Uint8Array.fromBase64(5)" to "throws TypeError",
        "Uint8Array.fromBase64('AA', 5)" to "throws TypeError",
        "Uint8Array.fromHex('00ffAb').join()" to "0,255,171",
        "Uint8Array.fromHex('0')" to "throws SyntaxError",
        "Uint8Array.fromHex('0g')" to "throws SyntaxError",
        "var a = new Uint8Array(4); var r = a.setFromBase64('SGVsbG8='); a.join() + '|' + JSON.stringify(r)" to "72,101,108,0|{\"read\":4,\"written\":3}",
        "var a = new Uint8Array(3); var r = a.setFromBase64('SGVsbG8='); a.join() + '|' + JSON.stringify(r)" to "72,101,108|{\"read\":4,\"written\":3}",
        "var a = new Uint8Array(9); var r = a.setFromBase64('SGVsbG8= '); a.join() + '|' + JSON.stringify(r)" to "72,101,108,108,111,0,0,0,0|{\"read\":9,\"written\":5}",
        "var a = new Uint8Array(5); try { a.setFromBase64('SGVs!') } catch (e) { e.name + a.join() }" to "SyntaxError72,101,108,0,0",
        "var a = new Uint8Array(3); try { a.setFromHex('0102zz') } catch (e) { e.name + a.join() }" to "SyntaxError1,2,0",
        "var a = new Uint8Array(2); JSON.stringify(a.setFromHex('010203')) + a.join()" to "{\"read\":4,\"written\":2}1,2",
        "var a = new Uint8Array(0); JSON.stringify(a.setFromBase64('!!')) " to "{\"read\":0,\"written\":0}",
    )

    @Test
    fun stacksLetGoInReverse() = assertAnswers(
        "var log = []; var s = new DisposableStack(); s.defer(() => log.push('d')); s.adopt(5, v => log.push(v)); s.use({ [Symbol.dispose]() { log.push('u') } }); s.dispose(); s.dispose(); log.join() + s.disposed" to "u,5,dtrue",
        "var s = new DisposableStack(); s.defer(() => { throw 1 }); s.defer(() => { throw 2 }); s.defer(() => { throw 3 }); try { s.dispose() } catch (e) { [e instanceof SuppressedError, e.error, e.suppressed.error, e.suppressed.suppressed].join() }" to "true,1,2,3",
        "var s = new DisposableStack(); s.dispose(); s.defer(() => 1)" to "throws ReferenceError",
        "var s = new DisposableStack(); [s.use(null), s.use(undefined)].map(String).join()" to "null,undefined",
        "new DisposableStack().use({})" to "throws TypeError",
        "new DisposableStack().use(5)" to "throws TypeError",
        "DisposableStack()" to "throws TypeError",
        "new DisposableStack().adopt(1)" to "throws TypeError",
        "var n = 0; var s = new DisposableStack(); s.defer(() => n++); var t = s.move(); s.dispose(); var before = n; t.dispose(); [s.disposed, before, n, t instanceof DisposableStack].join()" to "true,0,1,true",
        "var s = new DisposableStack(); s[Symbol.dispose] === s.dispose" to "true",
        "Object.prototype.toString.call(new DisposableStack()) + Object.prototype.toString.call(new AsyncDisposableStack())" to "[object DisposableStack][object AsyncDisposableStack]",
        "DisposableStack.prototype.dispose.call(new AsyncDisposableStack())" to "throws TypeError",
        "typeof Symbol.dispose + Symbol.asyncDispose.toString() + Object.isFrozen(Symbol.dispose)" to "symbolSymbol(Symbol.asyncDispose)true",
        "var e = new SuppressedError(1, 2, 'm'); [e.name, e.message, e.error, e.suppressed, SuppressedError.length, e instanceof Error, Object.keys(e).length, Object.getPrototypeOf(SuppressedError) === Error].join()" to "SuppressedError,m,1,2,3,true,0,true",
        "'message' in Object.getOwnPropertyDescriptors(new SuppressedError(1, 2))" to "false",
        "var closed = 0; var it = { __proto__: Iterator.prototype, return() { closed++ } }; String(it[Symbol.dispose]()) + closed" to "undefined1",
        "function* g() { try { yield 1 } finally { closed = true } } var closed; var it = g(); it.next(); it[Symbol.dispose](); closed" to "true",
    )

    @Test
    fun sumsAreExact() = assertAnswers(
        "Math.sumPrecise([1e20, 0.1, -1e20])" to "0.1",
        "Math.sumPrecise([0.1, 0.2, 0.3])" to "0.6",
        "Math.sumPrecise([])  === 0 && 1 / Math.sumPrecise([])" to "-Infinity",
        "1 / Math.sumPrecise([-0, -0])" to "-Infinity",
        "1 / Math.sumPrecise([-0, 0])" to "Infinity",
        "1 / Math.sumPrecise([1, -1])" to "Infinity",
        "Math.sumPrecise([1e308, 1e308, -1e308])" to "1e+308",
        "Math.sumPrecise([1e308, 1e308])" to "Infinity",
        "Math.sumPrecise([-1e308, -1e308])" to "-Infinity",
        "Math.sumPrecise([Infinity, -Infinity])" to "NaN",
        "Math.sumPrecise([Infinity, 1])" to "Infinity",
        "Math.sumPrecise([NaN, 1])" to "NaN",
        "Math.sumPrecise([5e-324, 5e-324])" to "1e-323",
        "Math.sumPrecise([2.2250738585072014e-308, -5e-324])" to "2.225073858507201e-308",
        "Math.sumPrecise([1, 2 ** -53])" to "1",
        "Math.sumPrecise([1, 2 ** -53, 2 ** -1074])" to "1.0000000000000002",
        "Math.sumPrecise([1 + 2 ** -52, 2 ** -53])" to "1.0000000000000004",
        "Math.sumPrecise([1.7976931348623157e308, 9.979201547673598e291])" to "1.7976931348623157e+308",
        "Math.sumPrecise([1.7976931348623157e308, 9.979201547673599e291])" to "Infinity",
        "Math.sumPrecise([-3, 5e-324])" to "-3",
        "Math.sumPrecise([1, 2, 3])" to "6",
        "Math.sumPrecise([1, '2'])" to "throws TypeError",
        "Math.sumPrecise([1n])" to "throws TypeError",
        "Math.sumPrecise()" to "throws TypeError",
        "Math.sumPrecise(5)" to "throws TypeError",
        "var closed = 0; try { Math.sumPrecise({ [Symbol.iterator]() { return { next: () => ({ value: 'x' }), return() { closed++ } } } }) } catch (e) { e.name + closed }" to "TypeError1",
        "var x = 1, s = 0n, a = []; function r() { x = (x * 48271) % 2147483647; return x } for (var i = 0; i < 2000; i++) a.push((r() - 1073741823) * 2 ** (r() % 200 - 100)); var out = []; for (var n = 1; n < 2000; n += 97) out.push(Math.sumPrecise(a.slice(0, n))); out.join()" to "-2.1266691807093432e+37,1.9387023563826652e+37,5.385848800185541e+37,3.076883076619307e+38,3.0472465823522638e+38,3.0285847292176357e+38,4.367394099642006e+38,5.2859482325611404e+38,1.0913417457398182e+39,1.0906062765465614e+39,9.348691400902997e+38,9.108697954257726e+38,6.661443170995293e+38,3.4672647593094515e+38,1.935343982052577e+38,2.606873491123285e+38,5.5261693258216356e+38,2.824550662396971e+38,-1.1017545399412604e+38,1.6094288647512886e+38,1.5959634086880216e+38",
    )

    @Test
    fun rawJsonAndSources() = assertAnswers(
        "JSON.stringify({ a: JSON.rawJSON('12345678901234567890'), b: [JSON.rawJSON('\"x\"')] })" to "{\"a\":12345678901234567890,\"b\":[\"x\"]}",
        "JSON.stringify([JSON.rawJSON('1.0')], null, 2)" to "[\n  1.0\n]",
        "var r = JSON.rawJSON('1'); [JSON.isRawJSON(r), JSON.isRawJSON({ rawJSON: '1' }), JSON.isRawJSON(), Object.isFrozen(r), Object.getPrototypeOf(r), Object.keys(r), r.rawJSON].join()" to "true,false,false,true,,rawJSON,1",
        "JSON.rawJSON('{}')" to "throws SyntaxError",
        "JSON.rawJSON('')" to "throws SyntaxError",
        "JSON.rawJSON(' 1')" to "throws SyntaxError",
        "JSON.rawJSON('1 2')" to "throws SyntaxError",
        "JSON.rawJSON(undefined)" to "throws SyntaxError",
        "JSON.rawJSON(Symbol())" to "throws TypeError",
        "var seen = []; JSON.parse('{\"a\": 1.0, \"b\": [2e1, \"\\\\u0041\", {\"c\": null}], \"d\": true}', function (k, v, c) { seen.push(k + ':' + JSON.stringify(c)); return v }); seen.join()" to "a:{\"source\":\"1.0\"},0:{\"source\":\"2e1\"},1:{\"source\":\"\\\"\\\\u0041\\\"\"},c:{\"source\":\"null\"},2:{},b:{},d:{\"source\":\"true\"},:{}",
        "JSON.parse(' -0 ', (k, v, c) => c.source)" to "-0",
        "JSON.parse('[1, 2]', function (k, v, c) { if (k === '0') this[1] = 3; return k === '1' ? String(c.source) : v }).join()" to "1,undefined",
        "JSON.parse('{\"a\":1,\"a\":2}', (k, v, c) => k ? c.source : v).a" to "2",
        "JSON.parse('[[1],[2]]', function (k, v, c) { if (k === '0' && Array.isArray(v)) this[1] = [2]; return typeof v === 'number' ? String(c.source) : v }).join()" to "1,undefined",
        "JSON.parse('12345678901234567890', (k, v, c) => BigInt(c.source)) === 12345678901234567890n" to "true",
        "JSON.parse.length + JSON.rawJSON.name" to "2rawJSON",
    )

    @Test
    fun webConversions() = assertAnswers(
        "btoa('Hello') + atob('SGVsbG8=')" to "SGVsbG8=Hello",
        "atob(' SGVs bG8 ')" to "Hello",
        "atob('SGVsbG8')" to "Hello",
        "atob('ab=')" to "throws InvalidCharacterError",
        "atob('a')" to "throws InvalidCharacterError",
        "atob('ab===')" to "throws InvalidCharacterError",
        "atob('=')" to "throws InvalidCharacterError",
        "atob('')" to "",
        "btoa('')" to "",
        "atob('!')" to "throws InvalidCharacterError",
        "btoa('\\u0100')" to "throws InvalidCharacterError",
        "atob('/+8=').charCodeAt(0)" to "255",
        "atob()" to "throws TypeError",
        "btoa()" to "throws TypeError",
        "btoa(null)" to "bnVsbA==",
        "atob('-_')" to "throws InvalidCharacterError",
        "try { btoa('\\u0100') } catch (e) { e.name }" to "InvalidCharacterError",
        "typeof queueMicrotask + queueMicrotask.length + String(queueMicrotask(() => {}))" to "function1undefined",
        "queueMicrotask(5)" to "throws TypeError",
        "queueMicrotask()" to "throws TypeError",
    )

    @Test
    fun stacksThatWait() = assertAnswers(
        "var log = []; queueMicrotask(() => log.push('m')); Promise.resolve().then(() => log.push('p')); log.push('s'); ({ toString: () => log.join() })" to "s,m,p",
        "var log = []; var s = new AsyncDisposableStack(); s.defer(() => log.push('d')); s.adopt(1, async v => { await 0; log.push('a' + v) }); s.use({ async [Symbol.asyncDispose]() { log.push('u'); await 0; log.push('v') } }); s.disposeAsync().then(v => log.push(String(v))); log.push(s.disposed); ({ toString: () => log.join() })" to "u,true,v,a1,d,undefined",
        "var log = []; var s = new AsyncDisposableStack(); s.defer(async () => { throw 1 }); s.defer(() => { throw 2 }); s.disposeAsync().catch(e => log.push(e.name, e.error, e.suppressed)); ({ toString: () => log.join() })" to "SuppressedError,1,2",
        "var log = []; var s = new AsyncDisposableStack(); s.use({ [Symbol.dispose]() { log.push('sync'); return { then() { log.push('never') } } } }); s.disposeAsync().then(() => log.push('end')); ({ toString: () => log.join() })" to "sync,end",
        "var log = []; var s = new AsyncDisposableStack(); s.use({ [Symbol.dispose]() { throw 7 } }); s.disposeAsync().catch(e => log.push(e)); ({ toString: () => log.join() })" to "7",
        "var log = []; var s = new AsyncDisposableStack(); s.disposeAsync().then(() => log.push('end')); Promise.resolve().then(() => log.push(1)).then(() => log.push(2)); ({ toString: () => log.join() })" to "end,1,2",
        "var log = []; var s = new AsyncDisposableStack(); s.use(null); s.disposeAsync().then(() => log.push('end')); Promise.resolve().then(() => log.push(1)).then(() => log.push(2)).then(() => log.push(3)); ({ toString: () => log.join() })" to "1,end,2,3",
        "var log = []; var s = new AsyncDisposableStack(); s.use(null); s.defer(() => {}); s.use(undefined); s.disposeAsync().then(() => log.push('end')); Promise.resolve().then(() => log.push(1)).then(() => log.push(2)).then(() => log.push(3)); ({ toString: () => log.join() })" to "1,end,2,3",
        "var log = []; AsyncDisposableStack.prototype.disposeAsync.call({}).catch(e => log.push(e.name)); ({ toString: () => log.join() })" to "TypeError",
        "var log = []; var s = new AsyncDisposableStack(); s.disposeAsync(); s.disposeAsync().then(() => log.push('again')); try { s.move() } catch (e) { log.push(e.name) }; ({ toString: () => log.join() })" to "ReferenceError,again",
        "var log = []; log.push(AsyncDisposableStack.prototype[Symbol.asyncDispose] === AsyncDisposableStack.prototype.disposeAsync, AsyncDisposableStack.prototype.disposeAsync.name); ({ toString: () => log.join() })" to "true,disposeAsync",
        "var log = []; async function* g() { try { yield 1 } finally { log.push('closed') } } var it = g(); it.next().then(() => it[Symbol.asyncDispose]()).then(v => log.push(String(v))); ({ toString: () => log.join() })" to "closed,undefined",
        "var log = []; var a = Object.getPrototypeOf(Object.getPrototypeOf(async function* () {}.prototype)); a[Symbol.asyncDispose].call({}).then(v => log.push(String(v))); a[Symbol.asyncDispose].call({ return() { throw 4 } }).catch(e => log.push(e)); ({ toString: () => log.join() })" to "undefined,4",
    )

    @Test
    fun anErrorInAMicrotaskReachesTheHost() {
        val reasons = ArrayList<String>()
        KiteJs(Rhino) { onUnhandledRejection = { reasons += it.toString() } }.use { js ->
            js.evaluate("var log = []; queueMicrotask(() => { throw new RangeError('late') }); queueMicrotask(() => log.push('ran')); 1")
            assertEquals("ran", js.evaluate("log.join()").asString())
            assertEquals(listOf("RangeError: late"), reasons)
        }
    }
}
