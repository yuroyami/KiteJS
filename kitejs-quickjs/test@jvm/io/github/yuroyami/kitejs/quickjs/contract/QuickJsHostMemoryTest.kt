/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.quickjs.contract

import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.function
import io.github.yuroyami.kitejs.quickjs.QuickJs
import kotlin.test.Test
import kotlin.test.assertEquals

class QuickJsHostMemoryTest {

    /** The engine frees the arguments of finished host calls while the script still runs. */
    @Test
    fun objectsPassedToHostFunctionsDoNotPileUp() {
        KiteJs(QuickJs) { memoryLimit = 32L * 1024 * 1024 }.use { js ->
            js.global.function("take") { args -> args.size }
            assertEquals(1, js.evaluate("for (var i = 0; i < 300000; i++) take({ a: 1, b: [1, 2] }); 1").asInt())
        }
    }
}
