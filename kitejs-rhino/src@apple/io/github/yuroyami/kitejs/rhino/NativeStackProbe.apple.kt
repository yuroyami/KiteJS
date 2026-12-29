/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package io.github.yuroyami.kitejs.rhino

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.rawValue
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toCPointer
import platform.posix.dlsym
import platform.posix.pthread_get_stackaddr_np
import platform.posix.pthread_get_stacksize_np
import platform.posix.pthread_self
import platform.posix.pthread_t

internal actual fun nativeStackProbe(): (() -> Boolean)? {
    val capture = dlsym(RTLD_DEFAULT.toCPointer<ByteVar>(), "unw_getcontext") ?: return null
    return AppleStackProbe(capture.reinterpret())::hasRoom
}

/** The handle that searches every loaded library, a macro that Kotlin does not see. */
private const val RTLD_DEFAULT = -2L

private typealias CaptureRegisters = CFunction<(COpaquePointer?) -> Int>

/** The words that [CaptureRegisters] writes, released when the probe becomes unreachable. */
private class Registers {
    val words = nativeHeap.allocArray<ULongVar>(WORDS)

    fun release() = nativeHeap.free(words.rawValue)

    private companion object {
        /** The size of `unw_context_t` is 68 words on arm64 and 21 on x64. */
        const val WORDS = 128
    }
}

/**
 * Compares the stack pointer with the end of the stack of this thread. Kotlin cannot take the address
 * of a local variable, so the stack pointer comes from `unw_getcontext`.
 */
internal class AppleStackProbe(private val capture: CPointer<CaptureRegisters>) {
    private val registers = Registers()

    @Suppress("unused")
    private val cleaner = createCleaner(registers) { it.release() }

    private var thread: pthread_t? = null
    private var low = 0uL
    private var high = 0uL

    fun hasRoom(): Boolean {
        capture(registers.words)
        val stackPointer = registers.words[STACK_POINTER]
        val current = pthread_self()
        if (thread != current) {
            readLimits()
            thread = current
        }
        // Outside the limits the system reported, nothing is known about the room.
        if (stackPointer < low || stackPointer > high) return true
        // A small stack keeps a quarter free, so that some script can run on it at all.
        return stackPointer - low >= minOf(STACK_HEADROOM, (high - low) / 4uL)
    }

    private fun readLimits() {
        high = pthread_get_stackaddr_np(pthread_self()).rawValue.toLong().toULong() and ADDRESS_BITS
        low = high - pthread_get_stacksize_np(pthread_self())
    }

    private companion object {
        /** Room for an execution frame of the interpreter, the error and the unwinding. */
        const val STACK_HEADROOM = 262_144uL

        /** watchosArm64 has 32-bit pointers, and `toLong` copies their highest bit into the upper half. */
        val ADDRESS_BITS = if (sizeOf<COpaquePointerVar>() == 4L) 0xFFFF_FFFFuL else ULong.MAX_VALUE

        /** Where `unw_getcontext` puts the stack pointer, counted in words. */
        val STACK_POINTER = if (Platform.cpuArchitecture == CpuArchitecture.X64) 7 else 31
    }
}

internal actual val isStackProbeSlow: Boolean get() = false
