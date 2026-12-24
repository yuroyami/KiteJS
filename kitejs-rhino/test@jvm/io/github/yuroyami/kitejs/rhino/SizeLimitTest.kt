/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.api.assertAnswers
import kotlin.test.Test

/**
 * The limits on the length of a string and the size of a BigInt. The values here come close to them, which is
 * more than the default heap of Node holds, so these run on the JVM only.
 */
class SizeLimitTest {
    /** Each of these would take gigabytes, or a result that no string can hold, without the limit. */
    @Test
    fun everyLongResultIsARangeError() = assertAnswers(
        *listOf(
            "s.replace(/a/g, s)", "s.replace(/a/g, () => s)", "s.replaceAll('a', s)", "'a'.replace('a', '$&'.repeat(9) + big.slice(0, 2 ** 28).replace(/^/, big))",
            "s.replace(/^/, big + big.slice(9))", "[big, big].toString()", "[big, big].toLocaleString()", "[big, big].join('')",
            "var t = new Uint8Array(70000); t.join(s)", "encodeURIComponent('\\u4e00'.repeat(2 ** 26))", "escape('\\u4e00'.repeat(2 ** 27))",
            "big.anchor(big)", "var e = new Error(big); e.name = big; e.toString()", "({ [Symbol.toStringTag]: big + 'a'.repeat(2 ** 28 - 30) }).toString()",
        ).map { "var s = 'a'.repeat(2 ** 16), big = 'a'.repeat(2 ** 28); $it" to "throws RangeError" }.toTypedArray(),
    )

    @Test
    fun theSizeLimitHoldsForEveryOperation() = assertAnswers(
        "BigInt('0x1' + '0'.repeat(2 ** 28))" to "throws SyntaxError",
        "BigInt('0x' + '0'.repeat(2 ** 20) + 'f')" to "15",
        "var x = 2n ** (2n ** 30n - 1n); x + x" to "throws RangeError",
        "var x = 2n ** (2n ** 30n - 1n); x - -x" to "throws RangeError",
        "2n ** (2n ** 30n)" to "throws RangeError",
        "(2n ** (2n ** 29n)).toString(2)" to "throws RangeError",
    )
}
