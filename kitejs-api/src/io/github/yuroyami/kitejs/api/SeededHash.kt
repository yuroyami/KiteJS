/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.random.Random

/**
 * Hash codes for the keys a script chooses. They depend on a number drawn once per process, so a
 * script cannot prepare keys that share one hash code. The function is HalfSipHash-1-3.
 */
@InternalKiteJsApi
public object SeededHash {
    private val k0 = Random.nextInt()
    private val k1 = Random.nextInt()

    public fun of(text: String): Int {
        val state = State()
        var i = 0
        while (i + 1 < text.length) {
            state.add(text[i].code or (text[i + 1].code shl 16))
            i += 2
        }
        if (i < text.length) state.add(text[i].code)
        return state.finish(text.length)
    }

    public fun of(number: Double): Int {
        val bits = number.toBits()
        val state = State()
        state.add(bits.toInt())
        state.add((bits ushr 32).toInt())
        return state.finish(2)
    }

    public fun of(sign: Int, limbs: IntArray): Int {
        val state = State()
        for (limb in limbs) state.add(limb)
        return state.finish(limbs.size * 4 + sign)
    }

    private class State {
        private var v0 = k0
        private var v1 = k1
        private var v2 = k0 xor 0x6c796765
        private var v3 = k1 xor 0x74656462

        fun add(word: Int) {
            v3 = v3 xor word
            mix()
            v0 = v0 xor word
        }

        fun finish(length: Int): Int {
            add(length)
            v2 = v2 xor 0xff
            repeat(3) { mix() }
            return v1 xor v3
        }

        private fun mix() {
            v0 += v1
            v1 = v1.rotateLeft(5) xor v0
            v0 = v0.rotateLeft(16)
            v2 += v3
            v3 = v3.rotateLeft(8) xor v2
            v0 += v3
            v3 = v3.rotateLeft(7) xor v0
            v2 += v1
            v1 = v1.rotateLeft(13) xor v2
            v2 = v2.rotateLeft(16)
        }
    }
}
