/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.quickjs

import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.function
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class WebMemoryTest {

    /** WebAssembly gives an address past 2 GB as a negative number, which every read and write has to undo. */
    @Test
    fun anEngineWorksPastTwoGigabytes() = runTest {
        QuickJs.load()
        KiteJs(QuickJs).use { js ->
            js.evaluate("var full = []; for (var i = 0; i < 9; i++) full.push(new ArrayBuffer(250000000))")
            js.evaluate("var text = 'ab\\u4e2d'.repeat(200000), list = Array.from({ length: 1000 }, (_, i) => i)")
            js.global.function("same") { args -> args[0] }
            assertEquals(600_000, js.evaluate("same(text)").asString().length)
            assertEquals(499_500.0, js.evaluate("list").asArray().toList().sumOf { it as Double })
            js.global["bytes"] = ByteArray(100_000) { 7 }
            assertEquals(700_000, js.evaluate("new Uint8Array(bytes).reduce((a, b) => a + b, 0)").asInt())
            assertContentEquals(ByteArray(100_000) { 7 }, js.global["bytes"].asObject().toByteArrayOrNull())
        }
        KiteJs(QuickJs).use { js -> assertEquals("ok", js.evaluate("'o' + 'k'").asString()) }
    }
}
