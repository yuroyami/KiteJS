/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

@file:JvmName("JsIteration")

package io.github.yuroyami.kitejs.api

import kotlin.jvm.JvmName

/**
 * Goes through what a JavaScript iterable gives, one value at a time, as `for...of` does.
 *
 * A loop that ends early has to say so, as a script's `break` does, so that a generator can run its
 * `finally`. Kotlin has no such signal, so use `use { }` for a loop that may:
 *
 * ```
 * rows.iterator().use { for (row in it) if (found(row)) break }
 * ```
 *
 * Each step is a call from the host, so it runs the queued Promise reactions before it returns.
 */
public class JsIterator internal constructor(private val source: JsObject) : Iterator<JsValue>, AutoCloseable {

    private val step: JsFunction = source["next"].asFunction()
    private var ahead: JsValue? = null
    private var done = false

    /**
     * The next value, or null at the end. Swift should call this one: [hasNext] and [next] cannot be
     * marked `throws`, so an error of the script in them ends a Swift app.
     */
    @Throws(JsException::class)
    public fun nextOrNull(): JsValue? = if (hasNext()) next() else null

    /** Asks the script for the next value, once, and answers whether there is one. */
    override fun hasNext(): Boolean {
        if (done) return false
        if (ahead != null) return true
        // An iterator that throws is over, as for a loop in a script.
        done = true
        val result = step.callOn(source).asObject()
        if (result["done"].asBoolean()) return false
        ahead = result["value"]
        done = false
        return true
    }

    override fun next(): JsValue {
        if (!hasNext()) throw NoSuchElementException("the iterator has no more values")
        return ahead!!.also { ahead = null }
    }

    /** Ends the iteration: calls the iterator's `return`, unless it has already finished. Closing again does nothing. */
    override fun close() {
        if (done) return
        done = true
        ahead = null
        val method = source["return"]
        if (!method.isNullish) method.asFunction().callOn(source).asObject()
    }
}

/**
 * The values of an iterable, such as an array, a `Map`, a `Set` or a generator, by its
 * `Symbol.iterator`. It makes `for (value in jsObject)` work. A `TypeError` says that the object is not iterable.
 */
@Throws(JsException::class)
public operator fun JsObject.iterator(): JsIterator {
    val method = this[engine.symbols.iterator].asFunctionOrNull() ?: throw typeError("the object is not iterable")
    return JsIterator(method.callOn(this).asObject())
}

/**
 * The values of an iterable as a sequence, which reads them as it goes. For a string they are its
 * code points, as in a script. A sequence does not learn that its reader stopped early, so a
 * generator's `finally` does not run then; [JsObject.iterator] can be closed.
 *
 * Each pass asks for a new iterator, which a generator answers with the same one.
 */
@Throws(JsException::class)
public fun JsValue.asSequence(): Sequence<JsValue> = when (val r = raw) {
    is String -> codePoints(r)
    is JsObject -> Sequence { r.iterator() }
    else -> throw typeError("$typeOf is not iterable")
}

private fun codePoints(text: String): Sequence<JsValue> = sequence {
    var i = 0
    while (i < text.length) {
        val isPair = text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
        val end = i + if (isPair) 2 else 1
        yield(JsValue(text.substring(i, end)))
        i = end
    }
}
