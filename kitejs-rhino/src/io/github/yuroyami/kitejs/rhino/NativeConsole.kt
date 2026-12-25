/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.api.KBigInt
import io.github.yuroyami.kitejs.rhino.regexp.NativeRegExp
import kotlin.time.TimeSource

/**
 * The `console` object: `log`, `warn`, `error` and friends, plus the counters and timers. Where
 * the output goes is the embedder's choice, through a [ConsolePrinter].
 */
@RhinoInternals
public class NativeConsole private constructor(private val printer: ConsolePrinter) : ScriptableObject() {

    private val timers = HashMap<String, TimeSource.Monotonic.ValueTimeMark>()
    private val counters = HashMap<String, Int>()

    /** What `console.group` put in front of each line. */
    private var indent = ""

    /** How loud a message is. */
    public enum class Level { TRACE, DEBUG, INFO, WARN, ERROR }

    /** Where console output goes. [stack] is filled in only for `console.trace`. */
    public fun interface ConsolePrinter {
        public fun print(cx: Context, scope: Scriptable, level: Level, args: Array<Any?>, stack: Array<ScriptStackElement>?)
    }

    override val className: String get() = CLASS_NAME

    private fun print(cx: Context, scope: Scriptable, level: Level, message: String) {
        printArgs(cx, scope, level, arrayOf(message))
    }

    private fun printArgs(cx: Context, scope: Scriptable, level: Level, args: Array<Any?>, stack: Array<ScriptStackElement>? = null) {
        if (indent.isEmpty()) return printer.print(cx, scope, level, args, stack)
        // The printer formats what it gets, so the finished text goes as one argument of `%s`.
        val text = indent + format(cx, scope, args).replace("\n", "\n$indent")
        printer.print(cx, scope, level, arrayOf("%s", text), stack)
    }

    private fun jsGroup(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        if (args.isNotEmpty()) printArgs(cx, scope, Level.INFO, args)
        // A script that never ends its groups does not make each line longer for ever.
        if (indent.length < MAX_INDENT) indent += INDENT else unindented++
        return Undefined.instance
    }

    private fun jsGroupEnd(): Any {
        if (unindented > 0) unindented-- else indent = indent.dropLast(INDENT.length)
        return Undefined.instance
    }

    /** How many open groups are past the deepest indent. */
    private var unindented = 0

    private fun jsFirst(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        printArgs(cx, scope, Level.INFO, arrayOf("%s", if (args.isEmpty()) "undefined" else formatOne(cx, scope, args[0])))
        return Undefined.instance
    }

    private fun jsTrace(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        printArgs(cx, scope, Level.TRACE, args, EvaluatorException("[object Object]").scriptStack)
        return Undefined.instance
    }

    private fun jsAssert(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        if (args.isNotEmpty() && ScriptRuntime.toBoolean(args[0])) return Undefined.instance
        if (args.size < 2) {
            printArgs(cx, scope, Level.ERROR, arrayOf("Assertion failed: console.assert"))
            return Undefined.instance
        }
        val first = args[1]
        val rest: Array<Any?> =
            if (first is CharSequence) {
                Array(args.size - 1) { if (it == 0) "Assertion failed: $first" else args[it + 1] }
            } else {
                Array(args.size) { if (it == 0) "Assertion failed:" else args[it] }
            }
        printArgs(cx, scope, Level.ERROR, rest)
        return Undefined.instance
    }

    private fun labelOf(args: Array<Any?>): String =
        if (args.isNotEmpty()) ScriptRuntime.toString(args[0]) else DEFAULT_LABEL

    private fun jsCount(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val label = labelOf(args)
        val count = (counters[label] ?: 0) + 1
        counters[label] = count
        print(cx, scope, Level.INFO, "$label: $count")
        return Undefined.instance
    }

    private fun jsCountReset(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val label = labelOf(args)
        if (counters.remove(label) == null) {
            print(cx, scope, Level.WARN, "Count for '$label' does not exist.")
        }
        return Undefined.instance
    }

    private fun jsTime(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val label = labelOf(args)
        if (timers.containsKey(label)) {
            print(cx, scope, Level.WARN, "Timer '$label' already exists.")
            return Undefined.instance
        }
        timers[label] = TimeSource.Monotonic.markNow()
        return Undefined.instance
    }

    private fun jsTimeEnd(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val label = labelOf(args)
        val start = timers.remove(label)
        if (start == null) {
            print(cx, scope, Level.WARN, "Timer '$label' does not exist.")
            return Undefined.instance
        }
        print(cx, scope, Level.INFO, "$label: ${elapsedMillis(start)}ms")
        return Undefined.instance
    }

    private fun jsTimeLog(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val label = labelOf(args)
        val start = timers[label]
        if (start == null) {
            print(cx, scope, Level.WARN, "Timer '$label' does not exist.")
            return Undefined.instance
        }
        val msg = StringBuilder("$label: ${elapsedMillis(start)}ms")
        for (i in 1 until args.size) msg.append(' ').append(ScriptRuntime.toString(args[i]))
        print(cx, scope, Level.INFO, msg.toString())
        return Undefined.instance
    }

    private fun elapsedMillis(start: TimeSource.Monotonic.ValueTimeMark): Double =
        start.elapsedNow().inWholeNanoseconds / 1_000_000.0

    public companion object {
        private const val CLASS_NAME = "Console"
        private const val DEFAULT_LABEL = "default"
        private const val INDENT = "  "
        private const val MAX_INDENT = 200

        /** How deep [Inspector] goes into an object before it prints only what is there. */
        private const val MAX_DEPTH = 100

        /** The specifiers `format` understands, in the order it finds them. */
        private val FORMAT_SPECIFIER = Regex("%[sfdioOc%]")

        /** Builds a `console` and puts it into [scope]. */
        public fun init(scope: Scriptable, sealed: Boolean, printer: ConsolePrinter) {
            val obj = NativeConsole(printer)
            obj.prototype = getObjectPrototype(scope)
            obj.parentScope = scope
            obj.defineProperty(scope, "toSource", 0, SerializableCallable { _, _, _, _ -> CLASS_NAME }, 0, DONTENUM or READONLY)
            obj.level(scope, "debug", Level.DEBUG)
            obj.level(scope, "log", Level.INFO)
            obj.level(scope, "info", Level.INFO)
            obj.level(scope, "warn", Level.WARN)
            obj.level(scope, "error", Level.ERROR)
            obj.builtin(scope, "trace", 1) { cx, s, args -> obj.jsTrace(cx, s, args) }
            obj.builtin(scope, "assert", 2) { cx, s, args -> obj.jsAssert(cx, s, args) }
            obj.builtin(scope, "count", 1) { cx, s, args -> obj.jsCount(cx, s, args) }
            obj.builtin(scope, "countReset", 1) { cx, s, args -> obj.jsCountReset(cx, s, args) }
            obj.builtin(scope, "time", 1) { cx, s, args -> obj.jsTime(cx, s, args) }
            obj.builtin(scope, "timeEnd", 1) { cx, s, args -> obj.jsTimeEnd(cx, s, args) }
            obj.builtin(scope, "timeLog", 2) { cx, s, args -> obj.jsTimeLog(cx, s, args) }
            obj.builtin(scope, "group", 0) { cx, s, args -> obj.jsGroup(cx, s, args) }
            obj.builtin(scope, "groupCollapsed", 0) { cx, s, args -> obj.jsGroup(cx, s, args) }
            obj.builtin(scope, "groupEnd", 0) { _, _, _ -> obj.jsGroupEnd() }
            obj.builtin(scope, "dir", 1) { cx, s, args -> obj.jsFirst(cx, s, args) }
            obj.builtin(scope, "table", 1) { cx, s, args -> obj.jsFirst(cx, s, args) }
            obj.builtin(scope, "clear", 0) { _, _, _ -> Undefined.instance }
            if (sealed) obj.sealObject()
            defineProperty(scope, "console", obj, DONTENUM)
        }

        private fun NativeConsole.level(scope: Scriptable, name: String, level: Level) {
            builtin(scope, name, 1) { cx, s, args ->
                printArgs(cx, s, level, args)
                Undefined.instance
            }
        }

        private fun NativeConsole.builtin(
            scope: Scriptable,
            name: String,
            length: Int,
            body: (Context, Scriptable, Array<Any?>) -> Any,
        ) {
            defineBuiltinProperty(
                scope, name, length,
                SerializableCallable { cx, s, _, args -> body(cx, s, args) },
                0, DONTENUM or READONLY,
            )
        }

        /**
         * Turns the arguments into one line, the way a browser console does: the first argument
         * may carry `%s`, `%d`, `%i`, `%f`, `%o`, `%O`, `%c` and `%%`, and anything left over is
         * appended separated by spaces.
         */
        public fun format(cx: Context, scope: Scriptable, args: Array<Any?>): String {
            if (args.isEmpty()) return ""
            val buffer = StringBuilder()
            var argIndex = 0
            val first = args[0]
            if (first is CharSequence) {
                val msg = first.toString()
                argIndex = 1
                var last = 0
                for (m in FORMAT_SPECIFIER.findAll(msg)) {
                    buffer.append(msg, last, m.range.first)
                    last = m.range.last + 1
                    val placeholder = m.value
                    buffer.append(
                        when {
                            placeholder == "%%" -> "%"
                            argIndex >= args.size -> placeholder.also { argIndex++ }
                            else -> {
                                val v = args[argIndex]
                                argIndex++
                                when (placeholder) {
                                    "%s" -> formatString(v)
                                    "%d", "%i" -> formatInt(v)
                                    "%f" -> formatFloat(v)
                                    "%o", "%O" -> formatObj(cx, scope, v)
                                    else -> ""
                                }
                            }
                        },
                    )
                }
                buffer.append(msg, last, msg.length)
            }
            for (i in argIndex until args.size) {
                if (buffer.isNotEmpty()) buffer.append(' ')
                val v = args[i]
                buffer.append(formatOne(cx, scope, v))
            }
            return buffer.toString()
        }

        private fun formatOne(cx: Context, scope: Scriptable, v: Any?): String =
            if (v is CharSequence) formatString(v) else formatObj(cx, scope, v)

        private fun formatString(value: Any?): String = when {
            value is KBigInt -> ScriptRuntime.toString(value) + "n"
            ScriptRuntime.isSymbol(value) -> value.toString()
            else -> ScriptRuntime.toString(value)
        }

        private fun formatInt(value: Any?): String = when {
            value is KBigInt -> ScriptRuntime.bigIntToString(value, 10) + "n"
            ScriptRuntime.isSymbol(value) -> ScriptRuntime.NaNobj.toString()
            else -> {
                val n = ScriptRuntime.toNumber(value)
                if (n.isInfinite() || n.isNaN()) ScriptRuntime.toString(n) else n.toLong().toString()
            }
        }

        private fun formatFloat(value: Any?): String =
            if (value is KBigInt || ScriptRuntime.isSymbol(value)) ScriptRuntime.NaNobj.toString()
            else ScriptRuntime.numberToString(ScriptRuntime.toNumber(value), 10)

        private fun formatObj(cx: Context, scope: Scriptable, arg: Any?): String {
            if (arg == null) return "null"
            if (Undefined.isUndefined(arg)) return Undefined.SCRIPTABLE_UNDEFINED.toString()
            if (arg is NativeError) return Inspector(cx, scope).errorWithStack(arg)
            return Inspector(cx, scope).also { it.write(arg) }.toString()
        }

        /**
         * Prints a value about as `JSON.stringify` does, and what JSON has no form for as a browser
         * console might: a `Map`, a `Set`, a regular expression, an error, a BigInt, a symbol, a
         * function, an object that contains itself and a getter that throws. The prelude of
         * kitejs-quickjs has the same in JavaScript, and prints the same.
         */
        private class Inspector(private val cx: Context, private val scope: Scriptable) {
            private val out = StringBuilder()
            private val path = ArrayList<Scriptable>()

            override fun toString(): String = out.toString()

            /** [key] is where [value] came from. [rawJson] says that it came from a `toJSON`, which is asked once. */
            fun write(value: Any?, key: Any? = "", rawJson: Boolean = false) {
                cx.addInstructionCount(1)
                var v = value
                while (v is Delegator) v = v.delegee
                if (v is Scriptable && !Undefined.isUndefined(v)) writeObject(v, key, rawJson) else writePrimitive(v)
            }

            fun errorWithStack(error: NativeError): String {
                var stack = ""
                attempt { stack = ScriptRuntime.toString(ScriptRuntime.getObjectElem(error, "stack", cx)) }
                return textOf(error) + "\n" + stack
            }

            private fun writePrimitive(v: Any?) {
                out.append(
                    when {
                        v == null -> "null"
                        Undefined.isUndefined(v) -> "undefined"
                        v is CharSequence -> NativeJSON.quote(v.toString())
                        else -> formatString(v)
                    },
                )
            }

            private fun writeObject(obj: Scriptable, key: Any?, rawJson: Boolean) {
                if (rawJson && path.lastOrNull() === obj) return writeProperties(obj, key, true)
                if (path.any { it === obj }) {
                    out.append("[Circular]")
                    return
                }
                when (obj) {
                    is Callable -> {
                        var name = ""
                        attempt { name = (ScriptRuntime.getObjectElem(obj, "name", cx) as? CharSequence)?.toString().orEmpty() }
                        out.append(NativeJSON.quote("function $name() {...}"))
                    }
                    is NativeSymbol -> out.append(obj.key.toString())
                    is PrimitiveWrapper -> writePrimitive(obj.primitiveValue)
                    is NativeError, is NativeRegExp -> out.append(textOf(obj))
                    else -> {
                        if (path.size >= MAX_DEPTH) {
                            out.append(if (obj is NativeArray) "[Array]" else "[Object]")
                            return
                        }
                        path.add(obj)
                        writeParts(obj, key, rawJson)
                        path.removeAt(path.lastIndex)
                    }
                }
            }

            /** What `String(obj)` gives, or its class when that throws. */
            private fun textOf(obj: Scriptable): String = try {
                ScriptRuntime.toString(obj)
            } catch (e: RhinoException) {
                if (e is EvaluatorException) throw e
                "[object ${obj.className}]"
            }

            private fun writeParts(obj: Scriptable, key: Any?, rawJson: Boolean) {
                when (obj) {
                    is NativeMap -> {
                        val entries = obj.entriesOf()
                        list("Map(${entries.size}) {", "}", entries.size.toLong()) {
                            write(entries[it.toInt()].key())
                            out.append(" => ")
                            write(entries[it.toInt()].value())
                        }
                    }
                    is NativeSet -> {
                        val entries = obj.entriesOf()
                        list("Set(${entries.size}) {", "}", entries.size.toLong()) { write(entries[it.toInt()].key()) }
                    }
                    else -> writeProperties(obj, key, rawJson)
                }
            }

            private inline fun list(open: String, close: String, size: Long, item: (Long) -> Unit) {
                out.append(open)
                for (i in 0 until size) {
                    ScriptRuntime.checkStringLength(out.length.toDouble())
                    if (i > 0) out.append(',')
                    item(i)
                }
                out.append(close)
            }

            private fun writeProperties(obj: Scriptable, key: Any?, rawJson: Boolean) {
                val failure: String?
                var json: Any? = Scriptable.NOT_FOUND
                var ids = emptyArray<Any?>()
                var length = -1L
                failure = attempt {
                    val toJson = if (rawJson) null else ScriptRuntime.getObjectElem(obj, "toJSON", cx)
                    when {
                        toJson is Callable -> json = toJson.call(cx, scope, obj, arrayOf(ScriptRuntime.toString(key)))
                        NativeArray.isArray(obj) -> length = AbstractEcmaObjectOperations.lengthOfArrayLike(cx, obj)
                        else -> ids = obj.getIds()
                    }
                }
                when {
                    failure != null -> out.append(failure)
                    json !== Scriptable.NOT_FOUND -> write(json, key, rawJson = true)
                    length >= 0 -> list("[", "]", length) { writeRead(it) { ScriptRuntime.getObjectElem(obj, it.toDouble(), cx) } }
                    else -> list("{", "}", ids.size.toLong()) {
                        out.append(NativeJSON.quote(ScriptRuntime.toString(ids[it.toInt()]))).append(':')
                        writeRead(ids[it.toInt()]) { ScriptRuntime.getObjectElem(obj, ids[it.toInt()], cx) }
                    }
                }
            }

            private inline fun writeRead(key: Any?, crossinline read: () -> Any?) {
                var value: Any? = null
                val failure = attempt { value = read() }
                if (failure != null) out.append(failure) else write(value, key)
            }

            /** Runs script that a getter, a proxy or `toJSON` may hold. Answers what to print when it threw, else null. */
            private fun attempt(body: () -> Unit): String? = try {
                body()
                null
            } catch (e: JavaScriptException) {
                "[Threw " + threw(e.value) + "]"
            } catch (e: EcmaError) {
                "[Threw " + e.name + ": " + e.errorMessage + "]"
            }

            private fun threw(value: Any?): String = if (value is Scriptable) textOf(value) else formatString(value)
        }
    }
}
