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

    /**
     * Whether the platform knows named zones. In a browser it does once an engine module has loaded
     * `@js-joda/timezone`, and the suites of the engines test the names there.
     */
    private val hasZones = "Asia/Tokyo" in TimeZone.availableZoneIds

    private fun namesAZone(options: String): Boolean = Regex("timeZone=s([A-Za-z]*)").find(options)?.groupValues?.get(1)
        .let { it != null && it != "" && !it.equals("utc", ignoreCase = true) }

    @Test
    fun everyCaseFormatsAsIcuDoes() {
        val failures = mutableListOf<String>()
        var count = 0
        for (line in EN_US_DATE_ORACLE.joinToString("\n").lineSequence()) {
            count++
            val (time, method, options, expected) = line.split('|')
            if (!hasZones && namesAZone(options)) continue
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
        if (!hasZones) return
        val time = 1000000000000.0
        val format = EnUsDateFormat.resolve(null, EnUsDateFormat.Kind.DATE_AND_TIME, TimeZone.of("Asia/Tokyo"))
        assertEquals("9/9/2001, 10:46:40 AM", format.format(time))
        val named = MapOptionReader(mapOf("timeStyle" to "full"))
        assertEquals("10:46:40 AM Japan Standard Time", EnUsDateFormat.resolve(named, EnUsDateFormat.Kind.TIME, TimeZone.of("Asia/Tokyo")).format(time))
        assertEquals("1:46:40 AM Coordinated Universal Time", EnUsDateFormat.resolve(named, EnUsDateFormat.Kind.TIME, TimeZone.of("Z")).format(time))
        assertEquals("7:16:40 AM GMT+05:30", EnUsDateFormat.resolve(named, EnUsDateFormat.Kind.TIME, TimeZone.of("+05:30")).format(time))
    }

    /** The names go with the time, and any name of a zone does. The offsets are given, so no zone data matters. */
    @Test
    fun aZoneHasTheNamesOfItsTime() {
        fun long(id: String, millis: Long, minutes: Int) = EnUsDateData.zone(id)!!.long(millis, minutes * 60)
        val july2007 = 1183248000000
        val july2026 = 1782864000000
        assertEquals("Moscow Summer Time", long("europe/moscow", july2007, 240))
        assertEquals("Moscow Standard Time", long("w-su", july2026, 180))
        assertEquals("CDT", EnUsDateData.zone("america/cancun")!!.short(1277942400000, -300 * 60))
        assertEquals("EST", EnUsDateData.zone("america/cancun")!!.short(july2026, -300 * 60))
        assertEquals("India Standard Time", long("asia/calcutta", july2026, 330))
        assertEquals("Pacific Time", EnUsDateData.zone("america/vancouver")!!.longGeneric)
        assertEquals(null, long("america/new_york", -1000000000000, -300))
    }

    @Test
    fun aZoneNameIgnoresTheCaseOfAsciiOnly() {
        assertEquals("!RangeError", format(0.0, "a", mapOf("timeZone" to "Asia/To\u212Ayo")))
        assertEquals("!RangeError", format(0.0, "a", mapOf("timeZone" to "+24:00")))
        assertEquals("11:59:00 PM", format(0.0, "t", mapOf("timeZone" to "+23:59")))
        assertEquals("12:01:00 AM", format(0.0, "t", mapOf("timeZone" to "-23:59")))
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
