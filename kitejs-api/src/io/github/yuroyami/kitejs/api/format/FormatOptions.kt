/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api.format

import io.github.yuroyami.kitejs.api.InternalKiteJsApi

/** Reads the options object of `toLocaleString`, for [EnUsNumberFormat.resolve] and [EnUsDateFormat.resolve]. */
@InternalKiteJsApi
public interface FormatOptionReader {
    /** `Get(options, name)`: whatever the engine holds, which may run a getter. */
    public fun get(name: String): Any?

    public fun isUndefined(value: Any?): Boolean

    /** ToNumber. */
    public fun toNumber(value: Any?): Double

    /** ToString. */
    public fun toJsString(value: Any?): String

    /** ToBoolean. */
    public fun toBoolean(value: Any?): Boolean

    /** Whether [value] is the boolean `true` itself, which `useGrouping` tells apart from `"true"`. */
    public fun isTrue(value: Any?): Boolean
}

/** A RangeError, or a TypeError when [isTypeError], that the options call for. */
@InternalKiteJsApi
public class FormatOptionError(public val isTypeError: Boolean, message: String) : RuntimeException(message)

/** The abstract operations with which ECMA-402 reads an option. [reader] is null for no options, and [owner] is in the messages. */
internal class FormatOptions(val reader: FormatOptionReader?, private val owner: String) {

    fun raw(name: String): Any? {
        val r = reader ?: return null
        val v = r.get(name)
        return if (r.isUndefined(v)) null else (v ?: NULL)
    }

    fun unwrap(v: Any): Any? = if (v === NULL) null else v

    fun string(name: String, values: List<String>?, fallback: String?): String? {
        val v = raw(name) ?: return fallback
        val s = reader!!.toJsString(unwrap(v))
        if (values != null && s !in values) throw FormatOptionError(false, "Value $s out of range for $owner options property $name")
        return s
    }

    fun boolean(name: String): Boolean? {
        val v = raw(name) ?: return null
        return reader!!.toBoolean(unwrap(v))
    }

    fun number(name: String, min: Int, max: Int, fallback: Int?): Int? = default(name, raw(name), min, max, fallback)

    fun default(name: String, value: Any?, min: Int, max: Int, fallback: Int?): Int? {
        if (value == null) return fallback
        val d = reader!!.toNumber(unwrap(value))
        if (d.isNaN() || d < min || d > max) throw FormatOptionError(false, "$name value is out of range.")
        return kotlin.math.floor(d).toInt()
    }

    companion object {
        /** A JavaScript null read from the options, told apart from a missing value. */
        private val NULL = Any()

        /** A `type` of Unicode's locale identifiers, as `calendar` and `numberingSystem` take. */
        fun isUnicodeType(s: String): Boolean =
            s.split('-').all { part -> part.length in 3..8 && part.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } }
    }
}
