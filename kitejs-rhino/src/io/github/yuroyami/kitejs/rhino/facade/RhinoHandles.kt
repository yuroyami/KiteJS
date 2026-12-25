/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.facade

import io.github.yuroyami.kitejs.api.JsArray
import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsFunction
import io.github.yuroyami.kitejs.api.JsObject
import io.github.yuroyami.kitejs.api.JsScript
import io.github.yuroyami.kitejs.api.JsSymbol
import io.github.yuroyami.kitejs.api.JsValue
import io.github.yuroyami.kitejs.api.ObjectContent
import io.github.yuroyami.kitejs.api.PrimitiveHint
import io.github.yuroyami.kitejs.api.PropertyFlags
import io.github.yuroyami.kitejs.rhino.BoundFunction
import io.github.yuroyami.kitejs.rhino.Callable
import io.github.yuroyami.kitejs.rhino.ES6Iterator
import io.github.yuroyami.kitejs.rhino.IteratorHelpers
import io.github.yuroyami.kitejs.rhino.LambdaFunction
import io.github.yuroyami.kitejs.rhino.NativeArray
import io.github.yuroyami.kitejs.rhino.NativeDate
import io.github.yuroyami.kitejs.rhino.NativeError
import io.github.yuroyami.kitejs.rhino.NativeMap
import io.github.yuroyami.kitejs.rhino.NativeProxy
import io.github.yuroyami.kitejs.rhino.NativeSet
import io.github.yuroyami.kitejs.rhino.NativeSymbol
import io.github.yuroyami.kitejs.rhino.PrimitiveWrapper
import io.github.yuroyami.kitejs.rhino.RhinoException
import io.github.yuroyami.kitejs.rhino.Script
import io.github.yuroyami.kitejs.rhino.ScriptRuntime
import io.github.yuroyami.kitejs.rhino.Scriptable
import io.github.yuroyami.kitejs.rhino.ScriptableObject
import io.github.yuroyami.kitejs.rhino.ScriptableObject.DescriptorInfo
import io.github.yuroyami.kitejs.rhino.SerializableCallable
import io.github.yuroyami.kitejs.rhino.SymbolKey
import io.github.yuroyami.kitejs.rhino.Undefined
import io.github.yuroyami.kitejs.rhino.regexp.NativeRegExp
import io.github.yuroyami.kitejs.rhino.typedarrays.NativeArrayBuffer
import io.github.yuroyami.kitejs.rhino.typedarrays.NativeDataView
import io.github.yuroyami.kitejs.rhino.typedarrays.NativeTypedArrayView

/*
 * The handles a Rhino engine gives out. JsObject, JsArray and JsFunction are classes, so the three
 * cannot share a base here; each forwards to the functions on RhinoHandle instead. Reading and
 * writing a property goes through the same runtime functions `obj[key]` does in a script, so an
 * index-like name such as "0" reaches the element it names.
 */

/** What every Rhino handle holds: its engine and the engine object. */
internal interface RhinoHandle {
    val engine: RhinoKiteJs
    val target: Scriptable

    fun getAt(name: String): JsValue = engine.call(drain = false) {
        engine.cx.addInstructionCount(1)
        engine.toJs(ScriptRuntime.getObjectElem(target, name, engine.cx))
    }

    fun getAt(index: Int): JsValue = engine.call(drain = false) {
        engine.cx.addInstructionCount(1)
        engine.toJs(ScriptRuntime.getObjectElem(target, index, engine.cx))
    }

    fun setAt(name: String, value: Any?) {
        engine.call(drain = false) { ScriptRuntime.setObjectElem(target, name, engine.toRhino(value), engine.cx) }
    }

    fun setAt(index: Int, value: Any?) {
        engine.call(drain = false) { ScriptRuntime.setObjectElem(target, index, engine.toRhino(value), engine.cx) }
    }

    fun getAt(key: JsSymbol): JsValue = engine.call(drain = false) {
        engine.toJs(ScriptRuntime.getObjectElem(target, engine.toRhino(key), engine.cx))
    }

    fun setAt(key: JsSymbol, value: Any?) {
        engine.call(drain = false) { ScriptRuntime.setObjectElem(target, engine.toRhino(key), engine.toRhino(value), engine.cx) }
    }

    /** [key] is a String or a [JsSymbol], here and below. */
    fun hasKey(key: Any): Boolean =
        engine.call(drain = false) { ScriptRuntime.hasObjectElem(target, engine.toRhino(key), engine.cx) }

    fun deleteKey(key: Any): Boolean =
        engine.call(drain = false) { ScriptRuntime.deleteObjectElem(target, engine.toRhino(key), engine.cx) }

    /** What `Object.keys` answers: the own enumerable ids, each as a string. */
    fun ownKeys(): List<String> = engine.call(drain = false) { target.getIds().also { engine.cx.chargeElements(it.size) }.map { ScriptRuntime.toString(it) } }

    fun callMethod(key: Any, args: Array<out Any?>): JsValue = engine.call {
        val cx = engine.cx
        val scope = engine.scope
        val method = if (key is String) ScriptRuntime.getPropAndThis(target, key, cx, scope)!!
            else ScriptRuntime.getElemAndThis(target, engine.toRhino(key), cx, scope)!!
        engine.toJs(method.call(cx, scope, engine.toRhinoArgs(args)))
    }

    fun primitive(hint: PrimitiveHint): JsValue = engine.call(drain = false) {
        val type = if (hint == PrimitiveHint.STRING) ScriptRuntime.StringClass else ScriptRuntime.NumberClass
        engine.toJs(ScriptRuntime.toPrimitive(target, type))
    }

    fun usable(): Boolean = engine.isUsableHere

    fun inert(): String = inertText(target)

    /** A copy of the bytes the target views when it is an ArrayBuffer, a typed array or a DataView. */
    fun viewedBytes(): ByteArray? = engine.call(drain = false) {
        when (val t = target) {
            is NativeArrayBuffer -> t.buffer?.copyOf() ?: ByteArray(0)
            is NativeTypedArrayView -> if (t.isTypedArrayOutOfBounds) ByteArray(0) else t.buffer.buffer!!.copyOfRange(t.offset, t.offset + t.byteLength)
            is NativeDataView -> if (t.isDataViewOutOfBounds) ByteArray(0) else t.buffer.buffer!!.copyOfRange(t.offset, t.offset + t.byteLength)
            else -> null
        }
    }

    fun contentOf(): ObjectContent = engine.call(drain = false) {
        fun of(kind: ObjectContent.Kind, vararg parts: Any?) = ObjectContent(kind, parts.map(engine::toJs))
        when (val t = target) {
            is NativeDate -> of(ObjectContent.Kind.DATE, t.jsTimeValue)
            is NativeMap -> ObjectContent(ObjectContent.Kind.MAP, t.entriesOf().flatMap { listOf(engine.toJs(it.key()), engine.toJs(it.value())) })
            is NativeSet -> ObjectContent(ObjectContent.Kind.SET, t.entriesOf().map { engine.toJs(it.key()) })
            is NativeSymbol -> of(ObjectContent.Kind.PRIMITIVE, t.key)
            is PrimitiveWrapper -> of(ObjectContent.Kind.PRIMITIVE, t.primitiveValue)
            is NativeProxy -> ObjectContent.none
            is NativeError, is ES6Iterator, is IteratorHelpers.StatefulIterator, is NativeRegExp -> ObjectContent.opaque
            else -> if (t.className in OPAQUE) ObjectContent.opaque else ObjectContent.none
        }
    }

    fun defineData(key: Any, value: Any?, flags: PropertyFlags) {
        engine.call(drain = false) {
            val old = holder().getOwnPropertyDescriptor(engine.cx, engine.toRhino(key)!!)
            // `var` and `function` make a global that keeps its flags, and still takes a value.
            val keepsFlags = old != null && !old.isAccessorDescriptor && old.isWritable(true) && !old.isConfigurable(true)
            define(
                key,
                DescriptorInfo(
                    if (keepsFlags) Scriptable.NOT_FOUND else flags.enumerable, flags.writable,
                    if (keepsFlags) Scriptable.NOT_FOUND else flags.configurable,
                    Scriptable.NOT_FOUND, Scriptable.NOT_FOUND, engine.toRhino(value),
                ),
            )
        }
    }

    fun defineAccessorProperty(key: Any, read: (() -> Any?)?, write: ((JsValue) -> Unit)?, flags: PropertyFlags) {
        // A real accessor, so a missing half reads as undefined and the descriptor shows get and
        // set, as one a script defines would. An accessor has no writable flag to carry.
        engine.call(drain = false) {
            val name = if (key is JsSymbol) key.description?.let { "[$it]" }.orEmpty() else key as String
            val getter = read?.let { r -> accessor("get $name", 0) { engine.toRhino(r()) } }
            val setter = write?.let { w -> accessor("set $name", 1) { args -> w(engine.toJs(args.getOrElse(0) { Undefined.instance })); Undefined.instance } }
            define(
                key,
                DescriptorInfo(
                    flags.enumerable, Scriptable.NOT_FOUND, flags.configurable,
                    getter ?: Undefined.instance, setter ?: Undefined.instance, Scriptable.NOT_FOUND,
                ),
            )
        }
    }

    private fun accessor(name: String, length: Int, body: (Array<Any?>) -> Any?) =
        LambdaFunction(engine.scope, name, length, SerializableCallable { _, _, _, args -> engine.host { body(args) } })

    /** What `Object.defineProperty` does, with its TypeError for an object that cannot take the property. */
    private fun define(key: Any, descriptor: DescriptorInfo) {
        val id = engine.toRhino(key)!!
        if (!holder().defineOwnProperty(engine.cx, id, descriptor)) throw ScriptRuntime.typeErrorById("msg.define.refused", id.toString())
    }

    private fun holder(): ScriptableObject =
        target as? ScriptableObject ?: throw JsEngineError("this object cannot take host bindings")

    companion object {
        /** The classes besides errors, iterators and regular expressions whose objects keep state that no property shows. */
        private val OPAQUE = setOf(
            "Promise", "WeakMap", "WeakSet", "WeakRef", "FinalizationRegistry", "Generator", "AsyncGenerator",
            "DisposableStack", "AsyncDisposableStack",
        )

        /**
         * What a handle prints as where it cannot be touched: its class, without running any
         * script. A revoked proxy has no class to give, and prints as a plain object.
         */
        fun inertText(obj: Scriptable): String {
            val className = try {
                obj.className
            } catch (e: RhinoException) {
                "Object"
            }
            return "[object $className]"
        }
    }
}

internal class RhinoObject(override val engine: RhinoKiteJs, override val target: Scriptable) : JsObject(), RhinoHandle {
    override fun get(name: String): JsValue = getAt(name)
    override fun get(index: Int): JsValue = getAt(index)
    override fun set(name: String, value: Any?) = setAt(name, value)
    override fun set(index: Int, value: Any?) = setAt(index, value)
    override fun has(name: String): Boolean = hasKey(name)
    override fun delete(name: String): Boolean = deleteKey(name)
    override fun get(key: JsSymbol): JsValue = getAt(key)
    override fun set(key: JsSymbol, value: Any?) = setAt(key, value)
    override fun has(key: JsSymbol): Boolean = hasKey(key)
    override fun delete(key: JsSymbol): Boolean = deleteKey(key)
    override fun call(key: JsSymbol, vararg args: Any?): JsValue = callMethod(key, args)
    override val keys: List<String> get() = ownKeys()
    override fun call(name: String, vararg args: Any?): JsValue = callMethod(name, args)
    override fun toPrimitive(hint: PrimitiveHint): JsValue = primitive(hint)
    override fun isUsableHere(): Boolean = usable()
    override fun inertText(): String = inert()
    override fun toByteArrayOrNull(): ByteArray? = viewedBytes()
    override fun content(): ObjectContent = contentOf()
    override fun defineValue(key: Any, value: Any?, flags: PropertyFlags) = defineData(key, value, flags)
    override fun defineAccessor(key: Any, read: (() -> Any?)?, write: ((JsValue) -> Unit)?, flags: PropertyFlags) =
        defineAccessorProperty(key, read, write, flags)
    override fun equals(other: Any?): Boolean = other is RhinoHandle && other.target === target
    override fun hashCode(): Int = target.hashCode()
}

internal class RhinoArray(override val engine: RhinoKiteJs, override val target: NativeArray) : JsArray(), RhinoHandle {
    override fun get(name: String): JsValue = getAt(name)
    override fun get(index: Int): JsValue = getAt(index)
    override fun set(name: String, value: Any?) = setAt(name, value)
    override fun set(index: Int, value: Any?) = setAt(index, value)
    override fun has(name: String): Boolean = hasKey(name)
    override fun delete(name: String): Boolean = deleteKey(name)
    override fun get(key: JsSymbol): JsValue = getAt(key)
    override fun set(key: JsSymbol, value: Any?) = setAt(key, value)
    override fun has(key: JsSymbol): Boolean = hasKey(key)
    override fun delete(key: JsSymbol): Boolean = deleteKey(key)
    override fun call(key: JsSymbol, vararg args: Any?): JsValue = callMethod(key, args)
    override val keys: List<String> get() = ownKeys()
    override fun call(name: String, vararg args: Any?): JsValue = callMethod(name, args)
    override fun toPrimitive(hint: PrimitiveHint): JsValue = primitive(hint)
    override fun isUsableHere(): Boolean = usable()
    override fun inertText(): String = inert()
    override fun defineValue(key: Any, value: Any?, flags: PropertyFlags) = defineData(key, value, flags)
    override fun defineAccessor(key: Any, read: (() -> Any?)?, write: ((JsValue) -> Unit)?, flags: PropertyFlags) =
        defineAccessorProperty(key, read, write, flags)
    override fun equals(other: Any?): Boolean = other is RhinoHandle && other.target === target
    override fun hashCode(): Int = target.hashCode()
}

internal class RhinoFunction(override val engine: RhinoKiteJs, override val target: Scriptable) : JsFunction(), RhinoHandle {

    private val callable: Callable get() = target as Callable

    /** Calls it as `f.call(thisArg, ...args)` would, so a sloppy function given nothing sees the global object. */
    override fun callOn(thisArg: Any?, vararg args: Any?): JsValue = engine.call {
        val cx = engine.cx
        val scope = engine.scope
        val self = ScriptRuntime.getApplyOrCallThis(cx, scope, engine.toRhino(thisArg), 1, callable)
        engine.toJs(callable.call(cx, scope, self, engine.toRhinoArgs(args)))
    }

    /** Calls it as `new f(...args)` would. */
    override fun construct(vararg args: Any?): JsObject = engine.call {
        engine.toJs(ScriptRuntime.newObject(target, engine.cx, engine.scope, engine.toRhinoArgs(args))).raw as JsObject
    }

    /** What `f.bind(thisArg, ...args)` gives. */
    override fun bind(thisArg: Any?, vararg args: Any?): JsFunction = engine.call(drain = false) {
        val cx = engine.cx
        val scope = engine.scope
        val receiver = engine.toRhino(thisArg)
        val boundThis = if (Undefined.isUndefined(receiver)) Undefined.SCRIPTABLE_UNDEFINED
            else ScriptRuntime.toObjectOrNull(cx, receiver, scope)
        RhinoFunction(engine, BoundFunction(cx, scope, callable, boundThis, engine.toRhinoArgs(args)))
    }

    override fun get(name: String): JsValue = getAt(name)
    override fun get(index: Int): JsValue = getAt(index)
    override fun set(name: String, value: Any?) = setAt(name, value)
    override fun set(index: Int, value: Any?) = setAt(index, value)
    override fun has(name: String): Boolean = hasKey(name)
    override fun delete(name: String): Boolean = deleteKey(name)
    override fun get(key: JsSymbol): JsValue = getAt(key)
    override fun set(key: JsSymbol, value: Any?) = setAt(key, value)
    override fun has(key: JsSymbol): Boolean = hasKey(key)
    override fun delete(key: JsSymbol): Boolean = deleteKey(key)
    override fun call(key: JsSymbol, vararg args: Any?): JsValue = callMethod(key, args)
    override val keys: List<String> get() = ownKeys()
    override fun call(name: String, vararg args: Any?): JsValue = callMethod(name, args)
    override fun toPrimitive(hint: PrimitiveHint): JsValue = primitive(hint)
    override fun isUsableHere(): Boolean = usable()
    override fun inertText(): String = inert()
    override fun defineValue(key: Any, value: Any?, flags: PropertyFlags) = defineData(key, value, flags)
    override fun defineAccessor(key: Any, read: (() -> Any?)?, write: ((JsValue) -> Unit)?, flags: PropertyFlags) =
        defineAccessorProperty(key, read, write, flags)
    override fun equals(other: Any?): Boolean = other is RhinoHandle && other.target === target
    override fun hashCode(): Int = target.hashCode()
}

/** A symbol, which Rhino holds as its [SymbolKey]. */
internal class RhinoSymbol(override val engine: RhinoKiteJs, val key: SymbolKey) : JsSymbol() {

    override val description: String? get() = key.description as? String

    override fun equals(other: Any?): Boolean = other is RhinoSymbol && other.engine === engine && other.key === key

    override fun hashCode(): Int = key.hashCode()
}

internal class RhinoScript(private val engine: RhinoKiteJs, private var script: Script?) : JsScript() {
    override fun run(): JsValue = engine.run(script ?: throw closedError())

    /** Rhino has no bytecode, but a closed script still says it is closed. */
    override fun bytecode(): ByteArray? = if (script == null) throw closedError() else null

    private fun closedError() = JsEngineError("this script is closed")

    /** Rhino's script is an ordinary object, so closing only lets it go. */
    override fun close() {
        if (script == null) return
        if (!engine.isClosed && !engine.isUsableHere) {
            throw JsEngineError("this engine belongs to the thread that opened it; use it and close it there")
        }
        script = null
    }
}
