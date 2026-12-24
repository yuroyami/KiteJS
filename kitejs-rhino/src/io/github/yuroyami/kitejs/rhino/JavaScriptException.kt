/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/** A JavaScript `throw` that reached Kotlin: [value] is whatever the script threw. */
@RhinoInternals
public class JavaScriptException(
    public val value: Any?,
    sourceName: String?,
    lineNumber: Int,
) : RhinoException() {

    private var detailsText: String? = null
    private val owner = Context.getCurrentContext()

    init {
        recordErrorOrigin(sourceName, lineNumber, null, 0)
        if (value is NativeError) {
            // Upstream also chains a wrapped Java exception as the cause; that is LiveConnect
            // territory and is not ported.
            if (value.isExtensible && Context.getContext().hasFeature(Context.FEATURE_LOCATION_INFORMATION_IN_ERROR)) {
                if (!value.has("fileName", value)) {
                    value.defineProperty("fileName", sourceName, ScriptableObject.DONTENUM)
                }
                if (!value.has("lineNumber", value)) {
                    value.defineProperty("lineNumber", lineNumber, ScriptableObject.DONTENUM)
                }
                value.setStackProvider(this)
            }
        }
    }

    /**
     * What was thrown, as a string. Building it can run script, such as the value's `toString`, so a
     * throw that a script catches never does. Away from the engine only a plain text is safe.
     */
    override fun details(): String {
        detailsText?.let { return it }
        if (owner == null || Context.getCurrentContext() !== owner) return inertDetails()
        return buildDetails().also { detailsText = it }
    }

    /** Sets [details] for a reader that has worked it out, so that the value is asked once. */
    internal fun settleDetails(text: String) {
        detailsText = text
    }

    private fun inertDetails(): String = when (value) {
        null -> "null"
        is Scriptable -> try {
            "[object ${value.className}]"
        } catch (e: RhinoException) {
            "[object Object]"
        }
        else -> value.toString()
    }

    private fun buildDetails(): String {
        if (value == null) return "null"
        if (value is NativeError) return value.toString()
        return try {
            ScriptRuntime.toString(value)
        } catch (e: RuntimeException) {
            // ScriptRuntime.toString can itself throw.
            if (value is Scriptable) ScriptRuntime.defaultObjectToString(value) else value.toString()
        }
    }
}
