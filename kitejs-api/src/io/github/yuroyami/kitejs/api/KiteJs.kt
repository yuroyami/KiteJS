/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.coroutines.cancellation.CancellationException
import kotlin.jvm.JvmStatic
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * An engine and the global scope that goes with it. One instance belongs to the thread that opened
 * it: use it and close it there.
 *
 * ```
 * KiteJs(Rhino).use { js ->
 *     js.global.function("shout") { args -> args.first().asString().uppercase() }
 *     println(js.evaluate("shout('hi')").asString())   // HI
 * }
 * ```
 *
 * Every outermost call from the host into the engine, `evaluate`, running a [JsScript], calling a
 * [JsFunction] or a method, runs the Promise reactions it queued before it returns. Work queued
 * later, from a host callback, waits for the next such call or for [runMicrotasks].
 *
 * A host function throws a value in the script, where a `catch` sees it, with [JsThrow]. Any other
 * exception a host function throws is not a JavaScript exception: no `catch` in the script sees
 * it, and it comes out of the call that started the script as itself when it is a [JsException],
 * or inside a [JsEngineError] otherwise.
 */
public abstract class KiteJs @InternalKiteJsApi constructor() : AutoCloseable {

    /** The engine underneath, such as `Rhino` or `QuickJs`. */
    public abstract val engine: JsEngine<*>

    /** The global object. Bind host functions and values onto it. */
    public abstract val global: JsObject

    /** The engine's name and version. */
    public abstract val version: String

    /** The well-known symbols, such as `Symbol.iterator`, as keys for [JsObject]. */
    public val symbols: JsSymbols = JsSymbols(this)

    /** Parses and runs [source]. The answer is the last expression's value. */
    @Throws(JsException::class)
    public abstract fun evaluate(source: String, fileName: String = "<eval>"): JsValue

    /** [evaluate] with the default file name, for a language that has no default arguments. */
    @Throws(JsException::class)
    public fun evaluate(source: String): JsValue = evaluate(source, "<eval>")

    /**
     * Runs [source] as a module, which can `import` what [KiteJsConfig.moduleLoader] finds, and
     * answers its namespace object: a property for each export, and `default` for the default one.
     * [fileName] is the module's name, from which its relative imports are resolved. A module
     * evaluated under a name that another one has takes its place for later imports.
     *
     * Throws what the module or one it imports threw. When a top-level `await` still waits once the
     * Promise reactions have run, this returns with the exports as they are, some of which may have
     * no value yet, and a later failure goes to [KiteJsConfig.onUnhandledRejection].
     */
    @Throws(JsException::class)
    public open fun evaluateModule(source: String, fileName: String = "<module>"): JsObject =
        throw JsEngineError("${engine.name} has no modules")

    /** [evaluateModule] with the default file name. */
    @Throws(JsException::class)
    public fun evaluateModule(source: String): JsObject = evaluateModule(source, "<module>")

    /** Parses [source] once so it can be run many times. */
    @Throws(JsException::class)
    public abstract fun compile(source: String, fileName: String = "<script>"): JsScript

    /** [compile] with the default file name. */
    @Throws(JsException::class)
    public fun compile(source: String): JsScript = compile(source, "<script>")

    /**
     * A script from [bytecode] that [JsScript.bytecode] wrote in an engine of the same kind and
     * version, ready to run here without a parse. The engine runs bytecode without checking it,
     * so load only bytecode the host wrote itself, never bytes from a document or the network.
     * Throws a [JsEngineError] on an engine that has no bytecode, and for bytes it cannot read.
     */
    @Throws(JsException::class)
    public open fun loadBytecode(bytecode: ByteArray): JsScript =
        throw JsEngineError("${engine.name} has no bytecode")

    /**
     * Whether [evaluatePausing] really pauses here. Only QuickJS on a browser or Node with
     * WebAssembly stack switching (JSPI) can; everywhere else it runs like [evaluate].
     */
    public open val canPause: Boolean get() = false

    /**
     * Runs [source] like [evaluate], but where [canPause] is true the script pauses about every
     * [slice] and lets the event loop run before it goes on. A long script then does not freeze
     * the page on a platform with one thread.
     *
     * The script pauses only while no host function runs, and only one such run pauses at a time
     * in a process. While a script is paused, every other call into this engine throws a
     * [JsEngineError]; other engines stay usable. Where the script cannot pause, it runs to the
     * end in one go.
     */
    @Throws(JsException::class, CancellationException::class)
    public open suspend fun evaluatePausing(
        source: String,
        fileName: String = "<eval>",
        slice: Duration = 16.milliseconds,
    ): JsValue = evaluate(source, fileName)

    /**
     * Runs whatever the promise callbacks have queued. Evaluating already drains the queue at the
     * end of the call, so this is only for work queued from a host callback afterwards.
     */
    @Throws(JsException::class)
    public abstract fun runMicrotasks()

    /** A Kotlin value as the engine sees it, collections and all. See [Converters]. */
    @Throws(JsException::class)
    public abstract fun valueOf(value: Any?): JsValue

    /** A fresh empty object, the same as `{}` in a script. */
    @Throws(JsException::class)
    public abstract fun newObject(): JsObject

    /** A fresh array holding [elements]. */
    @Throws(JsException::class)
    public abstract fun newArray(vararg elements: Any?): JsArray

    /**
     * Releases the engine. Using it afterwards throws, and so does every handle it gave out.
     * Only the thread that opened it can release it; from another thread this throws and leaves
     * the engine open. Closing it again does nothing.
     */
    abstract override fun close()

    // ---- What the engine provides for the host bindings and the promise helpers -------------------

    /**
     * A host function named [name]. [body] gets `this` and the arguments, and its answer goes
     * back through [Converters].
     */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun newFunction(
        name: String,
        arity: Int,
        body: (self: JsValue, args: List<JsValue>) -> Any?,
    ): JsFunction

    /** A host constructor: `new` makes a plain object and hands it to [build] to fill in. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun newConstructor(
        name: String,
        arity: Int,
        build: (JsObject, List<JsValue>) -> Unit,
    ): JsFunction

    /** The symbol that is `Symbol[name]` in a fresh engine, whatever a script made of `Symbol`. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun wellKnownSymbol(name: String): JsSymbol

    /** Runs [body], and counts all it does in the engine against one budget, as one call from the host. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun <T> asOneCall(body: () -> T): T

    /** Whether [obj] has a callable `then`, read once, as a host call. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun thenableCheck(obj: JsObject): Boolean

    /** What [onSettled] does; see there. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun watchSettlement(value: JsValue, onSettled: (JsValue, JsValue?) -> Unit): Boolean

    /** What [newPromise] answers: a promise of the engine's own class, whatever a script made of `Promise`. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun newIntrinsicPromise(): JsPromiseHandle

    public companion object {
        /**
         * Builds an engine on [engine] with its defaults, for a language that cannot call the
         * [KiteJs] function: `KiteJs js = KiteJs.open(Rhino.INSTANCE);` in Java.
         */
        @JvmStatic
        @Throws(JsException::class)
        public fun <C : KiteJsConfig> open(engine: JsEngine<C>): KiteJs = KiteJs(engine) {}

        /** Builds an engine on [engine], with its configuration filled in by [configure]. */
        @JvmStatic
        @Throws(JsException::class)
        public fun <C : KiteJsConfig> open(engine: JsEngine<C>, configure: KiteJsConfigurer<C>): KiteJs =
            KiteJs(engine) { configure.configure(this) }
    }
}

/** Fills in a configuration. In Java it is a lambda that returns nothing: `config -> config.setSealBuiltins(true)`. */
public fun interface KiteJsConfigurer<in C : KiteJsConfig> {
    public fun configure(config: C)
}
