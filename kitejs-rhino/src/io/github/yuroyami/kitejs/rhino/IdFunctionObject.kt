/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import kotlin.reflect.KClass

/** A function identified by a number, which its [IdFunctionCall] master dispatches on. */
@RhinoInternals
public open class IdFunctionObject : BaseFunction {

    private val idcall: IdFunctionCall
    public val tag: Any?
    private val methodIdField: Int
    private val declaredArity: Int
    private var useCallAsConstructor = false
    /** The current invocation kind; null remains a valid receiver of an ordinary call. */
    internal var isConstructingCall: Boolean = false
        private set
    private var name: String? = null

    /** The one built-in constructor of this kind that converts arguments is Error. */
    override fun readsPrototypeFirst(args: Array<Any?>): Boolean = idcall is NativeError

    public constructor(idcall: IdFunctionCall, tag: Any?, id: Int, arity: Int) : super() {
        require(arity >= 0)
        this.idcall = idcall
        this.tag = tag
        this.methodIdField = id
        this.declaredArity = arity
    }

    public constructor(idcall: IdFunctionCall, tag: Any?, id: Int, name: String, arity: Int, scope: Scriptable) :
        super(scope, null) {
        require(arity >= 0)
        this.idcall = idcall
        this.tag = tag
        this.methodIdField = id
        this.declaredArity = arity
        this.name = name
    }

    public fun initFunction(name: String, scope: Scriptable) {
        this.name = name
        parentScope = scope
    }

    public fun hasTag(tag: Any?): Boolean = tag == this.tag

    public fun methodId(): Int = methodIdField

    /** Metadata alone cannot prove that a host replacement runs the built-in implementation. */
    internal fun hasBuiltinMaster(type: KClass<*>): Boolean =
        this::class == IdFunctionObject::class && idcall::class == type

    public fun markAsConstructor(prototypeProperty: Scriptable?) {
        useCallAsConstructor = true
        setImmunePrototypeProperty(prototypeProperty)
    }

    public fun addAsProperty(target: Scriptable) {
        defineProperty(target, name!!, this, DONTENUM)
    }

    public open fun exportAsScopeProperty() {
        addAsProperty(declarationScope!!)
    }

    /**
     * Function.prototype, looked up the first time it is needed. Only a prototype nobody set is
     * defaulted, so one set to null stays null; upstream defaulted it again on every read, which
     * undid `Object.setPrototypeOf(Date.now, null)`.
     */
    private var prototypeSet = false

    override var prototype: Scriptable?
        get() {
            if (!prototypeSet) {
                if (super.prototype == null) super.prototype = getFunctionPrototype(declarationScope!!)
                prototypeSet = true
            }
            return super.prototype
        }
        set(value) {
            super.prototype = value
            prototypeSet = true
        }

    override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
        invoke(cx, scope, thisObj, args, false)

    override fun construct(cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable {
        if (!useCallAsConstructor) return super.construct(cx, scope, args)
        val value = invoke(cx, scope, null, args, true)
        check(value is Scriptable) { "Bad implementation of call as constructor, name=$functionName" }
        if (value.prototype == null && value !== classPrototype) value.prototype = classPrototype
        if (value.parentScope == null && value !== parentScope) value.parentScope = parentScope
        return value
    }

    private fun invoke(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>, constructing: Boolean): Any? =
        cx.withRealm(declarationScope ?: scope) {
            val previous = isConstructingCall
            isConstructingCall = constructing
            try {
                idcall.execIdCall(this, cx, scope, thisObj, args)
            } finally {
                isConstructingCall = previous
            }
        }

    override fun createObject(cx: Context, scope: Scriptable): Scriptable? {
        if (useCallAsConstructor) return null
        throw ScriptRuntime.typeErrorById("msg.not.ctor", functionName)
    }

    override val isConstructor: Boolean get() = useCallAsConstructor

    override val arity: Int get() = declaredArity

    override val length: Int get() = arity

    override val functionName: String get() = name ?: ""

    public fun unknown(): RuntimeException =
        IllegalArgumentException("BAD FUNCTION ID=$methodIdField MASTER=$idcall")
}
