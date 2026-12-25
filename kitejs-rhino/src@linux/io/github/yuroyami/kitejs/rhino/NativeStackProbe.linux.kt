/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package io.github.yuroyami.kitejs.rhino

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.rawValue
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.posix.dlsym
import platform.posix.pthread_attr_destroy
import platform.posix.pthread_attr_getstack
import platform.posix.pthread_attr_t
import platform.posix.pthread_self
import platform.posix.pthread_t
import platform.posix.size_tVar

internal actual fun nativeStackProbe(): (() -> Boolean)? {
    val capture = dlsym(null, "getcontext") ?: return null
    // Kotlin leaves this GNU function out of its bindings.
    val attributesOf = dlsym(null, "pthread_getattr_np") ?: return null
    return LinuxStackProbe(capture.reinterpret(), attributesOf.reinterpret())::hasRoom
}

private typealias CaptureRegisters = CFunction<(COpaquePointer?) -> Int>
private typealias AttributesOfThread = CFunction<(pthread_t, CPointer<pthread_attr_t>?) -> Int>

/** The words that [CaptureRegisters] writes, released when the probe becomes unreachable. */
private class Registers {
    val words = nativeHeap.allocArray<ULongVar>(WORDS)

    fun release() = nativeHeap.free(words.rawValue)

    private companion object {
        /** `ucontext_t` has 4,560 bytes on arm64 and 968 on x64. */
        const val WORDS = 1024
    }
}

/**
 * Compares the stack pointer with the end of the stack of this thread. Kotlin cannot take the address
 * of a local variable, so the stack pointer comes from `getcontext`.
 */
internal class LinuxStackProbe(
    private val capture: CPointer<CaptureRegisters>,
    private val attributesOf: CPointer<AttributesOfThread>,
) {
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

    private fun readLimits() = memScoped {
        low = 0uL
        high = 0uL
        val attributes = alloc<pthread_attr_t>()
        if (attributesOf(pthread_self(), attributes.ptr) != 0) return@memScoped
        val start = alloc<COpaquePointerVar>()
        val size = alloc<size_tVar>()
        if (pthread_attr_getstack(attributes.ptr, start.ptr, size.ptr) == 0) {
            low = start.value.rawValue.toLong().toULong()
            high = low + size.value
        }
        pthread_attr_destroy(attributes.ptr)
    }

    private companion object {
        /** Room for an execution frame of the interpreter, the error and the unwinding. */
        const val STACK_HEADROOM = 262_144uL

        /** Where glibc's `getcontext` puts the stack pointer in `ucontext_t`, counted in words. */
        val STACK_POINTER = if (Platform.cpuArchitecture == CpuArchitecture.X64) 20 else 54
    }
}

internal actual val isStackProbeSlow: Boolean get() = false
