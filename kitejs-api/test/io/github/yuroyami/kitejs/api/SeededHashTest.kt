/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SeededHashTest {

    @Test
    fun textsThatShareAPlainHashCodeDoNotShareASeededOne() {
        var texts = listOf("")
        repeat(10) { texts = texts.flatMap { listOf(it + "Aa", it + "BB") } }
        assertEquals(1, texts.map { it.hashCode() }.toSet().size)
        assertTrue(texts.map { SeededHash.of(it) }.toSet().size > 1000)
        assertEquals(SeededHash.of("AaBB"), SeededHash.of("Aa" + "BB"))
    }

    @Test
    fun numbersThatDifferInTheHighBitsDoNotCollide() {
        val hashes = (1..1000).map { SeededHash.of(it * 4294967296.0) }.toSet()
        assertTrue(hashes.size > 990)
    }
}
