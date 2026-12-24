/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** `String` where the port or upstream missed a rule of ECMA-262. */
class StringFunctionsTest {
    @Test
    fun rawAndConcatenatedStringsAreStringsEverywhere() = assertAnswers(
        "new Map([[String.raw`a`, 1]]).get('a')" to "1",
        "new Set([String.raw`a`, 'a']).size" to "1",
        "JSON.stringify([1], null, String.raw`--`)" to "[\n--1\n]",
        "var s = ' '; JSON.stringify([1], null, s + s)" to "[\n  1\n]",
    )

    @Test
    fun aStringHasAMaximumLength() = assertAnswers(
        "var s = 'a'; for (var i = 0; i < 31; i++) s += s; s.length" to "throws RangeError",
        "'a'.padStart(4294967301).length" to "throws RangeError",
        "'a'.padEnd(2 ** 53).length" to "throws RangeError",
        "'a'.repeat(2 ** 30)" to "throws RangeError",
        "'ab'.repeat(2 ** 53)" to "throws RangeError",
        "''.repeat(2 ** 30)" to "",
        "var s = 'a'; for (var i = 0; i < 28; i++) s += s; try { s + s } catch (e) { e.message }" to "Invalid string length",
        "var s = 'a'.repeat(2 ** 24); try { Array(64).join(s) } catch (e) { e.message }" to "Invalid string length",
        "var s = 'a'.repeat(2 ** 24); try { [].join.call({ length: 64 }, s) } catch (e) { e.message }" to "Invalid string length",
    )

    @Test
    fun splitTakesAnUnsignedLimit() = assertAnswers(
        "'abc'.split('', -1)" to "a,b,c",
        "'abc'.split('', 2147483648)" to "a,b,c",
        "'abc'.split('', 2)" to "a,b",
        "'abc'.split('', 0).length" to "0",
    )

    @Test
    fun theEmptyStringIsFoundWithinTheString() = assertAnswers(
        "'abc'.indexOf('', -1)" to "0",
        "'abc'.indexOf('', -Infinity)" to "0",
        "'abc'.indexOf('', 9)" to "3",
    )

    @Test
    fun fromCodePointConvertsOnce() = assertAnswers(
        "var n = 0; String.fromCodePoint({ valueOf() { n++; return 65 } }) + n" to "A1",
        "String.fromCodePoint(1.5)" to "throws RangeError",
        "String.fromCodePoint(-1)" to "throws RangeError",
        "String.fromCodePoint(NaN)" to "throws RangeError",
        "String.fromCodePoint(0x110000)" to "throws RangeError",
        "String.fromCodePoint(-0).charCodeAt(0)" to "0",
    )

    @Test
    fun aPrimitiveArgumentHasNoSymbolMethod() = assertAnswers(
        *listOf("split", "replace", "replaceAll", "search", "match", "matchAll").map {
            "Object.defineProperty(String.prototype, Symbol.$it, { get() { throw 1 }, configurable: true }); typeof 'a,b'.$it(',', '')" to
                if (it.startsWith("replace")) "string" else if (it == "search") "number" else "object"
        }.toTypedArray(),
    )

    @Test
    fun theReceiverIsPassedOnUnchanged() = assertAnswers(
        "var s = new String('a'); s.toString = function () { return 'b,c' }; JSON.stringify(s.split(/,/))" to """["b","c"]""",
        "var s = new String('a'); s.toString = function () { return 'b,c' }; s.replace(/b/, 'X')" to "X,c",
        "String.prototype.split.call(new String('a'), { [Symbol.split](x) { return typeof x } })" to "object",
        "String.prototype.replace.call(new String('a'), { [Symbol.replace](x) { return typeof x } })" to "object",
        "'a'.split({ [Symbol.split](x) { return typeof x } })" to "string",
        "String.prototype.split.call(1, { [Symbol.split](x) { return typeof x } })" to "number",
        "'a'.match({ [Symbol.match](x) { return typeof x } })" to "string",
    )

    @Test
    fun theOldTrimNamesAreTheSameFunctions() = assertAnswers(
        "String.prototype.trimLeft === String.prototype.trimStart" to "true",
        "String.prototype.trimRight === String.prototype.trimEnd" to "true",
        "String.prototype.trimLeft.name + String.prototype.trimRight.name" to "trimStarttrimEnd",
        "Object.keys(String.prototype).length" to "0",
        "''.anchor.length + ''.fontcolor.length + ''.fontsize.length + ''.link.length" to "4",
    )

    @Test
    fun theLastSeparatorOfAJoinIsNotCounted() = assertAnswers(
        "['a'.repeat(5), 'b'].join('x'.repeat(2 ** 20)).length" to "1048582",
        "['a'].join('x'.repeat(2 ** 29 - 24)).length" to "1",
    )

    @Test
    fun aStringObjectWithItsOwnToStringUsesIt() = assertAnswers(
        "var s = new String('abc'); s.toString = () => 'xyz'; [s.slice(1), s.substring(1), s.substr(1), s.charAt(0), s.charCodeAt(0), s.toWellFormed(), String(s)].join()" to
            "yz,yz,yz,x,120,xyz,xyz",
    )
}
