/*
 * Double-precision x^y, ported from musl's pow.c, pow_data.c and exp_data.c, which are
 * ARM's optimized routines.
 *
 * Copyright (c) 2018, Arm Limited.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package io.github.yuroyami.kitejs.rhino

import kotlin.math.abs

/**
 * `Math.pow` and `**`. The error is below 0.54 units in the last place, so nearly every answer is the
 * closest double, and the algorithm is plain double arithmetic, so every target computes the same digits.
 * fdlibm's `pow` is a unit off for one power of ten in ten.
 *
 * The names are musl's. `__FP_FAST_FMA` is off: not every target has a fused multiply-add. What
 * differs is what ECMA-262, 6.1.6.1.3, asks: a base of 1 or -1 with an infinite exponent, and a base of
 * 1 with NaN, are NaN.
 */
internal object ArmPow {

    private const val TABLE_BITS = 7
    private const val N = 1 shl TABLE_BITS
    private const val OFF = 0x3fe6955500000000L
    private const val INFINITY_BITS = 0x7ff0000000000000L
    private const val ONE_BITS = 0x3ff0000000000000L
    private const val MAGNITUDE = 0x7fffffffffffffffL
    private const val SIGN_BIAS = 0x800L shl TABLE_BITS

    private const val LN2_HI = 0.6931471805598903
    private const val LN2_LO = 5.497923018708371e-14
    private const val A0 = -0.5
    private const val A1 = -0.6666666666666679
    private const val A2 = 0.5000000000000007
    private const val A3 = 0.7999999995323976
    private const val A4 = -0.6666666663487739
    private const val A5 = -1.142909628459501
    private const val A6 = 1.0000415263675542

    private const val INV_LN2_N = 184.6649652337873
    private const val NEG_LN2_HI_N = -0.005415212348111709
    private const val NEG_LN2_LO_N = -1.2864023111638346e-14
    private const val SHIFT = 6755399441055744.0
    private const val C2 = 0.49999999999996786
    private const val C3 = 0.16666666666665886
    private const val C4 = 0.0416666808410674
    private const val C5 = 0.008333335853059549

    private const val TWO_52 = 4503599627370496.0

    /** 2 to the 1009th and to the -1022nd. */
    private val TWO_1009 = Double.fromBits((1009L + 1023L) shl 52)
    private val TWO_M1022 = Double.fromBits(1L shl 52)

    /** The top 12 bits of a double: sign and exponent. */
    private fun top12(bits: Long): Int = (bits ushr 52).toInt()

    fun pow(x: Double, y: Double): Double {
        var signBias = 0L
        var ix = x.toRawBits()
        val iy = y.toRawBits()
        var topx = top12(ix)
        val topy = top12(iy)
        // Outside 2**-65 <= |y| < 2**63, or x is negative, subnormal, zero, infinite or NaN.
        val extremeY = (topy and 0x7ff) - 0x3be !in 0 until 0x43e - 0x3be
        if (topx - 0x001 !in 0 until 0x7ff - 0x001 || extremeY) {
            val absX = ix and MAGNITUDE
            val absY = iy and MAGNITUDE
            if (absY == 0L) return 1.0
            if (absX > INFINITY_BITS || absY > INFINITY_BITS) return Double.NaN
            if (absY == INFINITY_BITS) {
                if (absX == ONE_BITS) return Double.NaN
                return if ((absX < ONE_BITS) == (iy > 0)) 0.0 else Double.POSITIVE_INFINITY
            }
            if (absX == 0L || absX == INFINITY_BITS) {
                var x2 = x * x
                if (ix < 0 && checkint(iy) == 1) x2 = -x2
                return if (iy < 0) 1 / x2 else x2
            }
            if (ix < 0) {
                val yint = checkint(iy)
                if (yint == 0) return Double.NaN
                if (yint == 1) signBias = SIGN_BIAS
                ix = absX
                topx = topx and 0x7ff
            }
            if (extremeY) {
                // signBias is 0 here, because y is not odd.
                if (ix == ONE_BITS) return 1.0
                // |y| < 2**-65, so x**y is 1 + y * log(x).
                if ((topy and 0x7ff) < 0x3be) return 1.0
                return if ((ix > ONE_BITS) == (topy < 0x800)) Double.POSITIVE_INFINITY else 0.0
            }
            if (topx == 0) {
                // Normalize a subnormal x, so its exponent becomes negative.
                ix = (x * TWO_52).toRawBits() and MAGNITUDE
                ix -= 52L shl 52
            }
        }

        // log_inline: hi + lo = log(x), with about 15 bits more than a double.
        // x = 2**k * z, where z is in [OFF, 2 * OFF) and exact, and c is near the centre of z's subinterval.
        val tmp = ix - OFF
        val i = 3 * ((tmp ushr (52 - TABLE_BITS)).toInt() and (N - 1))
        val iz = ix - (tmp and (0xfffL shl 52))
        val z = Double.fromBits(iz)
        val kd = (tmp shr 52).toInt().toDouble()
        val invc = LOG_TABLE[i]
        val logc = LOG_TABLE[i + 1]
        val logctail = LOG_TABLE[i + 2]
        // Split z so that rhi, rlo and rhi * rhi are exact and |rlo| <= |r|.
        val zhi = Double.fromBits((iz + (1L shl 31)) and (-1L shl 32))
        val zlo = z - zhi
        val rhi = zhi * invc - 1.0
        val rlo = zlo * invc
        val r = rhi + rlo
        val t1 = kd * LN2_HI + logc
        val t2 = t1 + r
        val lo1 = kd * LN2_LO + logctail
        val lo2 = t1 - t2 + r
        val ar = A0 * r
        val ar2 = r * ar
        val ar3 = r * ar2
        val arhi = A0 * rhi
        val arhi2 = rhi * arhi
        val h = t2 + arhi2
        val lo3 = rlo * (ar + arhi)
        val lo4 = t2 - h + arhi2
        val p = ar3 * (A1 + r * A2 + ar2 * (A3 + r * A4 + ar2 * (A5 + r * A6)))
        val l = lo1 + lo2 + lo3 + lo4 + p
        val hi = h + l
        val lo = h - hi + l

        val yhi = Double.fromBits(iy and (-1L shl 27))
        val ylo = y - yhi
        val lhi = Double.fromBits(hi.toRawBits() and (-1L shl 27))
        val llo = hi - lhi + lo
        return expInline(yhi * lhi, ylo * lhi + y * llo, signBias)
    }

    /** sign * exp(x + xtail), where |xtail| < 2**-8 / N and |xtail| <= |x|. [signBias] is [SIGN_BIAS] for -1. */
    private fun expInline(x: Double, xtail: Double, signBias: Long): Double {
        var abstop = top12(x.toRawBits()) and 0x7ff
        // 0x3c9 is the exponent of 2**-54, 0x408 of 512 and 0x409 of 1024.
        if (abstop - 0x3c9 !in 0 until 0x408 - 0x3c9) {
            if (abstop < 0x3c9) return if (signBias != 0L) -(1.0 + x) else 1.0 + x
            if (abstop >= 0x409) {
                val limit = if (x < 0) 0.0 else Double.POSITIVE_INFINITY
                return if (signBias != 0L) -limit else limit
            }
            // A large x is a special case below.
            abstop = 0
        }
        // exp(x) = 2**(k / N) * exp(r), with x = ln2 / N * k + r.
        var kd = INV_LN2_N * x + SHIFT
        val ki = kd.toRawBits()
        kd -= SHIFT
        val r = x + kd * NEG_LN2_HI_N + kd * NEG_LN2_LO_N + xtail
        val idx = 2 * (ki.toInt() and (N - 1))
        val top = (ki + signBias) shl (52 - TABLE_BITS)
        val tail = Double.fromBits(EXP_TABLE[idx])
        val sbits = EXP_TABLE[idx + 1] + top
        val r2 = r * r
        val tmp = tail + r + r2 * (C2 + r * C3) + r2 * r2 * (C4 + r * C5)
        if (abstop == 0) return specialcase(tmp, sbits, ki)
        val scale = Double.fromBits(sbits)
        return scale + scale * tmp
    }

    /** scale * (1 + [tmp]), where the exponent of scale may have run into the sign bit of [sbitsIn]. */
    private fun specialcase(tmp: Double, sbitsIn: Long, ki: Long): Double {
        if (ki and 0x80000000L == 0L) {
            // k > 0, so the exponent may have overflowed, by 460 at most.
            val scale = Double.fromBits(sbitsIn - (1009L shl 52))
            return TWO_1009 * (scale + scale * tmp)
        }
        // k < 0: the result may be subnormal. sbits holds the sign of the result.
        val sbits = sbitsIn + (1022L shl 52)
        val scale = Double.fromBits(sbits)
        var y = scale + scale * tmp
        if (abs(y) < 1.0) {
            // Round to the final precision before scaling, so nothing rounds twice.
            val one = if (y < 0.0) -1.0 else 1.0
            var lo = scale - y + scale * tmp
            val hi = one + y
            lo = one - hi + y + lo
            y = (hi + lo) - one
            // Fix the sign of 0.
            if (y == 0.0) y = Double.fromBits(sbits and Long.MIN_VALUE)
        }
        return TWO_M1022 * y
    }

    /** 0 when the non-zero finite double with these bits is no integer, 1 when it is odd, 2 when it is even. */
    private fun checkint(iy: Long): Int {
        val e = (iy ushr 52).toInt() and 0x7ff
        if (e < 0x3ff) return 0
        if (e > 0x3ff + 52) return 2
        val unit = 1L shl (0x3ff + 52 - e)
        if (iy and (unit - 1) != 0L) return 0
        return if (iy and unit != 0L) 1 else 2
    }

    /** 1/c, log(c) rounded to a multiple of 2**-43, and what that left over, for each subinterval. */
    private val LOG_TABLE = doubleArrayOf(
        1.4140625, -0.3464667673462145, 5.929407345889625e-15,
        1.40625, -0.34092658697056777, -2.544157440035963e-14,
        1.3984375, -0.3353555419211034, -3.443525940775045e-14,
        1.390625, -0.3297532863724655, -2.500123826022799e-15,
        1.3828125, -0.32411946865420305, -8.929337133850617e-15,
        1.375, -0.31845373111855224, 1.7625431312172662e-14,
        1.3671875, -0.31275571000389846, 1.5688303180062087e-15,
        1.359375, -0.3070250352949415, 2.9655274673691784e-14,
        1.3515625, -0.3012613305781997, 3.7923164802093147e-14,
        1.34375, -0.2954642128938758, 3.993416384387844e-14,
        1.3359375, -0.28963329258306203, 1.9352855826489123e-14,
        1.3359375, -0.28963329258306203, 1.9352855826489123e-14,
        1.328125, -0.28376817313062475, -1.9852665484979036e-14,
        1.3203125, -0.27786845100342816, -2.814323765595281e-14,
        1.3125, -0.2719337154836694, 2.7643769993528702e-14,
        1.3046875, -0.2659635484970977, -4.025092402293806e-14,
        1.296875, -0.25995752443691345, -1.2621729398885316e-14,
        1.2890625, -0.25391520998095984, -3.600176732637335e-15,
        1.2890625, -0.25391520998095984, -3.600176732637335e-15,
        1.28125, -0.2478361639045943, 1.3029797173308663e-14,
        1.2734375, -0.2417199368871934, 4.8230289429940886e-14,
        1.265625, -0.23556607131274632, -2.0592242769647135e-14,
        1.2578125, -0.22937410106487732, 3.149265065191484e-14,
        1.25, -0.22314355131425145, 4.169796584527195e-14,
        1.25, -0.22314355131425145, 4.169796584527195e-14,
        1.2421875, -0.21687393830063684, 2.2477465222466186e-14,
        1.234375, -0.21056476910735, 3.6507188831790577e-16,
        1.2265625, -0.2042155414286526, -3.827767260205414e-14,
        1.2265625, -0.2042155414286526, -3.827767260205414e-14,
        1.21875, -0.19782574332987224, -4.7641388950792196e-14,
        1.2109375, -0.19139485299967873, 4.9278276214647115e-14,
        1.203125, -0.18492233849406148, 4.9485167661250996e-14,
        1.203125, -0.18492233849406148, 4.9485167661250996e-14,
        1.1953125, -0.1784076574728033, -1.5003333854266542e-14,
        1.1875, -0.17185025692663203, -2.7194441649495324e-14,
        1.1875, -0.17185025692663203, -2.7194441649495324e-14,
        1.1796875, -0.1652495728952772, -2.99659267292569e-14,
        1.171875, -0.15860503017665906, 2.0472357800461955e-14,
        1.171875, -0.15860503017665906, 2.0472357800461955e-14,
        1.1640625, -0.15191604202584585, 3.879296723063646e-15,
        1.15625, -0.1451820098444614, -3.6506824353335045e-14,
        1.1484375, -0.13840232285906495, -5.4183331379008994e-14,
        1.1484375, -0.13840232285906495, -5.4183331379008994e-14,
        1.140625, -0.131576357788731, 1.1729485484531301e-14,
        1.140625, -0.131576357788731, 1.1729485484531301e-14,
        1.1328125, -0.12470347850091912, -3.811763084710266e-14,
        1.125, -0.11778303565643, 4.654729747598445e-14,
        1.125, -0.11778303565643, 4.654729747598445e-14,
        1.1171875, -0.11081436634026431, -2.5799991283069902e-14,
        1.109375, -0.10379679368168127, 3.7700471749674615e-14,
        1.109375, -0.10379679368168127, 3.7700471749674615e-14,
        1.1015625, -0.09672962645856842, 1.7306161136093256e-14,
        1.1015625, -0.09672962645856842, 1.7306161136093256e-14,
        1.09375, -0.089612158689647, -4.012913552726574e-14,
        1.0859375, -0.08244366921110213, 2.7541708360737882e-14,
        1.0859375, -0.08244366921110213, 2.7541708360737882e-14,
        1.078125, -0.07522342123763792, 5.0396178134370583e-14,
        1.078125, -0.07522342123763792, 5.0396178134370583e-14,
        1.0703125, -0.06795066190852594, 1.8195060030168815e-14,
        1.0625, -0.06062462181648698, 5.213620639136504e-14,
        1.0625, -0.06062462181648698, 5.213620639136504e-14,
        1.0546875, -0.053244514518837605, 2.532168943117445e-14,
        1.0546875, -0.053244514518837605, 2.532168943117445e-14,
        1.046875, -0.045809536031242715, -5.148849572685811e-14,
        1.046875, -0.045809536031242715, -5.148849572685811e-14,
        1.0390625, -0.038318864302141264, 4.6652946995830086e-15,
        1.0390625, -0.038318864302141264, 4.6652946995830086e-15,
        1.03125, -0.03077165866670839, -4.529814257790929e-14,
        1.03125, -0.03077165866670839, -4.529814257790929e-14,
        1.0234375, -0.023167059281490765, -4.361324067851568e-14,
        1.015625, -0.015504186535963527, -1.7274567499706107e-15,
        1.015625, -0.015504186535963527, -1.7274567499706107e-15,
        1.0078125, -0.0077821404420319595, -2.298941004620351e-14,
        1.0078125, -0.0077821404420319595, -2.298941004620351e-14,
        1.0, 0.0, 0.0,
        1.0, 0.0, 0.0,
        0.9921875, 0.007843177461040796, -1.4902732911301337e-14,
        0.984375, 0.01574835696817445, -3.527980389655325e-14,
        0.9765625, 0.023716526617363343, -4.730054772033249e-14,
        0.96875, 0.03174869831457272, 7.580310369375161e-15,
        0.9609375, 0.039845908547249564, -4.9893776716773285e-14,
        0.953125, 0.048009219186383234, -2.262629393030674e-14,
        0.9453125, 0.056239718322899535, -2.345674491018699e-14,
        0.94140625, 0.06038051098892083, -1.3352588834854848e-14,
        0.93359375, 0.06871389254808946, -3.765296820388875e-14,
        0.92578125, 0.07711730334438016, 5.1128335719851986e-14,
        0.91796875, 0.08559193033545398, -5.046674438470119e-14,
        0.9140625, 0.08985632912185793, 3.1218748807418837e-15,
        0.90625, 0.09844007281321865, 3.3871241029241416e-14,
        0.8984375, 0.10709813555638448, -1.7376727386423858e-14,
        0.89453125, 0.11145544092528326, 3.957125899799804e-14,
        0.88671875, 0.12022742699821265, -5.2849453521890294e-14,
        0.8828125, 0.12464244520731427, -3.767012502308738e-14,
        0.875, 0.13353139262449076, 3.1859736349078334e-14,
        0.87109375, 0.13800567301939282, 5.0900642926060466e-14,
        0.86328125, 0.14701474296180095, 8.710783796122478e-15,
        0.859375, 0.15154989812720032, 6.157896229122976e-16,
        0.8515625, 0.16068238169043525, 3.821577743916796e-14,
        0.84765625, 0.16528009093906348, 3.9440046718453496e-14,
        0.83984375, 0.17453941635187675, 2.2924522154618074e-14,
        0.8359375, 0.17920142945774842, -3.742530094732263e-14,
        0.83203125, 0.18388527877016259, -2.5223102140407338e-14,
        0.82421875, 0.1933193110035063, -1.0320443688698849e-14,
        0.8203125, 0.19806991376208316, 1.0634128304268335e-14,
        0.8125, 0.20763936477828793, -4.3425422595242564e-14,
        0.80859375, 0.21245865121420593, -1.2527395755711364e-14,
        0.8046875, 0.21730127569003344, -5.204008743405884e-14,
        0.80078125, 0.22216746534115828, -3.979844515951702e-15,
        0.79296875, 0.2319714654378231, -4.7955860343296286e-14,
        0.7890625, 0.2369097470783572, 5.015686013791602e-16,
        0.78515625, 0.24187253642048745, -7.252318953240293e-16,
        0.78125, 0.2468600779315011, 2.4688324156011588e-14,
        0.7734375, 0.2569104137850218, 5.465121253624792e-15,
        0.76953125, 0.26197371574153294, 4.102651071698446e-14,
        0.765625, 0.2670627852490952, -4.996736502345936e-14,
        0.76171875, 0.27217788591576664, 4.903580708156347e-14,
        0.7578125, 0.27731928541618345, 5.089628039500759e-14,
        0.75390625, 0.28248725557466514, 1.1782016386565151e-14,
        0.74609375, 0.29290401643288533, 4.727452940514406e-14,
        0.7421875, 0.29815337231912054, -4.4204083338755686e-14,
        0.73828125, 0.3034304294199046, 1.548345993498083e-14,
        0.734375, 0.30873548164959175, 2.1522127491642888e-14,
        0.73046875, 0.3140688276249648, 1.1054030169005386e-14,
        0.7265625, 0.31943077076641657, -5.534326352070679e-14,
        0.72265625, 0.3248216194012912, -5.351646604259541e-14,
        0.71875, 0.33024168687052224, 5.4612144489920215e-14,
        0.71484375, 0.3356912916381134, 2.8136969901227338e-14,
        0.7109375, 0.3411707574027787, -1.156568624616423e-14,
    )

    /** For k in 0 until N, 2**(k/N) is about H * (1 + T): the bits of T, and those of H less (k shl 52) / N. */
    private val EXP_TABLE = longArrayOf(
        0x0L, 0x3ff0000000000000L, 0x3c9b3b4f1a88bf6eL, 0x3feff63da9fb3335L,
        -0x438e9fec632723a3L, 0x3fefec9a3e778061L, -0x436fa185ef78992fL, 0x3fefe315e86e7f85L,
        0x3c8cd2523567f613L, 0x3fefd9b0d3158574L, -0x4374317fdc067106L, 0x3fefd06b29ddf6deL,
        0x3c60f74e61e6c861L, 0x3fefc74518759bc8L, 0x3c90a3e45b33d399L, 0x3fefbe3ecac6f383L,
        0x3c979aa65d837b6dL, 0x3fefb5586cf9890fL, 0x3c8eb51a92fdeffcL, 0x3fefac922b7247f7L,
        0x3c3ebe3d702f9cd1L, 0x3fefa3ec32d3d1a2L, -0x4395fccb766f91f5L, 0x3fef9b66affed31bL,
        -0x436aa9add5d042f2L, 0x3fef9301d0125b51L, -0x43af7f1073b115abL, 0x3fef8abdc06c31ccL,
        -0x436e36dc462a0beaL, 0x3fef829aaea92de0L, 0x3c80d3e3e95c55afL, 0x3fef7a98c8a58e51L,
        -0x437fe4ea155a6cb8L, 0x3fef72b83c7d517bL, -0x4370e00faa21cdc3L, 0x3fef6af9388c8deaL,
        0x3c8b898c3f1353bfL, 0x3fef635beb6fcb75L, -0x4369266389ee14daL, 0x3fef5be084045cd4L,
        0x3c9aecf73e3a2f60L, 0x3fef54873168b9aaL, -0x4370187d3479c763L, 0x3fef4d5022fcd91dL,
        0x3c8a6f4144a6c38dL, 0x3fef463b88628cd6L, 0x3c807a05b0e4047dL, 0x3fef3f49917ddc96L,
        0x3c968efde3a8a894L, 0x3fef387a6e756238L, 0x3c875e18f274487dL, 0x3fef31ce4fb2a63fL,
        0x3c80472b981fe7f2L, 0x3fef2b4565e27cddL, -0x43694784c08ef7a2L, 0x3fef24dfe1f56381L,
        0x3c82f7e16d09ab31L, 0x3fef1e9df51fdee1L, -0x43c2de64e5904006L, 0x3fef187fd0dad990L,
        0x3c8b3782720c0ab4L, 0x3fef1285a6e4030bL, 0x3c6e149289cecb8fL, 0x3fef0cafa93e2f56L,
        0x3c834d754db0abb6L, 0x3fef06fe0a31b715L, 0x3c864201e2ac744cL, 0x3fef0170fc4cd831L,
        0x3c8fdd395dd3f84aL, 0x3feefc08b26416ffL, -0x43795c7fc471a4fcL, 0x3feef6c55f929ff1L,
        -0x436db51233b4af98L, 0x3feef1a7373aa9cbL, -0x4366f807e4aed272L, 0x3feeecae6d05d866L,
        -0x438e2e17c16bc92eL, 0x3feee7db34e59ff7L, -0x4366e6e64c31e4ebL, 0x3feee32dc313a8e5L,
        0x3c859f48a72a4c6dL, 0x3feedea64c123422L, -0x436ced9f85d79676L, 0x3feeda4504ac801cL,
        -0x43a75870b7e876a5L, 0x3feed60a21f72e2aL, -0x4383d36498b665e5L, 0x3feed1f5d950a897L,
        0x3c4363ed60c2ac11L, 0x3feece086061892dL, 0x3c9666093b0664efL, 0x3feeca41ed1d0057L,
        0x3c6ecce1daa10379L, 0x3feec6a2b5c13cd0L, 0x3c93ff8e3f0f1230L, 0x3feec32af0d7d3deL,
        0x3c7690cebb7aafb0L, 0x3feebfdad5362a27L, 0x3c931dbdeb54e077L, 0x3feebcb299fddd0dL,
        -0x43706bcbff8e5c72L, 0x3feeb9b2769d2ca7L, -0x43782133236c5cb7L, 0x3feeb6daa2cf6642L,
        -0x4387213942f0c7a1L, 0x3feeb42b569d4f82L, -0x4379edb91384a30aL, 0x3feeb1a4ca5d920fL,
        0x3c93350518fdd78eL, 0x3feeaf4736b527daL, 0x3c7b98b72f8a9b05L, 0x3feead12d497c7fdL,
        0x3c9063e1e21c5409L, 0x3feeab07dd485429L, 0x3c34c7855019c6eaL, 0x3feea9268a5946b7L,
        0x3c9432e62b64c035L, 0x3feea76f15ad2148L, -0x43731bb59e668961L, 0x3feea5e1b976dc09L,
        -0x4373cc3ac410b258L, 0x3feea47eb03a5585L, -0x437bac8776d41652L, 0x3feea34634ccc320L,
        -0x436c312287a9a7a8L, 0x3feea23882552225L, 0x3c5710aa807e1964L, 0x3feea155d44ca973L,
        -0x436c4c1040a1ddd8L, 0x3feea09e667f3bcdL, -0x4395ed5278cb467eL, 0x3feea012750bdabfL,
        -0x439c981047925612L, 0x3fee9fb23c651a2fL, -0x437f23c2ab1f77afL, 0x3fee9f7df9519484L,
        -0x4387e09b81a5c131L, 0x3fee9f75e8ec5f74L, -0x437911b53f748250L, 0x3fee9f9a48a58174L,
        -0x4379e6cde1aa1976L, 0x3fee9feb564267c9L, 0x3c909ccb5e09d4d3L, 0x3feea0694fde5d3fL,
        -0x4384cd2346b25ae3L, 0x3feea11473eb0187L, 0x3c94ecfd5467c06bL, 0x3feea1ed0130c132L,
        0x3c65ebe1abd66c55L, 0x3feea2f336cf4e62L, -0x43775e3ad04c30beL, 0x3feea427543e1a12L,
        -0x436c96490ec4c8ccL, 0x3feea589994cce13L, -0x437fa17bc5e600e2L, 0x3feea71a4623c7adL,
        -0x436b2baf278da892L, 0x3feea8d99b4492edL, 0x3c90ad675b0e8a00L, 0x3feeaac7d98a6699L,
        0x3c8db72fc1f0eab4L, 0x3feeace5422aa0dbL, -0x439a499f633a1801L, 0x3feeaf3216b5448cL,
        0x3c7bf68359f35f44L, 0x3feeb1ae99157736L, -0x436cf6e058e1c27dL, 0x3feeb45b0b91ffc6L,
        -0x43a256477493e1d7L, 0x3feeb737b0cdc5e5L, -0x4393dc06836f46a7L, 0x3feeba44cbc8520fL,
        -0x436dbcbcdd0b0656L, 0x3feebd829fde4e50L, -0x437a3593289971b5L, 0x3feec0f170ca07baL,
        0x3c71affc2b91ce27L, 0x3feec49182a3f090L, 0x3c6dd235e10a73bbL, 0x3feec86319e32323L,
        -0x43783afbdd9ddd9dL, 0x3feecc667b5de565L, 0x3c8b1c86e3e231d5L, 0x3feed09bec4a2d33L,
        -0x436e442e2c4344ebL, 0x3feed503b23e255dL, 0x3c90cc319cee31d2L, 0x3feed99e1330b358L,
        0x3c8469846e735ab3L, 0x3feede6b5579fdbfL, -0x437d20326871624cL, 0x3feee36bbfd3f37aL,
        0x3c8c1a7792cb3387L, 0x3feee89f995ad3adL, -0x436f8470b52e2606L, 0x3feeee07298db666L,
        -0x43aa3c26a9235146L, 0x3feef3a2b84f15fbL, -0x436f5bf1c25909c0L, 0x3feef9728de5593aL,
        -0x4397290bc7526cccL, 0x3feeff76f2fb5e47L, -0x436e111d94a775cbL, 0x3fef05b030a1064aL,
        0x3c74ffd70a5fddcdL, 0x3fef0c1e904bc1d2L, -0x436e4204056d6754L, 0x3fef12c25bd71e09L,
        0x3c736eae30af0cb3L, 0x3fef199bdd85529cL, 0x3c8ee3325c9ffd94L, 0x3fef20ab5fffd07aL,
        0x3c84e08fd10959acL, 0x3fef27f12e57d14bL, 0x3c63cdaf384e1a67L, 0x3fef2f6d9406e7b5L,
        0x3c676b2c6c921968L, 0x3fef3720dcef9069L, -0x437f75e77c334a2eL, 0x3fef3f0b555dc3faL,
        -0x437052a2c0000591L, 0x3fef472d4a07897cL, -0x436ff251c78a56b7L, 0x3fef4f87080d89f2L,
        0x3c74a385a63d07a7L, 0x3fef5818dcfba487L, -0x437d6e61dfbfddf1L, 0x3fef60e316c98398L,
        0x3c8e5a50d5c192acL, 0x3fef69e603db3285L, 0x3c843a59ac016b4bL, 0x3fef7321f301b460L,
        -0x437d2adef84bc1e1L, 0x3fef7c97337b9b5fL, -0x4376d546c4b8f237L, 0x3fef864614f5a129L,
        0x3c74b604603a88d3L, 0x3fef902ee78b3ff6L, 0x3c83c5ec519d7271L, 0x3fef9a51fbc74c83L,
        -0x437008ed702c6e10L, 0x3fefa4afa2a490daL, -0x437251671ddc8b83L, 0x3fefaf482d8e67f1L,
        0x3c8ec3bc41aa2008L, 0x3fefba1bee615a27L, 0x3c842b94c3a9eb32L, 0x3fefc52b376bba97L,
        0x3c8a64a931d185eeL, 0x3fefd0765b6e4540L, -0x4371c8451bc41c13L, 0x3fefdbfdad9cbe14L,
        0x3c77893b4d91cd9dL, 0x3fefe7c1819e90d8L, 0x3c5305c14160cc89L, 0x3feff3c22b8f71f1L,
    )
}
