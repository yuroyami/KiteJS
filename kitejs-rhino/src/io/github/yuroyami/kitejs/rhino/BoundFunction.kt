/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.api.KBigInt

/** What `Function.prototype.bind` returns. ECMAScript 5 section 15.3.4.5. */
@RhinoInternals
public class BoundFunction(
    cx: Context,
    scope: Scriptable,
    internal val targetFunction: Callable,
    private val boundThis: Scriptable?,
    internal val boundArgs: Array<Any?>,
) : BaseFunction() {

    final override var length: Int = 0
        private set

    private var boundName: String? = null

    init {
        ScriptRuntime.setFunctionProtoAndParent(this, cx, scope, false)
        if (cx.languageVersion >= Context.VERSION_ES6) {
            if (targetFunction is Scriptable) prototype = targetFunction.prototype
        } else {
            val thrower = ScriptRuntime.typeErrorThrower(scope)
            val throwing = DescriptorInfo(false, Scriptable.NOT_FOUND, false, thrower, thrower, Scriptable.NOT_FOUND)
            defineOwnProperty(cx, "caller", throwing, false)
            defineOwnProperty(cx, "arguments", throwing, false)
        }
        copyLengthAndName(cx)
    }

    /**
     * Function.prototype.bind steps 4 to 10 (ECMA-262, 20.2.3.2): the target's own `length` and its
     * `name` are read once, now. Upstream asked the target's code for both.
     */
    private fun copyLengthAndName(cx: Context) {
        val target = targetFunction as? Scriptable
        var remaining = 0.0
        if (target != null && AbstractEcmaObjectOperations.hasOwnPropertyKey(cx, target, "length")) {
            val declared = ScriptableObject.getProperty(target, "length")
            if (declared is Number && declared !is KBigInt) {
                remaining = maxOf(0.0, ScriptRuntime.toIntegerOrInfinity(declared.toDouble()) - boundArgs.size)
            }
        }
        length = remaining.toInt()
        if (remaining != length.toDouble()) setFunctionLength(remaining)
        val name = if (target == null) null else ScriptableObject.getProperty(target, "name")
        boundName = "bound " + (if (name is CharSequence) name.toString() else "")
    }

    override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
        cx.builtIn { targetFunction.call(cx, scope, getCallThis(cx, scope), concat(boundArgs, args)) }

    override fun construct(cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable {
        if (targetFunction is Constructable) {
            return cx.builtIn { targetFunction.construct(cx, scope, concat(boundArgs, args)) }
        }
        throw ScriptRuntime.typeErrorById("msg.not.ctor")
    }

    /** BoundFunctionCreate gives the bound function a [[Construct]] only when its target has one. */
    override val isConstructor: Boolean = AbstractEcmaObjectOperations.isConstructor(targetFunction)

    /** A bound function's [[Construct]]: a newTarget that is the bound function itself becomes the target. */
    override fun construct(cx: Context, scope: Scriptable, args: Array<Any?>, newTarget: Scriptable): Scriptable {
        if (!isConstructor) throw ScriptRuntime.typeErrorById("msg.not.ctor", functionName)
        val target = targetFunction as Constructable
        return cx.builtIn {
            AbstractEcmaObjectOperations.construct(
                cx, scope, target, concat(boundArgs, args), if (newTarget === this) target as Scriptable else newTarget,
            )
        }
    }

    override val functionName: String
        get() = boundName ?: ""

    /** True when bind wrapped a primitive this, which every call passes on as a primitive receiver. */
    internal var boundPrimitive: Boolean = false

    internal fun getCallThis(cx: Context, scope: Scriptable): Scriptable? {
        if (boundPrimitive && !cx.hasFeature(Context.FEATURE_OLD_UNDEF_NULL_THIS)) {
            ScriptRuntime.markReceiver(boundThis)
            return boundThis
        }
        return ScriptRuntime.getApplyOrCallThis(
            cx, scope, if (Undefined.isUndefined(boundThis)) Undefined.instance else boundThis, 1, targetFunction,
        )
    }

    private companion object {
        fun concat(first: Array<Any?>, second: Array<Any?>): Array<Any?> {
            val args = arrayOfNulls<Any?>(first.size + second.size)
            first.copyInto(args, 0)
            second.copyInto(args, first.size)
            return args
        }
    }
}
