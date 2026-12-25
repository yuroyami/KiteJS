/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.quickjs.bridge

/*
 * The C surface in native/kitejs_quickjs.h, one function each, as every platform reaches it: JNI
 * on the JVM and Android, cinterop on Kotlin/Native, a WebAssembly instance on JS and Wasm. An
 * engine is a pointer, carried as a Long; a value is an Int handle into the engine's table.
 *
 * Anything that answers a handle answers -1 when something was thrown, and [exception] then
 * hands the thrown value over.
 */
internal interface QuickJsBridge {
    fun newEngine(id: Int, memoryLimit: Double, stackSize: Double, options: Int): Long
    fun free(e: Long)
    fun enter(e: Long)
    fun setBudget(e: Long, budget: Double)
    fun askHost(e: Long, ask: Boolean)
    fun stopReason(e: Long): Int
    fun version(): String

    fun type(e: Long, h: Int): Int
    fun number(e: Long, h: Int): Double

    /** The string [h] converts to, or null when converting threw. */
    fun string(e: Long, h: Int): String?
    fun identity(e: Long, h: Int): Double
    fun isPromise(e: Long, h: Int): Boolean
    fun dup(e: Long, h: Int): Int
    fun release(e: Long, h: Int)

    fun newNumber(e: Long, d: Double): Int
    fun newString(e: Long, s: String): Int
    fun newObject(e: Long): Int
    fun newArray(e: Long): Int

    /** A Uint8Array over a new ArrayBuffer with a copy of [bytes]. */
    fun newBytes(e: Long, bytes: ByteArray): Int

    /** A copy of the bytes [h], of [TYPE_BYTES], views, or null when copying threw. */
    fun viewBytes(e: Long, h: Int): ByteArray?

    /** These, down to [delete], answer -1 when something was thrown. */
    fun arrayPush(e: Long, array: Int, value: Int): Int
    fun objectPut(e: Long, obj: Int, key: String, value: Int): Int
    fun arrayLength(e: Long, array: Int): Int
    fun arrayGet(e: Long, array: Int, index: Int): Int

    /**
     * Reads [count] elements, [READ_BLOCK] at most, from [start] on. Each fills two places of
     * [out]: its type, and the number, the boolean as 0 or 1, 0 for undefined and null, or a
     * handle for anything else.
     */
    fun arrayRead(e: Long, array: Int, start: Int, count: Int, out: DoubleArray): Int
    fun get(e: Long, obj: Int, key: String): Int

    /** `obj[key] = value` as sloppy code does it: a write that is refused is silent. */
    fun set(e: Long, obj: Int, key: String, value: Int): Int
    fun setIndex(e: Long, obj: Int, index: Int, value: Int): Int

    /** 1 or 0. */
    fun has(e: Long, obj: Int, key: String): Int
    fun delete(e: Long, obj: Int, key: String): Int
    fun global(e: Long): Int

    fun compile(e: Long, source: String, file: String): Int
    fun run(e: Long, compiled: Int): Int

    /** [resolve] and [load] are functions of this engine; see `kite_set_module_loader`. */
    fun setModuleLoader(e: Long, resolve: Int, load: Int)

    /** The module of three strings, which [run] runs and then answers a promise. */
    fun compileModule(e: Long, source: Int, file: Int, url: Int): Int

    /** The namespace object of [module], or -1 when its [promise] is rejected. */
    fun moduleNamespace(e: Long, module: Int, promise: Int): Int

    /** The bytecode of [compiled], or null when writing it threw. */
    fun writeScript(e: Long, compiled: Int): ByteArray?

    /** A script from [bytes] that [writeScript] wrote, as [compile] answers one. */
    fun readScript(e: Long, bytes: ByteArray): Int
    /** Whether [runPausing] and [drainPausing] can pause; only the web, with WebAssembly stack switching. */
    fun canPause(): Boolean = false

    /** [run], where the script may pause when the interrupt hook answers [INTERRUPT_PAUSE]. */
    suspend fun runPausing(e: Long, compiled: Int): Int = run(e, compiled)

    /** [drain], where a job may pause the same way. */
    suspend fun drainPausing(e: Long): Int = drain(e)

    fun pushArg(e: Long, h: Int)
    fun call(e: Long, fn: Int, self: Int): Int
    fun construct(e: Long, fn: Int): Int
    fun drain(e: Long): Int
    fun discardJobs(e: Long)

    /** The reason of the oldest rejection that no handler took, or -1. Needs [OPT_REJECTIONS]. */
    fun takeRejection(e: Long): Int
    fun exception(e: Long): Int

    fun newFunction(e: Long, fn: Int, name: String, arity: Int): Int

    /**
     * An array of two functions for the prelude: (promise, onFulfilled, onRejected), which watches a
     * promise and looks nothing up on it, and (value), which answers its TYPE number.
     */
    fun newNatives(e: Long): Int
    fun deadFunction(e: Long): Int
    fun cbThis(e: Long): Int
    fun cbArg(e: Long, index: Int): Int

    companion object {
        const val UNDEFINED = 0
        const val NULL = 1
        const val TRUE = 2
        const val FALSE = 3

        const val TYPE_UNDEFINED = 0
        const val TYPE_NULL = 1
        const val TYPE_BOOLEAN = 2
        const val TYPE_NUMBER = 3
        const val TYPE_BIGINT = 4
        const val TYPE_STRING = 5
        const val TYPE_SYMBOL = 6
        const val TYPE_ARRAY = 7
        const val TYPE_FUNCTION = 8
        const val TYPE_BYTES = 10
        const val TYPE_DATE = 11
        const val TYPE_MAP = 12
        const val TYPE_SET = 13
        const val TYPE_BOXED = 14
        const val TYPE_OPAQUE = 15

        const val STOP_NONE = 0
        const val STOP_BUDGET = 1
        const val STOP_HOOK = 2
        const val STOP_HOOK_THREW = 3
        const val STOP_MEMORY = 4

        /** What the interrupt hook answers to have the script pause, as KITE_INTERRUPT_PAUSE. */
        const val INTERRUPT_PAUSE = 3

        /** The most elements one [arrayRead] answers. */
        const val READ_BLOCK = 64

        const val OPT_CLOCK = 1
        const val OPT_TIME_ZONE = 2
        const val OPT_INTERRUPT = 4
        const val OPT_REJECTIONS = 8
    }
}

/** This platform's way in, once [loadBridge] has made it ready. */
internal expect fun bridge(): QuickJsBridge

/** Makes the bridge ready. Only the WebAssembly build has anything to do. */
internal expect suspend fun loadBridge()

/** Whether [bridge] is ready: always, but on the web once [loadBridge] has finished. */
internal expect fun bridgeLoaded(): Boolean

/** Something that tells this thread from every other, for keeping an engine on its own thread. */
internal expect fun currentThreadToken(): Any

/** Asks the collector of the platform to run, and gives it a moment to report. Does nothing on the web. */
internal expect fun collectGarbage()

/**
 * Hears when a handle's Kotlin wrapper is garbage collected, so its slot in the engine's table
 * can be freed. [release] is called on whatever thread the collector uses, so it only queues.
 */
internal expect class HandleCleaner(release: (Int) -> Unit) {
    /** Watches [owner]; keep what this answers in a field of [owner], or the watch may end early. */
    fun register(owner: Any, handle: Int): Any?

    /** Hands over what has been collected, where the platform has to be asked. Engine thread only. */
    fun poll()

    /**
     * Stops the watch that [register] answered [watch] for, so its handle is not released twice
     * when the host has released it itself. Engine thread only.
     */
    fun cancel(watch: Any?)
}
