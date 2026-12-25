/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/**
 * One JavaScript function, implemented by a single Kotlin lambda. It has the built-in `Function`
 * prototype and no parent scope; binding it into a scope is the caller's job.
 */
@RhinoInternals
public open class LambdaFunction : BaseFunction {

    protected val target: SerializableCallable?
    final override val functionName: String
    final override val length: Int

    override val arity: Int get() = length

    /** [defaultPrototype] gives the new function a `prototype` property, which only a constructor has. */
    public constructor(
        scope: Scriptable,
        name: String,
        length: Int,
        target: SerializableCallable?,
        defaultPrototype: Boolean = false,
    ) {
        this.target = target
        this.functionName = name
        this.length = length
        ScriptRuntime.setFunctionProtoAndParent(this, Context.getCurrentContext(), scope)
        if (defaultPrototype) setupDefaultPrototype(scope)
    }

    public constructor(
        scope: Scriptable,
        name: String,
        length: Int,
        prototype: Any?,
        target: SerializableCallable?,
    ) {
        this.target = target
        this.functionName = name
        this.length = length
        ScriptRuntime.setFunctionProtoAndParent(this, Context.getCurrentContext(), scope)
        setPrototypeProperty(prototype)
    }

    /** A built-in function: no name, no prototype of its own. */
    public constructor(scope: Scriptable, length: Int, target: SerializableCallable) {
        this.target = target
        this.length = length
        this.functionName = ""
        ScriptRuntime.setFunctionProtoAndParent(this, Context.getCurrentContext(), scope)
    }

    override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
        cx.builtIn { cx.withRealm(declarationScope!!) { target!!.call(cx, declarationScope!!, thisObj, args) } }

    override fun construct(cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable =
        throw ScriptRuntime.typeErrorById("msg.no.new", functionName)

    override val isConstructor: Boolean get() = false
}
