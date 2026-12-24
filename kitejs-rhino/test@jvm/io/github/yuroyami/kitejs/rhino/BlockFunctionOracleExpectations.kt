/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The port's exact additions for block functions and classic for(let) in corpus/let-const.js; the rest of its IR still matches upstream. */
internal object BlockFunctionOracleExpectations {
    /**
     * The statements before the loop of let-const.js lower as upstream's do. The loop itself does
     * not: its initializer runs inside the scope of its bindings (#234), and upstream's does not.
     */
    fun assertSameUpToTheLoop(upstream: String, ported: String) {
        // The number before the loop: the 1 of `let f = 1`.
        val f = upstream.lines().indexOfLast { it.contains("num=1.0") && (it.contains("ln=6 ") || it.contains("ln=7 ")) }
        check(f > 0) { upstream }
        assertEquals(upstream.lines().take(f + 1), ported.lines().take(f + 1))
        check(upstream != ported)
    }

    fun assertIterationMarkers(root: Node) {
        val iterations = mutableListOf<Node>()
        fun walk(node: Node) {
            if (node.iterationBindings != null) iterations.add(node)
            for (child in node) walk(child)
        }
        walk(root)
        assertEquals(listOf(listOf("g"), listOf("g")), iterations.map { it.iterationBindings })
        val update = iterations.single { it.type == Token.EMPTY }
        assertEquals(Token.EXPR_VOID, assertNotNull(update.next).type)
        assertEquals(Token.INC, assertNotNull(update.next!!.firstChild).type)
    }
}
