/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.quickjs.facade

import io.github.yuroyami.kitejs.api.ConsoleLevel
import io.github.yuroyami.kitejs.api.Converters
import io.github.yuroyami.kitejs.api.JsArray
import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.JsException
import io.github.yuroyami.kitejs.api.JsFunction
import io.github.yuroyami.kitejs.api.JsObject
import io.github.yuroyami.kitejs.api.JsPromiseHandle
import io.github.yuroyami.kitejs.api.JsScript
import io.github.yuroyami.kitejs.api.JsStackFrame
import io.github.yuroyami.kitejs.api.JsSymbol
import io.github.yuroyami.kitejs.api.JsSyntaxError
import io.github.yuroyami.kitejs.api.JsThrow
import io.github.yuroyami.kitejs.api.JsType
import io.github.yuroyami.kitejs.api.JsUndefined
import io.github.yuroyami.kitejs.api.JsValue
import io.github.yuroyami.kitejs.api.KBigInt
import io.github.yuroyami.kitejs.api.KITEJS_VERSION
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.ModuleLoader
import io.github.yuroyami.kitejs.api.format.EnUsDateFormat
import io.github.yuroyami.kitejs.api.format.EnUsNumberFormat
import io.github.yuroyami.kitejs.api.format.FormatOptionError
import io.github.yuroyami.kitejs.api.format.FormatOptionReader
import io.github.yuroyami.kitejs.quickjs.QuickJs
import io.github.yuroyami.kitejs.quickjs.QuickJsConfig
import io.github.yuroyami.kitejs.quickjs.bridge.HandleCleaner
import io.github.yuroyami.kitejs.quickjs.bridge.QuickJsBridge
import io.github.yuroyami.kitejs.quickjs.bridge.QuickJsBridge.Companion.FALSE
import io.github.yuroyami.kitejs.quickjs.bridge.QuickJsBridge.Companion.NULL
import io.github.yuroyami.kitejs.quickjs.bridge.QuickJsBridge.Companion.TRUE
import io.github.yuroyami.kitejs.quickjs.bridge.QuickJsBridge.Companion.UNDEFINED
import io.github.yuroyami.kitejs.quickjs.bridge.QuickJsHost
import io.github.yuroyami.kitejs.quickjs.bridge.bridge
import io.github.yuroyami.kitejs.quickjs.bridge.collectGarbage
import io.github.yuroyami.kitejs.quickjs.bridge.currentThreadToken
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.TimeSource

/** The prelude's helpers, in the order it hands them back. */
internal enum class Helper {
    KEYS, CALL_METHOD, BIND, TO_STRING_PRIMITIVE, TO_NUMBER_PRIMITIVE, DEFINE_VALUE, DEFINE_ACCESSOR, THENABLE,
    WATCH, BIGINT, DESCRIPTION, SYNTAX_ERROR, NEW_PROMISE, MAKE_CONSTRUCTOR, NATIVE_ERROR, GET, SET, HAS, DELETE,
    WELL_KNOWN_SYMBOL, NEW_DATE, DATE_CONTENT, MAP_CONTENT, SET_CONTENT, BOXED_CONTENT,
}

/**
 * A QuickJS engine behind the API. Every value the host holds is a handle into the C side's
 * table; a handle's wrapper frees its slot when the collector takes the wrapper, and closing the
 * engine frees them all.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class QuickJsKiteJs private constructor(
    private val config: QuickJsConfig,
    private val id: Int,
) : KiteJs() {

    private val bridge: QuickJsBridge = bridge()
    private var ptr: Long = 0
    private var closed = false
    private val owner: Any = currentThreadToken()

    /** How many calls from the host are on the stack; only the outermost meters and drains. */
    private var depth = 0

    /** How many host functions are on the stack. A script cannot pause inside one. */
    private var hostDepth = 0

    /** When the running slice of [evaluatePausing] started, and how long a slice is. */
    private var sliceStart = TimeSource.Monotonic.markNow()
    private var sliceLength = Duration.ZERO
    private var pauseAsked = false

    /** Whether a run or a drain that may pause is on its way, so the script may be paused now. */
    private var inPausingRun = false

    private inline fun pausable(body: () -> Int): Int {
        inPausingRun = true
        try {
            return body()
        } finally {
            inPausingRun = false
        }
    }

    /** What a host function or the interrupt hook threw, on its way out of the script. */
    private var hostFailure: Throwable? = null

    /**
     * Whether a thrown value is being read into a [JsError]. A read that throws then, as one at
     * the stack limit does, must not be read in turn, or each failure starts another.
     */
    private var readingError = false

    private val functions = HashMap<Int, (JsValue, List<JsValue>) -> Any?>()
    private var nextFunction = 0

    /**
     * Handles whose wrappers the collector took, from whichever thread it runs on: a stack of
     * links, so each one costs one push. A list copied on each append cost the square of their
     * number, and 300,000 at once held the engine thread for minutes.
     */
    private class Collected(val handle: Int, val next: Collected?)
    private val collected = AtomicReference<Collected?>(null)
    private val cleaner = HandleCleaner { h ->
        while (true) {
            val now = collected.load()
            if (collected.compareAndSet(now, Collected(h, now))) break
        }
    }

    /** How many handles have a wrapper that watches them, and how many ask for a collection. */
    private var watched = 0
    private var collectAt = 0
    private var hostCalls = 0

    /** Set by a stop for memory: the next call from the host collects the wrappers that nobody holds. */
    private var collectFirst = false

    /** The wrappers that may exist before a collection is worth its time: a small memory limit fills up sooner. */
    private val watchFloor =
        if (config.memoryLimit > 0) (config.memoryLimit / 1024).coerceIn(4096L, 65_536L).toInt() else 65_536

    private var helpers = IntArray(0)
    private val started = TimeSource.Monotonic.markNow()

    override val engine: QuickJs get() = QuickJs

    override lateinit var global: JsObject
        private set

    override val version: String get() = "KiteJS $KITEJS_VERSION (${bridge.version()})"

    // ---- KiteJs -----------------------------------------------------------------------------

    override fun evaluate(source: String, fileName: String): JsValue = call {
        val compiled = compileHandle(source, fileName)
        try {
            toJs(check(bridge.run(ptr, compiled)))
        } finally {
            bridge.release(ptr, compiled)
        }
    }

    override fun evaluateModule(source: String, fileName: String): JsObject {
        var module = -1
        var promise = -1
        var hasReturned = false
        var hasReported = false
        try {
            call {
                val strings = IntArray(3)
                try {
                    for ((i, text) in listOf(source, engineName(fileName), fileName).withIndex()) strings[i] = toHandle(text)
                    module = bridge.compileModule(ptr, strings[0], strings[1], strings[2])
                    if (module < 0) raiseSyntaxError(fileName, isModule = true)
                } finally {
                    for (h in strings) bridge.release(ptr, h)
                }
                promise = check(bridge.run(ptr, module))
                // Whoever sees the failure first reports it: this call, or the hook once it is over.
                watchSettlement(toJs(bridge.dup(ptr, promise))) { _, reason ->
                    if (reason != null && hasReturned && !hasReported) newIntrinsicPromise().reject(reason)
                }
            }
            hasReturned = true
            return call(drain = false) {
                val namespace = bridge.moduleNamespace(ptr, module, promise)
                hasReported = namespace < 0
                toJs(check(namespace)).asObject()
            }
        } finally {
            if (!closed) {
                bridge.release(ptr, module)
                bridge.release(ptr, promise)
            }
        }
    }

    override fun compile(source: String, fileName: String): JsScript = call(drain = false) {
        QuickJsScript(this, compileHandle(source, fileName))
    }

    fun run(script: QuickJsScript): JsValue = call { toJs(check(bridge.run(ptr, open(script)))) }

    fun bytecode(script: QuickJsScript): ByteArray = call(drain = false) {
        bridge.writeScript(ptr, open(script)) ?: raise()
    }

    /** The compiled function of [script], which has to be open. */
    private fun open(script: QuickJsScript): Int =
        script.handle.takeIf { it >= 0 } ?: throw JsEngineError("this script is closed")

    /**
     * Releases a script's [handle] now and stops the watch on it, or does nothing on a closed engine.
     * A run of the script in progress keeps its own reference.
     */
    fun closeScript(watch: Any?, handle: Int) {
        if (closed) return
        if (currentThreadToken() !== owner) throw wrongThread()
        cleaner.cancel(watch)
        watched--
        bridge.release(ptr, handle)
    }

    override fun loadBytecode(bytecode: ByteArray): JsScript = call(drain = false) {
        val h = bridge.readScript(ptr, bytecode)
        if (h < 0) {
            val error = errorOf(bridge.exception(ptr))
            throw JsEngineError("the bytecode could not be read: ${error.message}", error)
        }
        QuickJsScript(this, h)
    }

    override val canPause: Boolean get() = bridge.canPause()

    override suspend fun evaluatePausing(source: String, fileName: String, slice: Duration): JsValue {
        if (!canPauseNow()) return evaluate(source, fileName)
        return pausingCall(slice) {
            val compiled = compileHandle(source, fileName)
            try {
                toJs(check(pausable { bridge.runPausing(ptr, compiled) }))
            } finally {
                bridge.release(ptr, compiled)
            }
        }
    }

    suspend fun runPausing(script: QuickJsScript, slice: Duration): JsValue {
        if (!canPauseNow()) return run(script)
        return pausingCall(slice) { toJs(check(pausable { bridge.runPausing(ptr, open(script)) })) }
    }

    /** Whether a run may pause now: one pausing run at a time in the module, as they share one native stack. */
    private fun canPauseNow(): Boolean = !closed && bridge.canPause() && depth == 0 && pausing == null

    /** [body] as the outermost call, with the interrupt hook asked to pause it about every [slice]. */
    private suspend inline fun pausingCall(slice: Duration, body: () -> JsValue): JsValue {
        pausing = this
        sliceLength = slice
        sliceStart = TimeSource.Monotonic.markNow()
        if (config.interruptWhen == null) bridge.askHost(ptr, true)
        try {
            return guarded(true, { pausable { bridge.drainPausing(ptr) } }, body)
        } finally {
            pausing = null
            if (config.interruptWhen == null && !closed) bridge.askHost(ptr, false)
        }
    }

    override fun runMicrotasks() {
        call { }
    }

    override fun valueOf(value: Any?): JsValue = call(drain = false) { toJs(toHandle(value)) }

    override fun newObject(): JsObject = call(drain = false) { toJs(check(bridge.newObject(ptr))).asObject() }

    override fun newArray(vararg elements: Any?): JsArray = call(drain = false) { toJs(toHandle(elements)).asArray() }

    override fun close() {
        if (closed) return
        if (currentThreadToken() !== owner) throw wrongThread()
        if (depth > 0) throw JsEngineError("this engine is running a script; close it once that call has returned")
        closed = true
        functions.clear()
        QuickJsHost.unregister(id)
        if (ptr != 0L) bridge.free(ptr)
        ptr = 0
    }

    override fun newFunction(name: String, arity: Int, body: (self: JsValue, args: List<JsValue>) -> Any?): JsFunction =
        call(drain = false) { hostFunction(name, arity, body) }

    override fun newConstructor(name: String, arity: Int, build: (JsObject, List<JsValue>) -> Unit): JsFunction =
        call(drain = false) {
            val impl = hostFunction(name, arity) { self, args -> build(self.asObject(), args) }
            helper(Helper.MAKE_CONSTRUCTOR, name, arity, impl).asFunction()
        }

    override fun wellKnownSymbol(name: String): JsSymbol =
        call(drain = false) { helper(Helper.WELL_KNOWN_SYMBOL, name).asSymbol() }

    override fun <T> asOneCall(body: () -> T): T = call(drain = false, body = body)

    override fun thenableCheck(obj: JsObject): Boolean = call(drain = false) { helper(Helper.THENABLE, obj).asBoolean() }

    override fun watchSettlement(value: JsValue, onSettled: (JsValue, JsValue?) -> Unit): Boolean = call {
        val target = value.raw
        val isPromise = target is QuickJsHandle && target.engine === this && bridge.isPromise(ptr, target.handle)
        // No script calls these, so a value they throw has no catch to go to and leaves as a JsError.
        val ok = hostFunction("", 1) { _, args ->
            try {
                onSettled(args.firstOrNull() ?: JsValue.undefined, null)
            } catch (thrown: JsThrow) {
                throw HostFailure(errorOf(thrown.value))
            } catch (e: JsError) {
                throw HostFailure(e)
            }
        }
        val fail = hostFunction("", 1) { _, args ->
            try {
                onSettled(JsValue.undefined, args.firstOrNull() ?: JsValue.undefined)
            } catch (thrown: JsThrow) {
                throw HostFailure(errorOf(thrown.value))
            } catch (e: JsError) {
                throw HostFailure(e)
            }
        }
        helper(Helper.WATCH, value, ok, fail, isPromise).asBoolean()
    }

    override fun newIntrinsicPromise(): JsPromiseHandle = call(drain = false) {
        val (promise, resolve, reject) = helper(Helper.NEW_PROMISE).asArray().values()
        JsPromiseHandle(promise.asObject(), resolve.asFunction(), reject.asFunction())
    }

    // ---- Calls from the host ----------------------------------------------------------------

    /** True when this engine is open and this is its thread, so its handles can be used here. */
    val isUsableHere: Boolean get() = !closed && currentThreadToken() === owner

    /**
     * Runs [body] as a call from the host: on this engine's thread, with what it throws in the
     * API's shape. The outermost call is one call to the budget and, when [drain] is set, runs
     * the Promise jobs it queued before it returns.
     */
    fun <T> call(drain: Boolean = true, body: () -> T): T = guarded(drain, { bridge.drain(ptr) }, body)

    /** [call], with [drainJobs] to run the Promise jobs, which may suspend in [evaluatePausing]. */
    private inline fun <T> guarded(drain: Boolean, drainJobs: () -> Int, body: () -> T): T {
        if (closed) throw JsEngineError("this engine is closed")
        if (currentThreadToken() !== owner) throw wrongThread()
        if (inPausingRun && hostDepth == 0) {
            throw JsEngineError("this engine is paused in a script; call it once evaluatePausing has returned")
        }
        val outermost = depth == 0
        if (outermost) {
            if (collectFirst) {
                collectFirst = false
                collectGarbage()
            }
            sweep()
            bridge.enter(ptr)
            bridge.setBudget(ptr, config.instructionBudget.toDouble())
            hostFailure = null
        }
        depth++
        try {
            val result = body()
            if (outermost && drain && drainJobs() < 0) raise()
            // A host failure or a stop that a script swallowed, as a Promise executor swallows
            // what it throws, still ends the call.
            hostFailure?.let { failure ->
                hostFailure = null
                throw failure
            }
            stopError()?.let { throw it }
            if (outermost && drain) reportRejections()
            return result
        } catch (e: Throwable) {
            if (!outermost) throw if (e is HostFailure) e else asJsException(e)
            // A script that threw still runs the reactions it queued before the call returns, as a
            // browser does after a script that threw. What a reaction throws then is dropped, so the
            // caller sees the first error. A stop drops the reactions instead.
            if (drain && e is JsError && bridge.stopReason(ptr) == QuickJsBridge.STOP_NONE) {
                while (drainJobs() < 0) {
                    bridge.release(ptr, bridge.exception(ptr))
                    if (bridge.stopReason(ptr) != QuickJsBridge.STOP_NONE) break
                }
                hostFailure = null
                if (bridge.stopReason(ptr) == QuickJsBridge.STOP_NONE) reportRejections()
            }
            if (bridge.stopReason(ptr) != QuickJsBridge.STOP_NONE) bridge.discardJobs(ptr)
            if (bridge.stopReason(ptr) == QuickJsBridge.STOP_MEMORY) collectFirst = true
            throw asJsException(e)
        } finally {
            depth--
        }
    }

    private fun asJsException(e: Throwable): JsException =
        e as? JsException ?: JsEngineError(e.message ?: e::class.simpleName ?: "the host threw", e)

    private fun wrongThread(): JsEngineError =
        JsEngineError("this engine belongs to the thread that opened it; use it and close it there")

    /**
     * Hands each rejection that no handler took to the hook, still inside the outermost call, so
     * the hook can read the reason. What the hook throws is ignored.
     */
    private fun reportRejections() {
        val hook = config.onUnhandledRejection ?: return
        // All of them first: a rejection that the hook causes waits for the next outermost call.
        val reasons = ArrayList<Int>()
        while (true) {
            val h = bridge.takeRejection(ptr)
            if (h < 0) break
            reasons += h
        }
        for (h in reasons) {
            try {
                hook(toJs(h))
            } catch (e: Throwable) {
                // Ignored, as the configuration says.
            }
            hostFailure = null
        }
    }

    /** Frees what the collector took and forgets the host functions QuickJS let go of. */
    private fun sweep() {
        cleaner.poll()
        var dead = collected.exchange(null)
        while (dead != null) {
            bridge.release(ptr, dead.handle)
            watched--
            dead = dead.next
        }
        val next = maxOf(watchFloor.toLong(), 2L * watched).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (collectAt == 0 || next < collectAt) collectAt = next
        while (true) {
            val fn = bridge.deadFunction(ptr)
            if (fn < 0) break
            functions.remove(fn)
        }
    }

    /**
     * Frees handles while a script runs, as a script that passes objects to the host in a loop fills
     * the engine otherwise. A wrapper is small, so the collector of the host sees no reason to run.
     */
    private fun sweepNowAndThen() {
        if (++hostCalls and 0x3FF != 0) return
        sweep()
        if (watched < collectAt) return
        // Until a sweep finds fewer wrappers, the next collection waits for twice as many.
        collectAt = (2L * watched).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        collectGarbage()
        sweep()
    }

    /** [h] when the C side answered one, or what was thrown. */
    fun check(h: Int): Int = if (h < 0) raise() else h

    /** Takes over what was thrown and raises it in the API's shape. */
    fun raise(): Nothing {
        val h = bridge.exception(ptr)
        hostFailure?.let { failure ->
            hostFailure = null
            bridge.release(ptr, h)
            throw failure
        }
        stopError()?.let { error ->
            bridge.release(ptr, h)
            throw error
        }
        throw errorOf(h)
    }

    private fun stopError(): JsEngineError? = stopMessage()?.let { message -> JsEngineError(message).also { it.isStop = true } }

    private fun stopMessage(): String? = when (bridge.stopReason(ptr)) {
        QuickJsBridge.STOP_BUDGET -> "script used more than ${config.instructionBudget} instructions and was stopped"
        QuickJsBridge.STOP_HOOK, QuickJsBridge.STOP_HOOK_THREW -> "script was interrupted"
        QuickJsBridge.STOP_MEMORY -> "the engine ran out of memory"
        else -> null
    }

    /** What a thrown value [h] becomes: a [JsError] with the script's frames, as a rule. */
    private fun errorOf(h: Int): JsException = errorOf(toJs(h))

    private fun errorOf(value: JsValue): JsException {
        if (readingError) return JsError(value, "Error", "a thrown value could not be read", emptyList(), null)
        readingError = true
        try {
            return readError(value)
        } finally {
            readingError = false
        }
    }

    private fun readError(value: JsValue): JsException {
        val base = JsError.from(value)
        return JsError(value, base.name, base.errorMessage, framesOf(value), null)
    }

    private fun framesOf(value: JsValue): List<JsStackFrame> {
        if (value.asObjectOrNull() == null) return emptyList()
        val stack = try {
            value.asObject()["stack"]
        } catch (e: JsError) {
            return emptyList()
        }
        val text = stack.raw as? String ?: return emptyList()
        // A script can set any text as the stack of what it throws.
        return text.take(MAX_STACK_TEXT).lineSequence().mapNotNull(::frameOf).take(MAX_STACK_FRAMES).toList()
    }

    private fun compileHandle(source: String, fileName: String): Int {
        val h = bridge.compile(ptr, source, engineName(fileName))
        return if (h >= 0) h else raiseSyntaxError(fileName, isModule = false)
    }

    /** Raises what compiling [fileName] threw: a [JsSyntaxError] with the place when it is in that file. */
    private fun raiseSyntaxError(fileName: String, isModule: Boolean): Nothing {
        val thrown = bridge.exception(ptr)
        hostFailure?.let { failure ->
            hostFailure = null
            bridge.release(ptr, thrown)
            throw failure
        }
        stopError()?.let { error ->
            bridge.release(ptr, thrown)
            throw error
        }
        val value = toJs(thrown)
        val parts = helper(Helper.SYNTAX_ERROR, value)
        if (parts.isUndefined) throw errorOf(value)
        val (message, stack) = parts.asArray().values()
        val line = (stack.raw as? String)?.lineSequence()?.firstOrNull()
        val where = line?.let { placeAtEnd(it.trimEnd().removeSuffix(")")) }
        // A module that this one imports has its own file name there, and is a failure like any other.
        if (isModule && line?.let(::frameOf)?.fileName != fileName) throw errorOf(value)
        throw JsSyntaxError(
            message.raw as? String ?: "",
            fileName,
            where?.line ?: 0,
            where?.column ?: 0,
            null,
            null,
        )
    }

    /** The file names that [engineName] changed, by what it made of them, and the other way round. */
    private val oddNames = HashMap<String, String>()
    private val oddEngineNames = HashMap<String, String>()

    /**
     * [fileName] as QuickJS gets it: without a NUL, where its C string would end, and without a
     * line break, where a line of a stack would. No two file names get the same one.
     */
    private fun engineName(fileName: String): String {
        if (fileName.none { it in NAME_BREAKS }) return fileName
        return oddEngineNames.getOrPut(fileName) {
            var name = fileName.map { if (it in NAME_BREAKS) '\uFFFD' else it }.joinToString("")
            while (name in oddNames) name += '\uFFFD'
            oddNames[name] = fileName
            name
        }
    }

    private fun frameOf(line: String): JsStackFrame? {
        val text = line.trim()
        if (!text.startsWith("at ")) return null
        val call = text.substring(3).removePrefix("async ")
        // `name (file:line:column)`, or `file:line:column` outside a function.
        val open = if (call.endsWith(")")) call.indexOf(" (") else -1
        val place = placeAtEnd(if (open >= 0) call.substring(open + 2, call.length - 1) else call) ?: return null
        if (place.file == PRELUDE_FILE) return null
        // A script can set any text as a stack, so the number may not fit.
        val lineNumber = place.line ?: return null
        val function = if (open > 0) call.substring(0, open).takeIf { it != "<eval>" && it != "<anonymous>" } else null
        return JsStackFrame(function, oddNames[place.file] ?: place.file, lineNumber, place.column)
    }

    private class Place(val file: String, val line: Int?, val column: Int?)

    /** Reads `file:line:column` from the end of [text], which takes one pass whatever the text is. */
    private fun placeAtEnd(text: String): Place? {
        fun startOfDigits(end: Int): Int {
            var at = end
            while (at > 0 && text[at - 1] in '0'..'9') at--
            return at
        }
        val column = startOfDigits(text.length)
        if (column == text.length || column == 0 || text[column - 1] != ':') return null
        val line = startOfDigits(column - 1)
        if (line == column - 1 || line == 0 || text[line - 1] != ':') return null
        return Place(text.substring(0, line - 1), text.substring(line, column - 1).toIntOrNull(), text.substring(column).toIntOrNull())
    }

    // ---- Host functions, and the callbacks from C ------------------------------------------

    private fun hostFunction(name: String, arity: Int, body: (JsValue, List<JsValue>) -> Any?): JsFunction {
        val fn = nextFunction++
        functions[fn] = body
        val h = bridge.newFunction(ptr, fn, name, arity)
        if (h < 0) {
            functions.remove(fn)
            raise()
        }
        return toJs(h).asFunction()
    }

    /** The prelude's `toLocaleString` of a number or BigInt, which is first in [args]. */
    private fun formatLocaleNumber(args: List<JsValue>): Any = withLocaleOptions(args) { options ->
        val x = args[0]
        val format = if (options == null) EnUsNumberFormat.DEFAULT else EnUsNumberFormat.resolve(options)
        if (x.type == JsType.BIGINT) format.format(x.asBigInt()) else format.format(x.asDouble())
    }

    private val localeDates = EnUsDateFormat.Defaults()

    /** The prelude's locale method of [kind] of a date, whose time is first in [args]. */
    private fun formatLocaleDate(kind: EnUsDateFormat.Kind, args: List<JsValue>): Any = withLocaleOptions(args) { options ->
        val format = if (options == null) localeDates.get(kind, config.timeZone) else EnUsDateFormat.resolve(options, kind, config.timeZone)
        format.format(args[0].asDouble())
    }

    /**
     * Runs [format] over the options object, the second of [args], with null for `undefined`.
     * Answers the text, or what the prelude is to throw: `[0, value]` to rethrow what a getter or
     * a conversion threw, `[1, message]` for a RangeError and `[2, message]` for a TypeError, since
     * a host function cannot throw anything a script can catch.
     */
    private inline fun withLocaleOptions(args: List<JsValue>, format: (FormatOptionReader?) -> String): Any {
        val options = args.getOrNull(1)
        return try {
            format(if (options == null || options.isUndefined) null else JsValueOptionReader(options.asObject()))
        } catch (e: FormatOptionError) {
            listOf(if (e.isTypeError) 2 else 1, e.message ?: "")
        } catch (e: JsError) {
            // A conversion the API refused on its own, as for a Symbol, has no script value.
            if (e.value.isUndefined && e.name == "TypeError") listOf(2, e.errorMessage) else listOf(0, e.value)
        }
    }

    private class JsValueOptionReader(private val options: JsObject) : FormatOptionReader {
        override fun get(name: String): Any = options.get(name)
        override fun isUndefined(value: Any?): Boolean = (value as JsValue).isUndefined
        override fun toNumber(value: Any?): Double = (value as JsValue).asDouble()
        override fun toJsString(value: Any?): String = (value as JsValue).asString()
        override fun toBoolean(value: Any?): Boolean = (value as JsValue).asBoolean()
        override fun isTrue(value: Any?): Boolean = (value as JsValue).raw == true
    }

    /** A [JsError] from host code that no script called, so it ends the call from the host. */
    private class HostFailure(val error: JsException) : RuntimeException(error)

    /** What the script gets for a [JsError] that leaves host code, or null when it is another engine's. */
    private fun scriptErrorOf(e: JsError): JsValue? {
        val raw = e.value.raw
        if (raw is JsSymbol) return if ((raw as? QuickJsSymbol)?.engine === this) e.value else null
        if (raw is JsObject) return if ((raw as? QuickJsHandle)?.engine === this) e.value else null
        // One that the API made has a name and no value.
        return if (raw === JsUndefined && e.name in NATIVE_ERRORS) helper(Helper.NATIVE_ERROR, e.name, e.errorMessage) else e.value
    }

    fun hostCall(fn: Int, argc: Int): Int {
        hostDepth++
        return try {
            sweepNowAndThen()
            val self = toJs(check(bridge.cbThis(ptr)))
            val args = List(argc) { toJs(check(bridge.cbArg(ptr, it))) }
            val body = functions[fn] ?: throw JsEngineError("this host function belongs to an engine that has let it go")
            try {
                toHandle(body(self, args))
            } catch (thrown: JsThrow) {
                // The C side throws the value at handle h when it gets -2 - h.
                -2 - toHandle(thrown.value)
            } catch (e: JsError) {
                -2 - toHandle(scriptErrorOf(e) ?: throw e)
            }
        } catch (t: Throwable) {
            hostFailure = if (t is HostFailure) t.error else t
            -1
        } finally {
            hostDepth--
        }
    }

    fun hostInterrupt(): Int = try {
        when {
            config.interruptWhen?.invoke() == true -> 1
            inPausingRun && hostDepth == 0 -> {
                if (pauseAsked) {
                    // The pause asked for last time is over; the next slice starts now.
                    pauseAsked = false
                    sliceStart = TimeSource.Monotonic.markNow()
                }
                if (sliceStart.elapsedNow() >= sliceLength) {
                    pauseAsked = true
                    QuickJsBridge.INTERRUPT_PAUSE
                } else {
                    0
                }
            }
            else -> 0
        }
    } catch (t: Throwable) {
        hostFailure = t
        2
    }

    fun hostNow(): Double = try {
        config.readClock() ?: 0.0
    } catch (t: Throwable) {
        // An infinite time makes the C side end the script.
        hostFailure = t
        Double.POSITIVE_INFINITY
    }

    /** The seconds that local time is behind UTC at [time]. */
    fun hostTimeZoneOffset(time: Double): Int = try {
        val millis = if (time.isNaN()) 0L else time.coerceIn(-8.64e15, 8.64e15).toLong()
        -config.timeZone.offsetAt(Instant.fromEpochMilliseconds(millis)).totalSeconds
    } catch (t: Throwable) {
        hostFailure = t
        0
    }

    // ---- Values between Kotlin and C -----------------------------------------------------------

    /** The value [h] holds, taking the handle over. */
    fun toJs(h: Int): JsValue = toJs(h, bridge.type(ptr, h))

    private fun toJs(h: Int, type: Int): JsValue {
        return when (type) {
            QuickJsBridge.TYPE_UNDEFINED -> scalar(h, JsValue.undefined)
            QuickJsBridge.TYPE_NULL -> scalar(h, JsValue.nullValue)
            QuickJsBridge.TYPE_BOOLEAN -> scalar(h, JsValue.wrap(bridge.number(ptr, h) != 0.0))
            QuickJsBridge.TYPE_NUMBER -> scalar(h, JsValue(bridge.number(ptr, h)))
            QuickJsBridge.TYPE_STRING -> JsValue(textOf(h))
            QuickJsBridge.TYPE_BIGINT -> JsValue(KBigInt.parse(textOf(h)))
            QuickJsBridge.TYPE_SYMBOL -> {
                val description = toJs(callHelper(Helper.DESCRIPTION, intArrayOf(h)))
                JsValue(QuickJsSymbol(this, adopt(h), description.raw as? String))
            }
            QuickJsBridge.TYPE_ARRAY -> JsValue(QuickJsArray(this, adopt(h)))
            QuickJsBridge.TYPE_FUNCTION -> JsValue(QuickJsFunction(this, adopt(h)))
            else -> JsValue(QuickJsObject(this, adopt(h), type))
        }
    }

    /** The text of the string or BigInt [h], taking the handle over. Raises when there is no memory for a copy. */
    private fun textOf(h: Int): String {
        val text = bridge.string(ptr, h)
        bridge.release(ptr, h)
        return text ?: raise()
    }

    private fun scalar(h: Int, value: JsValue): JsValue {
        bridge.release(ptr, h)
        return value
    }

    /** A handle a wrapper is about to own: its identity, and a cleaner for when the wrapper goes. */
    private fun adopt(h: Int): Adopted = Adopted(h, bridge.identity(ptr, h))

    internal class Adopted(val handle: Int, val identity: Double)

    /** Frees [handle] once [owner], its wrapper, is collected. */
    fun register(owner: Any, handle: Int): Any? {
        watched++
        return cleaner.register(owner, handle)
    }

    /** A handle the caller owns and has to release, for [value] built in this engine. */
    fun toHandle(value: Any?): Int {
        val allocated = ArrayList<Int>()
        var result = -1
        fun own(handle: Int): Int = check(handle).also { allocated.add(it) }
        try {
            result = Converters.toEngineGraph(
                value,
                scalar = { own(scalarHandle(it)) },
                array = { own(bridge.newArray(ptr)) },
                obj = { own(bridge.newObject(ptr)) },
                append = { array, child -> check(bridge.arrayPush(ptr, array, child)) },
                put = { obj, key, child -> check(bridge.objectPut(ptr, obj, key, child)) },
                bytes = { own(bridge.newBytes(ptr, it)) },
                rules = config.conversions,
            )
            return result
        } finally {
            // Children are kept by their containers. Only the returned root keeps its handle.
            for (i in allocated.indices.reversed()) {
                val handle = allocated[i]
                if (handle != result) bridge.release(ptr, handle)
            }
        }
    }

    /** A copy of the bytes [obj], an object of [QuickJsBridge.TYPE_BYTES], views. */
    fun bytesOf(obj: QuickJsHandle): ByteArray = call(drain = false) { bridge.viewBytes(ptr, ownHandle(obj)) ?: raise() }

    private fun scalarHandle(value: Any?): Int = when (value) {
        JsUndefined -> UNDEFINED
        null -> NULL
        true -> TRUE
        false -> FALSE
        is Double -> bridge.newNumber(ptr, value)
        is String -> check(bridge.newString(ptr, value))
        is KBigInt -> {
            val text = check(bridge.newString(ptr, value.toString()))
            try {
                callHelper(Helper.BIGINT, intArrayOf(text))
            } finally {
                bridge.release(ptr, text)
            }
        }
        is Instant -> {
            val millis = bridge.newNumber(ptr, value.toEpochMilliseconds().toDouble())
            try {
                callHelper(Helper.NEW_DATE, intArrayOf(millis))
            } finally {
                bridge.release(ptr, millis)
            }
        }
        is QuickJsHandle -> bridge.dup(ptr, ownHandle(value))
        is QuickJsSymbol -> bridge.dup(ptr, ownHandle(value))
        is JsObject, is JsSymbol -> throw foreign()
        else -> throw JsEngineError("a ${value::class.simpleName} has no JavaScript form")
    }

    private fun ownHandle(value: Any): Int = when (value) {
        is QuickJsHandle -> if (value.engine === this) value.handle else throw foreign()
        is QuickJsSymbol -> if (value.engine === this) value.handle else throw foreign()
        else -> throw foreign()
    }

    private fun foreign(): JsEngineError =
        JsEngineError("this value belongs to another engine, and values cannot move between engines")

    /** obj[key], read in C so that no script runs unless the property is a getter or a proxy's. */
    fun read(obj: QuickJsHandle, key: String): JsValue = toJs(check(bridge.get(ptr, ownHandle(obj), key)))

    /** obj[index], read the same way. */
    fun read(obj: QuickJsHandle, index: Int): JsValue =
        if (index < 0) read(obj, index.toString()) else toJs(check(bridge.arrayGet(ptr, ownHandle(obj), index)))

    fun write(obj: QuickJsHandle, key: String, value: Any?) =
        writeWith(value) { bridge.set(ptr, ownHandle(obj), key, it) }

    fun write(obj: QuickJsHandle, index: Int, value: Any?) =
        if (index < 0) write(obj, index.toString(), value)
        else writeWith(value) { bridge.setIndex(ptr, ownHandle(obj), index, it) }

    private inline fun writeWith(value: Any?, set: (Int) -> Int) {
        val h = toHandle(value)
        try {
            check(set(h))
        } finally {
            bridge.release(ptr, h)
        }
    }

    fun has(obj: QuickJsHandle, key: String): Boolean = check(bridge.has(ptr, ownHandle(obj), key)) != 0

    fun delete(obj: QuickJsHandle, key: String): Boolean = check(bridge.delete(ptr, ownHandle(obj), key)) != 0

    /** Every element of [array], which has [size], read a block at a time. */
    fun elementsOf(array: QuickJsHandle, size: Int): List<JsValue> = call(drain = false) {
        val out = ArrayList<JsValue>()
        val block = DoubleArray(QuickJsBridge.READ_BLOCK * 2)
        while (out.size < size) {
            val count = check(bridge.arrayRead(ptr, ownHandle(array), out.size, minOf(size - out.size, QuickJsBridge.READ_BLOCK), block))
            var i = 0
            try {
                while (i < count) {
                    val type = block[2 * i].toInt()
                    val held = block[2 * i + 1]
                    i++
                    out += when (type) {
                        QuickJsBridge.TYPE_UNDEFINED -> JsValue.undefined
                        QuickJsBridge.TYPE_NULL -> JsValue.nullValue
                        QuickJsBridge.TYPE_BOOLEAN -> JsValue.wrap(held != 0.0)
                        QuickJsBridge.TYPE_NUMBER -> JsValue(held)
                        else -> toJs(held.toInt(), type)
                    }
                }
            } finally {
                // Only after a conversion threw is anything left.
                while (i < count) {
                    if (block[2 * i] >= QuickJsBridge.TYPE_BIGINT) bridge.release(ptr, block[2 * i + 1].toInt())
                    i++
                }
            }
        }
        out
    }

    /** Calls a prelude helper with handles it borrows, answering the handle it gives back. */
    private fun callHelper(helper: Helper, args: IntArray): Int {
        for (a in args) bridge.pushArg(ptr, a)
        return check(bridge.call(ptr, helpers[helper.ordinal], UNDEFINED))
    }

    /** Calls a prelude helper with Kotlin values. Only inside [call]. */
    fun helper(helper: Helper, vararg args: Any?): JsValue = toJs(callWith(helpers[helper.ordinal], UNDEFINED, args))

    /** Calls [fn] with `this` [self] and [args] converted, answering the result's handle. */
    fun callWith(fn: Int, self: Int, args: Array<out Any?>): Int {
        val handles = IntArray(args.size)
        var made = 0
        try {
            while (made < args.size) {
                handles[made] = toHandle(args[made])
                made++
            }
            for (h in handles) bridge.pushArg(ptr, h)
        } finally {
            for (i in 0 until made) bridge.release(ptr, handles[i])
        }
        return check(bridge.call(ptr, fn, self))
    }

    fun constructWith(fn: Int, args: Array<out Any?>): Int {
        val handles = IntArray(args.size)
        var made = 0
        try {
            while (made < args.size) {
                handles[made] = toHandle(args[made])
                made++
            }
            for (h in handles) bridge.pushArg(ptr, h)
        } finally {
            for (i in 0 until made) bridge.release(ptr, handles[i])
        }
        return check(bridge.construct(ptr, fn))
    }

    fun releaseHandle(h: Int) = bridge.release(ptr, h)

    /** The own enumerable keys of [obj], as `Object.keys` lists them. */
    fun keysOf(obj: QuickJsHandle): List<String> = call(drain = false) {
        val array = callWith(helpers[Helper.KEYS.ordinal], UNDEFINED, arrayOf(obj))
        try {
            List(check(bridge.arrayLength(ptr, array))) { textOf(check(bridge.arrayGet(ptr, array, it))) }
        } finally {
            bridge.release(ptr, array)
        }
    }

    // ---- Opening ------------------------------------------------------------------------------

    private fun start() {
        var options = QuickJsBridge.OPT_TIME_ZONE
        if (config.clock != null) options = options or QuickJsBridge.OPT_CLOCK
        if (config.onUnhandledRejection != null) options = options or QuickJsBridge.OPT_REJECTIONS
        ptr = bridge.newEngine(id, config.memoryLimit.toDouble(), config.maxStackSize.toDouble(), options)
        if (ptr == 0L) throw JsEngineError("QuickJS could not start")
        call(drain = false) {
            // The prelude runs whatever budget the configuration has, so it is left unmetered.
            bridge.setBudget(ptr, 0.0)
            global = toJs(check(bridge.global(ptr))).asObject()
            val compiled = preludeHandle()
            val factory = try {
                check(bridge.run(ptr, compiled))
            } finally {
                bridge.release(ptr, compiled)
            }
            try {
                val printer = config.console
                val print = printer?.let {
                    hostFunction("print", 2) { _, args ->
                        printer.print(ConsoleLevel.entries[args[0].asInt()], args[1].asString())
                    }
                }
                val monotonic = hostFunction("monotonic", 0) { _, _ -> started.elapsedNow().inWholeNanoseconds / 1_000_000.0 }
                val formatNumber = hostFunction("toLocaleString", 0) { _, args -> formatLocaleNumber(args) }
                val formatDate = listOf(
                    "toLocaleString" to EnUsDateFormat.Kind.DATE_AND_TIME,
                    "toLocaleDateString" to EnUsDateFormat.Kind.DATE,
                    "toLocaleTimeString" to EnUsDateFormat.Kind.TIME,
                ).map { (name, kind) -> hostFunction(name, 0) { _, args -> formatLocaleDate(kind, args) } }
                val natives = toJs(check(bridge.newNatives(ptr)))
                val list = callWith(factory, UNDEFINED, arrayOf(print, monotonic, formatNumber, formatDate, config.sealBuiltins, natives))
                try {
                    helpers = IntArray(Helper.entries.size) { check(bridge.arrayGet(ptr, list, it)) }
                } finally {
                    bridge.release(ptr, list)
                }
            } finally {
                bridge.release(ptr, factory)
            }
        }
        config.moduleLoader?.let(::setModuleLoader)
        if (config.interruptWhen != null) bridge.askHost(ptr, true)
    }

    private fun setModuleLoader(loader: ModuleLoader) = call(drain = false) {
        val resolve = hostFunction("", 2) { _, args ->
            val referrer = args[1].asString()
            engineName(loader.resolve(args[0].asString(), oddNames[referrer] ?: referrer))
        }
        val load = hostFunction("", 1) { _, args ->
            val name = args[0].asString().let { oddNames[it] ?: it }
            loader.load(name)?.let { listOf(it, name) }
        }
        val functions = intArrayOf(toHandle(resolve), toHandle(load))
        bridge.setModuleLoader(ptr, functions[0], functions[1])
        for (h in functions) bridge.release(ptr, h)
    }

    /**
     * The compiled prelude, from the bytecode an earlier engine of this process left where there is
     * any, as loading that takes a tenth of the time to compile it (#210). It never leaves the
     * process, so it is of this build and can be trusted. An engine with a memory limit writes none.
     */
    private fun preludeHandle(): Int {
        preludeBytecode.load()?.let { bytes -> return check(bridge.readScript(ptr, bytes)) }
        val h = compileHandle(PRELUDE, PRELUDE_FILE)
        if (config.memoryLimit <= 0) bridge.writeScript(ptr, h)?.let { preludeBytecode.store(it) }
        return h
    }

    companion object {
        /** How much of a `stack` is read, and how many frames. The engine writes far less than that. */
        private const val MAX_STACK_TEXT = 1 shl 18
        private const val MAX_STACK_FRAMES = 1000

        /** The engine whose [evaluatePausing] may pause now, if any. Only the web sets it. */
        private var pausing: QuickJsKiteJs? = null

        fun open(config: QuickJsConfig): QuickJsKiteJs {
            val id = QuickJsHost.nextId()
            val engine = QuickJsKiteJs(config, id)
            QuickJsHost.register(id, engine)
            try {
                engine.start()
            } catch (e: Throwable) {
                engine.closeAfterFailedStart()
                throw when (e) {
                    is JsException -> e
                    else -> JsEngineError(e.message ?: "the engine could not start", e)
                }
            }
            return engine
        }

        /** The bytecode of the prelude, which the first engine without a memory limit compiles. */
        private val preludeBytecode = AtomicReference<ByteArray?>(null)

        private val NATIVE_ERRORS = setOf("TypeError", "RangeError", "ReferenceError", "SyntaxError", "EvalError", "URIError")

        private const val NAME_BREAKS = "\u0000\n\r\u0085\u2028\u2029\uFFFD"

    }

    private fun closeAfterFailedStart() {
        closed = true
        functions.clear()
        QuickJsHost.unregister(id)
        if (ptr != 0L) bridge.free(ptr)
        ptr = 0
    }
}
