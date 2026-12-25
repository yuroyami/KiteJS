/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.time.Instant

/**
 * How a value becomes a Kotlin [type]: the table of [convertTo]. The type is looked up once, when
 * this is made, so a type with no conversion is refused before a script calls anything.
 */
internal class ArgumentType(private val type: KType) {

    private val read: (JsValue) -> Any? = readerOf(type)

    fun convert(value: JsValue): Any? = if (value.isNullish && type.isMarkedNullable) null else read(value)

    private fun readerOf(type: KType): (JsValue) -> Any? = when (type.classifier) {
        JsValue::class -> { v -> v }
        Any::class -> { v -> v.toKotlin() ?: throw typeError("expected a value, got ${v.typeOf}") }
        Boolean::class -> JsValue::asBoolean
        Double::class -> JsValue::asDouble
        Float::class -> { v -> v.asDouble().toFloat() }
        Int::class -> { v -> v.asExact("Int", Int.MIN_VALUE.toDouble(), Int.MAX_VALUE.toDouble()).toInt() }
        Short::class -> { v -> v.asExact("Short", Short.MIN_VALUE.toDouble(), Short.MAX_VALUE.toDouble()).toInt().toShort() }
        Byte::class -> { v -> v.asExact("Byte", Byte.MIN_VALUE.toDouble(), Byte.MAX_VALUE.toDouble()).toInt().toByte() }
        Long::class -> JsValue::asLong
        String::class, CharSequence::class -> JsValue::asString
        Char::class -> { v -> (v.raw as? String)?.singleOrNull() ?: throw typeError("expected a string of one character, got ${v.typeOf}") }
        KBigInt::class -> JsValue::asBigInt
        JsObject::class -> JsValue::asObject
        JsArray::class -> JsValue::asArray
        JsFunction::class -> JsValue::asFunction
        JsSymbol::class -> JsValue::asSymbol
        Instant::class -> { v ->
            v.asObjectOrNull()?.content()?.takeIf { it.kind == ObjectContent.Kind.DATE }?.let(Converters::dateOrNull)
                ?: throw typeError("expected a Date that holds a time, got ${v.typeOf}")
        }
        List::class, MutableList::class, Collection::class, MutableCollection::class, Iterable::class, MutableIterable::class -> elements(type)
        Set::class, MutableSet::class -> elements(type).let { list -> { v -> list(v).toMutableSet() } }
        Map::class, MutableMap::class -> entries(type)
        IntArray::class -> arrayOf<Int> { it.toIntArray() }
        LongArray::class -> arrayOf<Long> { it.toLongArray() }
        ShortArray::class -> arrayOf<Short> { it.toShortArray() }
        FloatArray::class -> arrayOf<Float> { it.toFloatArray() }
        DoubleArray::class -> arrayOf<Double> { it.toDoubleArray() }
        BooleanArray::class -> arrayOf<Boolean> { it.toBooleanArray() }
        CharArray::class -> arrayOf<Char> { it.toCharArray() }
        ByteArray::class -> arrayOf<Byte> { it.toByteArray() }.let { copy -> { v -> v.asObjectOrNull()?.toByteArrayOrNull() ?: copy(v) } }
        else -> throw JsEngineError("no JavaScript value converts to ${(type.classifier as? KClass<*>)?.simpleName ?: "this type"}; take a JsValue and convert it yourself")
    }

    /** The one type argument at [index], where a star stands for any value. */
    private fun argument(type: KType, index: Int): ArgumentType? = type.arguments[index].type?.let(::ArgumentType)

    private fun JsValue.isSet(): Boolean = raw is JsObject && raw !is JsArray && raw.content().kind == ObjectContent.Kind.SET

    /** The elements of an array or of a `Set`. */
    private fun JsValue.elements(): List<JsValue> = if (isSet()) asObject().content().parts else asArray().values()

    @Suppress("UNCHECKED_CAST")
    private fun elements(type: KType): (JsValue) -> List<Any?> {
        val element = argument(type, 0)
        // A list of anything keeps the handle that closes a cycle, which only the whole walk can tell.
        if (element == null || element.type.classifier == Any::class && element.type.isMarkedNullable) return { v -> if (v.isSet()) v.toKotlin() as List<Any?> else v.asArray().toList() }
        return { v -> v.asOneCall { v.elements().map(element::convert) } }
    }

    private fun entries(type: KType): (JsValue) -> Map<Any?, Any?> {
        val key = argument(type, 0)
        val value = argument(type, 1)
        val isPlain = value == null || value.type.classifier == Any::class && value.type.isMarkedNullable
        return { v -> v.asOneCall convert@{
            val obj = v.asObject()
            val content = obj.content()
            if (content.kind == ObjectContent.Kind.MAP) {
                val whole = if (isPlain) obj.value.toKotlin() as Map<*, *> else null
                return@convert buildMap {
                    for (i in content.parts.indices step 2) {
                        val part = content.parts[i]
                        val plainKey = part.raw as? JsObject ?: part.toKotlin()
                        put(if (key == null || key.type.classifier == Any::class && plainKey != null) plainKey else key.convert(part), if (whole != null) whole[plainKey] else value!!.convert(content.parts[i + 1]))
                    }
                }
            }
            val other = when (content.kind) {
                ObjectContent.Kind.SET -> "a Set"
                ObjectContent.Kind.DATE -> "a Date"
                ObjectContent.Kind.OPAQUE -> "another built-in object"
                else -> null
            }
            if (other != null) throw typeError("expected a Map or an object with properties, got $other")
            val names = if (isPlain) obj.toMap() else null
            val out = LinkedHashMap<Any?, Any?>()
            for (name in names?.keys ?: obj.keys) {
                val item = if (names != null) names[name] else value!!.convert(obj[name])
                out[key?.convert(JsValue.of(name)) ?: name] = item
            }
            out
        } }
    }

    private inline fun <T> JsValue.asOneCall(noinline body: () -> T): T {
        val obj = raw as? JsObject ?: return body()
        return obj.engine.asOneCall(body)
    }

    private inline fun <reified E> arrayOf(crossinline copy: (List<E>) -> Any): (JsValue) -> Any {
        val element = ArgumentType(kotlin.reflect.typeOf<E>())
        return { v -> v.asOneCall { copy(v.elements().map { element.convert(it) as E }) } }
    }
}

/** The number, when it is an integer from [min] to [max]. */
private fun JsValue.asExact(name: String, min: Double, max: Double): Double {
    val number = asDouble()
    if (number in min..max && number % 1.0 == 0.0) return number
    throw JsError(JsValue.undefined, "RangeError", "value is not an exact integer in the Kotlin $name range", emptyList(), null)
}
