/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.RhinoConfig
import kotlinx.datetime.TimeZone
import kotlin.test.Test

/** `Date` where the port or upstream missed a rule of ECMA-262, or of what every other engine parses. */
class DateFunctionsTest {
    private val utc: RhinoConfig.() -> Unit = { timeZone = TimeZone.UTC }

    @Test
    fun timeClipGivesNoNegativeZero() = assertAnswers(
        "Object.is(new Date(-0.5).getTime(), 0)" to "true",
        "Object.is(new Date(-0).getTime(), 0)" to "true",
        "new Date(-1.5).getTime()" to "-1",
        "new Date(1.5).getTime()" to "1",
    )

    @Test
    fun toPrimitiveWantsAnObject() = assertAnswers(
        "Date.prototype[Symbol.toPrimitive].call(1, 'number')" to "throws TypeError",
        "Date.prototype[Symbol.toPrimitive].call(undefined, 'number')" to "throws TypeError",
        "Date.prototype[Symbol.toPrimitive].call(null, 'number')" to "throws TypeError",
        "Date.prototype[Symbol.toPrimitive].call('a', 'number')" to "throws TypeError",
        "Date.prototype[Symbol.toPrimitive].call(Symbol(), 'number')" to "throws TypeError",
        "Date.prototype[Symbol.toPrimitive].call(new Number(1), 'number')" to "1",
        "new Date(5)[Symbol.toPrimitive]('number')" to "5",
    )

    @Test
    fun aSetterOnAnInvalidDateWritesNothing() = assertAnswers(
        *listOf("Hours", "Minutes", "Seconds", "Milliseconds", "Date", "Month").flatMap { listOf("set$it", "setUTC$it") }.map {
            "var d = new Date(NaN), r = d.$it({ valueOf() { d.setTime(0); return 1 } }); r + ' ' + d.getTime()" to "NaN 0"
        }.toTypedArray(),
        "var d = new Date(NaN); d.setUTCFullYear(1971); d.getTime()" to "31536000000",
        "var d = new Date(0); d.setHours(NaN); d.getTime()" to "NaN",
    )

    @Test
    fun setYearRoundsFirst() = assertAnswers(
        "var d = new Date(0); d.setYear(99.5); d.getFullYear()" to "1999",
        "var d = new Date(0); d.setYear(-0.9); d.getFullYear()" to "1900",
        "var d = new Date(0); d.setYear(100); d.getFullYear()" to "100",
        "var d = new Date(0); d.setYear(NaN); d.getFullYear()" to "NaN",
        configure = utc,
    )

    @Test
    fun theLooseParserKnowsTheRangeOfADate() = assertAnswers(
        "Date.parse('Jan 1 300000 GMT')" to "NaN",
        "Date.parse('Jan 1 4294969296')" to "NaN",
        "Date.parse('Jan 1 2020 GMT')" to "1577836800000",
    )

    @Test
    fun theLooseParserReadsZoneOffsets() {
        fun minutes(zone: String, expected: String) =
            "(Date.parse('Jan 1 2020 00:00:00 $zone') - Date.UTC(2020, 0, 1)) / 60000" to expected
        assertAnswers(
            minutes("GMT+0015", "-15"),
            minutes("GMT-0001", "1"),
            minutes("GMT+00:15", "-15"),
            minutes("GMT-00:15", "15"),
            minutes("GMT+3", "-180"),
            minutes("GMT-3:30", "210"),
            minutes("GMT+0530", "-330"),
            minutes("GMT-0830", "510"),
            minutes("GMT+530", "-330"),
            minutes("+0000", "0"),
            minutes("EST", "300"),
            minutes("GMT+0100 (CET)", "-60"),
            "var d = new Date(1847, 3, 10); Date.parse(d.toString()) - d.getTime()" to "0",
        ) { timeZone = TimeZone.UTC }
    }

    @Test
    fun argumentsAreConvertedOnce() = assertAnswers(
        "var log = '', m = (n, v) => ({ valueOf() { log += n; return v } }); Date.UTC(m('y', 1970), m('m', 1), m('d', 1)); log" to "ymd",
        "var log = '', m = (n, v) => ({ valueOf() { log += n; return v } }); new Date(m('y', NaN), m('m', 1)); log" to "ym",
    )

    @Test
    fun zeroOffsetPrintsAPlus() = assertAnswers(
        "new Date(0).toString().includes('GMT+0000')" to "true",
        "new Date(0).toTimeString().includes('GMT+0000')" to "true",
        configure = utc,
    )
}
