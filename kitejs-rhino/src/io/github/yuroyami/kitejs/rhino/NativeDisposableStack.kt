/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/**
 * `DisposableStack` and `AsyncDisposableStack` (ECMAScript 2026, 27.3 and 27.4): a list of things to
 * let go, last in first out. The two differ in [isAsync] only.
 */
internal class NativeDisposableStack private constructor(private val isAsync: Boolean) : ScriptableObject() {

    /** One thing to let go: [method] is called with [value] as `this`. Null and undefined have no method. */
    private class Resource(val value: Any?, val method: Callable?) {
        fun dispose(cx: Context, scope: Scriptable): Any? =
            method!!.call(cx, scope, if (ScriptRuntime.isObject(value)) value as Scriptable else Undefined.SCRIPTABLE_UNDEFINED, ScriptRuntime.emptyArgs)
    }

    private var resources = ArrayList<Resource>()
    private var disposed = false

    override val className: String
        get() = if (isAsync) ASYNC_CLASS_NAME else CLASS_NAME

    private fun requireOpen() {
        if (disposed) throw ScriptRuntime.constructError("ReferenceError", ScriptRuntime.getMessageById("msg.stack.disposed", className))
    }

    private fun use(cx: Context, scope: Scriptable, value: Any?): Any? {
        requireOpen()
        if (value == null || Undefined.isUndefined(value)) {
            // An asynchronous stack still waits a turn for it.
            if (isAsync) resources.add(Resource(Undefined.instance, null))
            return value
        }
        if (!ScriptRuntime.isObject(value)) throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(value))
        resources.add(Resource(value, disposeMethod(cx, scope, value as Scriptable)))
        return value
    }

    /** GetDisposeMethod: an asynchronous stack takes a synchronous method when there is no other. */
    private fun disposeMethod(cx: Context, scope: Scriptable, value: Scriptable): Callable {
        if (isAsync) {
            method(value, SymbolKey.ASYNC_DISPOSE)?.let { return it }
            val sync = method(value, SymbolKey.DISPOSE) ?: throw ScriptRuntime.typeErrorById("msg.not.disposable", "Symbol.asyncDispose")
            return SerializableCallable { icx, s, thisObj, _ ->
                // Its answer is not awaited, and what it throws becomes a rejection.
                settled(icx, scope) { sync.call(icx, s, thisObj, ScriptRuntime.emptyArgs) }
            }
        }
        return method(value, SymbolKey.DISPOSE) ?: throw ScriptRuntime.typeErrorById("msg.not.disposable", "Symbol.dispose")
    }

    private fun callback(args: Array<Any?>, index: Int): Callable =
        args.getOrNull(index) as? Callable ?: throw ScriptRuntime.typeErrorById("msg.function.expected")

    private fun adopt(args: Array<Any?>): Any? {
        requireOpen()
        val value = if (args.isNotEmpty()) args[0] else Undefined.instance
        val onDispose = callback(args, 1)
        resources.add(Resource(Undefined.instance, SerializableCallable { cx, s, _, _ -> onDispose.call(cx, s, Undefined.SCRIPTABLE_UNDEFINED, arrayOf(value)) }))
        return value
    }

    private fun defer(args: Array<Any?>): Any? {
        requireOpen()
        resources.add(Resource(Undefined.instance, callback(args, 0)))
        return Undefined.instance
    }

    private fun move(cx: Context, constructor: LambdaConstructor): Any? {
        requireOpen()
        val moved = constructor.construct(cx, getTopLevelScope(constructor), ScriptRuntime.emptyArgs) as NativeDisposableStack
        moved.resources = takeResources()
        return moved
    }

    private fun takeResources(): ArrayList<Resource> {
        val taken = resources
        resources = ArrayList()
        disposed = true
        return taken
    }

    /** DisposeResources for a synchronous stack: everything is let go, and the errors are chained. */
    private fun dispose(cx: Context, scope: Scriptable): Any? {
        if (disposed) return Undefined.instance
        var error: RhinoException? = null
        for (resource in takeResources().asReversed()) {
            try {
                resource.dispose(cx, scope)
            } catch (e: RhinoException) {
                val earlier = error
                error = if (earlier == null) e else JavaScriptException(suppressed(cx, scope, NativePromise.errorValue(cx, scope, e), NativePromise.errorValue(cx, scope, earlier)), e.sourceName, e.lineNumber)
            }
        }
        if (error != null) throw error
        return Undefined.instance
    }

    /** DisposeResources for an asynchronous stack, one resource after the other. */
    private class AsyncDisposal(private val scope: Scriptable, private val waiting: ArrayList<Resource>, private val promise: NativePromise) {
        private var failed = false
        private var error: Any? = null
        private var needsAwait = false
        private var hasAwaited = false

        fun fail(cx: Context, reason: Any?) {
            error = if (failed) suppressed(cx, scope, reason, error) else reason
            failed = true
        }

        fun run(cx: Context) {
            while (true) {
                val resource = waiting.removeLastOrNull()
                if (resource != null && resource.method == null) {
                    needsAwait = true
                    continue
                }
                if (resource == null && (!needsAwait || hasAwaited)) {
                    if (failed) promise.rejectFromEngine(cx, scope, error) else promise.resolveFromEngine(cx, scope, Undefined.instance)
                    return
                }
                try {
                    val answer = if (resource == null) Undefined.instance else resource.dispose(cx, scope)
                    NativePromise.await(
                        cx, scope, answer,
                        NativeAsyncGenerator.HostReaction(scope, false) { icx, _ -> run(icx) },
                        NativeAsyncGenerator.HostReaction(scope, false) { icx, reason -> fail(icx, reason); run(icx) },
                    )
                    hasAwaited = true
                    return
                } catch (e: RhinoException) {
                    fail(cx, NativePromise.errorValue(cx, scope, e))
                }
            }
        }
    }

    companion object {
        private const val CLASS_NAME = "DisposableStack"
        private const val ASYNC_CLASS_NAME = "AsyncDisposableStack"

        fun init(cx: Context, scope: Scriptable, sealed: Boolean, isAsync: Boolean): Any {
            val name = if (isAsync) ASYNC_CLASS_NAME else CLASS_NAME
            val constructor = LambdaConstructor(
                scope,
                name,
                0,
                LambdaConstructor.CONSTRUCTOR_NEW,
                SerializableConstructable { _, _, _ -> NativeDisposableStack(isAsync) },
            )
            constructor.setPrototypePropertyAttributes(DONTENUM or READONLY or PERMANENT)

            fun realThis(thisObj: Scriptable?, method: String): NativeDisposableStack =
                (thisObj as? NativeDisposableStack)?.takeIf { it.isAsync == isAsync }
                    ?: throw ScriptRuntime.typeErrorById("msg.incompat.call", "$name.prototype.$method")

            constructor.definePrototypeMethod(scope, "use", 1, SerializableCallable { icx, s, t, args -> realThis(t, "use").use(icx, s, if (args.isNotEmpty()) args[0] else Undefined.instance) })
            constructor.definePrototypeMethod(scope, "adopt", 2, SerializableCallable { _, _, t, args -> realThis(t, "adopt").adopt(args) })
            constructor.definePrototypeMethod(scope, "defer", 1, SerializableCallable { _, _, t, args -> realThis(t, "defer").defer(args) })
            constructor.definePrototypeMethod(scope, "move", 0, SerializableCallable { icx, _, t, _ -> realThis(t, "move").move(icx, constructor) })
            if (isAsync) {
                constructor.definePrototypeMethod(scope, "disposeAsync", 0, SerializableCallable { icx, s, t, _ ->
                    val promise = NativePromise.newIntrinsic(icx, s)
                    try {
                        val stack = realThis(t, "disposeAsync")
                        if (stack.disposed) promise.resolveFromEngine(icx, s, Undefined.instance) else AsyncDisposal(getTopLevelScope(s), stack.takeResources(), promise).run(icx)
                    } catch (e: RhinoException) {
                        promise.rejectFromEngine(icx, s, NativePromise.errorValue(icx, s, e))
                    }
                    promise
                })
                constructor.definePrototypeAlias("disposeAsync", SymbolKey.ASYNC_DISPOSE, DONTENUM)
            } else {
                constructor.definePrototypeMethod(scope, "dispose", 0, SerializableCallable { icx, s, t, _ -> realThis(t, "dispose").dispose(icx, s) })
                constructor.definePrototypeAlias("dispose", SymbolKey.DISPOSE, DONTENUM)
            }
            constructor.definePrototypeProperty(cx, "disposed", LambdaGetterFunction { t -> realThis(t, "disposed").disposed }, DONTENUM)
            constructor.definePrototypeProperty(SymbolKey.TO_STRING_TAG, name, DONTENUM or READONLY)
            if (sealed) {
                constructor.sealObject()
                (constructor.prototypeProperty as ScriptableObject).sealObject()
            }
            return constructor
        }

        private fun method(value: Scriptable, key: SymbolKey): Callable? {
            val method = getProperty(value, key)
            if (method === Scriptable.NOT_FOUND || method == null || Undefined.isUndefined(method)) return null
            return method as? Callable ?: throw ScriptRuntime.notFunctionError(method)
        }

        private fun suppressed(cx: Context, scope: Scriptable, error: Any?, suppressed: Any?): Any =
            ScriptRuntime.newNativeError(cx, scope, TopLevel.NativeErrors.SuppressedError, arrayOf(error, suppressed))

        /** A promise that [body] fulfills with undefined by ending, or rejects by throwing. */
        private inline fun settled(cx: Context, scope: Scriptable, body: () -> Unit): NativePromise {
            val promise = NativePromise.newIntrinsic(cx, scope)
            try {
                body()
                promise.resolveFromEngine(cx, scope, Undefined.instance)
            } catch (e: RhinoException) {
                promise.rejectFromEngine(cx, scope, NativePromise.errorValue(cx, scope, e))
            }
            return promise
        }

        /** `%AsyncIteratorPrototype%[Symbol.asyncDispose]`: calls `return` and answers a promise of undefined. */
        fun disposeAsyncIterator(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val promise = NativePromise.newIntrinsic(cx, scope)
            try {
                val iterator = ScriptRuntime.toObject(cx, scope, thisObj)
                val found = getProperty(iterator, ES6Iterator.RETURN_METHOD)
                if (found === Scriptable.NOT_FOUND || found == null || Undefined.isUndefined(found)) {
                    promise.resolveFromEngine(cx, scope, Undefined.instance)
                } else {
                    val method = found as? Callable ?: throw ScriptRuntime.notFunctionError(found)
                    val top = getTopLevelScope(scope)
                    NativePromise.await(
                        cx, scope, method.call(cx, scope, iterator, arrayOf(Undefined.instance)),
                        NativeAsyncGenerator.HostReaction(top, false) { icx, _ -> promise.resolveFromEngine(icx, top, Undefined.instance) },
                        NativeAsyncGenerator.HostReaction(top, false) { icx, reason -> promise.rejectFromEngine(icx, top, reason) },
                    )
                }
            } catch (e: RhinoException) {
                promise.rejectFromEngine(cx, scope, NativePromise.errorValue(cx, scope, e))
            }
            return promise
        }
    }
}
