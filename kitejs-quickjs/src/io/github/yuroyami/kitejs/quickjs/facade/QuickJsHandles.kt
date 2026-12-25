/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.quickjs.facade

import io.github.yuroyami.kitejs.api.JsArray
import io.github.yuroyami.kitejs.api.JsFunction
import io.github.yuroyami.kitejs.api.JsObject
import io.github.yuroyami.kitejs.api.JsScript
import io.github.yuroyami.kitejs.api.JsSymbol
import io.github.yuroyami.kitejs.api.JsValue
import io.github.yuroyami.kitejs.api.ObjectContent
import io.github.yuroyami.kitejs.api.PrimitiveHint
import io.github.yuroyami.kitejs.api.PropertyFlags
import io.github.yuroyami.kitejs.quickjs.bridge.QuickJsBridge
import kotlin.time.Duration

/*
 * The handles a QuickJS engine gives out. JsObject, JsArray and JsFunction are classes, so the
 * three cannot share a base here; each forwards to the functions on QuickJsHandle instead.
 * Property access goes to C, which does what `o[k]` does in a script, and calls and descriptors
 * to the prelude's helpers.
 */

/** What every QuickJS object handle holds: its engine, its slot in the engine's table, and who it is. */
internal interface QuickJsHandle {
    val engine: QuickJsKiteJs
    val handle: Int

    /** The object's address, the same for every handle to it while any of them lives. */
    val identity: Double

    fun getAt(name: String): JsValue = engine.call(drain = false) { engine.read(this, name) }
    fun getAt(index: Int): JsValue = engine.call(drain = false) { engine.read(this, index) }
    fun setAt(name: String, value: Any?) = engine.call(drain = false) { engine.write(this, name, value) }
    fun setAt(index: Int, value: Any?) = engine.call(drain = false) { engine.write(this, index, value) }
    fun hasKey(name: String): Boolean = engine.call(drain = false) { engine.has(this, name) }
    fun deleteKey(name: String): Boolean = engine.call(drain = false) { engine.delete(this, name) }

    // C reads its keys as text, so a symbol as the key goes to the prelude.
    fun getAt(key: JsSymbol): JsValue = engine.call(drain = false) { engine.helper(Helper.GET, this, key) }
    fun setAt(key: JsSymbol, value: Any?) {
        engine.call(drain = false) { engine.helper(Helper.SET, this, key, value) }
    }
    fun hasKey(key: JsSymbol): Boolean = engine.call(drain = false) { engine.helper(Helper.HAS, this, key).asBoolean() }
    fun deleteKey(key: JsSymbol): Boolean = engine.call(drain = false) { engine.helper(Helper.DELETE, this, key).asBoolean() }

    fun ownKeys(): List<String> = engine.keysOf(this)

    /** [key] is a String or a [JsSymbol], here and below. */
    fun callMethod(key: Any, args: Array<out Any?>): JsValue = engine.call {
        engine.helper(Helper.CALL_METHOD, this, key, *args)
    }

    fun primitive(hint: PrimitiveHint): JsValue = engine.call(drain = false) {
        engine.helper(if (hint == PrimitiveHint.STRING) Helper.TO_STRING_PRIMITIVE else Helper.TO_NUMBER_PRIMITIVE, this)
    }

    fun usable(): Boolean = engine.isUsableHere

    fun defineData(key: Any, value: Any?, flags: PropertyFlags) {
        engine.call(drain = false) {
            engine.helper(Helper.DEFINE_VALUE, this, key, value, flags.writable, flags.enumerable, flags.configurable)
        }
    }

    fun defineAccessorProperty(key: Any, read: (() -> Any?)?, write: ((JsValue) -> Unit)?, flags: PropertyFlags) {
        engine.call(drain = false) {
            val name = if (key is JsSymbol) key.description?.let { "[$it]" }.orEmpty() else key as String
            val getter = read?.let { r -> engine.newFunction("get $name", 0) { _, _ -> r() } }
            val setter = write?.let { w ->
                engine.newFunction("set $name", 1) { _, args -> w(args.firstOrNull() ?: JsValue.undefined) }
            }
            engine.helper(Helper.DEFINE_ACCESSOR, this, key, getter, setter, flags.enumerable, flags.configurable)
        }
    }

    fun sameAs(other: Any?): Boolean =
        other is QuickJsHandle && other.engine === engine && other.identity == identity
}

/** An object handle, with the [type] that the bridge gave it. */
internal class QuickJsObject(
    override val engine: QuickJsKiteJs,
    adopted: QuickJsKiteJs.Adopted,
    private val type: Int,
) : JsObject(), QuickJsHandle {
    override val handle: Int = adopted.handle
    override val identity: Double = adopted.identity

    @Suppress("unused")
    private val cleanup = engine.register(this, handle)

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
    override fun inertText(): String = "[object Object]"
    override fun toByteArrayOrNull(): ByteArray? = if (type == QuickJsBridge.TYPE_BYTES) engine.bytesOf(this) else null
    override fun content(): ObjectContent = when (type) {
        QuickJsBridge.TYPE_DATE -> contentOf(ObjectContent.Kind.DATE, Helper.DATE_CONTENT)
        QuickJsBridge.TYPE_MAP -> contentOf(ObjectContent.Kind.MAP, Helper.MAP_CONTENT)
        QuickJsBridge.TYPE_SET -> contentOf(ObjectContent.Kind.SET, Helper.SET_CONTENT)
        QuickJsBridge.TYPE_BOXED -> contentOf(ObjectContent.Kind.PRIMITIVE, Helper.BOXED_CONTENT)
        QuickJsBridge.TYPE_OPAQUE -> ObjectContent.opaque
        else -> ObjectContent.none
    }

    private fun contentOf(kind: ObjectContent.Kind, helper: Helper): ObjectContent = engine.call(drain = false) {
        ObjectContent(kind, engine.helper(helper, this).asArray().values())
    }

    override fun defineValue(key: Any, value: Any?, flags: PropertyFlags) = defineData(key, value, flags)
    override fun defineAccessor(key: Any, read: (() -> Any?)?, write: ((JsValue) -> Unit)?, flags: PropertyFlags) =
        defineAccessorProperty(key, read, write, flags)
    override fun equals(other: Any?): Boolean = sameAs(other)
    override fun hashCode(): Int = identity.hashCode()
}

internal class QuickJsArray(override val engine: QuickJsKiteJs, adopted: QuickJsKiteJs.Adopted) : JsArray(), QuickJsHandle {
    override val handle: Int = adopted.handle
    override val identity: Double = adopted.identity

    @Suppress("unused")
    private val cleanup = engine.register(this, handle)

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
    override fun inertText(): String = "[object Array]"
    override fun values(): List<JsValue> = engine.elementsOf(this, size)
    override fun defineValue(key: Any, value: Any?, flags: PropertyFlags) = defineData(key, value, flags)
    override fun defineAccessor(key: Any, read: (() -> Any?)?, write: ((JsValue) -> Unit)?, flags: PropertyFlags) =
        defineAccessorProperty(key, read, write, flags)
    override fun equals(other: Any?): Boolean = sameAs(other)
    override fun hashCode(): Int = identity.hashCode()
}

internal class QuickJsFunction(override val engine: QuickJsKiteJs, adopted: QuickJsKiteJs.Adopted) : JsFunction(), QuickJsHandle {
    override val handle: Int = adopted.handle
    override val identity: Double = adopted.identity

    @Suppress("unused")
    private val cleanup = engine.register(this, handle)

    /**
     * Calls it with [thisArg] as given, as `f.call(thisArg, ...args)` would: a sloppy function
     * given nothing sees the global object, and a strict one sees undefined.
     */
    override fun callOn(thisArg: Any?, vararg args: Any?): JsValue = engine.call {
        val self = engine.toHandle(thisArg)
        try {
            engine.toJs(engine.callWith(handle, self, args))
        } finally {
            engine.releaseHandle(self)
        }
    }

    override fun construct(vararg args: Any?): JsObject = engine.call {
        engine.toJs(engine.constructWith(handle, args)).asObject()
    }

    override fun bind(thisArg: Any?, vararg args: Any?): JsFunction = engine.call(drain = false) {
        engine.helper(Helper.BIND, this, thisArg, *args).asFunction()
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
    override fun inertText(): String = "[object Function]"
    override fun defineValue(key: Any, value: Any?, flags: PropertyFlags) = defineData(key, value, flags)
    override fun defineAccessor(key: Any, read: (() -> Any?)?, write: ((JsValue) -> Unit)?, flags: PropertyFlags) =
        defineAccessorProperty(key, read, write, flags)
    override fun equals(other: Any?): Boolean = sameAs(other)
    override fun hashCode(): Int = identity.hashCode()
}

/** A symbol. Its description is read once, so it prints even after its engine is gone. */
internal class QuickJsSymbol(
    override val engine: QuickJsKiteJs,
    adopted: QuickJsKiteJs.Adopted,
    override val description: String?,
) : JsSymbol() {
    val handle: Int = adopted.handle
    private val identity: Double = adopted.identity

    @Suppress("unused")
    private val cleanup = engine.register(this, handle)

    override fun equals(other: Any?): Boolean =
        other is QuickJsSymbol && other.engine === engine && other.identity == identity

    override fun hashCode(): Int = identity.hashCode()
}

internal class QuickJsScript(private val engine: QuickJsKiteJs, handle: Int) : JsScript() {
    /** The compiled function, or -1 once the script is closed. */
    var handle: Int = handle
        private set

    private val cleanup = engine.register(this, handle)

    override fun run(): JsValue = engine.run(this)

    override suspend fun runPausing(slice: Duration): JsValue = engine.runPausing(this, slice)

    override fun bytecode(): ByteArray = engine.bytecode(this)

    override fun close() {
        if (handle < 0) return
        engine.closeScript(cleanup, handle)
        handle = -1
    }
}
