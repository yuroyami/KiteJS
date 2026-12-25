/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.api.IdentityKey
import io.github.yuroyami.kitejs.api.KBigInt
import io.github.yuroyami.kitejs.rhino.json.JsonParser

/**
 * The JavaScript `JSON` object.
 *
 * Upstream also serialises wrapped Java maps, collections and arrays; that is LiveConnect and is
 * not ported.
 */
@RhinoInternals
public class NativeJSON private constructor() : ScriptableObject() {

    override val className: String
        get() = "JSON"

    private class StringifyState(
        val cx: Context,
        val scope: Scriptable,
        var indent: String,
        val gap: String,
        val replacer: Callable?,
        val propertyList: Array<Any?>?,
    ) {
        /** The one buffer of the call: each value is written to it once. */
        val out = StringBuilder()

        /** The containers that are open, for the cycle check and the depth. */
        val open = HashSet<IdentityKey>()

        fun write(text: String) {
            ScriptRuntime.checkStringLength(out.length.toDouble() + text.length)
            out.append(text)
        }
    }

    /** What `JSON.rawJSON` makes: a frozen object without a prototype whose [text] is written as it is. */
    private class RawJson(val text: String) : ScriptableObject() {
        init {
            defineProperty("rawJSON", text, READONLY or PERMANENT)
            preventExtensions()
        }

        override val className: String get() = "Object"
    }

    public companion object {
        private const val JSON_TAG = "JSON"
        private const val MAX_STRINGIFY_GAP_LENGTH = 10

        internal fun init(cx: Context, scope: Scriptable, sealed: Boolean): Any {
            val json = NativeJSON()
            json.prototype = getObjectPrototype(scope)
            json.parentScope = scope
            json.defineBuiltinProperty(scope, "parse", 2, ::parse)
            json.defineBuiltinProperty(scope, "stringify", 3, ::stringify)
            json.defineBuiltinProperty(scope, "rawJSON", 1, ::rawJSON)
            json.defineBuiltinProperty(scope, "isRawJSON", 1, SerializableCallable { _, _, _, args -> args.firstOrNull() is RawJson })
            json.defineProperty("toSource", "JSON", DONTENUM or READONLY or PERMANENT)
            json.defineProperty(SymbolKey.TO_STRING_TAG, JSON_TAG, DONTENUM or READONLY)
            if (sealed) json.sealObject()
            return json
        }

        private fun parse(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val jtext = ScriptRuntime.toString(args, 0)
            var reviver: Any? = null
            if (args.size > 1) reviver = args[1]
            if (reviver is Callable) {
                return parse(cx, scope, jtext, reviver)
            }
            return parse(cx, scope, jtext)
        }

        /** `JSON.rawJSON` (ECMAScript 2026, 25.5.3). */
        private fun rawJSON(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val text = ScriptRuntime.toString(if (args.isNotEmpty()) args[0] else Undefined.instance)
            if (text.isEmpty() || isJsonSpace(text.first()) || isJsonSpace(text.last()) || text[0] == '{' || text[0] == '[') {
                throw ScriptRuntime.constructError("SyntaxError", ScriptRuntime.getMessageById("msg.json.raw"))
            }
            parse(cx, scope, text)
            return RawJson(text)
        }

        private fun isJsonSpace(c: Char): Boolean = c == '\t' || c == '\n' || c == '\r' || c == ' '

        private fun stringify(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            var value: Any? = Undefined.instance
            var replacer: Any? = null
            var space: Any? = null
            if (args.isNotEmpty()) {
                value = args[0]
                if (args.size > 1) {
                    replacer = args[1]
                    if (args.size > 2) {
                        space = args[2]
                    }
                }
            }
            return stringify(cx, scope, value, replacer, space)
        }

        private fun parse(cx: Context, scope: Scriptable, jtext: String): Any? = parse(JsonParser(cx, scope), jtext)

        private fun parse(parser: JsonParser, jtext: String): Any? {
            try {
                parser.cx.chargeWork(jtext.length.toLong() * 4)
                return orTooDeep { parser.parseValue(jtext) }
            } catch (ex: JsonParser.ParseException) {
                throw ScriptRuntime.constructError("SyntaxError", ex.message ?: "")
            }
        }

        public fun parse(cx: Context, scope: Scriptable, jtext: String, reviver: Callable): Any? {
            val parser = JsonParser(cx, scope, recording = true)
            val unfiltered = parse(parser, jtext)
            val root = cx.newObject(scope)
            root.put("", root, unfiltered)
            return orTooDeep { walk(cx, scope, reviver, root, "", parser.record, jtext) }
        }

        /**
         * InternalizeJSONProperty (ES 25.5.1.1). The value is read with [[Get]], so an inherited
         * property counts; an array is recognised with IsArray, a proxy for one included, and walked
         * to its LengthOfArrayLike; an object is walked over its enumerable own keys; and each
         * result is deleted or written back with [[Delete]] and CreateDataProperty, neither of which
         * throws when refused. The reviver gets the key as a string. Upstream read own properties
         * only, recognised only a real array, wrote back with a put that ran a setter the reviver
         * had defined and wrote into an array the reviver had frozen, deleted with a delete that
         * threw in strict code when refused, and passed array indices to the reviver as numbers
         *
         * The reviver also gets a context object (ECMAScript 2026), whose `source` is the text of a
         * primitive in [source] as long as the [record] of the parse still holds the same value.
         */
        private fun walk(cx: Context, scope: Scriptable, reviver: Callable, holder: Scriptable, name: Any, record: JsonParser.Record?, source: String): Any? = cx.builtIn {
            val property = getValue(holder, name)
            val known = record?.takeIf { AbstractEcmaObjectOperations.sameValue(it.value, property) }
            val context = cx.newObject(scope)
            if (property is Scriptable && ScriptRuntime.isObject(property)) {
                if (NativeArray.isArray(property)) {
                    val len = AbstractEcmaObjectOperations.lengthOfArrayLike(cx, property)
                    for (i in 0 until len) revive(cx, scope, reviver, property, indexKey(i), if (i <= Int.MAX_VALUE) known?.elements?.getOrNull(i.toInt()) else null, source)
                } else {
                    for (p in property.getIds()) revive(cx, scope, reviver, property, p!!, known?.entries?.get(p.toString()), source)
                }
            } else if (known != null) {
                defineProperty(context, "source", source.substring(known.start, known.end), EMPTY)
            }
            reviver.call(cx, scope, holder, arrayOf(name.toString(), property, context))
        }

        private fun revive(cx: Context, scope: Scriptable, reviver: Callable, holder: Scriptable, key: Any, record: JsonParser.Record?, source: String) {
            cx.addInstructionCount(1)
            val newElement = walk(cx, scope, reviver, holder, key, record, source)
            if (holder !is ScriptableObject) {
                if (newElement === Undefined.instance) {
                    if (key is Int) holder.delete(key) else holder.delete(key.toString())
                } else {
                    if (key is Int) holder.put(key, holder, newElement) else holder.put(key.toString(), holder, newElement)
                }
                return
            }
            if (newElement === Undefined.instance) {
                AbstractEcmaObjectOperations.delete(cx, holder, key)
            } else {
                AbstractEcmaObjectOperations.createDataProperty(cx, holder, key, newElement)
            }
        }

        /** The property key for array index [i]: an int where it fits, as the engine stores it, otherwise its string. */
        private fun indexKey(i: Long): Any = if (i <= Int.MAX_VALUE) i.toInt() else i.toString()

        /** Get(O, P) for a string, int or symbol key, with a missing property read as undefined. */
        private fun getValue(o: Scriptable, key: Any): Any? {
            val value = when (key) {
                is Int -> getProperty(o, key)
                is Symbol -> getProperty(o, key)
                else -> getProperty(o, key.toString())
            }
            return if (value === Scriptable.NOT_FOUND) Undefined.instance else value
        }

        private fun repeat(c: Char, count: Int): String = CharArray(count) { c }.concatToString()

        public fun stringify(cx: Context, scope: Scriptable, value: Any?, replacer: Any?, spaceIn: Any?): Any? {
            var space = spaceIn
            val indent = ""
            var gap = ""
            var propertyList: Array<Any?>? = null
            var replacerFunction: Callable? = null
            if (replacer is Callable) {
                replacerFunction = replacer
            } else if (NativeArray.isArray(replacer)) {
                // The property list comes from every index up to LengthOfArrayLike, read with
                // [[Get]], so a proxy for an array works and a hole reads its prototype. Upstream
                // took only the own indices of a real array.
                val replacerObj = replacer as Scriptable
                val len = AbstractEcmaObjectOperations.lengthOfArrayLike(cx, replacerObj)
                val propertySet = LinkedHashSet<Any?>()
                for (i in 0 until len) {
                    cx.addInstructionCount(1)
                    val v = getValue(replacerObj, indexKey(i))
                    if (v is CharSequence) {
                        propertySet.add(v.toString())
                    } else if (v is Number || v is NativeString || v is NativeNumber) {
                        propertySet.add(ScriptRuntime.toString(v))
                    }
                }
                propertyList = arrayOfNulls<Any?>(propertySet.size)
                var i = 0
                for (prop in propertySet) {
                    val idOrIndex = ScriptRuntime.toStringIdOrIndex(prop)
                    propertyList[i++] = idOrIndex.stringId ?: idOrIndex.index
                }
            }
            if (space is NativeNumber) {
                space = ScriptRuntime.toNumber(space)
            } else if (space is NativeString) {
                space = ScriptRuntime.toString(space)
            }
            if (space is Number) {
                var gapLength = ScriptRuntime.toInteger(space).toInt()
                gapLength = minOf(MAX_STRINGIFY_GAP_LENGTH, gapLength)
                gap = if (gapLength > 0) repeat(' ', gapLength) else ""
            } else if (space is CharSequence) {
                gap = space.toString()
                if (gap.length > MAX_STRINGIFY_GAP_LENGTH) {
                    gap = gap.substring(0, MAX_STRINGIFY_GAP_LENGTH)
                }
            }
            val state = StringifyState(cx, scope, indent, gap, replacerFunction, propertyList)
            val wrapper = NativeObject()
            wrapper.parentScope = scope
            wrapper.prototype = getObjectPrototype(scope)
            wrapper.defineProperty("", value, 0)
            val written = orTooDeep { str("", wrapper, "", state) }
            return if (written) state.out.toString() else Undefined.instance
        }

        /** Runs [body], and turns the host running out of stack into the RangeError of deep data. */
        private inline fun <T> orTooDeep(body: () -> T): T {
            try {
                return body()
            } catch (t: Throwable) {
                if (isHostStackOverflow(t)) throw JsonParser.tooDeep()
                throw t
            }
        }

        /**
         * SerializeJSONProperty (ES 25.5.2.2). `toJSON` is read once with GetV and called when it is
         * callable, and both it and the replacer get the key as a string. Upstream asked HasProperty
         * first and then read the method twice, and handed array indices to the replacer as numbers.
         *
         * Writes [prefix] and the value to the buffer. Writes nothing and answers false for a value
         * that has no JSON text.
         */
        private fun str(key: Any, holder: Scriptable, prefix: String, state: StringifyState): Boolean {
            state.cx.addInstructionCount(1)
            val keyString = key.toString()
            var value = getValue(holder, key)
            if (value is Scriptable && !ScriptRuntime.isSymbol(value)) {
                val toJSON = getProperty(value, "toJSON")
                if (toJSON is Callable) value = toJSON.call(state.cx, state.scope, value, arrayOf(keyString))
            } else if (value is KBigInt) {
                // A receiver of its own for the getter and for the call, so both see the primitive.
                val toJSON = getProperty(ScriptRuntime.toReceiver(state.cx, value, state.scope)!!, "toJSON")
                if (toJSON is Callable) {
                    val receiver = ScriptRuntime.toReceiver(state.cx, value, state.scope)
                    value = toJSON.call(state.cx, state.scope, receiver, arrayOf(keyString))
                }
            }
            val replacer = state.replacer
            if (replacer != null) {
                value = replacer.call(state.cx, state.scope, holder, arrayOf(keyString, value))
            }
            if (ScriptRuntime.isSymbol(value)) return false
            if (value is NativeNumber) {
                value = ScriptRuntime.toNumber(value)
            } else if (value is NativeString) {
                value = ScriptRuntime.toString(value)
            } else if (value is NativeBoolean) {
                value = value.getDefaultValue(ScriptRuntime.BooleanClass)
            } else if (state.cx.languageVersion >= Context.VERSION_ES6 && value is NativeBigInt) {
                value = value.getDefaultValue(ScriptRuntime.BigIntegerClass)
            }
            // A bigint is checked on its own, because it is not a Number here.
            if (value is KBigInt) {
                throw ScriptRuntime.typeErrorById("msg.json.cant.serialize", "BigInt")
            }
            if (value is RawJson) {
                state.write(prefix)
                state.write(value.text)
                return true
            }
            val container = value is Scriptable && value !is Callable
            if (!container && value != null && value !is Boolean && value !is CharSequence && value !is Number) return false
            state.write(prefix)
            when (value) {
                null -> state.write("null")
                is Boolean -> state.write(value.toString())
                is CharSequence -> {
                    state.cx.chargeWork(value.length)
                    quote(value.toString(), state.out)
                }
                is Number -> {
                    val d = value.toDouble()
                    state.write(if (d.isNaN() || d.isInfinite()) "null" else ScriptRuntime.toString(value))
                }
                else -> {
                    value as Scriptable
                    if (NativeArray.isArray(value)) ja(value, state) else jo(value, state)
                }
            }
            return true
        }

        /** Deep data ends in a RangeError the script can catch, as deep text does in [JsonParser]. */
        private fun checkDepth(state: StringifyState) {
            val depth = state.open.size + 1
            if (depth > JsonParser.MAX_DEPTH ||
                (depth % JsonParser.STACK_CHECK_INTERVAL == 0 && !state.cx.hasNativeStackSpace())
            ) {
                throw JsonParser.tooDeep()
            }
        }

        private fun open(value: Scriptable, state: StringifyState) {
            if (IdentityKey(value) in state.open) {
                throw ScriptRuntime.typeErrorById("msg.cyclic.value", value::class.simpleName)
            }
            checkDepth(state)
            state.open.add(IdentityKey(value))
        }

        private fun jo(value: Scriptable, state: StringifyState) {
            open(value, state)
            val stepback = state.indent
            state.indent = stepback + state.gap
            val k: Array<Any?> = state.propertyList ?: value.getIds()
            val colon = if (state.gap.isEmpty()) ":" else ": "
            state.write("{")
            var count = 0
            for (p in k) {
                val memberStart = state.out.length
                separate(count, state)
                quote(p.toString(), state.out)
                // The name is there before the value is known. A value without JSON text takes it back.
                if (str(p!!, value, colon, state)) count++ else state.out.setLength(memberStart)
            }
            close(value, '}', count, stepback, state)
        }

        private fun ja(value: Scriptable, state: StringifyState) {
            open(value, state)
            val stepback = state.indent
            state.indent = stepback + state.gap
            // SerializeJSONArray walks to LengthOfArrayLike, so a proxy for an array is read
            // through its traps.
            val len = AbstractEcmaObjectOperations.lengthOfArrayLike(state.cx, value)
            state.write("[")
            for (index in 0 until len) {
                separate(if (index == 0L) 0 else 1, state)
                if (!str(indexKey(index), value, "", state)) state.write("null")
            }
            close(value, ']', if (len == 0L) 0 else 1, stepback, state)
        }

        /** What stands before member number [count] of a container. */
        private fun separate(count: Int, state: StringifyState) {
            if (count > 0) state.write(",")
            if (state.gap.isNotEmpty()) {
                state.write("\n")
                state.write(state.indent)
            }
        }

        private fun close(value: Scriptable, bracket: Char, count: Int, stepback: String, state: StringifyState) {
            if (count > 0 && state.gap.isNotEmpty()) {
                state.write("\n")
                state.write(stepback)
            }
            state.write(bracket.toString())
            state.open.remove(IdentityKey(value))
            state.indent = stepback
        }

        /** [string] as a JSON string. */
        internal fun quote(string: String): String = StringBuilder().also { quote(string, it) }.toString()

        private fun quote(string: String, out: StringBuilder) {
            ScriptRuntime.checkStringLength(out.length.toDouble() + 1)
            out.append('"')
            val length = string.length
            var done = 0 // everything before this index is written
            var i = 0
            while (i < length) {
                val c = string[i]
                if (c >= ' ' && c != '"' && c != '\\' && c.code !in 0xD800..0xDFFF) {
                    i++
                    continue
                }
                if (isLeadingSurrogate(c) && i < length - 1 && isTrailingSurrogate(string[i + 1])) {
                    i += 2
                    continue
                }
                ScriptRuntime.checkStringLength(out.length.toDouble() + (i - done))
                out.append(string, done, i)
                when (c) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\b' -> out.append("\\b")
                    '\u000C' -> out.append("\\f")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    else -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                }
                i++
                done = i
            }
            ScriptRuntime.checkStringLength(out.length.toDouble() + (length - done) + 1)
            out.append(string, done, length).append('"')
        }

        internal fun isLeadingSurrogate(c: Char): Boolean = c.code in 0xD800..0xDBFF

        internal fun isTrailingSurrogate(c: Char): Boolean = c.code in 0xDC00..0xDFFF

    }
}
