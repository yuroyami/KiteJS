/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api.format

import io.github.yuroyami.kitejs.api.InternalKiteJsApi
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone
import kotlin.math.absoluteValue
import kotlin.math.floor
import kotlin.time.Instant

/**
 * What `Date.prototype.toLocaleString`, `toLocaleDateString` and `toLocaleTimeString` print on
 * every engine: the text `new Intl.DateTimeFormat("en-US", options).format(date)` gives, without an
 * `Intl`.
 *
 * The options are ECMA-402's, read in its order with its coercions and errors (CreateDateTimeFormat).
 * The locale argument is not read: en-US is the only locale there is, as it is for numbers. The
 * layouts are those that ICU picks for the fields that are asked for. For a few sets of fields that
 * no pattern of en-US has, such as an era with a month and no year, ICU's pick depends on the width
 * of each field, and the text here can put them in another order.
 */
@InternalKiteJsApi
public class EnUsDateFormat private constructor(
    private val fields: Fields,
    private val hourCycle: HourCycle,
    private val zone: Zone,
) {

    /** The method that prints: which fields stand in when the options name none. */
    @InternalKiteJsApi
    public enum class Kind { DATE_AND_TIME, DATE, TIME }

    private enum class HourCycle(val isTwelve: Boolean) { H11(true), H12(true), H23(false), H24(false) }

    private enum class Width { NUMERIC, TWO_DIGIT, NARROW, SHORT, LONG }

    private enum class ZoneName { SHORT, LONG, SHORT_OFFSET, LONG_OFFSET, SHORT_GENERIC, LONG_GENERIC }

    /** A zone with rules, or a fixed offset, which can be larger than kotlinx-datetime takes. */
    private class Zone(private val rules: TimeZone?, private val fixedSeconds: Int, val names: EnUsDateData.Zone?) {
        fun offsetAt(millis: Long): Int = rules?.offsetAt(Instant.fromEpochMilliseconds(millis))?.totalSeconds ?: fixedSeconds
    }

    private class Fields(
        val weekday: Width? = null,
        val era: Width? = null,
        val year: Width? = null,
        val month: Width? = null,
        val day: Width? = null,
        val dayPeriod: Width? = null,
        val hour: Width? = null,
        val minute: Boolean = false,
        val second: Boolean = false,
        val fractionDigits: Int = 0,
        val zoneName: ZoneName? = null,
    )

    /** The parts of one time in the zone. */
    private class Local(val epochMillis: Long, val year: Long, val month: Int, val day: Int, val weekday: Int, val millisOfDay: Int, val offsetSeconds: Int) {
        val hour: Int get() = millisOfDay / 3_600_000
        val minute: Int get() = millisOfDay / 60_000 % 60
        val second: Int get() = millisOfDay / 1000 % 60
        val millis: Int get() = millisOfDay % 1000
    }

    /** Formats a time value, which is not NaN. */
    public fun format(epochMillis: Double): String {
        val local = localOf(epochMillis.toLong())
        val date = date(local)
        val time = time(local)
        return when {
            date.isEmpty() -> time
            time.isEmpty() -> date
            else -> date + glue() + time
        }
    }

    private fun localOf(millis: Long): Local {
        val offset = zone.offsetAt(millis)
        val shifted = millis + offset * 1000L
        val days = shifted.floorDiv(DAY)
        // The Gregorian date of a day number, in years that begin in March and eras of 400 years.
        val z = days + 719_468
        val era = z.floorDiv(146_097L)
        val dayOfEra = z - era * 146_097
        val yearOfEra = (dayOfEra - dayOfEra / 1460 + dayOfEra / 36_524 - dayOfEra / 146_096) / 365
        val dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
        val m = ((5 * dayOfYear + 2) / 153).toInt()
        val month = if (m < 10) m + 3 else m - 9
        return Local(
            epochMillis = millis,
            year = yearOfEra + era * 400 + if (month <= 2) 1 else 0,
            month = month,
            day = (dayOfYear - (153 * m + 2) / 5 + 1).toInt(),
            weekday = (days + 4).mod(7L).toInt(),
            millisOfDay = shifted.mod(DAY).toInt(),
            offsetSeconds = offset,
        )
    }

    private fun date(t: Local): String = with(fields) {
        val weekday = weekday?.let { named(WEEKDAYS[t.weekday], it) }
        val era = era?.let { (if (t.year > 0) ANNO_DOMINI else BEFORE_CHRIST)[it.ordinal - Width.NARROW.ordinal] }
        val year = year?.let { width ->
            val ofEra = if (t.year > 0) t.year else 1 - t.year
            if (width == Width.TWO_DIGIT) twoDigits((ofEra % 100).toInt()) else ofEra.toString()
        }
        val textual = month != null && month != Width.NUMERIC && month != Width.TWO_DIGIT
        val month = month?.let { if (textual) named(MONTHS[t.month - 1], it) else number(t.month, it) }
        val day = day?.let { number(t.day, it) }

        if (month != null && day != null) {
            val monthDay = if (textual) "$month $day" else "$month/$day"
            val date = when {
                year == null -> monthDay
                textual -> "$monthDay, $year"
                else -> "$monthDay/$year"
            }
            return (if (weekday == null) "" else "$weekday, ") + date + (if (era == null) "" else " $era")
        }
        if (year != null) {
            val yearEra = if (era == null) year else "$year $era"
            return when {
                month != null -> (if (textual) "$month " else "$month/") + yearEra + (if (weekday == null) "" else " $weekday")
                day == null -> if (weekday == null) yearEra else "$yearEra $weekday"
                weekday == null -> "$yearEra (day: $day)"
                era == null -> "$day $weekday $year"
                else -> "$yearEra (day: $day $weekday)"
            }
        }
        val part = month ?: day
        when {
            era != null && part != null -> "$era (${if (month != null) "month" else "day"}: $part)" + (if (weekday == null) "" else " $weekday")
            else -> listOfNotNull(era, part, weekday).joinToString(" ")
        }
    }

    private fun time(t: Local): String = with(fields) {
        val sb = StringBuilder()
        // ICU has no pattern with a minute and a fraction and no second, and shows the second.
        val second = second || (minute && fractionDigits > 0)
        val fraction = if (fractionDigits == 0) "" else t.millis.toString().padStart(3, '0').take(fractionDigits)
        val seconds = if (fraction.isEmpty()) t.second.toString() else "${t.second}.$fraction"
        val paddedSeconds = if (t.second < 10) "0$seconds" else seconds
        var extra = ""
        if (hour != null) {
            val h = when (hourCycle) {
                HourCycle.H11 -> t.hour % 12
                HourCycle.H12 -> (t.hour + 11) % 12 + 1
                HourCycle.H23 -> t.hour
                HourCycle.H24 -> (t.hour + 23) % 24 + 1
            }
            sb.append(number(h, if (hourCycle.isTwelve) hour else Width.TWO_DIGIT))
            if (minute) sb.append(':').append(twoDigits(t.minute))
            if (minute && second) {
                sb.append(':').append(paddedSeconds)
            } else if (second) {
                extra = " (second: ${t.second})"
            } else if (fraction.isNotEmpty()) {
                extra = " \u251CF14: $fraction\u2524"
            }
            if (hourCycle.isTwelve) {
                sb.append(' ').append(if (dayPeriod != null) dayPeriod(t, dayPeriod, minute, second) else if (t.hour < 12) "AM" else "PM")
            }
        } else {
            when {
                minute && second -> sb.append(twoDigits(t.minute)).append(':').append(paddedSeconds)
                minute -> sb.append(t.minute)
                second -> sb.append(seconds)
                else -> sb.append(fraction)
            }
            if (dayPeriod != null) {
                val text = dayPeriod(t, dayPeriod, minute, second)
                if (sb.isEmpty() && zoneName == null) sb.append(text) else if (sb.isEmpty() || zoneName == null) extra = " \u251CAM/PM: $text\u2524"
            }
        }
        if (zoneName != null) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(zoneName(t, zoneName))
        }
        sb.append(extra).toString()
    }

    /** What stands between the date and the time. */
    private fun glue(): String = with(fields) {
        if (month == Width.LONG) return " at "
        val weekdayOnly = weekday != null && era == null && year == null && month == null && day == null
        val plainTime = hour != null && zoneName == null && fractionDigits == 0 && (minute || !second) && (minute || hourCycle.isTwelve)
        if (weekdayOnly && plainTime) " " else ", "
    }

    /** en's day periods. Noon is the hour itself, as far as the text shows it. */
    private fun dayPeriod(t: Local, width: Width, minute: Boolean, second: Boolean): String = when {
        t.hour == 12 && (!minute || t.minute == 0) && (!second || t.second == 0) -> if (width == Width.NARROW) "n" else "noon"
        t.hour < 12 -> "in the morning"
        t.hour < 18 -> "in the afternoon"
        t.hour < 21 -> "in the evening"
        else -> "at night"
    }

    private fun zoneName(t: Local, style: ZoneName): String {
        val names = if (style == ZoneName.SHORT_OFFSET || style == ZoneName.LONG_OFFSET) null else zone.names
        val isLong = style == ZoneName.LONG || style == ZoneName.LONG_OFFSET || style == ZoneName.LONG_GENERIC
        val name = when (style) {
            ZoneName.SHORT -> names?.short(t.epochMillis, t.offsetSeconds) ?: if (t.offsetSeconds == 0) "GMT" else null
            ZoneName.LONG -> names?.long(t.epochMillis, t.offsetSeconds) ?: if (t.offsetSeconds == 0) "GMT" else null
            ZoneName.SHORT_GENERIC -> names?.shortGeneric
            ZoneName.LONG_GENERIC -> names?.longGeneric
            else -> null
        }
        return name ?: offsetName(t.offsetSeconds, isLong)
    }

    private fun offsetName(seconds: Int, isLong: Boolean): String {
        val abs = seconds.absoluteValue
        val hours = abs / 3600
        val minutes = abs / 60 % 60
        val sb = StringBuilder("GMT").append(if (seconds < 0) '-' else '+')
        if (isLong) sb.append(twoDigits(hours)) else sb.append(hours)
        if (isLong || minutes != 0 || abs % 60 != 0) sb.append(':').append(twoDigits(minutes))
        if (abs % 60 != 0) sb.append(':').append(twoDigits(abs % 60))
        return sb.toString()
    }

    /** Keeps the formats of calls without options, for one engine. */
    @InternalKiteJsApi
    public class Defaults {
        private var zone: TimeZone? = null
        private val formats = arrayOfNulls<EnUsDateFormat>(Kind.entries.size)

        public fun get(kind: Kind, zone: TimeZone): EnUsDateFormat {
            if (zone !== this.zone) {
                formats.fill(null)
                this.zone = zone
            }
            return formats[kind.ordinal] ?: resolve(null, kind, zone).also { formats[kind.ordinal] = it }
        }
    }

    public companion object {
        private const val DAY = 86_400_000L
        private val WEEKDAYS = arrayOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        private val MONTHS = arrayOf(
            "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
        )
        private val ANNO_DOMINI = arrayOf("A", "AD", "Anno Domini")
        private val BEFORE_CHRIST = arrayOf("B", "BC", "Before Christ")

        private val TEXT = listOf("narrow", "short", "long")
        private val NUMBER = listOf("2-digit", "numeric")
        private val STYLES = listOf("full", "long", "medium", "short")
        private val ZONE_NAMES = listOf("short", "long", "shortOffset", "longOffset", "shortGeneric", "longGeneric")
        private val OFFSET = Regex("([+-])([01][0-9]|2[0-3])(?::?([0-5][0-9]))?")

        /** The identifiers of the zones of the platform, by their lower case, as `timeZone` ignores the case. */
        private val zoneIds: Map<String, String> by lazy { TimeZone.availableZoneIds.associateBy { asciiLowercase(it) } }

        private fun asciiLowercase(s: String): String = buildString(s.length) { for (c in s) append(if (c in 'A'..'Z') c + 32 else c) }

        private fun twoDigits(n: Int): String = if (n < 10) "0$n" else n.toString()

        private fun number(n: Int, width: Width): String = if (width == Width.TWO_DIGIT) twoDigits(n) else n.toString()

        private fun named(name: String, width: Width): String = when (width) {
            Width.NARROW -> name.take(1)
            Width.SHORT -> name.take(3)
            else -> name
        }

        private fun widthOf(name: String?): Width? = when (name) {
            null -> null
            "numeric" -> Width.NUMERIC
            "2-digit" -> Width.TWO_DIGIT
            "narrow" -> Width.NARROW
            "short" -> Width.SHORT
            else -> Width.LONG
        }

        /**
         * Reads the options of `new Intl.DateTimeFormat("en-US", options)` through [options], or
         * takes every default when it is null. [zone] is the zone of an engine whose script names
         * none. Throws a [FormatOptionError] where ECMA-402 throws, and lets what [options] throws
         * through.
         */
        public fun resolve(options: FormatOptionReader?, kind: Kind, zone: TimeZone): EnUsDateFormat {
            val read = FormatOptions(options, "Intl.DateTimeFormat")
            read.string("localeMatcher", listOf("lookup", "best fit"), "best fit")
            for (name in listOf("calendar", "numberingSystem")) {
                val value = read.string(name, null, null) ?: continue
                if (!FormatOptions.isUnicodeType(value)) throw FormatOptionError(false, "Invalid $name : $value")
            }
            val hour12 = read.boolean("hour12")
            val hourCycleName = read.string("hourCycle", listOf("h11", "h12", "h23", "h24"), null)
            val hourCycle = when (hour12) {
                null -> if (hourCycleName == null) HourCycle.H12 else HourCycle.valueOf(hourCycleName.uppercase())
                true -> HourCycle.H12
                false -> HourCycle.H23
            }
            val zoneName = read.string("timeZone", null, null)
            val usedZone = if (zoneName == null) zoneOf(zone) else zoneNamed(zoneName)

            val weekday = read.string("weekday", TEXT, null)
            val era = read.string("era", TEXT, null)
            val year = read.string("year", NUMBER, null)
            val month = read.string("month", NUMBER + TEXT, null)
            val day = read.string("day", NUMBER, null)
            val dayPeriod = read.string("dayPeriod", TEXT, null)
            val hour = read.string("hour", NUMBER, null)
            val minute = read.string("minute", NUMBER, null)
            val second = read.string("second", NUMBER, null)
            val fractionDigits = read.number("fractionalSecondDigits", 1, 3, null)
            val timeZoneName = read.string("timeZoneName", ZONE_NAMES, null)
            read.string("formatMatcher", listOf("basic", "best fit"), "best fit")
            val dateStyle = read.string("dateStyle", STYLES, null)
            val timeStyle = read.string("timeStyle", STYLES, null)

            val hasDate = weekday != null || year != null || month != null || day != null
            val hasTime = dayPeriod != null || hour != null || minute != null || second != null || fractionDigits != null
            val fields = if (dateStyle != null || timeStyle != null) {
                if (hasDate || hasTime || era != null || timeZoneName != null) {
                    throw FormatOptionError(true, "Can't set the option of a field when ${if (dateStyle != null) "dateStyle" else "timeStyle"} is used")
                }
                if (kind == Kind.DATE && timeStyle != null) throw FormatOptionError(true, "Invalid option : timeStyle")
                if (kind == Kind.TIME && dateStyle != null) throw FormatOptionError(true, "Invalid option : dateStyle")
                styled(dateStyle, timeStyle)
            } else {
                val needsDefaults = when (kind) {
                    Kind.DATE_AND_TIME -> !hasDate && !hasTime
                    Kind.DATE -> !hasDate
                    Kind.TIME -> !hasTime
                }
                val addDate = needsDefaults && kind != Kind.TIME
                val addTime = needsDefaults && kind != Kind.DATE
                Fields(
                    weekday = widthOf(weekday),
                    era = widthOf(era),
                    year = if (addDate) Width.NUMERIC else widthOf(year),
                    month = if (addDate) Width.NUMERIC else widthOf(month),
                    day = if (addDate) Width.NUMERIC else widthOf(day),
                    dayPeriod = widthOf(dayPeriod),
                    hour = if (addTime) Width.NUMERIC else widthOf(hour),
                    minute = addTime || minute != null,
                    second = addTime || second != null,
                    fractionDigits = fractionDigits ?: 0,
                    zoneName = timeZoneName?.let { ZoneName.entries[ZONE_NAMES.indexOf(it)] },
                )
            }
            return EnUsDateFormat(fields, hourCycle, usedZone)
        }

        private fun styled(dateStyle: String?, timeStyle: String?): Fields = Fields(
            weekday = if (dateStyle == "full") Width.LONG else null,
            year = when (dateStyle) {
                null -> null
                "short" -> Width.TWO_DIGIT
                else -> Width.NUMERIC
            },
            month = when (dateStyle) {
                null -> null
                "short" -> Width.NUMERIC
                "medium" -> Width.SHORT
                else -> Width.LONG
            },
            day = if (dateStyle != null) Width.NUMERIC else null,
            hour = if (timeStyle != null) Width.NUMERIC else null,
            minute = timeStyle != null,
            second = timeStyle != null && timeStyle != "short",
            zoneName = when (timeStyle) {
                "full" -> ZoneName.LONG
                "long" -> ZoneName.SHORT
                else -> null
            },
        )

        private fun zoneOf(zone: TimeZone): Zone = Zone(zone, 0, EnUsDateData.zone(if (zone.id == "Z") "utc" else asciiLowercase(zone.id)))

        /** The zone that the option `timeZone` names: an offset such as `+05:30`, or an IANA name in any case. */
        private fun zoneNamed(name: String): Zone {
            val offset = OFFSET.matchEntire(name)
            if (offset != null) {
                val (sign, hours, minutes) = offset.destructured
                val seconds = (hours.toInt() * 60 + (minutes.toIntOrNull() ?: 0)) * 60
                return Zone(null, if (sign == "-") -seconds else seconds, if (seconds == 0) EnUsDateData.zone("etc/greenwich") else null)
            }
            val lower = asciiLowercase(name)
            val names = EnUsDateData.zone(lower)
            if (names != null && "UTC" in names.ids) return Zone(null, 0, names)
            // A platform may know the zone under another of its names only, or not know a new one.
            val ids = listOfNotNull(zoneIds[lower]) + names?.ids.orEmpty()
            for (id in ids) {
                val rules = try {
                    TimeZone.of(id)
                } catch (e: IllegalTimeZoneException) {
                    continue
                }
                return Zone(rules, 0, names)
            }
            throw FormatOptionError(false, "Invalid time zone specified: $name")
        }
    }
}
