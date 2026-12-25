/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Instant

/**
 * The fixed table between Kotlin values and JavaScript values. Nothing here uses reflection, so it
 * works the same on every target and for every engine.
 *
 * Kotlin to JavaScript: `null` and `Unit` become `undefined`, `Boolean` stays, every number widens
 * to a JavaScript number, a `Long` outside the range a JavaScript number holds exactly becomes a
 * BigInt, a `Char` or any `CharSequence` becomes a string, a `ByteArray` becomes a `Uint8Array`
 * over a copy of its bytes, an `Instant` a `Date`, cut to milliseconds, and `List`, `Array`, the other primitive arrays and `Set` become arrays
 * and `Map` a plain object, all the way down. A number as a key of a `Map` is written as JavaScript
 * writes it, so `1.0` is the key `1`, and two keys that become the same text are refused. Cycles and repeated collection references keep
 * their identity within one conversion; another conversion makes a separate copy. A [JsValue]
 * or a handle passes straight through. Anything else goes to the rules of the engine
 * ([KiteJsConfig.convert]), then to those that [register] added for every engine, and is refused
 * when none of them takes it.
 *
 * JavaScript to Kotlin, as [JsValue.toKotlin] does it: undefined and null become `null`, numbers
 * `Double`, strings `String`, booleans `Boolean`, BigInts [KBigInt], arrays `List`, an
 * `ArrayBuffer`, a typed array or a `DataView` a `ByteArray` of the bytes it views, a `Date` an
 * `Instant`, a `Map` a `Map`, a `Set` a `List`, the object of a primitive that primitive, and other
 * objects `Map`, all the way down. A function stays a [JsFunction] and a symbol a [JsSymbol]. An
 * object that keeps its state outside its properties and has no Kotlin twin, such as an error, a
 * regular expression or a promise, stays the [JsObject] it is. The whole conversion is one call for
 * the limits of the engine. An object that comes twice gives the same Kotlin value, and one that
 * nests deeper than 1,000 levels throws [JsEngineError].
 */
@OptIn(ExperimentalAtomicApi::class)
public object Converters {

    /** The largest integer a JavaScript number holds exactly. */
    private const val MAX_SAFE = 9007199254740991L

    /** The last millisecond a `Date` can hold, and with a minus the first. */
    private const val MAX_DATE = 8_640_000_000_000_000L

    /** Extra rules an embedder registers, tried in order after the built-in table. */
    private val custom = AtomicReference<List<Rule>>(emptyList())

    /**
     * Teaches the table one more Kotlin type. [convert] answers anything the table already
     * understands, a `Map` for instance, or null to let the next rule try. The first rule that
     * answers wins. Rules apply to every engine. A chain that cycles or takes more than 256
     * transformations before reaching the built-in table throws [JsEngineError].
     *
     * A library that shares a process with others gives its rules to its own engine instead, with
     * [KiteJsConfig.convert]. Close what this answers to take the rule back.
     */
    public fun register(convert: (Any) -> Any?): AutoCloseable {
        val rule = Rule(convert)
        change { it + rule }
        return AutoCloseable { change { rules -> rules.filter { it !== rule } } }
    }

    private inline fun change(edit: (List<Rule>) -> List<Rule>) {
        while (true) {
            val now = custom.load()
            if (custom.compareAndSet(now, edit(now))) return
        }
    }

    /** One registration, so the same function registered twice is two rules. */
    private class Rule(val convert: (Any) -> Any?)

    /** Forgets every rule [register] added. */
    public fun clearRegistrations() {
        custom.store(emptyList())
    }

    /**
     * [value] with every scalar in its canonical form, the form a [JsValue] holds. A collection
     * comes back as it was, for [toEngine] to walk, and so does an [Instant], which the engine
     * makes a `Date` of. A value no rule takes is refused.
     */
    @InternalKiteJsApi
    public fun canonical(value: Any?, rules: List<(Any) -> Any?> = emptyList()): Any? {
        var current = value
        var conversions = 0
        var seen: MutableSet<IdentityKey>? = null
        while (true) {
            when (val v = current) {
                null -> return JsUndefined
                is Unit -> return JsUndefined
                is JsValue -> return v.raw
                is JsObject, is JsSymbol, is JsUndefined -> return v
                is Boolean, is String, is KBigInt, is Double -> return v
                is Float -> return v.toDouble()
                is Int -> return v.toDouble()
                is Short -> return v.toDouble()
                is Byte -> return v.toDouble()
                is Long -> return if (v in -MAX_SAFE..MAX_SAFE) v.toDouble() else KBigInt.fromLong(v)
                is Char -> return v.toString()
                is CharSequence -> return v.toString()
                is List<*>, is Array<*>, is Set<*>, is Map<*, *>, is ByteArray, is ShortArray, is CharArray,
                is IntArray, is LongArray, is FloatArray, is DoubleArray, is BooleanArray -> return v
                // A rule for it comes first: there were such rules before the table had it.
                is Instant -> current = firstCustom(v, rules) ?: return checkedDate(v)
                else -> {
                    val visited = seen ?: HashSet<IdentityKey>().also { seen = it }
                    if (conversions++ >= 256 || !visited.add(IdentityKey(v))) {
                        throw JsEngineError("a custom conversion is cyclic or exceeds 256 conversion steps")
                    }
                    current = firstCustom(v, rules) ?: refuse(v)
                }
            }
        }
    }

    private fun checkedDate(value: Instant): Instant {
        if (value.toEpochMilliseconds() !in -MAX_DATE..MAX_DATE) throw JsEngineError("$value is outside the range of a JavaScript Date")
        return value
    }

    /** Whether [canonical] left [value] as a collection for [toEngine] to walk. */
    @InternalKiteJsApi
    public fun isCollection(value: Any?): Boolean = when (value) {
        is List<*>, is Array<*>, is Set<*>, is Map<*, *>, is ByteArray, is ShortArray, is CharArray,
        is IntArray, is LongArray, is FloatArray, is DoubleArray, is BooleanArray -> true
        else -> false
    }

    /**
     * Builds [value] in an engine: [scalar] takes a canonical scalar or a handle and answers the
     * engine's own value, [array] builds an array from elements already built, [obj] a plain
     * object from keys and values already built, and [bytes] a `Uint8Array` over a copy of bytes.
     * These callbacks cannot build cycles; cyclic input or a depth of 128 throws [JsEngineError].
     * Engines use [toEngineGraph] to preserve graphs without a traversal depth limit.
     */
    @InternalKiteJsApi
    public fun <V> toEngine(
        value: Any?,
        scalar: (Any?) -> V,
        array: (List<V>) -> V,
        obj: (List<Pair<String, V>>) -> V,
        bytes: (ByteArray) -> V,
    ): V {
        val visiting = HashSet<IdentityKey>()
        fun build(v: Any?, depth: Int): V {
            if (depth >= 128) throw JsEngineError("collection conversion exceeds 128 levels; use toEngineGraph")
            val c = canonical(v)
            val key = if (isCollection(c)) IdentityKey(c!!) else null
            if (key != null && !visiting.add(key)) throw JsEngineError("cyclic collection conversion requires toEngineGraph")
            try {
                return when (c) {
                    is List<*> -> array(c.map { build(it, depth + 1) })
                    is Array<*> -> array(c.map { build(it, depth + 1) })
                    is Set<*> -> array(c.map { build(it, depth + 1) })
                    is ByteArray -> bytes(c)
                    is ShortArray -> array(c.map { scalar(it.toDouble()) })
                    is CharArray -> array(c.map { scalar(it.toString()) })
                    is IntArray -> array(c.map { scalar(it.toDouble()) })
                    is LongArray -> array(c.map { build(it, depth + 1) })
                    is FloatArray -> array(c.map { scalar(it.toDouble()) })
                    is DoubleArray -> array(c.map { scalar(it) })
                    is BooleanArray -> array(c.map { scalar(it) })
                    is Map<*, *> -> obj(c.entries.zip(keysOf(c)) { entry, key -> key to build(entry.value, depth + 1) })
                    else -> scalar(c)
                }
            } finally {
                if (key != null) visiting.remove(key)
            }
        }
        return build(value, 0)
    }

    /**
     * Builds a graph without recursive host calls. [array] and [obj] allocate empty destinations;
     * [append] and [put] fill them without consuming the child values. Collections and custom
     * objects converted to collections retain their identity within this call. The caller owns
     * the engine values the callbacks allocate and must clean up temporaries, including on error.
     */
    @InternalKiteJsApi
    public fun <V> toEngineGraph(
        value: Any?,
        scalar: (Any?) -> V,
        array: () -> V,
        obj: () -> V,
        append: (V, V) -> Unit,
        put: (V, String, V) -> Unit,
        bytes: (ByteArray) -> V,
        rules: List<(Any) -> Any?> = emptyList(),
    ): V {
        val initial = canonical(value, rules)
        if (!isCollection(initial)) return scalar(initial)
        val seen = HashMap<IdentityKey, Built<V>>()
        val pending = ArrayDeque<Pending<V>>()
        fun build(v: Any?): V {
            // Scalars can be JavaScript primitives on the web, where a WeakMap has object keys.
            val source = when (v) {
                null -> null
                is Unit, is JsUndefined, is JsValue, is JsObject, is JsSymbol, is Boolean,
                is Double, is Float, is Int, is Short, is Byte, is Long,
                is Char, is CharSequence, is KBigInt, is Instant -> null
                else -> v
            }
            if (source != null) seen[IdentityKey(source)]?.let { return it.value }
            val c = if (v === value) initial else canonical(v, rules)
            if (!isCollection(c)) return scalar(c)
            seen[IdentityKey(c!!)]?.let { found ->
                if (source != null) seen[IdentityKey(source)] = found
                return found.value
            }
            val target = when (c) {
                is ByteArray -> bytes(c)
                is Map<*, *> -> obj().also { pending.addLast(Pending(it, c.values.iterator(), keysOf(c).iterator())) }
                else -> array().also { pending.addLast(Pending(it, elements(c))) }
            }
            val built = Built(target)
            seen[IdentityKey(c)] = built
            if (source != null) seen[IdentityKey(source)] = built
            return target
        }
        val root = build(value)
        while (pending.isNotEmpty()) {
            val work = pending.last()
            if (!work.elements.hasNext()) {
                pending.removeLast()
            } else if (work.keys != null) {
                put(work.value, work.keys.next(), build(work.elements.next()))
            } else {
                append(work.value, build(work.elements.next()))
            }
        }
        return root
    }

    private class Built<V>(val value: V)
    private class Pending<V>(val value: V, val elements: Iterator<*>, val keys: Iterator<String>? = null)

    /** The keys of [map] as property names, in its order. */
    private fun keysOf(map: Map<*, *>): List<String> {
        val names = map.keys.map(::keyOf)
        if (map.keys.any { it !is String } && names.toHashSet().size != names.size) {
            val twice = names.groupingBy { it }.eachCount().entries.first { it.value > 1 }.key
            throw JsEngineError("two keys of a map become the same property name \"$twice\"")
        }
        return names
    }

    private fun keyOf(key: Any?): String = when (key) {
        is String -> key
        is Double -> JsNumbers.numberToString(key)
        is Float -> JsNumbers.numberToString(key.toDouble())
        is JsValue -> keyOf(key.raw)
        is JsSymbol -> throw JsEngineError("a symbol cannot be the key of a map that becomes an object")
        else -> key.toString()
    }

    private fun elements(value: Any): Iterator<*> = when (value) {
        is List<*> -> value.iterator()
        is Array<*> -> value.iterator()
        is Set<*> -> value.iterator()
        is ShortArray -> value.iterator()
        is CharArray -> value.iterator()
        is IntArray -> value.iterator()
        is LongArray -> value.iterator()
        is FloatArray -> value.iterator()
        is DoubleArray -> value.iterator()
        is BooleanArray -> value.iterator()
        else -> error("not an array collection")
    }

    private fun firstCustom(value: Any, rules: List<(Any) -> Any?>): Any? {
        for (rule in rules) rule(value)?.let { return it }
        for (rule in custom.load()) rule.convert(value)?.let { return it }
        return null
    }

    private fun refuse(value: Any): Nothing = throw JsEngineError(
        "a ${value::class.simpleName} has no JavaScript form; teach it one with convert { } in the engine's configuration, or Converters.register",
    )

    /** How deep a value from a script can nest. What the walk builds nests as well, and its `toString` recurses. */
    private const val MAX_DEPTH = 1000

    /** JavaScript to Kotlin, all the way down. */
    internal fun toKotlin(value: JsValue): Any? {
        val obj = value.raw as? JsObject ?: return scalarToKotlin(value)
        return if (obj is JsFunction) obj else obj.engine.asOneCall { Walk().convert(value, asProperties = false) }
    }

    /** [obj] as a map of its own keys, even when it views bytes. */
    internal fun toKotlinMap(obj: JsObject): Any? = obj.engine.asOneCall { Walk().convert(obj.value, asProperties = true) }

    private fun scalarToKotlin(value: JsValue): Any? = if (value.raw === JsUndefined) null else value.raw

    /** The time of a `Date`, or null for an invalid one. */
    internal fun dateOrNull(content: ObjectContent): Instant? =
        content.parts[0].asDouble().takeIf { !it.isNaN() }?.let { Instant.fromEpochMilliseconds(it.toLong()) }

    /**
     * One conversion to Kotlin. The open collections are in a list and not on the host's stack. An
     * object met again gives the Kotlin value it gave before, or its handle while it is still open,
     * which is a cycle.
     */
    private class Walk {
        private val done = HashMap<JsObject, Any?>()
        private val open = HashSet<JsObject>()
        private val levels = ArrayDeque<Level>()

        fun convert(value: JsValue, asProperties: Boolean): Any? {
            val whole = start(value, asProperties)
            if (whole !== PENDING) return whole
            while (true) {
                val level = levels.last()
                if (level.hasNext()) {
                    val part = start(level.next(), asProperties = false)
                    if (part !== PENDING) level.accept(part)
                } else {
                    levels.removeLast()
                    open.remove(level.obj)
                    done[level.obj] = level.result
                    if (levels.isEmpty()) return level.result
                    levels.last().accept(level.result)
                }
            }
        }

        /** [value] in Kotlin, or [PENDING] once its parts are on [levels]. */
        private fun start(value: JsValue, asProperties: Boolean): Any? {
            val obj = value.raw as? JsObject ?: return scalarToKotlin(value)
            if (obj is JsFunction || obj in open) return obj
            if (obj in done) return done[obj]
            if (asProperties) return enter(PropertyLevel(obj))
            if (obj is JsArray) return enter(ListLevel(obj, obj.values()))
            obj.toByteArrayOrNull()?.let { return it.also { bytes -> done[obj] = bytes } }
            val content = obj.content()
            return when (content.kind) {
                ObjectContent.Kind.NONE -> enter(PropertyLevel(obj))
                ObjectContent.Kind.DATE -> dateOrNull(content)
                ObjectContent.Kind.PRIMITIVE -> scalarToKotlin(content.parts[0])
                ObjectContent.Kind.OPAQUE -> obj
                ObjectContent.Kind.SET -> enter(ListLevel(obj, content.parts))
                ObjectContent.Kind.MAP -> enter(MapLevel(obj, content.parts))
            }
        }

        private fun enter(level: Level): Any {
            if (levels.size >= MAX_DEPTH) throw JsEngineError("a value that nests deeper than $MAX_DEPTH levels has no Kotlin form")
            open.add(level.obj)
            levels.addLast(level)
            return PENDING
        }
    }

    private val PENDING = Any()

    /** A collection whose parts are being converted. */
    private abstract class Level(val obj: JsObject) {
        abstract val result: Any
        abstract fun hasNext(): Boolean
        abstract fun next(): JsValue
        abstract fun accept(part: Any?)
    }

    private class ListLevel(obj: JsObject, parts: List<JsValue>) : Level(obj) {
        private val rest = parts.iterator()
        override val result = ArrayList<Any?>()
        override fun hasNext(): Boolean = rest.hasNext()
        override fun next(): JsValue = rest.next()
        override fun accept(part: Any?) {
            result.add(part)
        }
    }

    private class PropertyLevel(obj: JsObject) : Level(obj) {
        private val rest = obj.keys.iterator()
        private var key = ""
        override val result = LinkedHashMap<String, Any?>()
        override fun hasNext(): Boolean = rest.hasNext()
        override fun next(): JsValue {
            key = rest.next()
            return obj[key]
        }
        override fun accept(part: Any?) {
            result[key] = part
        }
    }

    private class MapLevel(obj: JsObject, parts: List<JsValue>) : Level(obj) {
        private val rest = parts.iterator()
        private var key: Any? = null
        override val result = LinkedHashMap<Any?, Any?>()
        override fun hasNext(): Boolean = rest.hasNext()
        override fun next(): JsValue {
            // An object keeps its handle as a key, since two objects that look alike are two keys.
            key = scalarToKotlin(rest.next())
            return rest.next()
        }
        override fun accept(part: Any?) {
            result[key] = part
        }
    }
}
