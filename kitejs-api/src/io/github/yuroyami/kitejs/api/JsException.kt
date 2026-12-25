/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

/** One frame of a script's own call stack. */
public class JsStackFrame @InternalKiteJsApi constructor(
    public val functionName: String?,
    public val fileName: String?,
    public val lineNumber: Int,
    /** The column, from 1, or null where the engine does not keep it. Only QuickJS does. */
    public val columnNumber: Int?,
) {
    override fun toString(): String =
        "at ${functionName ?: "<anonymous>"} (${fileName ?: "<unknown>"}:$lineNumber${columnNumber?.let { ":$it" } ?: ""})"

    override fun equals(other: Any?): Boolean = other is JsStackFrame && functionName == other.functionName &&
        fileName == other.fileName && lineNumber == other.lineNumber && columnNumber == other.columnNumber

    override fun hashCode(): Int =
        ((functionName.hashCode() * 31 + fileName.hashCode()) * 31 + lineNumber) * 31 + columnNumber.hashCode()
}

/** Anything the API throws. Every case is one of the three below. */
public sealed class JsException(message: String, cause: Throwable?) : RuntimeException(message, cause)

/**
 * A script threw. [value] is whatever it threw, which is usually an `Error` but need not be. For a
 * value without a `name` or a `message` of its own, [name] is `Error` and the message is the value
 * as a string. [scriptStack] can be empty, as QuickJS keeps no stack for a value that is no `Error`.
 */
public class JsError @InternalKiteJsApi constructor(
    public val value: JsValue,
    public val name: String,
    message: String,
    public val scriptStack: List<JsStackFrame>,
    cause: Throwable?,
) : JsException(if (name.isEmpty()) message else "$name: $message", cause) {

    /** The message on its own, without the error's name in front. */
    public val errorMessage: String = message

    public companion object {
        /**
         * Wraps a thrown or rejected value, reading `name` and `message` off it when it has them.
         * Any value can be thrown, so reading them can fail, from a getter that throws or a
         * revoked proxy; then the name is `Error` and the message is what the value is, without
         * running more script. [value] is kept as it was either way.
         */
        public fun from(value: JsValue): JsError {
            val obj = value.asObjectOrNull()
            val name = readOrNull { obj?.get("name")?.takeIf { !it.isNullish }?.asString() } ?: "Error"
            val message = readOrNull { obj?.get("message")?.takeIf { !it.isNullish }?.asString() ?: value.asString() }
                ?: inertDescription(value)
            return JsError(value, name, message, emptyList(), null)
        }

        /** What a script failure while reading turns into: nothing, so the caller falls back. */
        private inline fun readOrNull(read: () -> String?): String? = try {
            read()
        } catch (e: JsError) {
            null
        }

        private fun inertDescription(value: JsValue): String = when (val r = value.raw) {
            is JsSymbol -> r.toString()
            is JsObject -> r.inertText()
            else -> value.typeOf
        }
    }
}

/** The source did not parse. */
public class JsSyntaxError @InternalKiteJsApi constructor(
    message: String,
    public val fileName: String?,
    public val lineNumber: Int,
    public val columnNumber: Int,
    public val lineSource: String?,
    cause: Throwable?,
) : JsException(message, cause)

/**
 * What a host function throws to throw [value] in the script, where a `try` can catch it. Build
 * an error object for it with [newError]. A `JsThrow` that no `try` catches comes out of the call
 * from the host as a [JsError]. A [JsError] that leaves a host function, as from a callback of the
 * script that threw or an argument of the wrong type, is thrown in the script the same way. Any
 * other exception from a host function keeps its meaning: no `catch` in the script sees it.
 *
 * ```
 * js.global.function("check") { args ->
 *     if (args.isEmpty()) throw JsThrow(js.newError("TypeError", "check needs a value").value)
 * }
 * ```
 */
public class JsThrow(public val value: JsValue) : RuntimeException("a host function threw a value into the script")

/** The engine itself could not go on: it is closed, misused, out of budget or out of memory. */
public class JsEngineError(message: String, cause: Throwable? = null) : JsException(message, cause) {

    /** Whether a limit or `interruptWhen` stopped a script, which a host that sets one expects. */
    @InternalKiteJsApi
    public var isStop: Boolean = false
}
