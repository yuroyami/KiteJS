/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** `JSON.stringify` writes one buffer; these pin the text around the members it takes back. */
class JsonFunctionsTest {
    @Test
    fun valuesWithoutTextAreLeftOut() = assertAnswers(
        "JSON.stringify({ a: undefined, b: 1, c() {}, d: Symbol(), e: 2 })" to """{"b":1,"e":2}""",
        "JSON.stringify({ a: 1, b: undefined })" to """{"a":1}""",
        "JSON.stringify({ a: undefined })" to "{}",
        "JSON.stringify({ a: undefined }, null, 2)" to "{}",
        "JSON.stringify([undefined, () => 1, null, NaN, -0])" to "[null,null,null,null,0]",
        "JSON.stringify(undefined)" to "undefined",
        "JSON.stringify([], null, 2) + JSON.stringify({}, null, 2)" to "[]{}",
    )

    @Test
    fun indentsNestedContainers() = assertAnswers(
        "JSON.stringify({ a: [1, { b: undefined, c: 'x' }], d: {} }, null, 2)" to
            "{\n  \"a\": [\n    1,\n    {\n      \"c\": \"x\"\n    }\n  ],\n  \"d\": {}\n}",
    )

    @Test
    fun quotesOnlyWhatNeedsIt() = assertAnswers(
        "JSON.stringify('a\\\"\\\\\\b\\f\\n\\r\\t\\u0001é')" to """"a\"\\\b\f\n\r\t\u0001é"""",
        "JSON.stringify('\\ud83d\\ude00') === '\"\\ud83d\\ude00\"'" to "true",
        "JSON.stringify('\\ud83d') + JSON.stringify('\\ude00x') + JSON.stringify('\\ud83d\\ud83d\\ude00').length" to
            """"\ud83d""\ude00x"10""",
    )

    @Test
    fun aCycleIsATypeErrorAndARepeatIsNot() = assertAnswers(
        "var a = []; a[0] = a; JSON.stringify(a)" to "throws TypeError",
        "var s = Symbol('a'), a = Object(s), b = Object(s); a.x = b; JSON.stringify(a)" to """{"x":{}}""",
        "var a = {}; JSON.stringify([a, a, { a }])" to """[{},{},{"a":{}}]""",
    )

    /** #321. The time of this grew with the depth, which only a measurement shows. The test checks the text. */
    @Test
    fun aLongTextInsideManyContainersIsWhole() = assertAnswers(
        "var o = 'x'.repeat(1e6); for (var i = 0; i < 100; i++) o = [o]; JSON.stringify(o).length" to "1000202",
    )

    @Test
    fun numbersPrintTheirSignAndTheirZeros() = assertAnswers(
        "(-0.5).toString(2)" to "-0.1",
        "(-0.999).toString(36)" to "-0.zypcdtnwjl",
        "(-255.5).toString(16)" to "-ff.8",
        "(0.0625).toPrecision(5)" to "0.062500",
        "(0.03125).toPrecision(10)" to "0.03125000000",
        "(0.0009765625).toPrecision(8)" to "0.00097656250",
        "(1.5).toPrecision(4) + ' ' + (0).toPrecision(3) + ' ' + (123).toPrecision(5)" to "1.500 0.00 123.00",
    )
}
