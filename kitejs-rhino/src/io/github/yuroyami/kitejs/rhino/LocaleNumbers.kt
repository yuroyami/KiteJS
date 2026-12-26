/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.api.KBigInt
import io.github.yuroyami.kitejs.api.format.EnUsNumberFormat
import io.github.yuroyami.kitejs.api.format.FormatOptionError
import io.github.yuroyami.kitejs.api.format.FormatOptionReader

/**
 * `toLocaleString` of Number and BigInt: what `Intl.NumberFormat("en-US", options)` prints, through
 * the formatter every engine shares. The locales argument is not read; en-US is the only
 * locale, as it is for dates.
 */
internal object LocaleNumbers {

    fun format(cx: Context, scope: Scriptable, args: Array<Any?>, value: Double): String = resolve(cx, scope, args).format(value)

    fun format(cx: Context, scope: Scriptable, args: Array<Any?>, value: KBigInt): String {
        val format = resolve(cx, scope, args)
        // The formatter writes the digits without a charge, so a long value pays for them here first.
        if (value.bitLength() >= 4096) cx.chargeElements(ScriptRuntime.bigIntToString(value, 10).length)
        return format.format(value)
    }

    private fun resolve(cx: Context, scope: Scriptable, args: Array<Any?>): EnUsNumberFormat {
        return withLocaleOptions(cx, scope, args) { if (it == null) EnUsNumberFormat.DEFAULT else EnUsNumberFormat.resolve(it) }
    }
}

/**
 * Runs [resolve] over the options, the second of [args], with null for `undefined`, and turns what
 * the shared formatter refuses into the script's error.
 */
internal inline fun <T> withLocaleOptions(cx: Context, scope: Scriptable, args: Array<Any?>, resolve: (FormatOptionReader?) -> T): T {
    val options = if (args.size > 1) args[1] else Undefined.instance
    // CoerceOptionsToObject: undefined reads nothing, null is a TypeError.
    val reader = if (Undefined.isUndefined(options)) null else LocaleOptionReader(ScriptRuntime.toObject(cx, scope, options))
    try {
        return resolve(reader)
    } catch (e: FormatOptionError) {
        throw if (e.isTypeError) ScriptRuntime.typeError(e.message!!) else ScriptRuntime.rangeError(e.message!!)
    }
}

internal class LocaleOptionReader(private val options: Scriptable) : FormatOptionReader {
    override fun get(name: String): Any? = ScriptableObject.getProperty(options, name)
    override fun isUndefined(value: Any?): Boolean = value === Scriptable.NOT_FOUND || Undefined.isUndefined(value)
    override fun toNumber(value: Any?): Double = ScriptRuntime.toNumber(value)
    override fun toJsString(value: Any?): String = ScriptRuntime.toString(value)
    override fun toBoolean(value: Any?): Boolean = ScriptRuntime.toBoolean(value)
    override fun isTrue(value: Any?): Boolean = value == true
}
