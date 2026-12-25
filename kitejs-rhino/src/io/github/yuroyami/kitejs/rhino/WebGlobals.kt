/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.rhino.typedarrays.Base64

/** The globals of the web that need no host: `queueMicrotask`, `atob` and `btoa`. */
internal object WebGlobals {

    fun init(scope: ScriptableObject, sealed: Boolean) {
        define(scope, sealed, "queueMicrotask", ::queueMicrotask)
        define(scope, sealed, "atob", ::atob)
        define(scope, sealed, "btoa", ::btoa)
    }

    private fun define(scope: ScriptableObject, sealed: Boolean, name: String, body: SerializableCallable) {
        val function = LambdaFunction(scope, name, 1, body)
        if (sealed) function.sealObject()
        scope.defineProperty(name, function, ScriptableObject.DONTENUM)
    }

    /**
     * Queues a call. What the callback throws belongs to nobody, so it reaches the host the way an
     * unhandled rejection does, after the rest of the queue has run.
     */
    private fun queueMicrotask(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        val callback = args.firstOrNull() as? Callable ?: throw ScriptRuntime.typeErrorById("msg.function.expected")
        val top = ScriptableObject.getTopLevelScope(scope)
        val job = SerializableCallable { icx, s, _, _ ->
            try {
                callback.call(icx, s, Undefined.SCRIPTABLE_UNDEFINED, ScriptRuntime.emptyArgs)
            } catch (e: RhinoException) {
                NativePromise.newIntrinsic(icx, top).rejectFromEngine(icx, top, NativePromise.errorValue(icx, top, e))
            }
            Undefined.instance
        }
        cx.enqueueMicrotask { ScriptRuntime.doTopCall(job, cx, top, null, ScriptRuntime.emptyArgs) }
        return Undefined.instance
    }

    private fun atob(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        val text = textArgument("atob", args)
        cx.chargeElements(text.length)
        val bytes = Base64.decodeForgiving(text) ?: throw invalidCharacter(cx, scope, "msg.atob")
        return CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() }.concatToString()
    }

    private fun btoa(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        val text = textArgument("btoa", args)
        cx.chargeElements(text.length)
        if (text.any { it.code > 0xFF }) throw invalidCharacter(cx, scope, "msg.btoa")
        ScriptRuntime.checkStringLength((text.length / 3 + 1) * 4.0)
        return Base64.encode(ByteArray(text.length) { text[it].code.toByte() }, url = false, omitPadding = false)
    }

    private fun textArgument(name: String, args: Array<Any?>): String {
        if (args.isEmpty()) throw ScriptRuntime.typeErrorById("msg.missing.argument", name)
        return ScriptRuntime.toString(args[0])
    }

    /** The web throws a DOMException, which needs a DOM, so this is an Error of the same name. */
    private fun invalidCharacter(cx: Context, scope: Scriptable, messageId: String): JavaScriptException {
        val error = ScriptRuntime.newNativeError(cx, scope, TopLevel.NativeErrors.Error, arrayOf(ScriptRuntime.getMessageById(messageId)))
        (error as ScriptableObject).defineProperty("name", "InvalidCharacterError", ScriptableObject.DONTENUM)
        return JavaScriptException(error, null, 0)
    }
}
