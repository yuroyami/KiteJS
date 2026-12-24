/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `BigInt` operators and conversions whose operands are out of the usual range. */
class BigIntFunctionsTest {
    @Test
    fun shiftsAndPowersTakeEveryCount() = assertAnswers(
        "1n >> 2n**40n" to "0",
        "-1n >> 2n**40n" to "-1",
        "5n >> 2n**31n" to "0",
        "-5n >> 3n" to "-1",
        "-8n >> 3n" to "-1",
        "-9n >> 3n" to "-2",
        "8n >> -2n" to "32",
        "1n << -(2n**40n)" to "0",
        "1n << -(2n**31n)" to "0",
        "-1n << -(2n**31n)" to "-1",
        "0n << 2n**40n" to "0",
        "1n ** 2n**40n" to "1",
        "0n ** 2n**40n" to "0",
        "0n ** 0n" to "1",
        "(-1n) ** (2n**40n + 1n)" to "-1",
        "(-1n) ** (2n**40n)" to "1",
        "(-2n) ** 3n" to "-8",
        "2n ** 100n" to "1267650600228229401496703205376",
        "1n << 2n**40n" to "throws RangeError",
        "2n ** 2n**40n" to "throws RangeError",
        "3n ** (2n**30n)" to "throws RangeError",
        "2n ** -1n" to "throws RangeError",
        "try { 1n << 2n**40n } catch (e) { 'caught' }" to "caught",
    )

    @Test
    fun asIntNTakesEveryWidth() = assertAnswers(
        "BigInt.asIntN(2 ** 40, -5n)" to "-5",
        "BigInt.asUintN(2 ** 40, 5n)" to "5",
        "BigInt.asUintN(2 ** 40, -5n)" to "throws RangeError",
        "BigInt.asIntN(3, 4n) + ',' + BigInt.asIntN(3, -4n) + ',' + BigInt.asIntN(3, -5n) + ',' + BigInt.asIntN(3, 3n)" to "-4,-4,3,3",
        "BigInt.asUintN(8, -1n)" to "255",
    )

    @Test
    fun theRadixIsNotTakenModulo2To32() = assertAnswers(
        "(10).toString(4294967306)" to "throws RangeError",
        "(10n).toString(4294967306)" to "throws RangeError",
        "(10).toString(2.9) + (10n).toString(16.5) + (10).toString(undefined)" to "1010a10",
    )

    @Test
    fun longNumbersReadAndPrintInEveryRadix() = assertAnswers(
        "for (var r = 2; r <= 36; r++) { var a = 7n ** 3001n, s = a.toString(r), b = 0n; for (var c of s) b = b * BigInt(r) + BigInt(parseInt(c, r)); if (a !== b) throw r }; 'ok'" to "ok",
        "for (var r = 2; r <= 36; r++) { var p = BigInt(r) ** 4000n; if (p.toString(r) !== '1' + '0'.repeat(4000)) throw r; if ((p - 1n).toString(r) !== (r - 1).toString(r).repeat(4000)) throw r }; 'ok'" to "ok",
        "var a = -(3n ** 40000n); BigInt(String(-a)) === -a" to "true",
        "var a = 3n ** 5000n; BigInt('0x' + a.toString(16)) === a && BigInt('0o' + a.toString(8)) === a && BigInt('0b' + a.toString(2)) === a" to "true",
        "BigInt('1' + '0'.repeat(5000)) === 10n ** 5000n" to "true",
        "BigInt('0'.repeat(5000) + '7')" to "7",
        "BigInt('0x' + '0'.repeat(5000))" to "0",
    )

    @Test
    fun digitsAreAscii() = assertAnswers(
        "BigInt('0x\uFF11')" to "throws SyntaxError",
        "Number('0x\uFF11')" to "NaN",
    )

    @Test
    fun asDoubleReadsAsciiDigitsOnly() = KiteJs(Rhino).use { js ->
        for (text in listOf("0x\uFF11", "0b\u0661", "0x\uFF21")) assertTrue(js.evaluate("'$text'").asDouble().isNaN(), text)
        assertEquals(26.0, js.evaluate("'0x1a'").asDouble())
    }

    @Test
    fun toJsonGetsTheBigInt() = assertAnswers(
        "BigInt.prototype.toJSON = function () { 'use strict'; return typeof this }; JSON.stringify({ a: 1n })" to """{"a":"bigint"}""",
        "Object.defineProperty(BigInt.prototype, 'toJSON', { get() { 'use strict'; var t = typeof this; return () => t } }); JSON.stringify(1n)" to "\"bigint\"",
        "JSON.stringify(1n)" to "throws TypeError",
    )

    @Test
    fun fourWaysToReadANumberAgree() = assertAnswers(
        "['141.0120711', '139.3694662016254', '0.3291213063678535', '5.65865417e-315', '-0', '1e400', '1E-400', '123456789012345678901234567890', '9007199254740993', '2.2250738585072011e-308']" +
            ".filter(s => { var a = [Number(s), parseFloat(s), JSON.parse(s), (0, eval)(s)]; return !a.every(x => Object.is(x, a[0])) }).join()" to "",
        "[parseFloat('.'), parseFloat('-.'), parseFloat('-.5e1x'), parseFloat('1.e2'), parseFloat('1e'), parseFloat('1e+'), parseFloat('+3..2')].join()" to "NaN,NaN,-5,100,1,1,3",
    )

    @Test
    fun aLongNumberPrintsAndReadsBack() = assertAnswers(
        "var ok = true; for (var r = 2; r <= 36; r++) { var x = (BigInt(r) ** 300n - 1n) * 7n + 5n, t = x.toString(r), y = 0n; for (var c of t) y = y * BigInt(r) + BigInt(parseInt(c, r)); ok = ok && x === y } ok" to "true",
        "(10n ** 50n - 1n).toString() === '9'.repeat(50) && (10n ** 2000n).toString() === '1' + '0'.repeat(2000)" to "true",
    )

    @Test
    fun aBigIntHasNoLeadingZero() = assertAnswers(
        "00012n" to "throws SyntaxError",
        "09n" to "throws SyntaxError",
        "0n + 0x0fn" to "15",
    )

    @Test
    fun parseFloatStopsAfterTheExponent() = assertAnswers(
        "[parseFloat('1e5.'), parseFloat('1e5.5'), parseFloat('12e3.4')].join()" to "100000,100000,12000",
    )

    @Test
    fun toStringChecksItsReceiverFirst() = assertAnswers(
        "Number.prototype.toString.call({}, { valueOf() { throw 1 } })" to "throws TypeError",
        "Number.prototype.toString.call('1', 99)" to "throws TypeError",
    )

    @Test
    fun aProxyPassesOnAPrimitiveReceiver() = assertAnswers(
        "Number.prototype.p = new Proxy(function () { 'use strict'; return typeof this }, {}); (5).p()" to "number",
        "Number.prototype.p = new Proxy(function () {}, { apply(t, self) { return typeof self } }); (5).p()" to "number",
    )

    @Test
    fun jsonReadsShortAndLongNumbers() = assertAnswers(
        "JSON.parse('[0,-0,7,-12,123456789,-123456789,1234567890,1.5,1e3]').map(x => Object.is(x, -0) ? '-0' : x).join()" to
            "0,-0,7,-12,123456789,-123456789,1234567890,1.5,1000",
    )
}
