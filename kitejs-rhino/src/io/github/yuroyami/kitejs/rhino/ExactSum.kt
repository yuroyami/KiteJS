/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/**
 * `Math.sumPrecise` (ECMAScript 2026, 21.3.2.34): the sum of finite numbers without any rounding
 * until the end. The sum is one long integer that counts units of 2^-1074, the smallest double,
 * in limbs of 32 bits.
 */
internal class ExactSum {

    private val limbs = LongArray(LIMBS)
    private var pending = 0
    private var notANumber = false
    private var plusInfinity = false
    private var minusInfinity = false
    private var onlyMinusZeros = true

    fun add(d: Double) {
        if (d == 0.0) {
            if (1.0 / d > 0) onlyMinusZeros = false
            return
        }
        onlyMinusZeros = false
        if (d.isNaN()) {
            notANumber = true
        } else if (d == Double.POSITIVE_INFINITY) {
            plusInfinity = true
        } else if (d == Double.NEGATIVE_INFINITY) {
            minusInfinity = true
        } else {
            val bits = d.toRawBits()
            val exponent = ((bits ushr 52) and 0x7FF).toInt()
            val fraction = bits and 0xFFFFFFFFFFFFFL
            val mantissa = if (exponent == 0) fraction else fraction or (1L shl 52)
            val shift = maxOf(exponent - 1, 0)
            val limb = shift ushr 5
            val within = shift and 31
            // The 53 bits of the mantissa, moved by up to 31, lie across three limbs.
            val low = (mantissa and MASK) shl within
            val high = (mantissa ushr 32) shl within
            val sign = if (bits < 0) -1L else 1L
            limbs[limb] += sign * (low and MASK)
            limbs[limb + 1] += sign * ((low ushr 32) + (high and MASK))
            limbs[limb + 2] += sign * (high ushr 32)
            if (++pending == CARRY_INTERVAL) carry()
        }
    }

    private fun carry() {
        for (i in 0 until LIMBS - 1) {
            limbs[i + 1] += limbs[i] shr 32
            limbs[i] = limbs[i] and MASK
        }
        pending = 0
    }

    fun result(): Double {
        if (notANumber || plusInfinity && minusInfinity) return Double.NaN
        if (plusInfinity) return Double.POSITIVE_INFINITY
        if (minusInfinity) return Double.NEGATIVE_INFINITY
        if (onlyMinusZeros) return -0.0
        carry()
        val negative = limbs[LIMBS - 1] < 0
        if (negative) {
            for (i in 0 until LIMBS) limbs[i] = -limbs[i]
            carry()
        }
        val top = limbs.indexOfLast { it != 0L }
        if (top < 0) return 0.0
        val highestBit = top * 32 + 63 - limbs[top].countLeadingZeroBits()
        val magnitude = if (highestBit < 53) {
            // Subnormal, or the smallest normal numbers: every unit fits.
            Double.fromBits(bitsFrom(0, 53))
        } else {
            val lowest = highestBit - 52
            // The exponent is lowest + 1. Past the largest, the shift below would reach the sign.
            if (lowest >= 2046) return if (negative) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
            var mantissa = bitsFrom(lowest, 53)
            if (bit(lowest - 1) && ((mantissa and 1L) != 0L || anyBitBelow(lowest - 1))) mantissa++
            // A carry out of the mantissa moves on to the exponent by itself.
            val bits = (lowest.toLong() shl 52) + mantissa
            if (bits >= INFINITY_BITS) Double.POSITIVE_INFINITY else Double.fromBits(bits)
        }
        return if (negative) -magnitude else magnitude
    }

    private fun bit(index: Int): Boolean = ((limbs[index ushr 5] ushr (index and 31)) and 1L) != 0L

    private fun anyBitBelow(index: Int): Boolean {
        for (i in 0 until (index ushr 5)) if (limbs[i] != 0L) return true
        return (limbs[index ushr 5] and ((1L shl (index and 31)) - 1)) != 0L
    }

    /** [count] bits, at most 53, from bit [start] up. */
    private fun bitsFrom(start: Int, count: Int): Long {
        val limb = start ushr 5
        val within = start and 31
        var value = limbs[limb] ushr within
        value = value or (limbs[limb + 1] shl (32 - within))
        if (within > 0 && limb + 2 < LIMBS) value = value or (limbs[limb + 2] shl (64 - within))
        return value and ((1L shl count) - 1)
    }

    companion object {
        private const val MASK = 0xFFFFFFFFL
        private const val INFINITY_BITS = 0x7FF0000000000000L

        /** 2098 bits hold any double, and 53 more any count of them. */
        private const val LIMBS = 70

        /** Each addition puts less than 2^33 in a limb. */
        private const val CARRY_INTERVAL = 1 shl 28

        fun of(cx: Context, scope: Scriptable, items: Any?): Any {
            val sum = ExactSum()
            val iterator = ScriptRuntime.callIterator(items, cx, scope)
            if (Undefined.isUndefined(iterator)) return -0.0
            IteratorLikeIterable(cx, scope, iterator).use {
                for (item in it) {
                    if (item !is Number) throw ScriptRuntime.typeErrorById("msg.sum.not.number")
                    sum.add(item.toDouble())
                }
            }
            return ScriptRuntime.wrapNumber(sum.result())
        }
    }
}
