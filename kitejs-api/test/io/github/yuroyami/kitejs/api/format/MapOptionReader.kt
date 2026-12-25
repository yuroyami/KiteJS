/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api.format

/** Options as plain Kotlin values, with the conversions ECMA-402 applies to them. */
internal class MapOptionReader(val map: Map<String, Any>, val reads: MutableList<String> = mutableListOf()) :
    FormatOptionReader {
    override fun get(name: String): Any? {
        reads += name
        return map[name] ?: UNDEFINED
    }
    override fun isUndefined(value: Any?): Boolean = value === UNDEFINED
    override fun toNumber(value: Any?): Double = when (value) {
        is Double -> value
        is Boolean -> if (value) 1.0 else 0.0
        is String -> value.toDoubleOrNull() ?: Double.NaN
        else -> Double.NaN
    }
    override fun toJsString(value: Any?): String = when (value) {
        is Double -> if (value == kotlin.math.floor(value) && !value.isInfinite()) value.toLong().toString() else value.toString()
        else -> value.toString()
    }
    override fun toBoolean(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is String -> value.isNotEmpty()
        is Double -> !(value == 0.0 || value.isNaN())
        else -> true
    }
    override fun isTrue(value: Any?): Boolean = value == true

    companion object {
        val UNDEFINED = Any()
    }
}

/** The options of an oracle case: name=type and value, s for a string, b for a boolean, n for a number. */
internal fun parseOptions(text: String): Map<String, Any> {
    if (text.isEmpty()) return emptyMap()
    return text.split(',').associate { pair ->
        val eq = pair.indexOf('=')
        val raw = pair.substring(eq + 2)
        pair.substring(0, eq) to when (pair[eq + 1]) {
            's' -> raw
            'b' -> raw == "true"
            else -> raw.toDouble()
        }
    }
}
