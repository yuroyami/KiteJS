/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/**
 * An overflow of the stack is a trap here, which no Kotlin code can catch. JavaScript shares the stack and
 * can catch its own overflow, so it tries to put 16,000 arguments, 128 KB, on the stack.
 */
internal actual fun nativeStackProbe(): (() -> Boolean)? = stackProbeOf().let { probe -> { probe() } }

internal actual val isStackProbeSlow: Boolean get() = true

private fun stackProbeOf(): () -> Boolean = js(
    """{
        const room = new Array(16000).fill(0), sink = () => 0;
        return () => { try { sink.apply(null, room); return true } catch (e) { return false } };
    }"""
)
