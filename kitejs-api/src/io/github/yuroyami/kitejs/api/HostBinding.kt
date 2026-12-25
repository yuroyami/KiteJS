/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

@file:JvmName("HostBinding")
@file:OptIn(ExperimentalObjCRefinement::class)

package io.github.yuroyami.kitejs.api

import kotlin.jvm.JvmName
import kotlin.jvm.JvmOverloads
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import kotlin.reflect.KType
import kotlin.reflect.typeOf

/** How a property behaves. The defaults match what `obj.x = 1` gives you in a script. */
public class PropertyFlags @JvmOverloads constructor(public val writable: Boolean = true, public val enumerable: Boolean = true, public val configurable: Boolean = true)

// ---- Values ---------------------------------------------------------------------------------

/** Puts a value on the object. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.property(name: String, value: Any?, flags: PropertyFlags = PropertyFlags()) {
    defineValue(name, value, flags)
}

/** Puts a value that a script can read but not change. */
@Throws(JsException::class)
public fun JsObject.constant(name: String, value: Any?) {
    property(name, value, PropertyFlags(writable = false, configurable = false))
}

// ---- Accessors ------------------------------------------------------------------------------

/** A property computed on every read. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.getter(name: String, flags: PropertyFlags = PropertyFlags(), read: () -> Any?) {
    defineAccessor(name, read, null, flags)
}

/** A property that only accepts writes. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.setter(name: String, flags: PropertyFlags = PropertyFlags(), write: (JsValue) -> Unit) {
    defineAccessor(name, null, write, flags)
}

/** A property with both halves. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.accessor(
    name: String,
    flags: PropertyFlags = PropertyFlags(),
    read: () -> Any?,
    write: (JsValue) -> Unit,
) {
    defineAccessor(name, read, write, flags)
}

// ---- Symbols as keys --------------------------------------------------------------------------

/** Puts a value on the object under a symbol. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.property(key: JsSymbol, value: Any?, flags: PropertyFlags = PropertyFlags()) {
    defineValue(key, value, flags)
}

/** A property computed on every read, under a symbol. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.getter(key: JsSymbol, flags: PropertyFlags = PropertyFlags(), read: () -> Any?) {
    defineAccessor(key, read, null, flags)
}

/** A property with both halves, under a symbol. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.accessor(
    key: JsSymbol,
    flags: PropertyFlags = PropertyFlags(),
    read: () -> Any?,
    write: (JsValue) -> Unit,
) {
    defineAccessor(key, read, write, flags)
}

/** A host function under a symbol, which takes the arguments as they came. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.function(
    key: JsSymbol,
    arity: Int = 0,
    flags: PropertyFlags = PropertyFlags(enumerable = false),
    body: (List<JsValue>) -> Any?,
): JsFunction = method(key, arity, flags) { _, args -> body(args) }

/**
 * A host function under a symbol, which also wants the `this` it was called on. This one makes a
 * host object work in a `for...of` loop:
 *
 * ```
 * rows.method(js.symbols.iterator) { _, _ -> js.valueOf(rowList).asObject().call(js.symbols.iterator) }
 * ```
 */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.method(
    key: JsSymbol,
    arity: Int = 0,
    flags: PropertyFlags = PropertyFlags(enumerable = false),
    body: (self: JsValue, args: List<JsValue>) -> Any?,
): JsFunction {
    val fn = engine.newFunction(key.description?.let { "[$it]" }.orEmpty(), arity, body)
    defineValue(key, fn, flags)
    return fn
}

// ---- Functions ------------------------------------------------------------------------------

/**
 * A new error object, made as `new globalThis[constructor](message)` makes it in a script. Any
 * constructor of the global object works: `TypeError`, `RangeError`, or a `DOMException` that a
 * script defined. Throw it in the script with [JsThrow].
 */
@Throws(JsException::class)
public fun KiteJs.newError(constructor: String, message: String): JsObject =
    global[constructor].asFunction().construct(message)

/** A host function that takes the arguments as they came. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.function(
    name: String,
    arity: Int = 0,
    flags: PropertyFlags = PropertyFlags(enumerable = false),
    body: (List<JsValue>) -> Any?,
): JsFunction {
    val fn = engine.newFunction(name, arity) { _, args -> body(args) }
    defineValue(name, fn, flags)
    return fn
}

/** A host function that also wants the `this` it was called on. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.method(
    name: String,
    arity: Int = 0,
    flags: PropertyFlags = PropertyFlags(enumerable = false),
    body: (self: JsValue, args: List<JsValue>) -> Any?,
): JsFunction {
    val fn = engine.newFunction(name, arity, body)
    defineValue(name, fn, flags)
    return fn
}

/** A host constructor, callable with `new`. [build] fills in the object it is given. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.constructor(
    name: String,
    arity: Int = 0,
    flags: PropertyFlags = PropertyFlags(enumerable = false),
    build: (JsObject, List<JsValue>) -> Unit,
): JsFunction {
    val ctor = engine.newConstructor(name, arity, build)
    defineValue(name, ctor, flags)
    return ctor
}

// ---- Nesting --------------------------------------------------------------------------------

/** A nested object, built by [build]. Returns it so you can keep a handle. */
@JvmOverloads
@Throws(JsException::class)
public fun JsObject.obj(name: String, build: JsObject.() -> Unit = {}): JsObject {
    val child = engine.newObject()
    child.build()
    property(name, child)
    return child
}

// ---- Binding a Kotlin object ----------------------------------------------------------------

/** What [bind] gives you: a place to name the members a script should see. */
public class BindScope<T : Any> internal constructor(private val obj: JsObject, private val instance: T) {

    /** Exposes a read-only Kotlin property under its own name. */
    public fun property(name: String, prop: KProperty1<T, Any?>) {
        obj.getter(name) { prop.get(instance) }
    }

    /**
     * Exposes a Kotlin property a script can also write. What it writes is converted to [V] by the
     * rules of [convertTo], and a value that has no such form is a `TypeError` in the script. When
     * the rules have nothing for [V], such as a class of your own, a script can only read it.
     */
    @HiddenFromObjC
    public inline fun <reified V> property(name: String, prop: KMutableProperty1<T, V>) {
        writableProperty(name, typeOf<V>(), { prop.get(it) }) { target, value -> prop.set(target, value as V) }
    }

    @PublishedApi
    internal fun writableProperty(name: String, type: KType, read: (T) -> Any?, write: (T, Any?) -> Unit) {
        val argument = try {
            ArgumentType(type)
        } catch (e: JsEngineError) {
            return obj.getter(name) { read(instance) }
        }
        obj.accessor(name, read = { read(instance) }, write = { v -> write(instance, argument.convert(v)) })
    }

    /** Exposes a Kotlin function under [name]. */
    public fun method(name: String, arity: Int = 0, body: T.(List<JsValue>) -> Any?) {
        obj.function(name, arity) { args -> instance.body(args) }
    }
}

/**
 * Binds a Kotlin object into a fresh JavaScript object.
 *
 * ```
 * js.global.bind("clock", myClock) {
 *     property("now", Clock::now)
 *     method("tick") { advance(); Unit }
 * }
 * ```
 */
@Throws(JsException::class)
public fun <T : Any> JsObject.bind(name: String, instance: T, build: BindScope<T>.() -> Unit): JsObject {
    val child = obj(name)
    BindScope(child, instance).build()
    return child
}

// ---- Typed function shapes -------------------------------------------------------------------

/**
 * Reads a [JsValue] as [T].
 *
 * | [T] | What it takes |
 * |---|---|
 * | `Double`, `Float`, `String`, `Boolean` | Any value, by the conversions of JavaScript, as [JsValue.asDouble] and the others do |
 * | `Int`, `Long`, `Short`, `Byte` | A number that is an exact integer in the range, else a `RangeError`. `Long` takes a BigInt too |
 * | `Char` | A string of one UTF-16 code unit |
 * | [KBigInt], [JsObject], [JsArray], [JsFunction], [JsSymbol] | That kind of value and no other |
 * | [JsValue] | Any value, as it is |
 * | `List`, `Set`, `Collection`, `Iterable`, the primitive arrays | An array or a `Set`, whose elements are converted too |
 * | `Map` | A `Map` or another object, whose keys and values are converted too |
 * | `Instant` | A `Date` that holds a time |
 * | `ByteArray` | An `ArrayBuffer`, a typed array, a `DataView`, or an array of bytes |
 * | `Any` | What [JsValue.toKotlin] gives |
 *
 * A nullable [T] is null for `null` and `undefined`. A type that is not in the table throws a
 * [JsEngineError] that names it.
 */
@HiddenFromObjC
@Throws(JsException::class)
public inline fun <reified T> JsValue.convertTo(): T = convertTo(typeOf<T>()) as T

@PublishedApi
internal fun JsValue.convertTo(type: KType): Any? = ArgumentType(type).convert(this)

/**
 * A one-argument host function, with the argument and the answer converted for you: see
 * [convertTo]. A missing argument is `undefined`. When one cannot be converted, the script gets the
 * error and can catch it. A type that no value can be converted to is refused here, with a [JsEngineError].
 */
@HiddenFromObjC
@JvmName("typedFunction")
@Throws(JsException::class)
public inline fun <reified A, reified R> JsObject.function(
    name: String,
    crossinline body: (A) -> R,
): JsFunction = typedFunction(name, listOf(typeOf<A>())) { args -> body(args[0] as A) }

/** A two-argument host function. */
@HiddenFromObjC
@Throws(JsException::class)
public inline fun <reified A, reified B, reified R> JsObject.function(
    name: String,
    crossinline body: (A, B) -> R,
): JsFunction = typedFunction(name, listOf(typeOf<A>(), typeOf<B>())) { args -> body(args[0] as A, args[1] as B) }

/** A three-argument host function. */
@HiddenFromObjC
@Throws(JsException::class)
public inline fun <reified A, reified B, reified C, reified R> JsObject.function(
    name: String,
    crossinline body: (A, B, C) -> R,
): JsFunction = typedFunction(name, listOf(typeOf<A>(), typeOf<B>(), typeOf<C>())) { args ->
    body(args[0] as A, args[1] as B, args[2] as C)
}

@PublishedApi
internal fun JsObject.typedFunction(name: String, types: List<KType>, body: (List<Any?>) -> Any?): JsFunction {
    val arguments = types.map(::ArgumentType)
    return function(name, types.size) { args ->
        body(arguments.mapIndexed { i, type -> type.convert(args.getOrElse(i) { JsValue.undefined }) })
    }
}
