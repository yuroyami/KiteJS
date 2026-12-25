/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.testkit

import io.github.yuroyami.kitejs.api.JsEngine
import io.github.yuroyami.kitejs.api.KiteJsConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.TestResult
import kotlinx.datetime.TimeZone

/**
 * `toLocaleString`, `toLocaleDateString` and `toLocaleTimeString` on dates print what
 * `Intl.DateTimeFormat("en-US", options)` does, on every engine, and ignore the locale.
 */
public abstract class LocaleDatesContract<C : KiteJsConfig>(engine: JsEngine<C>) : EngineContract<C>(engine) {

    @Test
    public fun datesPrintAsEnUsWhateverTheLocale(): TestResult = withEngine({ timeZone = TimeZone.UTC }) { js ->
        js.evaluate("var d = new Date(1000000000000)")
        assertEquals("9/9/2001, 1:46:40 AM", js.evaluate("d.toLocaleString()").asString())
        assertEquals("9/9/2001, 1:46:40 AM", js.evaluate("d.toLocaleString('de-DE')").asString())
        assertEquals("9/9/2001", js.evaluate("d.toLocaleDateString('en-US')").asString())
        assertEquals("1:46:40 AM", js.evaluate("d.toLocaleTimeString(undefined, {})").asString())
        assertEquals("Invalid Date", js.evaluate("new Date(NaN).toLocaleString('en', null)").asString())
        assertEquals("9/9/2001, 1:46:40 AM", js.evaluate("[d].toLocaleString()").asString())
        assertEquals(
            "toLocaleString 0 true,toLocaleDateString 0 true,toLocaleTimeString 0 true",
            js.evaluate(
                "['toLocaleString', 'toLocaleDateString', 'toLocaleTimeString'].map(function (n) { var f = Date.prototype[n];" +
                    " return [f.name, f.length, /\\[native code\\]/.test(String(f))].join(' ') }).join()",
            ).asString(),
        )
    }

    @Test
    public fun theOptionsOfIntlDateTimeFormatApply(): TestResult = withEngine({ timeZone = TimeZone.UTC }) { js ->
        js.evaluate("var d = new Date(1000000000000)")
        assertEquals(
            "Sunday, September 9, 2001 at 1:46 AM",
            js.evaluate("d.toLocaleString('en', { dateStyle: 'full', timeStyle: 'short' })").asString(),
        )
        assertEquals("Sep 9, 2001", js.evaluate("d.toLocaleDateString('en', { year: 'numeric', month: 'short', day: 'numeric' })").asString())
        assertEquals("01:46", js.evaluate("d.toLocaleTimeString('en', { hour: '2-digit', minute: '2-digit', hour12: false })").asString())
        assertEquals("9/8/2001, 9:46:40 PM", js.evaluate("d.toLocaleString('en', { timeZone: 'America/New_York' })").asString())
        assertEquals("9:46:40 PM EDT", js.evaluate("d.toLocaleTimeString('en', { timeZone: 'america/new_york', timeZoneName: 'short' })").asString())
        assertEquals("9:46:40 PM EDT", js.evaluate("d.toLocaleTimeString('en', { timeZone: 'US/Eastern', timeStyle: 'long' })").asString())
        assertEquals("7:16:40 AM India Standard Time", js.evaluate("d.toLocaleTimeString('en', { timeZone: 'Asia/Calcutta', timeStyle: 'full' })").asString())
        assertEquals("8:46:40 PM EST", js.evaluate("d.toLocaleTimeString('en', { timeZone: 'EST', timeStyle: 'long' })").asString())
        assertEquals("8:46:40 PM", js.evaluate("d.toLocaleTimeString('en', { timeZone: '+19:00' })").asString())
        assertEquals("12:00:00 AM GMT+0", js.evaluate("new Date(1768435200000).toLocaleTimeString('en', { timeZone: 'Europe/Lisbon', timeStyle: 'long' })").asString())
        assertEquals("1:46:40 AM UTC", js.evaluate("d.toLocaleTimeString('en', { timeZone: 'GMT+0', timeStyle: 'long' })").asString())
        assertEquals("9/9/2001", js.evaluate("Array.prototype[1] = { year: 'numeric' }; var s = d.toLocaleDateString(); delete Array.prototype[1]; s").asString())
    }

    @Test
    public fun theZoneOfTheConfigurationIsTheDefault(): TestResult = withEngine({ timeZone = TimeZone.of("Asia/Tokyo") }) { js ->
        assertEquals("9/9/2001, 10:46:40 AM", js.evaluate("new Date(1000000000000).toLocaleString()").asString())
        assertEquals("10:46:40 AM GMT+9", js.evaluate("new Date(1000000000000).toLocaleTimeString('ja', { timeStyle: 'long' })").asString())
    }

    @Test
    public fun badDateOptionsThrowCatchableErrorsAndAreReadInOrder(): TestResult = withEngine { js ->
        js.evaluate("var d = new Date(0); function nameOf(f) { try { return f() } catch (e) { return e.name || e } }")
        assertEquals("RangeError", js.evaluate("nameOf(function () { return d.toLocaleString('en', { month: 'bogus' }) })").asString())
        assertEquals("RangeError", js.evaluate("nameOf(function () { return d.toLocaleString('en', { timeZone: 'Mars/Olympus' }) })").asString())
        assertEquals("TypeError", js.evaluate("nameOf(function () { return d.toLocaleString('en', { dateStyle: 'full', year: 'numeric' }) })").asString())
        assertEquals("TypeError", js.evaluate("nameOf(function () { return d.toLocaleDateString('en', { timeStyle: 'full' }) })").asString())
        assertEquals("TypeError", js.evaluate("nameOf(function () { return d.toLocaleString('en', null) })").asString())
        assertEquals("boom", js.evaluate("nameOf(function () { return d.toLocaleString('en', { get era() { throw 'boom' } }) })").asString())
        assertEquals("TypeError", js.evaluate("nameOf(function () { return Date.prototype.toLocaleString.call(1) })").asString())
        assertEquals(
            "localeMatcher,calendar,numberingSystem,hour12,hourCycle,timeZone,weekday,era,year,month,day,dayPeriod,hour," +
                "minute,second,fractionalSecondDigits,timeZoneName,formatMatcher,dateStyle,timeStyle",
            js.evaluate(
                "var seen = []; d.toLocaleString('en', new Proxy({}, { get: function (t, k) { seen.push(k); } })); seen.join()",
            ).asString(),
        )
    }
}
