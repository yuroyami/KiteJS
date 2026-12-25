/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.quickjs.bridge

import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue

/** The native methods native/jni/kitejs_quickjs_jni.c implements, one per C function. */
internal object JniNatives {
    @JvmStatic external fun newEngine(id: Int, memoryLimit: Double, stackSize: Double, options: Int): Long
    @JvmStatic external fun free(e: Long)
    @JvmStatic external fun enter(e: Long)
    @JvmStatic external fun setBudget(e: Long, budget: Double)
    @JvmStatic external fun askHost(e: Long, ask: Boolean)
    @JvmStatic external fun stopReason(e: Long): Int
    @JvmStatic external fun version(): String
    @JvmStatic external fun type(e: Long, h: Int): Int
    @JvmStatic external fun number(e: Long, h: Int): Double
    @JvmStatic external fun string(e: Long, h: Int): String?
    @JvmStatic external fun identity(e: Long, h: Int): Double
    @JvmStatic external fun isPromise(e: Long, h: Int): Boolean
    @JvmStatic external fun dup(e: Long, h: Int): Int
    @JvmStatic external fun release(e: Long, h: Int)
    @JvmStatic external fun newNumber(e: Long, d: Double): Int
    @JvmStatic external fun newString(e: Long, s: String): Int
    @JvmStatic external fun newObject(e: Long): Int
    @JvmStatic external fun newArray(e: Long): Int
    @JvmStatic external fun newBytes(e: Long, bytes: ByteArray): Int
    @JvmStatic external fun viewBytes(e: Long, h: Int): ByteArray?
    @JvmStatic external fun arrayPush(e: Long, array: Int, value: Int): Int
    @JvmStatic external fun objectPut(e: Long, obj: Int, key: String, value: Int): Int
    @JvmStatic external fun arrayLength(e: Long, array: Int): Int
    @JvmStatic external fun arrayGet(e: Long, array: Int, index: Int): Int
    @JvmStatic external fun get(e: Long, obj: Int, key: String): Int
    @JvmStatic external fun arrayRead(e: Long, array: Int, start: Int, count: Int, out: DoubleArray): Int
    @JvmStatic external fun set(e: Long, obj: Int, key: String, value: Int): Int
    @JvmStatic external fun setIndex(e: Long, obj: Int, index: Int, value: Int): Int
    @JvmStatic external fun has(e: Long, obj: Int, key: String): Int
    @JvmStatic external fun delete(e: Long, obj: Int, key: String): Int
    @JvmStatic external fun newNatives(e: Long): Int
    @JvmStatic external fun global(e: Long): Int
    @JvmStatic external fun compile(e: Long, source: String, file: String): Int
    @JvmStatic external fun run(e: Long, compiled: Int): Int
    @JvmStatic external fun setModuleLoader(e: Long, resolve: Int, load: Int)
    @JvmStatic external fun compileModule(e: Long, source: Int, file: Int, url: Int): Int
    @JvmStatic external fun moduleNamespace(e: Long, module: Int, promise: Int): Int
    @JvmStatic external fun writeScript(e: Long, compiled: Int): ByteArray?
    @JvmStatic external fun readScript(e: Long, bytes: ByteArray): Int
    @JvmStatic external fun pushArg(e: Long, h: Int)
    @JvmStatic external fun call(e: Long, fn: Int, self: Int): Int
    @JvmStatic external fun construct(e: Long, fn: Int): Int
    @JvmStatic external fun drain(e: Long): Int
    @JvmStatic external fun discardJobs(e: Long)
    @JvmStatic external fun takeRejection(e: Long): Int
    @JvmStatic external fun exception(e: Long): Int
    @JvmStatic external fun newFunction(e: Long, fn: Int, name: String, arity: Int): Int
    @JvmStatic external fun deadFunction(e: Long): Int
    @JvmStatic external fun cbThis(e: Long): Int
    @JvmStatic external fun cbArg(e: Long, index: Int): Int
}

/** Where the C side calls back into Kotlin, by the names and signatures the JNI glue looks up. */
internal object JniHost {
    @JvmStatic fun call(engine: Int, fn: Int, argc: Int): Int = QuickJsHost.call(engine, fn, argc)
    @JvmStatic fun interrupt(engine: Int): Int = QuickJsHost.interrupt(engine)
    @JvmStatic fun now(engine: Int): Double = QuickJsHost.now(engine)
    @JvmStatic fun timeZoneOffset(engine: Int, time: Double): Int = QuickJsHost.timeZoneOffset(engine, time)
}

/**
 * The load of the JNI library, outside any static initializer: there the JVM would wrap the
 * loader's error in an ExceptionInInitializerError, then answer every later use with a
 * NoClassDefFoundError, none of them a JsEngineError.
 */
private val library = LibraryLoad(::loadNativeLibrary)

/** QuickJS through JNI, once [library] has loaded the library. */
private object JniBridge : QuickJsBridge {

    override fun newEngine(id: Int, memoryLimit: Double, stackSize: Double, options: Int): Long =
        JniNatives.newEngine(id, memoryLimit, stackSize, options)

    override fun free(e: Long) = JniNatives.free(e)
    override fun enter(e: Long) = JniNatives.enter(e)
    override fun setBudget(e: Long, budget: Double) = JniNatives.setBudget(e, budget)
    override fun askHost(e: Long, ask: Boolean) = JniNatives.askHost(e, ask)
    override fun stopReason(e: Long): Int = JniNatives.stopReason(e)
    override fun version(): String = JniNatives.version()
    override fun type(e: Long, h: Int): Int = JniNatives.type(e, h)
    override fun number(e: Long, h: Int): Double = JniNatives.number(e, h)
    override fun string(e: Long, h: Int): String? = JniNatives.string(e, h)
    override fun identity(e: Long, h: Int): Double = JniNatives.identity(e, h)
    override fun isPromise(e: Long, h: Int): Boolean = JniNatives.isPromise(e, h)
    override fun dup(e: Long, h: Int): Int = JniNatives.dup(e, h)
    override fun release(e: Long, h: Int) = JniNatives.release(e, h)
    override fun newNumber(e: Long, d: Double): Int = JniNatives.newNumber(e, d)
    override fun newString(e: Long, s: String): Int = JniNatives.newString(e, s)
    override fun newObject(e: Long): Int = JniNatives.newObject(e)
    override fun newArray(e: Long): Int = JniNatives.newArray(e)
    override fun newBytes(e: Long, bytes: ByteArray): Int = JniNatives.newBytes(e, bytes)
    override fun viewBytes(e: Long, h: Int): ByteArray? = JniNatives.viewBytes(e, h)
    override fun arrayPush(e: Long, array: Int, value: Int): Int = JniNatives.arrayPush(e, array, value)
    override fun objectPut(e: Long, obj: Int, key: String, value: Int): Int = JniNatives.objectPut(e, obj, key, value)
    override fun arrayLength(e: Long, array: Int): Int = JniNatives.arrayLength(e, array)
    override fun arrayGet(e: Long, array: Int, index: Int): Int = JniNatives.arrayGet(e, array, index)
    override fun get(e: Long, obj: Int, key: String): Int = JniNatives.get(e, obj, key)
    override fun arrayRead(e: Long, array: Int, start: Int, count: Int, out: DoubleArray): Int =
        JniNatives.arrayRead(e, array, start, count, out)

    override fun set(e: Long, obj: Int, key: String, value: Int): Int = JniNatives.set(e, obj, key, value)
    override fun setIndex(e: Long, obj: Int, index: Int, value: Int): Int = JniNatives.setIndex(e, obj, index, value)
    override fun has(e: Long, obj: Int, key: String): Int = JniNatives.has(e, obj, key)
    override fun delete(e: Long, obj: Int, key: String): Int = JniNatives.delete(e, obj, key)
    override fun newNatives(e: Long): Int = JniNatives.newNatives(e)
    override fun global(e: Long): Int = JniNatives.global(e)
    override fun compile(e: Long, source: String, file: String): Int = JniNatives.compile(e, source, file)
    override fun writeScript(e: Long, compiled: Int): ByteArray? = JniNatives.writeScript(e, compiled)
    override fun readScript(e: Long, bytes: ByteArray): Int = JniNatives.readScript(e, bytes)
    override fun run(e: Long, compiled: Int): Int = JniNatives.run(e, compiled)
    override fun setModuleLoader(e: Long, resolve: Int, load: Int) = JniNatives.setModuleLoader(e, resolve, load)
    override fun compileModule(e: Long, source: Int, file: Int, url: Int): Int = JniNatives.compileModule(e, source, file, url)
    override fun moduleNamespace(e: Long, module: Int, promise: Int): Int = JniNatives.moduleNamespace(e, module, promise)
    override fun pushArg(e: Long, h: Int) = JniNatives.pushArg(e, h)
    override fun call(e: Long, fn: Int, self: Int): Int = JniNatives.call(e, fn, self)
    override fun construct(e: Long, fn: Int): Int = JniNatives.construct(e, fn)
    override fun drain(e: Long): Int = JniNatives.drain(e)
    override fun discardJobs(e: Long) = JniNatives.discardJobs(e)
    override fun takeRejection(e: Long): Int = JniNatives.takeRejection(e)
    override fun exception(e: Long): Int = JniNatives.exception(e)
    override fun newFunction(e: Long, fn: Int, name: String, arity: Int): Int = JniNatives.newFunction(e, fn, name, arity)
    override fun deadFunction(e: Long): Int = JniNatives.deadFunction(e)
    override fun cbThis(e: Long): Int = JniNatives.cbThis(e)
    override fun cbArg(e: Long, index: Int): Int = JniNatives.cbArg(e, index)
}

internal actual fun bridge(): QuickJsBridge {
    library.ensure()
    return JniBridge
}

internal actual suspend fun loadBridge() {}

internal actual fun bridgeLoaded(): Boolean = library.loaded

internal actual fun currentThreadToken(): Any = Thread.currentThread()

/** The references go to their queues on another thread, so this waits for one that is sure to go. */
internal actual fun collectGarbage() {
    val queue = ReferenceQueue<Any>()
    val sentinel = PhantomReference(Any(), queue)
    Runtime.getRuntime().gc()
    try {
        queue.remove(COLLECTION_WAIT_MILLIS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
    }
    sentinel.clear()
}

private const val COLLECTION_WAIT_MILLIS = 100L

internal actual class HandleCleaner actual constructor(private val release: (Int) -> Unit) {

    private val queue = ReferenceQueue<Any>()

    /** The references themselves have to stay reachable until the collector enqueues them. */
    private val live = HashSet<Watch>()

    private class Watch(owner: Any, queue: ReferenceQueue<Any>, val handle: Int) : PhantomReference<Any>(owner, queue)

    actual fun register(owner: Any, handle: Int): Any? {
        val watch = Watch(owner, queue, handle)
        live += watch
        return watch
    }

    actual fun cancel(watch: Any?) {
        if (watch !is Watch) return
        live -= watch
        watch.clear()
    }

    actual fun poll() {
        while (true) {
            val watch = queue.poll() as Watch? ?: return
            live -= watch
            release(watch.handle)
        }
    }
}
