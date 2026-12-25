/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.coroutines

import io.github.yuroyami.kitejs.api.JsException
import io.github.yuroyami.kitejs.api.JsEngine
import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.JsFunction
import io.github.yuroyami.kitejs.api.JsObject
import io.github.yuroyami.kitejs.api.JsPromiseHandle
import io.github.yuroyami.kitejs.api.JsScript
import io.github.yuroyami.kitejs.api.JsThrow
import io.github.yuroyami.kitejs.api.JsValue
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.KiteJsConfig
import io.github.yuroyami.kitejs.api.function
import io.github.yuroyami.kitejs.api.newError
import io.github.yuroyami.kitejs.api.newPromise
import io.github.yuroyami.kitejs.api.onSettled
import io.github.yuroyami.kitejs.api.property
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * An engine that lives on one thread, so suspending code can use it from anywhere.
 *
 * The engine underneath is single-threaded, as JavaScript is, and the thread that opened it holds
 * it. Every call here hops onto that thread, one at a time, so two callers never overlap.
 *
 * The values that come back are the engine's own. A number, a string, a boolean, a BigInt, null
 * or undefined is a copy and can be read anywhere. An object, an array or a function still belongs
 * to the engine, so read it inside [onEngine]; touched from another thread it throws
 * `JsEngineError` rather than running script there.
 *
 * ```
 * val js = asyncKiteJs(Rhino)
 * js.use { println(js.evaluate("1 + 1").asDouble()) }
 * js.close()
 * ```
 */
@OptIn(ExperimentalAtomicApi::class)
public class AsyncKiteJs internal constructor(
    private val dispatcher: CoroutineDispatcher,
    private val engine: KiteJs,
    private val state: EngineState,
) : AutoCloseable {

    /** Runs [block] on the engine's dispatcher with the engine in hand. */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun <T> onEngine(block: (KiteJs) -> T): T = reach(pausing = false) { block(it) }

    /**
     * Runs [source] as [KiteJs.evaluatePausing] does, on the engine's dispatcher: where the engine
     * can pause, the script pauses about every [slice] and lets the event loop run. Elsewhere it
     * runs like [evaluate].
     *
     * While the script is paused, every other call to this engine waits for it to end. Cancelling
     * the caller stops the script at its next pause, as it stops [evaluate]. Closing the engine
     * stops the script too, and releases the engine once the script has ended.
     */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun evaluatePausing(
        source: String,
        fileName: String = "<eval>",
        slice: Duration = 16.milliseconds,
    ): JsValue = reach(pausing = true) { it.evaluatePausing(source, fileName, slice) }

    /**
     * Runs [block] on the engine's dispatcher, one call at a time. A [pausing] block may suspend
     * on the engine's thread, and the gate keeps every other call out until it ends.
     */
    private suspend fun <T> reach(pausing: Boolean, block: suspend (KiteJs) -> T): T {
        if (state.closed.load()) throw closedError()
        val caller = coroutineContext[Job]
        try {
            return state.gate.withLock {
                withContext(dispatcher) {
                    // A close that raced the check above has already released the engine on this thread.
                    if (state.released) throw closedError()
                    state.runningJob = caller
                    state.pausingRun = pausing
                    try {
                        block(engine)
                    } catch (e: JsEngineError) {
                        // The interrupt hook stops the script with this. A cancelled caller wants the
                        // cancellation, not an engine failure.
                        if (caller?.isActive == false) throw CancellationException(e.message ?: "cancelled")
                        if (state.closed.load()) throw closedError(e)
                        throw e
                    } finally {
                        state.runningJob = null
                        state.pausingRun = false
                        // A close while the script was paused left the release to this run.
                        state.deferredRelease?.let {
                            state.deferredRelease = null
                            it()
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            // A thread made for the engine refuses work once it has ended, and the refused call
            // comes back cancelled. A caller that was not cancelled itself is told why instead.
            if (state.closed.load() && caller?.isActive != false) throw closedError(e)
            throw e
        }
    }

    private fun closedError(cause: Throwable? = null) = JsEngineError("this engine is closed", cause)

    /** Parses and runs [source] on the engine's dispatcher. */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun evaluate(source: String, fileName: String = "<eval>"): JsValue =
        onEngine { it.evaluate(source, fileName) }

    /** Parses [source] once, for running more than once. */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun compile(source: String, fileName: String = "<script>"): JsScript =
        onEngine { it.compile(source, fileName) }

    /** Runs [source] and, if it answers a promise, waits for that promise to settle. */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun evaluateAwaiting(source: String, fileName: String = "<eval>"): JsValue =
        await(evaluate(source, fileName))

    /**
     * Waits for [value] as `await` does in a script. A promise comes back as what it fulfils
     * with, and a rejection as the [JsError] it carries. Any other thenable is resolved the way a
     * promise resolves it, so a thenable that answers with a promise comes back as that promise's
     * value. A value that is not thenable comes straight back.
     *
     * Closing the engine while this waits ends the wait with a [JsEngineError], since
     * nothing can settle the promise any more.
     */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun await(value: JsValue): JsValue {
        val settled = CompletableDeferred<JsValue>()
        val registered = onEngine { js ->
            js.onSettled(value) { v, error ->
                if (error == null) {
                    settled.complete(v)
                } else {
                    // Reading the reason runs its getters, which can fail too, and the wait still
                    // has to end.
                    settled.completeExceptionally(
                        try {
                            JsError.from(error)
                        } catch (e: Throwable) {
                            e
                        },
                    )
                }
            }.also { if (it) state.watch(settled) }
        }
        if (!registered) return value
        try {
            // Draining is what lets the reactions run; each hop onto the engine drains what it queued.
            onEngine { it.runMicrotasks() }
            return settled.await()
        } finally {
            // A caller that stops waiting gives up its place, so close has nothing to end for it.
            settled.cancel()
        }
    }

    /**
     * Hands the script a promise that settles when [deferred] does. If [deferred] fails, or is
     * cancelled, or [scope] is cancelled before it is awaited, the promise rejects, with the reason
     * that [suspendFunction] describes.
     */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun <T> deferredToPromise(deferred: Deferred<T>, scope: CoroutineScope): JsObject {
        val handle = onEngine { it.newPromise() }
        bridge(handle, scope) { deferred.await() }
        return handle.promise
    }

    /**
     * Binds a host function that suspends. The script sees a normal function returning a promise;
     * [body] runs on [scope] and settles it.
     *
     * A body that throws rejects the promise. A [JsThrow] rejects with its value, and a [JsError]
     * with the value the script threw. Any other failure rejects with an `Error` that has the
     * failure's message. When [scope] is cancelled before or while the body runs, the error's name
     * is `AbortError`.
     *
     * The script's reactions to the promise run when it settles, on the engine's thread, and no
     * call of the host waits for them. Cancelling [scope] stops one that is still running, and so
     * does [close]. A reaction to the rejection of a scope that was cancelled already is stopped by
     * [close] and by an `instructionBudget` only.
     *
     * [body] runs off the engine's thread, so its arguments follow the rule above: scalars can be
     * read as they are, and an object or a function argument is read inside [onEngine].
     */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun suspendFunction(
        target: JsObject,
        name: String,
        arity: Int = 0,
        scope: CoroutineScope,
        body: suspend (List<JsValue>) -> Any?,
    ): JsFunction = onEngine { js ->
        target.function(name, arity) { args ->
            val handle = js.newPromise()
            bridge(handle, scope) { body(args) }
            handle.promise
        }
    }

    /**
     * Runs [work] on [scope] and settles [handle] with how it ended, on the engine's thread.
     *
     * The outcome is taken from the job's completion, so a job cancelled before it ever started
     * still settles its promise, as `Deferred.asPromise` does in kotlinx.coroutines. Settling runs
     * on the engine's own scope rather than [scope], which may be the thing that was cancelled.
     * Once the engine is closed, nothing is settled.
     */
    private fun bridge(handle: JsPromiseHandle, scope: CoroutineScope, work: suspend () -> Any?) {
        var outcome: Result<Any?>? = null
        val job = scope.launch { outcome = runCatching { work() } }
        val owner = scope.coroutineContext[Job]
        // A failure while the reactions run has nobody waiting for it, so it goes to the handler
        // the caller's scope names, as an uncaught failure in that scope would. Without one, a stop
        // by a limit is dropped: a script can cause it, and the platform's handler may end the app.
        val named = scope.coroutineContext[CoroutineExceptionHandler]
        val handler = named ?: EmptyCoroutineContext
        job.invokeOnCompletion { cause ->
            val result = outcome ?: Result.failure(cause ?: CancellationException("the work never ran"))
            state.settling.launch(handler) {
                // Settling runs the script's reactions, so it waits while a paused script holds the engine.
                state.gate.withLock {
                    // A cancelled scope still gets its rejections through. Cancelling it during the
                    // reactions stops them, and that is no failure.
                    state.runningJob = owner?.takeUnless { it.isCancelled }
                    try {
                        settle(result, handle)
                    } catch (e: JsEngineError) {
                        if (!state.stopped() && !(named == null && e.isStop)) throw e
                    } finally {
                        state.runningJob = null
                    }
                }
            }
        }
    }

    private fun settle(result: Result<Any?>, handle: JsPromiseHandle) {
        if (state.released) return
        result.fold(
            onSuccess = {
                // A value the engine cannot take still has to settle the promise. Settling
                // runs the reactions, so what they throw stays out of this catch.
                val value = runCatching { engine.valueOf(it) }
                value.fold(handle::resolve) { e -> handle.reject(reasonOf(e)) }
            },
            onFailure = { handle.reject(reasonOf(it)) },
        )
    }

    /** What the script's `catch` gets for [failure]: the value a script threw, or an `Error` for it. */
    private fun reasonOf(failure: Throwable): Any? {
        val thrown = when {
            failure is JsThrow -> failure.value
            // An error that the API made, as for an argument of the wrong type, has no value.
            failure is JsError && (!failure.value.isUndefined || failure.name == "Error") -> failure.value
            else -> null
        }
        // A value of another engine cannot go in, so its message does.
        if (thrown != null) runCatching { return engine.valueOf(thrown) }
        val message = failure.message ?: failure::class.simpleName ?: "failed"
        return try {
            when (failure) {
                is CancellationException -> engine.newError("Error", message).also { it.property("name", "AbortError") }
                is JsError -> engine.newError(failure.name.takeIf { it == "TypeError" || it == "RangeError" } ?: "Error", failure.errorMessage)
                else -> engine.newError("Error", message)
            }
        } catch (e: JsException) {
            // A script can replace `Error`, and the promise still has to settle.
            message
        }
    }

    /**
     * Stops the script that runs, if one does, and releases the engine. The call that ran the
     * script then ends with a [JsEngineError]. The release runs on the engine's thread, so it can
     * happen after this returns, and [closeAndJoin] waits for it. A thread made for the engine then
     * ends.
     *
     * An [await] still waiting ends with a [JsEngineError], and a promise handed out by
     * [deferredToPromise] or [suspendFunction] is no longer settled. The work behind such a
     * promise belongs to the scope it was given and carries on.
     *
     * A dispatcher that you passed to [asyncKiteJs] has to run until the engine is released, so
     * close it after [closeAndJoin]. When it runs no more tasks, this throws a [JsEngineError], and
     * the engine cannot be released.
     */
    override fun close() {
        if (!state.closed.compareAndSet(expectedValue = false, newValue = true)) return
        state.settling.cancel()
        // Only the thread that opened the engine can release it. A paused script holds the engine,
        // so the interrupt hook stops it, and the release waits for the run to end.
        val release = {
            val now = {
                state.release()
                val outcome = runCatching { engine.close() }
                state.ended.completeWith(outcome)
                outcome.getOrThrow()
            }
            if (state.pausingRun) state.deferredRelease = now else now()
        }
        if (dispatcher is EngineThread) return dispatcher.finish(release)

        // A closed executor cancels the job in the context, and runs the task on another thread.
        val accepted = Job()
        val refusal = try {
            dispatcher.dispatch(accepted, Runnable { if (accepted.isActive) release() })
            null
        } catch (e: IllegalStateException) {
            e
        } catch (e: UnsupportedOperationException) {
            // Dispatchers.Unconfined has no thread to run a task on, and runs what it is given in place.
            release()
            return
        }
        if (refusal == null && accepted.isActive) return
        state.release()
        val e = JsEngineError("the dispatcher of this engine runs no more tasks, so the engine cannot be released. Close the engine first", refusal)
        state.ended.completeExceptionally(e)
        throw e
    }

    /**
     * Closes the engine as [close] does and waits until it is released. Afterwards you can close
     * the dispatcher that you passed to [asyncKiteJs].
     */
    @Throws(JsException::class, CancellationException::class)
    public suspend fun closeAndJoin() {
        close()
        state.ended.await()
    }
}

/**
 * What the engine's thread keeps beside the engine. Everything here but [closed], [settling] and
 * [ended] is touched only on that thread, so it needs no locking.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class EngineState(dispatcher: CoroutineDispatcher) {

    /** Set by whichever thread closes first. The interrupt hook reads it, so a close stops the script. */
    val closed = AtomicBoolean(false)

    /** Completes when the engine is released. */
    val ended = CompletableDeferred<Unit>()

    /** What the interrupt hook reads to notice a cancelled caller. */
    var runningJob: Job? = null

    /**
     * Whether the script that runs has to stop. The job behind a reaction can have completed, so
     * only a cancelled one counts.
     */
    fun stopped(): Boolean = closed.load() || runningJob?.isCancelled == true

    /** Set as the engine is released; nothing reaches the engine afterwards. */
    var released = false

    /** Lets one call reach the engine at a time, so a call waits while a paused script holds it. */
    val gate = Mutex()

    /** Set while [AsyncKiteJs.evaluatePausing] runs, which can suspend with the engine in use. */
    var pausingRun = false

    /** The release that a close during a pausing run left for that run to do as it ends. */
    var deferredRelease: (() -> Unit)? = null

    /** Where bridged promises are settled. Cancelled on close, so nothing queued there runs. */
    val settling = CoroutineScope(SupervisorJob() + dispatcher)

    /** The [AsyncKiteJs.await] calls still waiting, which close has to end. */
    private val waiting = ArrayList<CompletableDeferred<JsValue>>()

    /** The size at which ended waits are swept out, so the list does not grow with them. */
    private var sweepAt = SWEEP_FLOOR

    fun watch(wait: CompletableDeferred<JsValue>) {
        if (waiting.size >= sweepAt) {
            waiting.removeAll { it.isCompleted }
            sweepAt = maxOf(SWEEP_FLOOR, waiting.size * 2)
        }
        waiting += wait
    }

    fun release() {
        released = true
        for (wait in waiting) {
            wait.completeExceptionally(JsEngineError("the engine was closed before the promise settled"))
        }
        waiting.clear()
    }

    private companion object {
        const val SWEEP_FLOOR = 16
    }
}

/**
 * Builds an engine on [engine], on a thread of its own. The engine is loaded first, which for
 * QuickJS in a browser compiles its WebAssembly; see [JsEngine.load].
 *
 * The thread that opens an engine holds it, so every call to the engine has to run on that
 * thread. By default the engine gets a new thread, which [AsyncKiteJs.close] ends. A [dispatcher]
 * you pass instead must run everything on one thread, such as one from `newSingleThreadContext`,
 * and you close it yourself, after [AsyncKiteJs.closeAndJoin]. A pool view such as `Dispatchers.Default.limitedParallelism(1)` does
 * not work, because it moves calls between the threads of the pool.
 *
 * Cancelling the coroutine that called into the engine stops the running script: the engine asks
 * the hook between instructions, and a cancelled job answers "stop". It needs no instruction
 * budget, and an `instructionBudget` you set does not delay it.
 */
@Throws(JsException::class, CancellationException::class)
public suspend fun <C : KiteJsConfig> asyncKiteJs(
    engine: JsEngine<C>,
    dispatcher: CoroutineDispatcher = EngineThread(),
    configure: C.() -> Unit = {},
): AsyncKiteJs {
    engine.load()
    val state = EngineState(dispatcher)
    // Set on the engine's thread and read there too, by the release below, so it needs no lock.
    var built: KiteJs? = null
    try {
        withContext(dispatcher) {
            built = KiteJs(engine) {
                configure()
                // Whatever the caller asked for still gets asked; the job check is added to it.
                val theirs = interruptWhen
                interruptWhen = { state.stopped() || theirs?.invoke() == true }
            }
        }
    } catch (e: Throwable) {
        // A cancellation can land after the engine was built, as withContext hands it back, and
        // then nothing returns it. Release whatever was built, on its own thread, and end a thread
        // made for it; a dispatcher of the caller's own is left open for the next engine.
        val release = { built?.close() }
        try {
            if (dispatcher is EngineThread) dispatcher.finish { release() }
            else withContext(NonCancellable + dispatcher) { release() }
        } catch (cleanup: Throwable) {
            e.addSuppressed(cleanup)
        }
        throw e
    }
    return AsyncKiteJs(dispatcher, built!!, state)
}
