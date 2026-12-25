/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api.format

import io.github.yuroyami.kitejs.api.KBigInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

/**
 * [EnUsNumberFormat] against what ICU's `Intl.NumberFormat("en-US")` printed for the same values
 * and options, in [EN_US_NUMBER_ORACLE], and the order it reads its options in.
 */
class EnUsNumberFormatTest {

    private fun format(value: String, options: Map<String, Any>): String {
        val nf = try {
            EnUsNumberFormat.resolve(MapOptionReader(options))
        } catch (e: FormatOptionError) {
            return if (e.isTypeError) "!TypeError" else "!RangeError"
        }
        val text = value.substring(1)
        return if (value[0] == 'b') {
            nf.format(KBigInt.parse(text))
        } else {
            nf.format(
                when (text) {
                    "NaN" -> Double.NaN
                    "Infinity" -> Double.POSITIVE_INFINITY
                    "-Infinity" -> Double.NEGATIVE_INFINITY
                    else -> text.toDouble()
                },
            )
        }
    }

    @Test
    fun everyCaseFormatsAsIcuDoes() {
        val failures = mutableListOf<String>()
        var count = 0
        for (line in EN_US_NUMBER_ORACLE.joinToString("").lineSequence()) {
            if (line.isEmpty()) continue
            count++
            val (value, options, expected) = line.split('|')
            val actual = try {
                format(value, parseOptions(options))
            } catch (e: Throwable) {
                "threw $e"
            }
            if (actual != expected) failures += "$value {$options}: expected <$expected> but was <$actual>"
        }
        if (failures.isNotEmpty()) {
            fail("${failures.size} of $count cases differ from ICU:\n" + failures.take(60).joinToString("\n"))
        }
    }

    @Test
    fun theDefaultsMatchAnEmptyOptionsObject() {
        assertEquals("2,046,430", EnUsNumberFormat.DEFAULT.format(2046430.0))
        assertEquals("1,234.568", EnUsNumberFormat.DEFAULT.format(1234.56789))
        assertEquals("-0", EnUsNumberFormat.DEFAULT.format(-0.0))
        assertEquals("12,345,678,901,234,567,890", EnUsNumberFormat.DEFAULT.format(KBigInt.parse("12345678901234567890")))
    }

    @Test
    fun optionsAreReadInEcma402Order() {
        val reader = MapOptionReader(emptyMap())
        EnUsNumberFormat.resolve(reader)
        assertEquals(
            listOf(
                "localeMatcher", "numberingSystem", "style", "currency", "currencyDisplay", "currencySign",
                "unit", "unitDisplay", "notation", "minimumIntegerDigits", "minimumFractionDigits",
                "maximumFractionDigits", "minimumSignificantDigits", "maximumSignificantDigits",
                "roundingIncrement", "roundingMode", "roundingPriority", "trailingZeroDisplay",
                "compactDisplay", "useGrouping", "signDisplay",
            ),
            reader.reads,
        )
    }

    @Test
    fun aMissingCurrencyIsATypeErrorAndABadOneARangeError() {
        assertEquals(true, assertFailsWith<FormatOptionError> { EnUsNumberFormat.resolve(MapOptionReader(mapOf("style" to "currency"))) }.isTypeError)
        assertEquals(false, assertFailsWith<FormatOptionError> { EnUsNumberFormat.resolve(MapOptionReader(mapOf("currency" to "US"))) }.isTypeError)
    }
}
