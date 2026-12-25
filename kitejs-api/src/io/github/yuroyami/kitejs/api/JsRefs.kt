/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/*
 * A handle belongs to the engine that made it, as a GraalJS `Value` belongs to its context: it
 * works only while that engine is open and only on that engine's thread, and it cannot be handed
 * to another engine. Touched anywhere else it throws JsEngineError before any script can run.
 * Scalars are copies and work anywhere.
 */

/**
 * A JavaScript object seen from Kotlin. Reading and writing goes straight through to the engine,
 * so a change here is a change the script sees.
 *
 * Reading and writing a property is not a call from the host: it runs whatever getter, setter or
 * proxy trap the object has, but leaves queued Promise reactions where they are. Calling a method
 * is a call, and runs them before it returns, as `evaluate` does.
 */
public abstract class JsObject @InternalKiteJsApi constructor() {

    /** The engine this object belongs to. */
    @InternalKiteJsApi
    public abstract val engine: KiteJs

    /** The value this wrapper holds, for handing back to the engine. */
    public val value: JsValue = JsValue(this)

    @Throws(JsException::class)
    public abstract operator fun get(name: String): JsValue

    @Throws(JsException::class)
    public abstract operator fun get(index: Int): JsValue

    @Throws(JsException::class)
    public abstract operator fun set(name: String, value: Any?)

    @Throws(JsException::class)
    public abstract operator fun set(index: Int, value: Any?)

    /** Whether the object has [name], its own or inherited, as the `in` operator answers. */
    @Throws(JsException::class)
    public abstract fun has(name: String): Boolean

    /** Deletes [name] from the object, as the `delete` operator does. False means that the property stayed. */
    @Throws(JsException::class)
    public abstract fun delete(name: String): Boolean

    // The same with a symbol as the key. KiteJs.symbols has the well-known ones.

    @Throws(JsException::class)
    public abstract operator fun get(key: JsSymbol): JsValue

    @Throws(JsException::class)
    public abstract operator fun set(key: JsSymbol, value: Any?)

    /** Whether the object has [key], its own or inherited, as the `in` operator answers. */
    @Throws(JsException::class)
    public abstract fun has(key: JsSymbol): Boolean

    /** Deletes [key] from the object, as the `delete` operator does. False means that the property stayed. */
    @Throws(JsException::class)
    public abstract fun delete(key: JsSymbol): Boolean

    /** Calls a method on this object, the way `obj[key](...)` does in a script. */
    @Throws(JsException::class)
    public abstract fun call(key: JsSymbol, vararg args: Any?): JsValue

    /** The object's own enumerable string keys, in the order `Object.keys` gives them. */
    public abstract val keys: List<String>

    /** Calls a method on this object, the way `obj.name(...)` does in a script. */
    @Throws(JsException::class)
    public abstract fun call(name: String, vararg args: Any?): JsValue

    /**
     * A copy of the bytes this object views when it is an `ArrayBuffer`, a typed array or a
     * `DataView`, read without running any script, or null for any other object. A detached
     * buffer, or a view past the end of its buffer, gives no bytes.
     */
    public open fun toByteArrayOrNull(): ByteArray? = null

    /**
     * The object's own enumerable properties as a plain Kotlin map, all the way down. Cycles come
     * back as the [JsObject] that closed them. What a `Map` holds is no property, so read one with
     * [JsValue.toKotlin].
     */
    @Suppress("UNCHECKED_CAST")
    @Throws(JsException::class)
    public fun toMap(): Map<String, Any?> = Converters.toKotlinMap(this) as Map<String, Any?>

    /**
     * What `String(obj)` gives, without ever throwing. Where the engine cannot be used, or the
     * object's own conversion fails, it prints its class instead, without running any script.
     */
    override fun toString(): String {
        if (!isUsableHere()) return inertText()
        return try {
            toPrimitive(PrimitiveHint.STRING).asString()
        } catch (e: JsException) {
            inertText()
        }
    }

    /** Two handles are equal when they hold the same object. */
    abstract override fun equals(other: Any?): Boolean

    abstract override fun hashCode(): Int

    // ---- What the engine provides ---------------------------------------------------------------

    /** ToPrimitive with [hint], which can run the object's script. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun toPrimitive(hint: PrimitiveHint): JsValue

    /** True when the engine is open and this is its thread, so the object can be touched here. */
    @InternalKiteJsApi
    public abstract fun isUsableHere(): Boolean

    /** What the object prints as where it cannot be touched: `[object Class]`, running nothing. */
    @InternalKiteJsApi
    public abstract fun inertText(): String

    /** What the object keeps outside its properties, read without running any script. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public open fun content(): ObjectContent = ObjectContent.none

    /** Defines a data property, as `Object.defineProperty` would. [key] is a String or a [JsSymbol]. */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun defineValue(key: Any, value: Any?, flags: PropertyFlags)

    /**
     * Defines an accessor property whose halves call back into the host. Either can be null.
     * [key] is a String or a [JsSymbol].
     */
    @InternalKiteJsApi
    @Throws(JsException::class)
    public abstract fun defineAccessor(
        key: Any,
        read: (() -> Any?)?,
        write: ((JsValue) -> Unit)?,
        flags: PropertyFlags,
    )
}

/** What an object of a built-in class keeps outside its properties. */
@InternalKiteJsApi
public class ObjectContent(public val kind: Kind, public val parts: List<JsValue> = emptyList()) {

    public enum class Kind {
        /** Nothing: what there is to read is in the properties. */
        NONE,

        /** A `Date`. The one part is its time value, a number. */
        DATE,

        /** A `Map`. The parts are its keys and values in turn. */
        MAP,

        /** A `Set`. The parts are its elements. */
        SET,

        /** The object of a primitive, such as `new Number(5)`. The one part is the primitive. */
        PRIMITIVE,

        /** State that has no Kotlin form, as in an error, a regular expression or a promise. */
        OPAQUE,
    }

    public companion object {
        public val none: ObjectContent = ObjectContent(Kind.NONE)
        public val opaque: ObjectContent = ObjectContent(Kind.OPAQUE)
    }
}

/** A JavaScript array seen from Kotlin. */
public abstract class JsArray @InternalKiteJsApi constructor() : JsObject() {

    /** The array's exact `length`, including lengths too large for a Kotlin collection. */
    public val length: Long get() = this["length"].asLong()

    /** The array's length as an Int, or [JsEngineError] when it exceeds [Int.MAX_VALUE]. */
    public open val size: Int
        get() {
            val count = length
            if (count > Int.MAX_VALUE) throw JsEngineError(
                "an array of $count elements exceeds the Kotlin collection size limit; use length and individual indices",
            )
            return count.toInt()
        }

    /** Appends at [length], or refuses an array already at JavaScript's maximum length. */
    @Throws(JsException::class)
    public fun add(value: Any?) {
        val next = length
        if (next >= 4294967295L) throw JsEngineError("an array at the maximum JavaScript length cannot grow")
        this[next.toString()] = value
    }

    /** A plain Kotlin list, all the way down. */
    @Suppress("UNCHECKED_CAST")
    @Throws(JsException::class)
    public fun toList(): List<Any?> = Converters.toKotlin(value) as List<Any?>

    /** Every element as a [JsValue], or [JsEngineError] if [length] exceeds [Int.MAX_VALUE]. */
    @Throws(JsException::class)
    public open fun values(): List<JsValue> = engine.asOneCall {
        // A script can claim any length, so the list grows with what is read.
        val out = ArrayList<JsValue>()
        for (i in 0 until size) out.add(this[i])
        out
    }
}

/** A JavaScript function seen from Kotlin. */
public abstract class JsFunction @InternalKiteJsApi constructor() : JsObject() {

    /** The declared argument count, which is what `f.length` answers. */
    public open val arity: Int get() = this["length"].asInt()

    /** Calls the function as `f(...)` in a script would, with no particular `this`. */
    @Throws(JsException::class)
    public operator fun invoke(vararg args: Any?): JsValue = callOn(null, *args)

    /** Calls the function with an explicit `this`. */
    @Throws(JsException::class)
    public abstract fun callOn(thisArg: Any?, vararg args: Any?): JsValue

    /** Calls it with `new`. */
    @Throws(JsException::class)
    public abstract fun construct(vararg args: Any?): JsObject

    /** A new function with `this` and the leading arguments fixed, as `Function.prototype.bind` does. */
    @Throws(JsException::class)
    public abstract fun bind(thisArg: Any?, vararg args: Any?): JsFunction
}

/**
 * A JavaScript symbol. It is a primitive, but its identity belongs to the engine that made it, so
 * it cannot be handed to another engine.
 */
public abstract class JsSymbol @InternalKiteJsApi constructor() {

    /** What `Symbol('d')` was given, or null when it was given nothing. */
    public abstract val description: String?

    /** The engine this symbol belongs to. */
    @InternalKiteJsApi
    public abstract val engine: KiteJs

    override fun toString(): String = "Symbol(${description ?: ""})"

    abstract override fun equals(other: Any?): Boolean

    abstract override fun hashCode(): Int
}

/**
 * A parsed script, ready to run more than once.
 *
 * On QuickJS the compiled script lives in the engine's own memory, which counts against
 * `memoryLimit`. Without [close], that memory comes back only after the host's garbage collector
 * has taken this object, which can be long after a native budget runs out. So close a script when
 * you are done with it, or use `use { }`, above all when you compile or load scripts in a loop.
 */
public abstract class JsScript @InternalKiteJsApi constructor() : AutoCloseable {

    /** Runs it in the engine's global scope. The answer is its last expression's value. */
    @Throws(JsException::class)
    public abstract fun run(): JsValue

    /** Runs it as [KiteJs.evaluatePausing] runs source: pausing about every [slice] where the engine can. */
    @Throws(JsException::class, CancellationException::class)
    public open suspend fun runPausing(slice: Duration = 16.milliseconds): JsValue = run()

    /**
     * The compiled form, which [KiteJs.loadBytecode] reads back in another engine of the same
     * kind without parsing the source again. Null on an engine that has no bytecode, such as Rhino.
     * Bytecode fits only the build of the engine that wrote it, so keep it for this process, or
     * key a saved copy on [KiteJs.version].
     */
    @Throws(JsException::class)
    public open fun bytecode(): ByteArray? = null

    /**
     * Releases the compiled script now. A script that is closed throws a [JsEngineError] when it
     * runs or writes its bytecode. Closing it again, or after its engine is closed, does nothing.
     * Only the engine's thread can close it, as for every other call into the engine.
     */
    abstract override fun close()
}
