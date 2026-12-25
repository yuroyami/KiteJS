/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api.format

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

/**
 * [EnUsDateFormat] against what the methods of Date printed on ICU for the same times and options,
 * in [EN_US_DATE_ORACLE], and the order it reads its options in.
 */
class EnUsDateFormatTest {

    private fun format(time: Double, method: String, options: Map<String, Any>): String = try {
        val kind = when (method) {
            "a" -> EnUsDateFormat.Kind.DATE_AND_TIME
            "d" -> EnUsDateFormat.Kind.DATE
            else -> EnUsDateFormat.Kind.TIME
        }
        EnUsDateFormat.resolve(MapOptionReader(options), kind, TimeZone.UTC).format(time)
    } catch (e: FormatOptionError) {
        if (e.isTypeError) "!TypeError" else "!RangeError"
    }

    @Test
    fun everyCaseFormatsAsIcuDoes() {
        val failures = mutableListOf<String>()
        var count = 0
        for (line in EN_US_DATE_ORACLE.joinToString("\n").lineSequence()) {
            count++
            val (time, method, options, expected) = line.split('|')
            val actual = try {
                format(time.toDouble(), method, parseOptions(options))
            } catch (e: Throwable) {
                "threw $e"
            }
            if (actual != expected) failures += "$time $method {$options}: expected <$expected> but was <$actual>"
        }
        if (failures.isNotEmpty()) {
            fail("${failures.size} of $count cases differ from ICU:\n" + failures.take(60).joinToString("\n"))
        }
    }

    @Test
    fun theZoneOfTheEngineIsTheDefault() {
        val time = 1000000000000.0
        val format = EnUsDateFormat.resolve(null, EnUsDateFormat.Kind.DATE_AND_TIME, TimeZone.of("Asia/Tokyo"))
        assertEquals("9/9/2001, 10:46:40 AM", format.format(time))
        val named = MapOptionReader(mapOf("timeStyle" to "full"))
        assertEquals("10:46:40 AM Japan Standard Time", EnUsDateFormat.resolve(named, EnUsDateFormat.Kind.TIME, TimeZone.of("Asia/Tokyo")).format(time))
        assertEquals("1:46:40 AM Coordinated Universal Time", EnUsDateFormat.resolve(named, EnUsDateFormat.Kind.TIME, TimeZone.of("Z")).format(time))
        assertEquals("7:16:40 AM GMT+05:30", EnUsDateFormat.resolve(named, EnUsDateFormat.Kind.TIME, TimeZone.of("+05:30")).format(time))
    }

    @Test
    fun optionsAreReadInEcma402Order() {
        val reader = MapOptionReader(emptyMap())
        EnUsDateFormat.resolve(reader, EnUsDateFormat.Kind.DATE_AND_TIME, TimeZone.UTC)
        assertEquals(
            listOf(
                "localeMatcher", "calendar", "numberingSystem", "hour12", "hourCycle", "timeZone", "weekday", "era", "year",
                "month", "day", "dayPeriod", "hour", "minute", "second", "fractionalSecondDigits", "timeZoneName",
                "formatMatcher", "dateStyle", "timeStyle",
            ),
            reader.reads,
        )
    }

    @Test
    fun aStyleWithAFieldIsATypeErrorAndABadZoneARangeError() {
        fun error(vararg options: Pair<String, Any>) =
            assertFailsWith<FormatOptionError> { EnUsDateFormat.resolve(MapOptionReader(mapOf(*options)), EnUsDateFormat.Kind.DATE, TimeZone.UTC) }
        assertEquals(true, error("dateStyle" to "full", "year" to "numeric").isTypeError)
        assertEquals(true, error("timeStyle" to "full").isTypeError)
        assertEquals(false, error("timeZone" to "Mars/Olympus").isTypeError)
    }
}
