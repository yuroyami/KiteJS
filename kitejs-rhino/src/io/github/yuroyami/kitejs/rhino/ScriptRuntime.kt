/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.api.BigIntWork
import io.github.yuroyami.kitejs.api.KBigInt
import io.github.yuroyami.kitejs.api.dtoa.DecimalParser
import io.github.yuroyami.kitejs.api.dtoa.DoubleFormatter
import io.github.yuroyami.kitejs.rhino.typedarrays.NativeArrayBuffer
import io.github.yuroyami.kitejs.rhino.typedarrays.NativeArrayBufferView
import io.github.yuroyami.kitejs.rhino.typedarrays.NativeAtomics
import kotlin.math.ceil
import kotlin.math.floor
import io.github.yuroyami.kitejs.rhino.ast.FunctionNode
import kotlin.reflect.KClass
import io.github.yuroyami.kitejs.rhino.v8dtoa.DoubleConversion

/**
 * The runtime method collection. Phase 0 ports only what the lexer needs: line
 * terminator and whitespace classification, string-to-number parsing, and the error
 * message lookup. The rest of the file arrives with Phase 3.
 */
@RhinoInternals
public object ScriptRuntime {

    public val NaN: Double = Double.NaN

    // Preserve backward-compatibility with historical value of this.
    public val negativeZero: Double = -0.0

    // KMP: lives on NativeNumber upstream; moves there when Phase 3 ports it.
    internal const val MAX_SAFE_INTEGER: Double = 9007199254740991.0

    public fun isJSLineTerminator(c: Int): Boolean {
        // Optimization for faster check for eol character:
        // they do not have 0xDFD0 bits set
        if ((c and 0xDFD0) != 0) {
            return false
        }
        return c == '\n'.code || c == '\r'.code || c == 0x2028 || c == 0x2029
    }

    public fun isJSWhitespaceOrLineTerminator(c: Int): Boolean =
        isStrWhiteSpaceChar(c) || isJSLineTerminator(c)

    /**
     * Indicates if the character is a Str whitespace char according to ECMA spec:
     * StrWhiteSpaceChar ::: TAB SP NBSP FF VT CR LF LS PS USP BOM
     */
    internal fun isStrWhiteSpaceChar(c: Int): Boolean = when (c) {
        ' '.code, // <SP>
        '\n'.code, // <LF>
        '\r'.code, // <CR>
        '\t'.code, // <TAB>
        0x00A0, // <NBSP>
        0x000C, // <FF>
        0x000B, // <VT>
        0x2028, // <LS>
        0x2029, // <PS>
        0xFEFF, // <BOM>
        -> true
        else -> Characters.isSpaceSeparator(c)
    }

    internal fun stringPrefixToNumber(s: String, start: Int, radix: Int): Double =
        stringToNumber(s, start, s.length - 1, radix, true)

    internal fun stringToNumber(s: String, start: Int, end: Int, radix: Int): Double =
        stringToNumber(s, start, end, radix, false)

    /*
     * Helper function for toNumber, parseInt, and TokenStream.getToken.
     */
    private fun stringToNumber(
        source: String, sourceStart: Int, sourceEnd: Int, radix: Int, isPrefix: Boolean,
    ): Double {
        var digitMax = '9'
        var lowerCaseBound = 'a'
        var upperCaseBound = 'A'
        if (radix < 10) {
            digitMax = ('0' + (radix - 1))
        }
        if (radix > 10) {
            lowerCaseBound = ('a' + (radix - 10))
            upperCaseBound = ('A' + (radix - 10))
        }
        var end = sourceStart
        var sum = 0.0
        while (end <= sourceEnd) {
            val c = source[end]
            val newDigit: Int = when {
                c in '0'..digitMax -> c - '0'
                c >= 'a' && c < lowerCaseBound -> c - 'a' + 10
                c >= 'A' && c < upperCaseBound -> c - 'A' + 10
                !isPrefix -> return NaN // isn't a prefix but found unexpected char
                else -> break // unexpected char
            }
            sum = sum * radix + newDigit
            end++
        }
        if (sourceStart == end) { // stopped right at the beginning
            return NaN
        }
        if (sum > MAX_SAFE_INTEGER) {
            if (radix == 10) {
                /* If we're accumulating a decimal number and the number is >= 2^53, then
                 * the result from the repeated multiply-add above may be inaccurate. Use
                 * the full string-to-double conversion to get the correct answer.
                 */
                return DecimalParser.parse(source.substring(sourceStart, end)) ?: NaN
            } else if (radix == 2 || radix == 4 || radix == 8 || radix == 16 || radix == 32) {
                /* The number may also be inaccurate for one of these bases. This happens
                 * if the addition in value*radix + digit causes a round-down to an even
                 * least significant mantissa bit when the first dropped bit is a one. If
                 * any of the following digits in the number (which haven't been added in
                 * yet) are nonzero, then the correct action would have been to round up
                 * instead of down. An example occurs when reading the number
                 * 0x1000000000000081, which rounds to 0x1000000000000000 instead of
                 * 0x1000000000000100.
                 */
                val SKIP_LEADING_ZEROS = 0
                val FIRST_EXACT_53_BITS = 1
                val AFTER_BIT_53 = 2
                val ZEROS_AFTER_54 = 3
                val MIXED_AFTER_54 = 4

                var bitShiftInChar = 1
                var digit = 0

                var state = SKIP_LEADING_ZEROS
                var exactBitsLimit = 53
                var factor = 0.0
                var bit53 = false
                // bit54 is the 54th bit (the first dropped from the mantissa)
                var bit54 = false
                var pos = sourceStart
                sum = 0.0

                while (true) {
                    if (bitShiftInChar == 1) {
                        if (pos == end) break
                        digit = source[pos++].code
                        digit -= when {
                            digit in '0'.code..'9'.code -> '0'.code
                            digit in 'a'.code..'z'.code -> 'a'.code - 10
                            else -> 'A'.code - 10
                        }
                        bitShiftInChar = radix
                    }
                    bitShiftInChar = bitShiftInChar shr 1
                    val bit = (digit and bitShiftInChar) != 0

                    when (state) {
                        SKIP_LEADING_ZEROS ->
                            if (bit) {
                                --exactBitsLimit
                                sum = 1.0
                                state = FIRST_EXACT_53_BITS
                            }
                        FIRST_EXACT_53_BITS -> {
                            sum *= 2.0
                            if (bit) sum += 1.0
                            --exactBitsLimit
                            if (exactBitsLimit == 0) {
                                bit53 = bit
                                state = AFTER_BIT_53
                            }
                        }
                        AFTER_BIT_53 -> {
                            bit54 = bit
                            factor = 2.0
                            state = ZEROS_AFTER_54
                        }
                        ZEROS_AFTER_54 -> {
                            if (bit) {
                                state = MIXED_AFTER_54
                            }
                            factor *= 2 // fallthrough behavior of the upstream switch
                        }
                        MIXED_AFTER_54 -> factor *= 2
                    }
                }
                when (state) {
                    SKIP_LEADING_ZEROS -> sum = 0.0
                    FIRST_EXACT_53_BITS, AFTER_BIT_53 -> {
                        // do nothing
                    }
                    ZEROS_AFTER_54 -> {
                        // x1.1 -> x1 + 1 (round up)
                        // x0.1 -> x0 (round down)
                        if (bit54 && bit53) sum += 1.0
                        sum *= factor
                    }
                    MIXED_AFTER_54 -> {
                        // x.100...1.. -> x + 1 (round up)
                        // x.0anything -> x (round down)
                        if (bit54) sum += 1.0
                        sum *= factor
                    }
                }
            }
            /* We don't worry about inaccurate numbers for any other base. */
        }
        return sum
    }

    /*
     * Type sentinels for the getDefaultValue hint and the runtime's type tests.
     *
     * KMP: upstream looks these up reflectively by name and compares java.lang.Class objects. They
     * are only ever compared by identity, so KClass values map exactly.
     */
    public val BooleanClass: KClass<*> = Boolean::class
    public val StringClass: KClass<*> = String::class
    public val NumberClass: KClass<*> = Number::class
    public val FunctionClass: KClass<*> = Function::class
    public val ScriptableClass: KClass<*> = Scriptable::class
    public val ObjectClass: KClass<*> = Any::class
    public val BigIntegerClass: KClass<*> = KBigInt::class

    public val emptyArgs: Array<Any?> = arrayOf()

    private const val LIBRARY_SCOPE_KEY = "LIBRARY_SCOPE"

    public fun toInt32(d: Double): Int = DoubleConversion.doubleToInt32(d)

    public fun toUint32(d: Double): Long = DoubleConversion.doubleToInt32(d).toLong() and 0xffffffffL

    public fun toUint32(value: Any?): Long = toUint32(toNumber(value))

    /** ECMAScript ToInteger: truncates toward zero, and maps NaN to positive zero. */
    public fun toInteger(d: Double): Double {
        if (d.isNaN()) return +0.0
        if (d == 0.0 || d.isInfinite()) return d
        return if (d > 0.0) floor(d) else ceil(d)
    }

    /**
     * ECMAScript ToNumber for a string.
     *
     * Two old behaviours are kept on purpose below the ES6 language level, so scripts that relied
     * on them keep working (upstream bug 368): a hexadecimal literal parses only its valid prefix,
     * like `parseInt` does, a sign is allowed in front of one, and the binary and octal prefixes
     * are not recognised at all.
     */
    public fun toNumber(s: String): Double {
        Context.chargeLongWork(s.length)
        val len = s.length

        // Skip the leading whitespace.
        var start = 0
        var startChar: Char
        while (true) {
            if (start == len) {
                // Empty, or nothing but whitespace.
                return +0.0
            }
            startChar = s[start]
            if (!isStrWhiteSpaceChar(startChar.code)) {
                break
            }
            start++
        }

        // Skip the trailing whitespace.
        var end = len - 1
        var endChar = s[end]
        while (isStrWhiteSpaceChar(endChar.code)) {
            end--
            endChar = s[end]
        }

        val cx = Context.getCurrentContext()
        val oldParsingMode = cx == null || cx.languageVersion < Context.VERSION_ES6

        // Handle the non-decimal prefixes.
        if (startChar == '0') {
            if (start + 2 <= end) {
                val radixC = s[start + 1]
                var radix = -1
                if (radixC == 'x' || radixC == 'X') {
                    radix = 16
                } else if (!oldParsingMode && (radixC == 'o' || radixC == 'O')) {
                    radix = 8
                } else if (!oldParsingMode && (radixC == 'b' || radixC == 'B')) {
                    radix = 2
                }
                if (radix != -1) {
                    if (oldParsingMode) {
                        return stringPrefixToNumber(s, start + 2, radix)
                    }
                    return stringToNumber(s, start + 2, end, radix)
                }
            }
        } else if (oldParsingMode && (startChar == '+' || startChar == '-')) {
            // In the old mode a hexadecimal literal may carry a sign.
            if (start + 3 <= end && s[start + 1] == '0') {
                val radixC = s[start + 2]
                if (radixC == 'x' || radixC == 'X') {
                    val value = stringPrefixToNumber(s, start + 3, 16)
                    return if (startChar == '-') -value else value
                }
            }
        }

        if (endChar == 'y') {
            // Could be "Infinity".
            if (startChar == '+' || startChar == '-') {
                start++
            }
            if (start + 7 == end && s.regionMatches(start, "Infinity", 0, 8)) {
                return if (startChar == '-') {
                    Double.NEGATIVE_INFINITY
                } else {
                    Double.POSITIVE_INFINITY
                }
            }
            return NaN
        }

        // A finite decimal number, so a plain floating point conversion will do. The character
        // check first, because the parser is slow and accepts input this has to reject.
        val sub = s.substring(start, end + 1)
        for (i in sub.length - 1 downTo 0) {
            val c = sub[i]
            if ((c in '0'..'9') || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                continue
            }
            return NaN
        }
        return DecimalParser.parse(sub) ?: NaN
    }


    internal fun isSpecialProperty(s: String): Boolean =
        s == NativeObject.PROTO_PROPERTY || s == NativeObject.PARENT_PROPERTY

    /**
     * If [str] is an array index, returns it as a value in 0..2^32-1. Otherwise returns -1.
     * Leading zeroes and "-0" are not indexes.
     */
    public fun indexFromString(str: String): Long {
        // The length of the decimal form of Int.MAX_VALUE, 2147483647.
        val maxValueLength = 10

        val len = str.length
        if (len > 0) {
            var i = 0
            var negate = false
            var c: Int = str[0].code
            if (c == '-'.code) {
                if (len > 1) {
                    c = str[1].code
                    if (c == '0'.code) return -1L // "-0" is not an index
                    i = 1
                    negate = true
                }
            }
            c -= '0'.code
            if (c in 0..9 && len <= (if (negate) maxValueLength + 1 else maxValueLength)) {
                // Accumulate as a negative number, so Int.MIN_VALUE, whose absolute value is one
                // greater than Int.MAX_VALUE, still fits.
                var index = -c
                var oldIndex = 0
                i++
                if (index != 0) {
                    // 00, 01, 000 and so on are not indexes.
                    while (i != len) {
                        c = str[i].code - '0'.code
                        if (c < 0 || c > 9) break
                        oldIndex = index
                        index = 10 * index - c
                        i++
                    }
                }
                // Every character must be consumed, and the value must not have overflowed.
                if (i == len &&
                    (oldIndex > (Int.MIN_VALUE / 10) ||
                        (oldIndex == (Int.MIN_VALUE / 10) &&
                            c <= (if (negate) -(Int.MIN_VALUE % 10) else (Int.MAX_VALUE % 10))))
                ) {
                    return 0xFFFFFFFFL and (if (negate) index else -index).toLong()
                }
            }
        }
        return -1L
    }

    /** If [s] is an array index, returns it boxed as an Int. Otherwise returns [s] itself. */
    internal fun getIndexObject(s: String): Any {
        val indexTest = indexFromString(s)
        if (indexTest in 0..Int.MAX_VALUE.toLong()) {
            return indexTest.toInt()
        }
        return s
    }

    /** If [d] is an exact int, returns it boxed as an Int. Otherwise returns it as a String. */
    internal fun getIndexObject(d: Double): Any {
        val i = d.toInt()
        if (i.toDouble() == d) {
            return i
        }
        return toString(d)
    }

    /** Converts a number to its ECMAScript string form. */
    public fun numberToString(d: Double, base: Int): String {
        if (base == 10) {
            // The common case. DoubleFormatter identifies the non-finite values efficiently, so
            // it runs before any other check.
            return DoubleFormatter.toString(d)
        }
        if (base < 2 || base > 36) {
            throw rangeErrorById("msg.bad.radix", base.toString())
        }
        if (d.isNaN()) return "NaN"
        if (d == Double.POSITIVE_INFINITY) return "Infinity"
        if (d == Double.NEGATIVE_INFINITY) return "-Infinity"
        if (d == 0.0) return "0"
        return io.github.yuroyami.kitejs.api.dtoa.RadixFormatter.toBaseString(base, d)
    }

    /** The radix argument of the `toString` of a Number or a BigInt, 10 when it is not given. */
    internal fun toRadix(args: Array<Any?>): Int {
        if (args.isEmpty() || Undefined.isUndefined(args[0])) return 10
        val radix = toInteger(args[0])
        if (radix < 2 || radix > 36) throw rangeErrorById("msg.bad.radix", toString(radix))
        return radix.toInt()
    }

    /** A bigint printed in [base], which is just what [KBigInt] already does. */
    public fun bigIntToString(n: KBigInt, base: Int): String {
        if (base < 2 || base > 36) throw rangeErrorById("msg.bad.radix", base.toString())
        checkStringLength(kotlin.math.floor((n.abs().bitLength() - 1) / kotlin.math.log2(base.toDouble())))
        return n.toString(base, workOn(n)).also { checkStringLength(it.length.toDouble()) }
    }

    public fun toString(d: Double): String = numberToString(d, 10)

    public fun getMessageById(messageId: String, vararg args: Any?): String =
        Messages.getMessageById(messageId, *args)

    /**
     * Escapes a string for printing inside an object or array literal. Not quite the same as
     * the `escape` builtin: control characters become the short escapes where they exist and
     * hex escapes otherwise.
     */
    public fun escapeString(s: String, escapeQuote: Char = '"'): String {
        if (!(escapeQuote == '"' || escapeQuote == '\'')) Kit.codeBug()
        Context.chargeLongWork(s.length)
        var sb: StringBuilder? = null

        for (i in s.indices) {
            val c = s[i].code

            if (' '.code <= c && c <= '~'.code && c != escapeQuote.code && c != '\\'.code) {
                // An ordinary printable character, and neither the quote nor a backslash.
                sb?.append(c.toChar())
                continue
            }
            if (sb == null) {
                sb = StringBuilder(s.length + 3)
                sb.append(s, 0, i)
            }

            val escape = when (c) {
                '\b'.code -> 'b'.code
                '\u000C'.code -> 'f'.code
                '\n'.code -> 'n'.code
                '\r'.code -> 'r'.code
                '\t'.code -> 't'.code
                0xb -> 'v'.code // Java lacks \v.
                ' '.code -> ' '.code
                '\\'.code -> '\\'.code
                else -> -1
            }
            if (escape >= 0) {
                // An escaped character.
                sb.append('\\')
                sb.append(escape.toChar())
            } else if (c == escapeQuote.code) {
                sb.append('\\')
                sb.append(escapeQuote)
            } else {
                val hexSize: Int
                if (c < 256) {
                    // Two-digit hex.
                    sb.append("\\x")
                    hexSize = 2
                } else {
                    // Unicode.
                    sb.append("\\u")
                    hexSize = 4
                }
                // Append the hexadecimal form of c, left-padded with zeroes.
                var shift = (hexSize - 1) * 4
                while (shift >= 0) {
                    val digit = 0xf and (c shr shift)
                    val hc = if (digit < 10) '0'.code + digit else 'a'.code - 10 + digit
                    sb.append(hc.toChar())
                    shift -= 4
                }
            }
        }
        return sb?.toString() ?: s
    }

    // ---- Value tests -------------------------------------------------------------------------

    /** True for a symbol, either a well-known [SymbolKey] or a script-made one. */
    internal fun isSymbol(obj: Any?): Boolean =
        (obj is NativeSymbol && obj.isSymbol) || obj is SymbolKey

    /** True for a symbol the constructor or the spec made, but not one `Symbol.for` registered. */
    internal fun isUnregisteredSymbol(obj: Any?): Boolean = when (obj) {
        is NativeSymbol -> obj.isSymbol && obj.kind != Symbol.Kind.REGISTERED
        is Symbol -> obj.kind != Symbol.Kind.REGISTERED
        else -> false
    }

    /** True for what the spec calls an Object: everything except the primitives. */
    public fun isObject(value: Any?): Boolean {
        if (value == null) return false
        if (Undefined.isUndefined(value)) return false
        if (value is ScriptableObject) {
            val type = value.typeOf
            return type == "object" || type == "function"
        }
        if (value is Scriptable) return true
        return false
    }

    /** The result of the `typeof` operator. */
    public fun typeOf(value: Any?): String {
        if (value == null) return "object"
        if (value === Undefined.instance) return "undefined"
        if (value is ScriptableObject) return value.typeOf
        if (value is Scriptable) return if (value is Callable) "function" else "object"
        if (value is CharSequence) return "string"
        if (value is KBigInt) return "bigint"
        if (value is Number) return "number"
        if (value is Boolean) return "boolean"
        if (isSymbol(value)) return "symbol"
        throw errorWithClassName("msg.invalid.type", value)
    }

    // ---- Conversions that need an object -------------------------------------------------------

    /**
     * ToPrimitive: turns an object into a primitive, asking `Symbol.toPrimitive` first and falling
     * back to the object's own `getDefaultValue`.
     *
     * [preferredType] is [StringClass], [NumberClass], or null for no preference.
     */
    public fun toPrimitive(input: Any?, preferredType: KClass<*>? = null): Any? {
        // Scriptables always go through getDefaultValue, even the ones isObject rejects.
        if (input !is Scriptable && !isObject(input)) return input

        val s = input as Scriptable
        // getProperty(obj, Symbol) throws when obj is not a SymbolScriptable, so guard it first.
        val exoticToPrim =
            if (s is SymbolScriptable) ScriptableObject.getProperty(s, SymbolKey.TO_PRIMITIVE)
            else null

        if (exoticToPrim is Function) {
            val cx = Context.getCurrentContext()!!
            val hint = when (preferredType) {
                null -> "default"
                StringClass -> "string"
                else -> "number"
            }
            val result = exoticToPrim.call(cx, exoticToPrim.declarationScope!!, s, arrayOf(hint))
            if (isObject(result)) throw typeErrorById("msg.cant.convert.to.primitive")
            return result
        }
        if (exoticToPrim != null &&
            exoticToPrim !== Scriptable.NOT_FOUND &&
            !Undefined.isUndefined(exoticToPrim)
        ) {
            throw notFunctionError(exoticToPrim)
        }

        val result = s.getDefaultValue(preferredType)
        if (result is Scriptable && !isSymbol(result)) throw typeErrorById("msg.bad.default.value")
        return result
    }

    /** ToString: what `String(value)` gives. */
    public fun toString(value: Any?): String {
        var v = value
        while (true) {
            when {
                v == null -> return "null"
                Undefined.isUndefined(v) -> return "undefined"
                v is String -> return v
                v is CharSequence -> return v.toString()
                v is KBigInt -> return v.toString(10, workOn(v))
                v is Number -> return numberToString(v.toDouble(), 10)
                v is Boolean -> return v.toString()
                isSymbol(v) -> throw typeErrorById("msg.not.a.string")
                v is Scriptable -> v = toPrimitive(v, StringClass)
                // Upstream warns here about a plain Java object reaching script. There is no Java
                // interop in this port, so there is nothing to warn about.
                else -> return v.toString()
            }
        }
    }

    // ---- Errors ------------------------------------------------------------------------------

    public fun constructError(error: String, message: String): EcmaError {
        val linep = IntArray(1)
        val filename = Context.getSourcePositionFromStack(linep)
        return constructError(error, message, filename, linep[0], null, 0)
    }

    public fun constructError(
        error: String,
        message: String,
        sourceName: String?,
        lineNumber: Int,
        lineSource: String?,
        columnNumber: Int,
    ): EcmaError = EcmaError(error, message, sourceName, lineNumber, lineSource, columnNumber)

    public fun typeError(message: String): EcmaError = constructError("TypeError", message)

    /** Throws an error of a named constructor found in [scope], the way a builtin would build it. */
    public fun throwCustomError(cx: Context, scope: Scriptable, constructorName: String, message: String): JavaScriptException {
        val linep = intArrayOf(0)
        val filename = Context.getSourcePositionFromStack(linep)
        val error = cx.newObject(scope, constructorName, arrayOf<Any?>(message, filename, linep[0]))
        return JavaScriptException(error, filename, linep[0])
    }

    public fun typeErrorById(messageId: String, vararg args: Any?): EcmaError =
        typeError(getMessageById(messageId, *args))

    public fun rangeError(message: String): EcmaError = constructError("RangeError", message)

    public fun rangeErrorById(messageId: String, vararg args: Any?): EcmaError =
        rangeError(getMessageById(messageId, *args))

    public fun notFunctionError(value: Any?): RuntimeException = notFunctionError(value, value)

    public fun notFunctionError(value: Any?, messageHelper: Any?): RuntimeException {
        // Upstream printed undefined by the Java object's own toString, as
        // "org.mozilla.javascript.Undefined@255316f2 is not a function".
        val msg = if (Undefined.isUndefined(messageHelper) || messageHelper is Number) toString(messageHelper) else JavaNumbers.toString(messageHelper)
        if (value === Scriptable.NOT_FOUND) return typeErrorById("msg.function.not.found", msg)
        return typeErrorById("msg.isnt.function", msg, typeOf(value))
    }

    /**
     * KMP: upstream puts the Java class name in the message. There is no `Class.getName` in common
     * Kotlin, so this uses the simple name.
     */
    private fun errorWithClassName(msg: String, value: Any): RuntimeException =
        typeErrorById(msg, value::class.simpleName ?: "?")

    /**
     * The `===` comparison. Numbers compare by value (so `NaN` is never equal to itself), strings
     * by their characters, and everything else by identity.
     */
    public fun shallowEq(x: Any?, y: Any?): Boolean {
        if (x === y) {
            if (x !is Number) return true
            return !x.toDouble().isNaN()
        }
        if (x == null || x === Undefined.instance || x === Undefined.SCRIPTABLE_UNDEFINED) {
            // The two spellings of undefined are equal to each other.
            return (x === Undefined.instance && y === Undefined.SCRIPTABLE_UNDEFINED) ||
                (x === Undefined.SCRIPTABLE_UNDEFINED && y === Undefined.instance)
        }
        when {
            x is KBigInt -> if (y is KBigInt) return pass(x) == y
            x is Number -> if (y is Number && y !is KBigInt) return x.toDouble() == y.toDouble()
            x is CharSequence -> if (y is CharSequence) return sameText(x, y)
            x is Boolean -> if (y is Boolean) return x == y
            x is Scriptable -> if (x is Wrapper && y is Wrapper) return x.unwrap() === y.unwrap()
            // Upstream warns about a plain Java object here. There is no Java interop in this port.
            else -> return x === y
        }
        return false
    }

    // ---- Property keys ------------------------------------------------------------------------

    /** A property key resolved to either a string name or an array index, never both. */
    public class StringIdOrIndex {
        public val stringId: String?
        public val index: Int

        public constructor(index: Int) {
            this.stringId = null
            this.index = index
        }

        public constructor(stringId: String) {
            this.stringId = stringId
            this.index = -1
        }
    }

    /** Works out whether [id] names an array index or an ordinary property. */
    public fun toStringIdOrIndex(id: Any?): StringIdOrIndex {
        if (id is Number) {
            val d = id.toDouble()
            if (d < 0.0) return StringIdOrIndex(toString(id))
            val index = d.toInt()
            return if (index.toDouble() == d) StringIdOrIndex(index) else StringIdOrIndex(toString(id))
        }
        val s = if (id is String) id else toString(id)
        val indexTest = indexFromString(s)
        return if (indexTest in 0..Int.MAX_VALUE.toLong()) StringIdOrIndex(indexTest.toInt())
        else StringIdOrIndex(s)
    }

    /**
     * The key of `obj[elem]`: an object is converted with ToPropertyKey, which may answer a symbol.
     * Anything else is left for [toStringIdOrIndex].
     */
    private fun elementKey(elem: Any?): Any? =
        if (elem is Scriptable && !Undefined.isUndefined(elem)) toPropertyKey(elem) else elem

    /** `obj[elem]`, giving `undefined` where the property is missing. */
    public fun getObjectElem(obj: Scriptable, elem: Any?, cx: Context): Any? {
        val key = elementKey(elem)
        val result = when {
            isSymbol(key) -> ScriptableObject.getProperty(obj, key as Symbol)
            else -> {
                val s = toStringIdOrIndex(key)
                if (s.stringId == null) ScriptableObject.getProperty(obj, s.index)
                else ScriptableObject.getProperty(obj, s.stringId)
            }
        }
        return if (result === Scriptable.NOT_FOUND) Undefined.instance else result
    }

    // ---- Truthiness and the prototype chain ---------------------------------------------------

    /** ToBoolean. */
    public fun toBoolean(value: Any?): Boolean {
        var v = value
        while (true) {
            when {
                v is Boolean -> return v
                v == null || Undefined.isUndefined(v) -> return false
                v is CharSequence -> return v.isNotEmpty()
                v is KBigInt -> return !v.isZero
                v is Number -> {
                    val d = v.toDouble()
                    return !d.isNaN() && d != 0.0
                }
                v is Scriptable -> {
                    if (v is ScriptableObject && v.avoidObjectDetection()) return false
                    if (Context.getContext().isVersionECMA1) return true
                    // The pre-ECMA extension: ask the object for a primitive first.
                    v = v.getDefaultValue(BooleanClass)
                    if (v is Scriptable && !isSymbol(v)) {
                        throw errorWithClassName("msg.primitive.expected", v)
                    }
                }
                else -> return true
            }
        }
    }

    /** Whether [rhs] is somewhere in [lhs]'s prototype chain. */
    public fun jsDelegatesTo(lhs: Scriptable, rhs: Scriptable): Boolean {
        var proto = lhs.prototype
        while (proto != null) {
            if (proto == rhs) return true
            proto = proto.prototype
        }
        return false
    }

    /** The constructor named [constructorName] in [scope], or a failure explaining why not. */
    public fun getExistingCtor(cx: Context, scope: Scriptable, constructorName: String): Function {
        val ctorVal = ScriptableObject.getProperty(scope, constructorName)
        if (ctorVal is Function) return ctorVal
        if (ctorVal === Scriptable.NOT_FOUND) {
            throw typeErrorById("msg.ctor.not.found", constructorName)
        }
        throw typeErrorById("msg.not.ctor", constructorName)
    }

    /** ToNumber. */
    public fun toNumber(value: Any?): Double {
        var v = value
        while (true) {
            when {
                v is KBigInt -> throw typeErrorById("msg.cant.convert.to.number", "BigInt")
                v is Number -> return v.toDouble()
                v == null -> return +0.0
                Undefined.isUndefined(v) -> return Double.NaN
                v is String -> return toNumber(v)
                v is CharSequence -> return toNumber(v.toString())
                v is Boolean -> return if (v) 1.0 else +0.0
                isSymbol(v) -> throw typeErrorById("msg.not.a.number")
                v is Scriptable -> v = toPrimitive(v, NumberClass)
                // Upstream warns about a plain Java object here. There is no Java interop here.
                else -> return Double.NaN
            }
        }
    }

    public fun toInt32(value: Any?): Int {
        if (isInt(value)) return value as Int
        return toInt32(toNumber(value))
    }

    public fun toInt32(args: Array<Any?>, index: Int): Int =
        if (index < args.size) toInt32(args[index]) else 0

    /** What `Object.prototype.toString` gives for [obj]. */
    internal fun defaultObjectToString(obj: Scriptable?): String {
        if (obj == null) return "[object Null]"
        if (Undefined.isUndefined(obj)) return "[object Undefined]"
        // The built-in tag comes first (ECMA-262, 20.1.3.6): IsArray throws for a revoked proxy.
        val builtInTag = builtInTag(obj)
        // NOT_FOUND is not a CharSequence, so a missing tag needs no separate check.
        val tagValue = ScriptableObject.getProperty(obj, SymbolKey.TO_STRING_TAG)
        if (tagValue is CharSequence) return LimitedText(tagValue.length + 9).append("[object ").append(tagValue).append(']').toString()
        return "[object $builtInTag]"
    }

    /**
     * The tag of an object that brings none in `Symbol.toStringTag`. The kinds whose prototype has
     * one are plain objects without it. A class of the host keeps its own class name.
     */
    private fun builtInTag(obj: Scriptable): String = when (obj) {
        is NativeProxy -> if (NativeArray.isArray(obj)) "Array" else if (obj is Callable) "Function" else "Object"
        is BaseFunction -> "Function"
        is NativeMap, is NativeSet, is NativeWeakMap, is NativeWeakSet, is NativeWeakRef, is NativeFinalizationRegistry,
        is NativeDisposableStack,
        is NativePromise, is NativeSymbol, is NativeBigInt, is NativeMath, is NativeJSON, is NativeReflect, is NativeAtomics,
        is NativeArrayBuffer, is NativeArrayBufferView, is ES6Iterator, is ES6Generator,
        is NativeAsyncGenerator, is AsyncFromSyncIterator -> "Object"
        else -> obj.className
    }

    // ---- Wiring a new object into its scope ----------------------------------------------------

    public fun setFunctionProtoAndParent(
        fn: BaseFunction,
        cx: Context?,
        scope: Scriptable,
        es6GeneratorFunction: Boolean = false,
        asyncFunction: Boolean = false,
    ) {
        fn.parentScope = scope
        fn.prototype =
            if (asyncFunction && es6GeneratorFunction) TopLevel.getBuiltinPrototype(ScriptableObject.getTopLevelScope(scope), TopLevel.Builtins.AsyncGeneratorFunction)
            else if (asyncFunction) TopLevel.getBuiltinPrototype(ScriptableObject.getTopLevelScope(scope), TopLevel.Builtins.AsyncFunction)
            else if (es6GeneratorFunction) ScriptableObject.getGeneratorFunctionPrototype(scope)
            else ScriptableObject.getFunctionPrototype(scope)
        if (cx != null && cx.languageVersion >= Context.VERSION_ES6) {
            fn.setStandardPropertyAttributes(ScriptableObject.READONLY or ScriptableObject.DONTENUM)
        }
    }

    public fun setObjectProtoAndParent(obj: ScriptableObject, scope: Scriptable) {
        // Unlike a function, an object always hangs off the top scope.
        val top = ScriptableObject.getTopLevelScope(scope)
        obj.parentScope = top
        obj.prototype = ScriptableObject.getClassPrototype(top, obj.className)
    }

    public fun setBuiltinProtoAndParent(
        obj: ScriptableObject,
        scope: Scriptable,
        type: TopLevel.Builtins,
    ) {
        val top = ScriptableObject.getTopLevelScope(scope)
        obj.parentScope = top
        obj.prototype = TopLevel.getBuiltinPrototype(top, type)
    }

    // ---- The top call ------------------------------------------------------------------------

    /** The function `caller` and `arguments` throw through in strict mode. */
    private class ThrowTypeError(scope: Scriptable) : BaseFunction() {
        init {
            parentScope = ScriptableObject.getTopLevelScope(scope)
            prototype = ScriptableObject.getFunctionPrototype(scope)
            setAttributes("length", DONTENUM or PERMANENT or READONLY)
            setAttributes("name", DONTENUM or PERMANENT or READONLY)
            // arity and arguments go without the usual checks.
            map.compute(this, "arity", 0) { _, _, _, _, _ -> null }
            map.compute(this, "arguments", 0) { _, _, _, _, _ -> null }
            preventExtensions()
        }

        override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
            cx.withRealm(parentScope!!) { throw typeErrorById("msg.op.not.allowed") }

        override val isConstructor: Boolean get() = false
    }

    private val THROW_TYPE_ERROR_KEY = Any()

    public fun typeErrorThrower(cx: Context): BaseFunction = typeErrorThrower(getTopCallScope(cx))

    internal fun typeErrorThrower(scope: Scriptable): BaseFunction {
        val prototype = ScriptableObject.getFunctionPrototype(scope) as? ScriptableObject
            ?: return ThrowTypeError(scope) // Scopes without standard objects have no realm intrinsic.
        val existing = prototype.getAssociatedValue(THROW_TYPE_ERROR_KEY) as? BaseFunction
        if (existing != null) return existing
        return prototype.associateValue(THROW_TYPE_ERROR_KEY, ThrowTypeError(scope)) as BaseFunction
    }

    public fun hasTopCall(cx: Context): Boolean = cx.topCallScope != null

    public fun getTopCallScope(cx: Context): Scriptable = cx.topCallScope ?: throw IllegalStateException()

    internal fun findFunctionActivation(cx: Context, f: Function): NativeCall? {
        var call = cx.currentActivationCall
        while (call != null) {
            if (call.function === f) return call
            call = call.parentActivationCall
        }
        return null
    }

    public fun doTopCall(callable: Callable, cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
        doTopCall(callable, cx, scope, thisObj, args, cx.isTopLevelStrict)

    public fun doTopCall(script: Script, cx: Context, scope: Scriptable, thisObj: Scriptable): Any? =
        doTopCall(script, cx, scope, thisObj, cx.isTopLevelStrict)

    /** Runs [callable] as the outermost call, setting up and tearing down the top scope around it. */
    public fun doTopCall(callable: Callable, cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>, isTopLevelStrict: Boolean): Any? {
        check(cx.topCallScope == null)
        cx.topCallScope = ScriptableObject.getTopLevelScope(scope)
        cx.useDynamicScope = cx.hasFeature(Context.FEATURE_DYNAMIC_SCOPE)
        val previousTopLevelStrict = cx.isTopLevelStrict
        cx.isTopLevelStrict = isTopLevelStrict
        try {
            return cx.factory.doTopCall(callable, cx, scope, thisObj, args)
        } finally {
            cx.topCallScope = null
            cx.isTopLevelStrict = previousTopLevelStrict
            check(cx.currentActivationCall == null)
        }
    }

    public fun doTopCall(script: Script, cx: Context, scope: Scriptable, thisObj: Scriptable, isTopLevelStrict: Boolean): Any? {
        check(cx.topCallScope == null)
        cx.topCallScope = ScriptableObject.getTopLevelScope(scope)
        cx.useDynamicScope = cx.hasFeature(Context.FEATURE_DYNAMIC_SCOPE)
        val previousTopLevelStrict = cx.isTopLevelStrict
        cx.isTopLevelStrict = isTopLevelStrict
        try {
            return cx.factory.doTopCall(script, cx, scope, thisObj)
        } finally {
            cx.topCallScope = null
            cx.isTopLevelStrict = previousTopLevelStrict
            check(cx.currentActivationCall == null)
        }
    }

    // ---- apply and call ------------------------------------------------------------------------

    /** `Function.prototype.apply` and `call`, which differ only in how the arguments arrive. */
    public fun applyOrCall(isApply: Boolean, cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        val l = args.size
        val function = getCallable(thisObj)
        val callThis = getApplyOrCallThis(cx, scope, if (l == 0) null else args[0], l, function)
        val callArgs: Array<Any?> =
            if (isApply) {
                if (l <= 1) emptyArgs else getApplyArguments(cx, args[1])
            } else {
                if (l <= 1) emptyArgs else args.copyOfRange(1, l)
            }
        return function.call(cx, scope, callThis, callArgs)
    }

    internal fun getCallable(thisObj: Scriptable?): Callable {
        if (thisObj is Callable) return thisObj
        if (thisObj == null) throw notFunctionError(null, null)
        val value = thisObj.getDefaultValue(FunctionClass)
        if (value !is Callable) throw notFunctionError(value, thisObj)
        return value
    }

    public fun getApplyOrCallThis(cx: Context, scope: Scriptable, arg0: Any?, l: Int, target: Callable): Scriptable? {
        var callThis: Scriptable?
        if (cx.hasFeature(Context.FEATURE_OLD_UNDEF_NULL_THIS)) {
            // The old rule: a missing or null this becomes the global object for everyone.
            callThis = if (l != 0) toObjectOrNull(cx, arg0, scope) else null
            if (callThis == null) callThis = getTopCallScope(cx)
        } else {
            callThis =
                if (l != 0) {
                    if (Undefined.isUndefined(arg0)) Undefined.SCRIPTABLE_UNDEFINED else toReceiver(cx, arg0, scope)
                } else {
                    Undefined.SCRIPTABLE_UNDEFINED
                }
        }
        return callThis
    }

    internal fun getApplyArguments(cx: Context, arg1: Any?): Array<Any?> = when {
        arg1 == null || Undefined.isUndefined(arg1) -> emptyArgs
        arg1 is Scriptable && isObject(arg1) -> cx.getElements(arg1)
        else -> throw typeErrorById("msg.arg.isnt.array")
    }

    internal fun isArrayLike(obj: Scriptable?): Boolean =
        obj != null && (obj is NativeArray || obj is Arguments || ScriptableObject.hasProperty(obj, "length"))

    /** Calls [fun_] the way script would, with [thisArg] converted to an object. */
    public fun call(cx: Context, fun_: Any?, thisArg: Any?, args: Array<Any?>, scope: Scriptable): Any? {
        if (fun_ !is Function) throw notFunctionError(toString(fun_))
        val thisObj = toReceiver(cx, thisArg, scope) ?: throw undefCallError(null, "function")
        return fun_.call(cx, scope, thisObj, args)
    }

    public fun undefCallError(obj: Any?, id: Any?): RuntimeException =
        typeErrorById("msg.undef.method.call", propertyErrorValue(obj), propertyErrorValue(id))

    /**
     * The next index to try after an empty match. In unicode mode a surrogate pair counts as one
     * step, so an empty match never lands between the two halves.
     */
    public fun advanceStringIndex(string: String, index: Long, unicode: Boolean): Long {
        if (index > NativeNumber.MAX_SAFE_INTEGER) Kit.codeBug()
        if (!unicode) return index + 1
        if (index + 1 > string.length) return index + 1
        val cp = Characters.codePointAt(string, index.toInt())
        return index + Characters.charCount(cp)
    }

    /** Adds to the instruction budget and tells the context when the threshold is crossed. */
    public fun addInstructionCount(cx: Context, instructionsToAdd: Int) {
        cx.addInstructionCount(instructionsToAdd)
    }

    /**
     * CanonicalNumericIndexString (ECMAScript 2024, 7.1.21): the number a property name spells
     * exactly, or null. A typed array owns every such name, and only a valid index among them is an
     * element. "-0" is negative zero and "NaN" is NaN, both of them numeric names that are never a
     * valid index; upstream answered -Infinity for the first and null for the second.
     */
    public fun canonicalNumericIndexString(arg: String): Double? {
        if ("-0" == arg) return -0.0
        val num = toNumber(arg)
        return if (toString(num) == arg) num else null
    }

    /**
     * ToPropertyKey (ECMAScript 2015, 7.1.14), in the form the engine keys properties by: a symbol
     * stays a symbol, a name that is an array index becomes that index as an Int, and anything else
     * becomes a string. An object is converted once, with the string hint.
     */
    internal fun toPropertyKey(value: Any?): Any {
        if (isSymbol(value)) return value as Symbol
        val key = toPrimitive(value, StringClass)
        if (isSymbol(key)) return key as Symbol
        val id = toStringIdOrIndex(key)
        return id.stringId ?: id.index
    }

    /** ToIndex: a non-negative integer that fits the safe range, or a RangeError. */
    public fun toIndex(value: Any?): Int {
        if (Undefined.isUndefined(value)) return 0
        val integerIndex = toInteger(value)
        if (integerIndex < 0) throw rangeErrorById("msg.out.of.range.index", integerIndex)
        val index = if (integerIndex < NativeNumber.MAX_SAFE_INTEGER) integerIndex else NativeNumber.MAX_SAFE_INTEGER
        if (integerIndex != index) throw rangeErrorById("msg.out.of.range.index", integerIndex)
        return index.toInt()
    }

    public fun isArrayObject(obj: Any?): Boolean = obj is NativeArray || obj is Arguments

    /** True when an iterator result object says the iteration is over. */
    public fun isIteratorDone(cx: Context, result: Any?): Boolean {
        if (result !is Scriptable) return false
        return toBoolean(getObjectProp(result, ES6Iterator.DONE_PROPERTY, cx))
    }

    // ---- ToObject ------------------------------------------------------------------------------

    public fun toObject(scope: Scriptable, value: Any?): Scriptable {
        if (value is Scriptable && !Undefined.isUndefined(value)) return value
        return toObject(Context.getContext(), scope, value)
    }

    /** ToObject: wraps a primitive in its object, and refuses null and undefined. */
    public fun toObject(cx: Context, scope: Scriptable, value: Any?): Scriptable {
        if (value == null) throw typeErrorById("msg.null.to.object")
        if (Undefined.isUndefined(value)) throw typeErrorById("msg.undef.to.object")
        if (value is SymbolKey) {
            val result = NativeSymbol(value)
            setBuiltinProtoAndParent(result, scope, TopLevel.Builtins.Symbol)
            return result
        }
        if (value is Scriptable) return value
        if (value is CharSequence) {
            val result = NativeString(value)
            setBuiltinProtoAndParent(result, scope, TopLevel.Builtins.String)
            return result
        }
        if (cx.languageVersion >= Context.VERSION_ES6 && value is KBigInt) {
            val result = NativeBigInt(value)
            setBuiltinProtoAndParent(result, scope, TopLevel.Builtins.BigInt)
            return result
        }
        if (value is Number) {
            val result = NativeNumber(value.toDouble())
            setBuiltinProtoAndParent(result, scope, TopLevel.Builtins.Number)
            return result
        }
        if (value is Boolean) {
            val result = NativeBoolean(value)
            setBuiltinProtoAndParent(result, scope, TopLevel.Builtins.Boolean)
            return result
        }
        // Wrapping arbitrary Kotlin objects is LiveConnect territory and is not ported.
        throw errorWithClassName("msg.invalid.type", value)
    }

    public fun toObjectOrNull(cx: Context, obj: Any?): Scriptable? {
        if (obj == null || Undefined.isUndefined(obj)) return null
        if (obj is Scriptable) return obj
        return toObject(cx, getTopCallScope(cx), obj)
    }

    public fun toObjectOrNull(cx: Context, obj: Any?, scope: Scriptable): Scriptable? {
        if (obj == null || Undefined.isUndefined(obj)) return null
        if (obj is Scriptable) return obj
        return toObject(cx, scope, obj)
    }

    /**
     * ToObject for the receiver of a call. A primitive's wrapper is marked, so that strict code and
     * the built-ins get the primitive back (#78). An object passed on as a receiver loses its mark.
     */
    internal fun toReceiver(cx: Context, obj: Any?, scope: Scriptable): Scriptable? {
        if (obj is Scriptable) {
            takeReceiver(obj)
            return obj
        }
        return toObjectOrNull(cx, obj, scope)?.also { markReceiver(it) }
    }

    internal fun markReceiver(wrapper: Scriptable?) {
        when (wrapper) {
            is PrimitiveWrapper -> wrapper.isReceiver = true
            is NativeSymbol -> wrapper.isReceiver = true
        }
    }

    /** The primitive behind a marked receiver, which clears the mark, or null for anything else. */
    internal fun takeReceiver(thisObj: Any?): Any? = when {
        thisObj is PrimitiveWrapper && thisObj.isReceiver -> {
            thisObj.isReceiver = false
            thisObj.primitiveValue
        }
        thisObj is NativeSymbol && thisObj.isReceiver -> {
            thisObj.isReceiver = false
            thisObj.key
        }
        else -> null
    }

    /** [value] with a marked receiver replaced by its primitive. The mark stays, unlike in [takeReceiver]. */
    internal fun unwrapReceiver(value: Any?): Any? = when {
        value is PrimitiveWrapper && value.isReceiver -> value.primitiveValue
        value is NativeSymbol && value.isReceiver -> value.key
        else -> value
    }

    // ---- Small helpers the natives share ---------------------------------------------------------

    public fun toNumber(args: Array<Any?>, index: Int): Double =
        if (index < args.size) toNumber(args[index]) else Double.NaN

    /** ToUint16: the low 16 bits of ToInt32, as a char. */
    public fun toUint16(value: Any?): Char {
        val d = toNumber(value)
        return DoubleConversion.doubleToInt32(d).toChar()
    }

    public fun clamp(value: Int, min: Int, max: Int): Int = when {
        value < min -> min
        value > max -> max
        else -> value
    }

    public fun toString(args: Array<Any?>, index: Int): String =
        if (index < args.size) toString(args[index]) else "undefined"

    public fun toInteger(value: Any?): Double = toInteger(toNumber(value))

    public fun toInteger(args: Array<Any?>, index: Int): Double =
        if (index < args.size) toInteger(args[index]) else +0.0

    /** The longest string there is, in UTF-16 code units: V8's limit on a 64-bit machine. */
    internal const val MAX_STRING_LENGTH: Int = (1 shl 29) - 24

    /** Refuses a string of [length] code units when that is more than [MAX_STRING_LENGTH]. */
    internal fun checkStringLength(length: Double) {
        if (length > MAX_STRING_LENGTH) throw rangeError("Invalid string length")
    }

    public fun toLength(args: Array<Any?>, index: Int): Long {
        val len = toInteger(args, index)
        if (len <= 0.0) return 0
        return minOf(len, NativeNumber.MAX_SAFE_INTEGER).toLong()
    }

    public fun toLength(value: Any?): Long {
        val len = toInteger(value)
        if (len <= 0.0) return 0
        return minOf(len, NativeNumber.MAX_SAFE_INTEGER).toLong()
    }

    public fun toIntegerOrInfinity(value: Any?): Double {
        if (isInt(value)) return (value as Int).toDouble()
        return toIntegerOrInfinity(toNumber(value))
    }

    /** NaN and both zeros are +0, as the spec says. Upstream's truncate lets NaN and -0 through. */
    public fun toIntegerOrInfinity(d: Double): Double = if (d.isNaN() || d == 0.0) 0.0 else DoubleConversion.truncate(d) + 0.0

    public fun isNaN(n: Any?): Boolean = (n is Double && n.isNaN()) || (n is Float && n.isNaN())

    /** SameValue: `Object.is`. NaN equals NaN, and +0 and -0 differ. */
    public fun same(x: Any?, y: Any?): Boolean = AbstractEcmaObjectOperations.sameValue(x, y)

    /** SameValueZero: like [same], but +0 and -0 are equal. */
    public fun sameZero(x: Any?, y: Any?): Boolean {
        if (typeOf(x) != typeOf(y)) return false
        if (x is KBigInt) return pass(x) == y
        if (x is Number) {
            if (isNaN(x) && isNaN(y)) return true
            val dx = x.toDouble()
            if (y is Number) {
                val dy = y.toDouble()
                if ((dx == negativeZero && dy == 0.0) || (dx == 0.0 && dy == negativeZero)) return true
            }
            return eqNumber(dx, y)
        }
        return eq(x, y)
    }

    public fun getTopLevelProp(scope: Scriptable, id: String): Any? {
        val top = ScriptableObject.getTopLevelScope(scope)
        return ScriptableObject.getProperty(top, id)
    }

    internal fun isValidIdentifierName(s: String, cx: Context, isStrict: Boolean): Boolean {
        val l = s.length
        if (l == 0) return false
        for (i in 0 until l) {
            val c = s[i].code
            if (c == '$'.code || c == '_'.code) continue
            if (!(if (i == 0) Characters.isUnicodeIdentifierStart(c) else Characters.isUnicodeIdentifierPart(c))) return false
        }
        return !TokenStream.isKeyword(s, cx.languageVersion, isStrict)
    }

    /** `uneval`: source text that rebuilds [value]. */
    internal fun uneval(cx: Context, scope: Scriptable, value: Any?): String {
        if (value == null) return "null"
        if (Undefined.isUndefined(value)) return "undefined"
        if (value is CharSequence) {
            val escaped = escapeString(value.toString())
            val sb = StringBuilder(escaped.length + 2)
            sb.append('"')
            sb.append(escaped)
            sb.append('"')
            return sb.toString()
        }
        if (value is Number) {
            val d = value.toDouble()
            if (d == 0.0 && 1 / d < 0) return "-0"
            return toString(d)
        }
        if (value is Boolean || value is KBigInt) return toString(value)
        if (value is Scriptable) {
            // Wrapped Java objects won't have "toSource" and will report errors for get()s of
            // nonexistent name, so use has() first.
            if (ScriptableObject.hasProperty(value, "toSource")) {
                val v = ScriptableObject.getProperty(value, "toSource")
                if (v is Function) {
                    return toString(v.call(cx, scope, value, emptyArgs))
                }
            }
            return toString(value)
        }
        return value.toString()
    }

    /** `Object.prototype.toSource`: an object literal that rebuilds [thisObj]. */
    internal fun defaultObjectToSource(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): String {
        if (thisObj == null || Undefined.isUndefined(thisObj)) {
            throw typeErrorById("msg.called.null.or.undefined", "Object", "toSource")
        }
        val toplevel: Boolean
        val iterating: Boolean
        var cxIterating = cx.iterating
        if (cxIterating == null) {
            toplevel = true
            iterating = false
            cxIterating = mutableSetOf()
            cx.iterating = cxIterating
        } else {
            toplevel = false
            iterating = cxIterating.contains(thisObj)
        }
        val properties = ArrayList<String>()
        val descriptors = ArrayList<Pair<String, String>>()
        try {
            if (!iterating) {
                cxIterating.add(thisObj!!) // stop recursion
                for (id in thisObj.getIds()) {
                    if (id !is Int && id !is String) continue
                    cx.addInstructionCount(1)
                    val key = objectSourceKey(cx, id)
                    val descriptor = (thisObj as? ScriptableObject)?.getOwnPropertyDescriptor(cx, id)
                    if (descriptor?.isAccessorDescriptor == true) {
                        val getter = descriptor.getter
                        val setter = descriptor.setter
                        val hasGetter = getter !== Scriptable.NOT_FOUND && !Undefined.isUndefined(getter)
                        val hasSetter = setter !== Scriptable.NOT_FOUND && !Undefined.isUndefined(setter)
                        if ((hasGetter || hasSetter) &&
                            (!hasGetter || accessorHasLiteralSource(getter, 0)) &&
                            (!hasSetter || accessorHasLiteralSource(setter, 1))
                        ) {
                            if (hasGetter) properties.add("get $key" + (getter as JSFunction).descriptor.parametersAndBodySource)
                            if (hasSetter) properties.add("set $key" + (setter as JSFunction).descriptor.parametersAndBodySource)
                        } else {
                            // Arrow accessors and arbitrary callable parameter lists cannot be
                            // expressed with get/set syntax. Keep their slot in enumeration order.
                            properties.add(if (id == "__proto__") "$key(){}" else "$key:undefined")
                            val getSource = if (hasGetter) callableSource(cx, scope, getter) else "undefined"
                            val setSource = if (hasSetter) callableSource(cx, scope, setter) else "undefined"
                            descriptors.add(uneval(cx, scope, id.toString()) to
                                "{get:$getSource,set:$setSource," +
                                "enumerable:${descriptor.isEnumerable},configurable:${descriptor.isConfigurable}}")
                        }
                        continue
                    }
                    val value = if (thisObj is ScriptableObject) {
                        if (descriptor == null) Scriptable.NOT_FOUND else descriptor.value
                    } else if (id is Int) thisObj.get(id, thisObj) else thisObj.get(id as String, thisObj)
                    if (value === Scriptable.NOT_FOUND) continue
                    val method = (value as? JSFunction)?.let { methodSource(it, key) }
                    if (id == "__proto__" && method == null) {
                        // A method creates an own slot even for __proto__; replace it with the
                        // data descriptor without changing its place in enumeration order.
                        properties.add("$key(){}")
                        descriptors.add("'__proto__'" to "{value:" + uneval(cx, scope, value) +
                            ",writable:true,enumerable:true,configurable:true}")
                    } else properties.add(method ?: "$key:" + uneval(cx, scope, value))
                }
            }
        } finally {
            if (toplevel) cx.iterating = null
        }
        var source = properties.joinToString(", ", "{", "}")
        cx.chargeWork(source.length)
        for ((key, descriptor) in descriptors) {
            // Each round copies the whole text.
            cx.chargeWork(source.length)
            checkStringLength(source.length.toDouble())
            source = "Object.defineProperty($source,$key,$descriptor)"
        }
        return if (toplevel) "($source)" else source
    }

    private fun objectSourceKey(cx: Context, id: Any): String {
        if (id is Int) return id.toString()
        val name = id as String
        val quoted = "'" + escapeString(name, '\'') + "'"
        // A data property named __proto__ must not turn into the object-literal prototype setter.
        return if (name == "__proto__") "[$quoted]" else
            if (isValidIdentifierName(name, cx, cx.isStrictMode)) name else quoted
    }

    private fun methodSource(function: JSFunction, key: String): String? {
        if (function.homeObject == null || function.descriptor.isClassConstructor || function.descriptor.hasLexicalThis) return null
        val suffix = function.descriptor.parametersAndBodySource ?: return null
        val prefix = if (function.descriptor.isAsync) (if (function.descriptor.isES6Generator) "async *" else "async ") else
            if (function.descriptor.isES6Generator) "*" else ""
        return prefix + key + suffix
    }

    private fun accessorHasLiteralSource(value: Any?, parameterCount: Int): Boolean {
        val function = value as? JSFunction ?: return false
        val descriptor = function.descriptor
        return function.homeObject != null && !descriptor.hasLexicalThis && !descriptor.isES6Generator && !descriptor.isAsyncFunction &&
            !descriptor.hasRestArg && descriptor.paramCount == parameterCount &&
            descriptor.parametersAndBodySource != null
    }

    private fun callableSource(cx: Context, scope: Scriptable, value: Any?): String {
        val method = (value as? JSFunction)?.let { methodSource(it, "accessor") }
        return if (method != null) "({$method}).accessor" else uneval(cx, scope, value)
    }

    /**
     * Walks the iterable [arg1] and hands each `[key, value]` pair to [setter]. Returns false when
     * there is nothing to walk.
     */
    public fun loadFromIterable(cx: Context, scope: Scriptable, arg1: Any?, setter: (Any?, Any?) -> Unit): Boolean {
        if (arg1 == null || Undefined.isUndefined(arg1)) return false
        IteratorLikeIterable(cx, scope, callIterator(arg1, cx, scope)).use { it ->
            for (value in it) {
                if (value !is Scriptable || !isObject(value)) throw typeErrorById("msg.arg.not.object", typeOf(value))
                var finalKey = ScriptableObject.getProperty(value, 0)
                if (finalKey === Scriptable.NOT_FOUND) finalKey = Undefined.instance
                var finalVal = ScriptableObject.getProperty(value, 1)
                if (finalVal === Scriptable.NOT_FOUND) finalVal = Undefined.instance
                setter(finalKey, finalVal)
            }
        }
        return true
    }

    // ---- Making objects ------------------------------------------------------------------------

    public fun newObject(cx: Context, scope: Scriptable, constructorName: String, args: Array<Any?>?): Scriptable {
        val top = ScriptableObject.getTopLevelScope(scope)
        val ctor = getExistingCtor(cx, top, constructorName)
        return ctor.construct(cx, top, args ?: emptyArgs)
    }

    public fun newObject(ctor: Any?, cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable {
        if (ctor !is Constructable) throw notFunctionError(ctor)
        return ctor.construct(cx, scope, args)
    }

    /** The longest argument list taken from an array-like that only says how long it is. */
    private const val MAX_CLAIMED_ELEMENTS = 1 shl 23

    /** The elements of an array-like object, with holes read as `undefined`. */
    public fun getArrayElements(obj: Scriptable): Array<Any?> {
        val cx = Context.getContext()
        val longLen = NativeArray.getLengthProperty(cx, obj)
        // An array holds what it claims; anything else gets no memory for a length it made up.
        if (longLen > MAX_CLAIMED_ELEMENTS && (obj as? NativeArray)?.denseOnly != true) {
            throw rangeErrorById("msg.arraylength.bad")
        }
        val len = longLen.toInt()
        if (len == 0) return emptyArgs
        cx.chargeElements(len)
        return Array(len) { i ->
            val elem = ScriptableObject.getProperty(obj, i)
            if (elem === Scriptable.NOT_FOUND) Undefined.instance else elem
        }
    }

    // ---- Generated scripts ---------------------------------------------------------------------

    internal fun makeUrlForGeneratedScript(isEval: Boolean, masterScriptUrl: String?, masterScriptLine: Int): String =
        if (isEval) "$masterScriptUrl#$masterScriptLine(eval)" else "$masterScriptUrl#$masterScriptLine(Function)"

    internal fun isGeneratedScript(sourceUrl: String): Boolean =
        sourceUrl.contains("(eval)") || sourceUrl.contains("(Function)")

    /** Builds the global scope. */
    public fun initStandardObjects(cx: Context, scope: ScriptableObject?, sealed: Boolean): ScriptableObject =
        initSafeStandardObjects(cx, scope, sealed)

    public fun initSafeStandardObjects(cx: Context, scopeIn: ScriptableObject?, sealed: Boolean): ScriptableObject {
        // A TopLevel when none is given, as the doc of Context.initStandardObjects says; upstream
        // made a plain object.
        val scope = scopeIn ?: TopLevel()
        TopLevel.clearIntrinsics(scope)
        ScriptableObject.defineProperty(scope, "global", scope, ScriptableObject.DONTENUM)
        scope.associateValue(LIBRARY_SCOPE_KEY, scope)
        if (sealed) IntrinsicSealing.prepare(scope)
        // ClassCache and ConcurrentFactory are LiveConnect and threading support, neither ported.

        val function = BaseFunction.init(cx, scope, sealed)
        val obj = NativeObject.init(cx, scope, sealed)

        val objectPrototype = obj.prototypeProperty as ScriptableObject
        val functionPrototype = function.prototypeProperty as ScriptableObject

        // Function.prototype.__proto__ should be Object.prototype
        objectPrototype.prototype = null
        functionPrototype.prototype = objectPrototype
        // Set the prototype of the object passed in if need be
        function.prototype = functionPrototype
        obj.prototype = functionPrototype
        if (scope.prototype == null) scope.prototype = objectPrototype

        NativeError.init(scope, sealed)
        NativeGlobal.init(cx, scope, sealed)

        NativeArray.init(cx, scope, sealed)
        NativeString.init(scope, sealed)
        NativeBoolean.init(scope, sealed)
        NativeNumber.init(scope, sealed)
        NativeDate.init(scope, sealed)
        LazilyLoadedCtor(scope, "Math", sealed, Initializable { icx, s, sld -> NativeMath.init(icx, s, sld) })
        LazilyLoadedCtor(scope, "JSON", sealed, Initializable { icx, s, sld -> NativeJSON.init(icx, s, sld) })

        // Upstream also defines `With`, `Call` and `Script` here, for old embeddings.

        // Also installs the generator prototype, one or the other by language version.
        NativeIterator.init(cx, scope, sealed)
        NativeArrayIterator.init(scope, sealed)
        NativeStringIterator.init(scope, sealed)

        registerRegExp(cx, scope, sealed)
        // NativeJavaObject, NativeJavaMap, Continuation and E4X are out of scope.
        // The typed arrays are behind the same version gate upstream uses.
        if ((cx.languageVersion >= Context.VERSION_1_8 && cx.hasFeature(Context.FEATURE_V8_EXTENSIONS)) ||
            cx.languageVersion >= Context.VERSION_ES6
        ) {
            LazilyLoadedCtor(scope, "ArrayBuffer", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeArrayBuffer.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "SharedArrayBuffer", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeSharedArrayBuffer.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Atomics", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeAtomics.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Int8Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeInt8Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Uint8Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeUint8Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Uint8ClampedArray", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeUint8ClampedArray.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Int16Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeInt16Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Uint16Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeUint16Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Int32Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeInt32Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Uint32Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeUint32Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "BigInt64Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeBigInt64Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "BigUint64Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeBigUint64Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Float16Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeFloat16Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Float32Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeFloat32Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Float64Array", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeFloat64Array.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "DataView", sealed, Initializable { icx, s, sld -> io.github.yuroyami.kitejs.rhino.typedarrays.NativeDataView.init(icx, s, sld) })
        }

        if (cx.languageVersion >= Context.VERSION_ES6) {
            NativeSymbol.init(cx, scope, sealed)
            NativeCollectionIterator.init(scope, NativeSet.ITERATOR_TAG, sealed)
            NativeCollectionIterator.init(scope, NativeMap.ITERATOR_TAG, sealed)
            LazilyLoadedCtor(scope, "Map", sealed, Initializable { icx, s, sld -> NativeMap.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Promise", sealed, Initializable { icx, s, sld -> NativePromise.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Set", sealed, Initializable { icx, s, sld -> NativeSet.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Proxy", sealed, Initializable { icx, s, sld -> NativeProxy.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "Reflect", sealed, Initializable { icx, s, sld -> NativeReflect.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "BigInt", sealed, Initializable { icx, s, sld -> NativeBigInt.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "WeakMap", sealed, Initializable { icx, s, sld -> NativeWeakMap.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "WeakSet", sealed, Initializable { icx, s, sld -> NativeWeakSet.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "DisposableStack", sealed, Initializable { icx, s, sld -> NativeDisposableStack.init(icx, s, sld, isAsync = false) })
            LazilyLoadedCtor(scope, "AsyncDisposableStack", sealed, Initializable { icx, s, sld -> NativeDisposableStack.init(icx, s, sld, isAsync = true) })
            WebGlobals.init(scope, sealed)
            LazilyLoadedCtor(scope, "WeakRef", sealed, Initializable { icx, s, sld -> NativeWeakRef.init(icx, s, sld) })
            LazilyLoadedCtor(scope, "FinalizationRegistry", sealed, Initializable { icx, s, sld -> NativeFinalizationRegistry.init(icx, s, sld) })
        }

        // The intrinsics are cached for every global object, a TopLevel or not, and GeneratorFunction
        // is built along with them. Upstream did both for a TopLevel only, so in a plain scope
        // every generator function had a null prototype and no call, apply or bind, and a
        // replaced global changed what the engine made.
        TopLevel.cacheIntrinsics(scope, sealed)
        if (sealed) IntrinsicSealing.seal(scope, TopLevel.unnamedConstructors(scope))
        return scope
    }

    // ---- Regular expressions -------------------------------------------------------------------

    /**
     * The regexp engine, built on first use. Upstream discovers it through a service loader so the
     * regexp package can be left out of a build; there is one implementation here and no service
     * loader in common Kotlin, so it is simply constructed.
     */
    public fun getRegExpProxy(cx: Context): RegExpProxy? {
        var proxy = cx.regExpProxy
        if (proxy == null) {
            proxy = io.github.yuroyami.kitejs.rhino.regexp.RegExpImpl()
            cx.regExpProxy = proxy
        }
        return proxy
    }

    private fun registerRegExp(cx: Context, scope: ScriptableObject, sealed: Boolean) {
        getRegExpProxy(cx)?.register(scope, sealed)
    }

    public fun setRegExpProxy(cx: Context, proxy: RegExpProxy?) {
        cx.regExpProxy = proxy
    }

    public fun checkRegExpProxy(cx: Context): RegExpProxy =
        getRegExpProxy(cx) ?: throw typeErrorById("msg.no.regexp")

    // ---- Numbers -------------------------------------------------------------------------------

    public val NaNobj: Double = Double.NaN
    public val negativeZeroObj: Double = -0.0
    public val zeroObj: Double = 0.0

    /** The `+` operator applied to two values that both have to become strings. */
    public fun concat(lhs: Any?, rhs: Any?): Any {
        val rhsString = toString(rhs)
        val lhsString = toString(lhs)
        return ConsString(lhsString, rhsString)
    }

    /** Boxes a double, sharing one NaN. */
    public fun wrapNumber(x: Double): Number = if (x.isNaN()) NaNobj else x

    public fun wrapBoolean(b: Boolean): Boolean = b

    public fun wrapInt(i: Int): Int = i

    /**
     * `value is Int` that stays true to its name on Kotlin/JS, where every number passes the
     * `is Int` check. The extra test is free on the JVM, where an Int is always a whole number.
     */
    public fun isInt(value: Any?): Boolean {
        if (value !is Int) return false
        val d = value.toDouble()
        return d.toInt().toDouble() == d && d.toRawBits() != NEGATIVE_ZERO_BITS
    }

    private val NEGATIVE_ZERO_BITS = (-0.0).toRawBits()

    /**
     * A number or a bigint, read as a double. This is what upstream got for free from
     * `Number.doubleValue()` before bigints stopped being [Number].
     */
    public fun numericToDouble(value: Any?): Double = when (value) {
        is Double -> value
        is Int -> value.toDouble()
        is KBigInt -> value.toDouble()
        is Number -> value.toDouble()
        else -> toNumber(value)
    }

    /** ToNumeric: a number or a bigint. Not `Number`, because a bigint is not one. */
    public fun toNumeric(value: Any?): Any {
        val v = toPrimitive(value, NumberClass)
        if (v is Number || v is KBigInt) return v
        return toNumber(v)
    }

    public fun toCharSequence(value: Any?): CharSequence {
        // A String object can have a toString of its own, so it takes the way of any other object.
        return if (value is CharSequence) value else toString(value)
    }

    /** ToBigInt (ECMAScript 2020, 7.1.13): a bigint, a boolean or a string that spells an integer. */
    public fun toBigInt(value: Any?): KBigInt {
        val v = toPrimitive(value, NumberClass)
        if (v is KBigInt) return v
        // A Number is a TypeError here, even an integral one. Upstream converts it the way
        // BigInt() does, which lets `1` into a BigInt64Array and into BigInt.asIntN.
        if (v == null || Undefined.isUndefined(v) || v is Number) throw typeErrorById("msg.cant.convert.to.bigint", toString(v))
        if (v is CharSequence) return toBigInt(v.toString())
        if (v is Boolean) return if (v) KBigInt.ONE else KBigInt.ZERO
        if (isSymbol(v)) throw typeErrorById("msg.cant.convert.to.bigint", toString(v))
        throw errorWithClassName("msg.primitive.expected", v)
    }

    /**
     * What `BigInt(value)` makes of its argument: NumberToBigInt for a Number, which has to be an
     * integer, and [toBigInt] for anything else.
     */
    internal fun bigIntFromValue(value: Any?): KBigInt {
        val v = toPrimitive(value, NumberClass)
        if (v is Number) {
            val d = v.toDouble()
            if (d.isNaN() || d.isInfinite() || d != kotlin.math.floor(d)) {
                throw rangeErrorById("msg.cant.convert.to.bigint.isnt.integer", toString(v))
            }
            return KBigInt.fromDouble(d)
        }
        return toBigInt(v)
    }

    public fun toBigInt(s: String): KBigInt {
        val len = s.length
        var start = 0
        var startChar: Char
        while (true) {
            if (start == len) return KBigInt.ZERO
            startChar = s[start]
            if (!isStrWhiteSpaceChar(startChar.code)) break
            start++
        }
        var end = len - 1
        while (isStrWhiteSpaceChar(s[end].code)) end--
        if (startChar == '0' && start + 2 <= end) {
            val radixC = s[start + 1]
            val radix = when (radixC) {
                'x', 'X' -> 16
                'o', 'O' -> 8
                'b', 'B' -> 2
                else -> -1
            }
            if (radix != -1) {
                val body = s.substring(start + 2, end + 1)
                if (body.isEmpty() || body.any { it.code >= 128 || it.digitToIntOrNull(radix) == null }) throw syntaxErrorById("msg.bigint.bad.form")
                return parseBigIntOrThrow(body, radix)
            }
        }
        val sub = s.substring(start, end + 1)
        for (i in sub.length - 1 downTo 0) {
            val c = sub[i]
            if (i == 0 && (c == '+' || c == '-')) continue
            if (c in '0'..'9') continue
            throw syntaxErrorById("msg.bigint.bad.form")
        }
        return parseBigIntOrThrow(sub, 10)
    }

    /**
     * StringToBigInt owes the caller a JavaScript error, never a Kotlin one. The checks above miss
     * a string that is only a sign, so anything [KBigInt.parse] rejects is reported the same way.
     */
    private fun parseBigIntOrThrow(text: String, radix: Int): KBigInt {
        val digits = text.length - (text.indexOfFirst { it != '0' && it != '+' && it != '-' }).coerceAtLeast(0)
        val value = try {
            if (exceedsBigIntBits(digits, radix)) null else KBigInt.parse(text, radix, if (text.length < 1024) null else bigIntWork)
        } catch (e: ArithmeticException) {
            null
        }
        if (value == null || value.abs().bitLength() > MAX_BIGINT_BITS) throw syntaxErrorById("msg.bigint.bad.form")
        return value
    }

    public fun syntaxError(message: String): EcmaError = constructError("SyntaxError", message)

    public fun syntaxErrorById(messageId: String, vararg args: Any?): EcmaError = syntaxError(getMessageById(messageId, *args))

    public fun referenceError(message: String): EcmaError = constructError("ReferenceError", message)

    public fun referenceErrorById(messageId: String, vararg args: Any?): EcmaError = referenceError(getMessageById(messageId, *args))

    private fun bigIntOperand(): RuntimeException = typeErrorById("msg.cant.convert.to.number", "BigInt")

    // ---- Arithmetic ----------------------------------------------------------------------------

    /** Charges the budget for a long BigInt operation while it runs. */
    private val bigIntWork = BigIntWork { limbs -> Context.getCurrentContext()?.addInstructionCount(limbs / 32 + 1) }

    /** [bigIntWork] when [value] is long enough to need it. */
    private fun workOn(value: KBigInt): BigIntWork? = if (value.bitLength() < 4096) null else bigIntWork

    private fun workOn(a: KBigInt, b: KBigInt): BigIntWork? = workOn(a) ?: workOn(b)

    /** Charges for one pass over the limbs of [value]. */
    internal fun pass(value: KBigInt): KBigInt {
        Context.chargeLongWork(value.bitLength() / 32)
        return value
    }

    /** Whether two strings hold the same characters, which costs what reading them does. */
    internal fun sameText(x: CharSequence, y: CharSequence): Boolean {
        if (x.length != y.length) return false
        Context.chargeLongWork(x.length)
        return x.toString() == y.toString()
    }

    /** The `+` operator: string concatenation when either side is a string, addition otherwise. */
    public fun add(lval: Any?, rval: Any?, cx: Context): Any? {
        if (isInt(lval) && isInt(rval)) return add(lval as Int, rval as Int)
        if (lval is KBigInt && rval is KBigInt) return checked(pass(lval).add(pass(rval)))
        if (lval is Number && lval !is KBigInt && rval is Number && rval !is KBigInt) {
            return wrapNumber(lval.toDouble() + rval.toDouble())
        }
        val lprim = toPrimitive(lval)
        val rprim = toPrimitive(rval)
        if (lprim is CharSequence || rprim is CharSequence) {
            val lstr: CharSequence = if (lprim is CharSequence) lprim else toString(lprim)
            val rstr: CharSequence = if (rprim is CharSequence) rprim else toString(rprim)
            return ConsString(lstr, rstr)
        }
        val lnum = toNumeric(lprim)
        val rnum = toNumeric(rprim)
        if (lnum is KBigInt && rnum is KBigInt) return checked(pass(lnum).add(pass(rnum)))
        if (lnum is KBigInt || rnum is KBigInt) throw bigIntOperand()
        return numericToDouble(lnum) + numericToDouble(rnum)
    }

    public fun add(val1: CharSequence, val2: Any?): CharSequence = ConsString(val1, toCharSequence(val2))

    public fun add(val1: Any?, val2: CharSequence): CharSequence = ConsString(toCharSequence(val1), val2)

    /** Int plus Int, falling back to a double on overflow. */
    public fun add(i1: Int, i2: Int): Any {
        val r = i1.toLong() + i2.toLong()
        return if (r >= Int.MIN_VALUE && r <= Int.MAX_VALUE) r.toInt() else r.toDouble()
    }

    public fun subtract(i1: Int, i2: Int): Number {
        val r = i1.toLong() - i2.toLong()
        return if (r >= Int.MIN_VALUE && r <= Int.MAX_VALUE) r.toInt() else r.toDouble()
    }

    public fun multiply(i1: Int, i2: Int): Number {
        val r = i1.toLong() * i2.toLong()
        return if (r >= Int.MIN_VALUE && r <= Int.MAX_VALUE) r.toInt() else r.toDouble()
    }

    public fun subtract(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> checked(pass(val1).subtract(pass(val2)))
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        isInt(val1) && isInt(val2) -> subtract(val1 as Int, val2 as Int)
        else -> numericToDouble(val1) - numericToDouble(val2)
    }

    public fun multiply(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> {
            checkBigIntBits(val1.bitLength().toDouble() + val2.bitLength() - 1)
            checked(val1.multiply(val2, workOn(val1, val2)))
        }
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        isInt(val1) && isInt(val2) -> multiply(val1 as Int, val2 as Int)
        else -> numericToDouble(val1) * numericToDouble(val2)
    }

    public fun divide(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> {
            if (val2.isZero) throw rangeErrorById("msg.division.zero")
            val1.divide(val2, workOn(val1, val2))
        }
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        else -> numericToDouble(val1) / numericToDouble(val2)
    }

    public fun remainder(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> {
            if (val2.isZero) throw rangeErrorById("msg.division.zero")
            val1.remainder(val2, workOn(val1, val2))
        }
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        else -> numericToDouble(val1).rem(numericToDouble(val2))
    }

    public fun exponentiate(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> {
            if (val2.signum() == -1) throw rangeErrorById("msg.bigint.negative.exponent")
            bigIntPower(val1, val2)
        }
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        else -> ArmPow.pow(numericToDouble(val1), numericToDouble(val2))
    }

    /** The most bits a BigInt may have, which is V8's limit. */
    internal const val MAX_BIGINT_BITS: Int = 1 shl 30

    /** Refuses a BigInt of [bits] bits when that is more than [MAX_BIGINT_BITS]. */
    internal fun checkBigIntBits(bits: Double) {
        if (bits > MAX_BIGINT_BITS) throw rangeErrorById("msg.bigint.out.of.range.arithmetic")
    }

    /** [value], or a RangeError when it has more than [MAX_BIGINT_BITS] bits. */
    internal fun checked(value: KBigInt): KBigInt {
        if (value.bitLength() > MAX_BIGINT_BITS) checkBigIntBits(value.abs().bitLength().toDouble())
        return value
    }

    /** Whether [digits] digits in [radix], the first of them not zero, need more than [MAX_BIGINT_BITS] bits for sure. */
    internal fun exceedsBigIntBits(digits: Int, radix: Int): Boolean = (digits - 1) * kotlin.math.log2(radix.toDouble()) >= MAX_BIGINT_BITS

    /** `base ** exponent` for an exponent that is not negative. */
    private fun bigIntPower(base: KBigInt, exponent: KBigInt): KBigInt {
        if (exponent.isZero) return KBigInt.ONE
        if (base.abs() <= KBigInt.ONE) return if (base.signum() < 0 && !exponent.testBit(0)) KBigInt.ONE else base
        // A lower bound of the size, so that no result far past the limit is computed. It is within one
        // bit of the truth for a base of up to 1023 bits.
        val bits = base.abs().bitLength()
        val log = if (bits <= 1023) kotlin.math.log2(base.abs().toDouble()) else bits - 1.0
        checkBigIntBits(log * exponent.toDouble())
        return checked(base.pow(exponent.toInt(), if (log * exponent.toDouble() < 4096) null else bigIntWork))
    }

    /** `value << count` or `value >> count`, where a negative [count] shifts the other way. */
    private fun bigIntShift(value: KBigInt, count: KBigInt, left: Boolean): KBigInt {
        if (value.isZero || count.isZero) return value
        if (left == (count.signum() > 0)) {
            val bits = value.bitLength() + count.abs().toDouble()
            checkBigIntBits(bits)
            Context.chargeLongWork((bits / 32).toInt())
            return value.shiftLeft(count.abs().toInt())
        }
        if (count.abs().toDouble() >= value.bitLength()) return if (value.signum() < 0) KBigInt.ONE.negate() else KBigInt.ZERO
        return pass(value).shiftRight(count.abs().toInt())
    }

    public fun bitwiseAND(val1: Double, val2: Double): Double = (toInt32(val1) and toInt32(val2)).toDouble()

    public fun bitwiseAND(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> pass(val1).and(pass(val2))
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        isInt(val1) && isInt(val2) -> (val1 as Int) and (val2 as Int)
        else -> (toInt32(numericToDouble(val1)) and toInt32(numericToDouble(val2))).toDouble()
    }

    public fun bitwiseOR(val1: Double, val2: Double): Double = (toInt32(val1) or toInt32(val2)).toDouble()

    public fun bitwiseOR(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> pass(val1).or(pass(val2))
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        isInt(val1) && isInt(val2) -> (val1 as Int) or (val2 as Int)
        else -> (toInt32(numericToDouble(val1)) or toInt32(numericToDouble(val2))).toDouble()
    }

    public fun bitwiseXOR(val1: Double, val2: Double): Double = (toInt32(val1) xor toInt32(val2)).toDouble()

    public fun bitwiseXOR(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> pass(val1).xor(pass(val2))
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        isInt(val1) && isInt(val2) -> (val1 as Int) xor (val2 as Int)
        else -> (toInt32(numericToDouble(val1)) xor toInt32(numericToDouble(val2))).toDouble()
    }

    public fun leftShift(val1: Double, val2: Double): Double = (toInt32(val1) shl toInt32(val2)).toDouble()

    public fun leftShift(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> bigIntShift(val1, val2, left = true)
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        isInt(val1) && isInt(val2) -> (val1 as Int) shl (val2 as Int)
        else -> (toInt32(numericToDouble(val1)) shl toInt32(numericToDouble(val2))).toDouble()
    }

    public fun signedRightShift(val1: Double, val2: Double): Double = (toInt32(val1) shr toInt32(val2)).toDouble()

    public fun signedRightShift(val1: Any?, val2: Any?): Any = when {
        val1 is KBigInt && val2 is KBigInt -> bigIntShift(val1, val2, left = false)
        val1 is KBigInt || val2 is KBigInt -> throw bigIntOperand()
        isInt(val1) && isInt(val2) -> (val1 as Int) shr (val2 as Int)
        else -> (toInt32(numericToDouble(val1)) shr toInt32(numericToDouble(val2))).toDouble()
    }

    public fun bitwiseNOT(value: Any?): Any = when {
        value is KBigInt -> pass(value).not()
        isInt(value) -> (value as Int).inv()
        else -> toInt32(numericToDouble(value)).inv().toDouble()
    }

    public fun negate(value: Any?): Any {
        if (value is KBigInt) return pass(value).negate()
        if (isInt(value)) {
            val i = value as Int
            if (i == 0) return negativeZeroObj
            if (i > Int.MIN_VALUE && i < Int.MAX_VALUE) return -i
        }
        return -numericToDouble(value)
    }

    // ---- Comparison ----------------------------------------------------------------------------

    /** The `==` operator. */
    public fun eq(x: Any?, y: Any?): Boolean {
        if (x == null || Undefined.isUndefined(x)) {
            if (y == null || Undefined.isUndefined(y)) return true
            if (y is ScriptableObject) {
                val test = y.equivalentValuesInternal(x)
                if (test !== Scriptable.NOT_FOUND) return test as Boolean
            }
            return false
        }
        if (x is KBigInt) return eqBigInt(x, y)
        if (x is Number) return eqNumber(x.toDouble(), y)
        if (x === y) return true
        if (x is CharSequence) return eqString(x, y)
        if (x is Boolean) {
            if (y is Boolean) return x == y
            if (y is ScriptableObject) {
                val test = y.equivalentValuesInternal(x)
                if (test !== Scriptable.NOT_FOUND) return test as Boolean
            }
            return eqNumber(if (x) 1.0 else 0.0, y)
        }
        if (isSymbol(x) && isObject(y)) return eq(x, toPrimitive(y))
        if (x is Scriptable) {
            if (isSymbol(y) && isObject(x)) return eq(toPrimitive(x), y)
            if (y == null || Undefined.isUndefined(y)) {
                if (x is ScriptableObject) {
                    val test = x.equivalentValuesInternal(y)
                    if (test !== Scriptable.NOT_FOUND) return test as Boolean
                }
                return false
            }
            if (y is Scriptable) {
                if (x is ScriptableObject) {
                    val test = x.equivalentValuesInternal(y)
                    if (test !== Scriptable.NOT_FOUND) return test as Boolean
                }
                if (y is ScriptableObject) {
                    val test = y.equivalentValuesInternal(x)
                    if (test !== Scriptable.NOT_FOUND) return test as Boolean
                }
                if (x is Wrapper && y is Wrapper) {
                    val ux = x.unwrap()
                    val uy = y.unwrap()
                    return ux === uy || (isPrimitive(ux) && isPrimitive(uy) && eq(ux, uy))
                }
                return false
            }
            if (y is Boolean) {
                if (x is ScriptableObject) {
                    val test = x.equivalentValuesInternal(y)
                    if (test !== Scriptable.NOT_FOUND) return test as Boolean
                }
                return eqNumber(if (y) 1.0 else 0.0, x)
            }
            if (y is KBigInt) return eqBigInt(y, x)
            if (y is Number) return eqNumber(y.toDouble(), x)
            if (y is CharSequence) return eqString(y, x)
            return false
        }
        return x === y
    }

    public fun isPrimitive(obj: Any?): Boolean =
        obj == null || Undefined.isUndefined(obj) || obj is Number || obj is String || obj is Boolean

    internal fun eqNumber(x: Double, value: Any?): Boolean {
        var y = value
        while (true) {
            when {
                y == null || Undefined.isUndefined(y) -> return false
                y is KBigInt -> return eqBigInt(y, x)
                y is Number -> return x == y.toDouble()
                y is CharSequence -> return x == toNumber(y)
                y is Boolean -> return x == (if (y) 1.0 else +0.0)
                isSymbol(y) -> return false
                y is Scriptable -> {
                    if (y is ScriptableObject) {
                        val test = y.equivalentValuesInternal(wrapNumber(x))
                        if (test !== Scriptable.NOT_FOUND) return test as Boolean
                    }
                    y = toPrimitive(y)
                }
                else -> return false
            }
        }
    }

    internal fun eqBigInt(x: KBigInt, value: Any?): Boolean {
        var y = value
        while (true) {
            when {
                y == null || Undefined.isUndefined(y) -> return false
                y is KBigInt -> return x == y
                y is Number -> return eqBigInt(x, y.toDouble())
                y is CharSequence -> {
                    val biy = try { toBigInt(y) } catch (e: EcmaError) { return false }
                    return x == biy
                }
                y is Boolean -> return x == (if (y) KBigInt.ONE else KBigInt.ZERO)
                isSymbol(y) -> return false
                y is Scriptable -> {
                    if (y is ScriptableObject) {
                        val test = y.equivalentValuesInternal(x)
                        if (test !== Scriptable.NOT_FOUND) return test as Boolean
                    }
                    y = toPrimitive(y)
                }
                else -> return false
            }
        }
    }

    private fun eqBigInt(x: KBigInt, y: Double): Boolean {
        if (y.isNaN() || y.isInfinite()) return false
        if (kotlin.math.ceil(y) != y) return false
        return x.compareToDouble(y) == 0
    }

    private fun eqString(x: CharSequence, value: Any?): Boolean {
        var y = value
        while (true) {
            when {
                y == null || Undefined.isUndefined(y) -> return false
                y is CharSequence -> return sameText(x, y)
                y is KBigInt -> {
                    val bix = try { toBigInt(x.toString()) } catch (e: EcmaError) { return false }
                    return bix == y
                }
                y is Number -> return toNumber(x.toString()) == y.toDouble()
                y is Boolean -> return toNumber(x.toString()) == (if (y) 1.0 else 0.0)
                isSymbol(y) -> return false
                y is Scriptable -> {
                    if (y is ScriptableObject) {
                        val test = y.equivalentValuesInternal(x.toString())
                        if (test !== Scriptable.NOT_FOUND) return test as Boolean
                    }
                    y = toPrimitive(y)
                }
                else -> return false
            }
        }
    }

    /**
     * InstanceofOperator (ES 13.10.2): the target's `Symbol.hasInstance` decides, called with the
     * target as `this` and [a] as its argument, and only a target without one has to be callable
     * and is asked OrdinaryHasInstance. Upstream asked a function its prototype chain whatever it
     * defined, answered false for a primitive before looking, passed an object's method the
     * target itself in place of [a], and passed over a `Symbol.hasInstance` that was not callable
     *.
     */
    public fun instanceOf(a: Any?, b: Any?, cx: Context): Boolean {
        if (b !is Scriptable || isSymbol(b)) throw typeErrorById("msg.instanceof.not.object")
        // GetMethod. A host object that holds no symbols has no Symbol.hasInstance to find.
        val handler = if (b is SymbolScriptable) ScriptableObject.getProperty(b, SymbolKey.HAS_INSTANCE) else Scriptable.NOT_FOUND
        if (handler is Callable) {
            // Function.prototype[Symbol.hasInstance] is OrdinaryHasInstance, so it is not called.
            if (BaseFunction.isOrdinaryHasInstance(handler)) return ordinaryHasInstance(cx, b, a)
            val scope = (handler as? Function)?.declarationScope ?: ScriptableObject.getTopLevelScope(b)
            return toBoolean(handler.call(cx, scope, b, arrayOf(a)))
        }
        if (handler != null && handler !== Scriptable.NOT_FOUND && !Undefined.isUndefined(handler)) {
            throw notFunctionError(handler)
        }
        // The object's own [hasInstance] stands in for OrdinaryHasInstance, which is what a function
        // answers, so a host object keeps its say; the default throws for a target that cannot be
        // called.
        if (a is Scriptable && !isSymbol(a)) return b.hasInstance(a)
        if (b !is Callable) {
            // The legacy StopIteration cannot be called and answers by its class, which no
            // primitive has, so `e instanceof StopIteration` stays false for a thrown string.
            if (b is NativeIterator.StopIteration) return false
            throw typeErrorById("msg.instanceof.bad.target")
        }
        return ordinaryHasInstance(cx, b, a)
    }

    /**
     * OrdinaryHasInstance (ES 7.3.21): false for a [c] that cannot be called, `instanceof` of the
     * target for a bound function, false for an [o] that is not an object, and otherwise whether
     * [c]'s `prototype`, which has to be an object, is in [o]'s prototype chain.
     */
    internal fun ordinaryHasInstance(cx: Context, c: Any?, o: Any?): Boolean {
        if (c !is Callable) return false
        if (c is BoundFunction) return cx.builtIn { instanceOf(o, c.targetFunction, cx) }
        if (o !is Scriptable || isSymbol(o)) return false
        val proto = if (c is Scriptable) ScriptableObject.getProperty(c, "prototype") else Scriptable.NOT_FOUND
        if (proto !is Scriptable || !isObject(proto)) {
            throw typeErrorById("msg.instanceof.bad.prototype", (c as? BaseFunction)?.functionName ?: "unknown")
        }
        return jsDelegatesTo(o, proto)
    }

    public fun `in`(a: Any?, b: Any?, cx: Context): Boolean {
        if (a is PrivateName) return ClassRuntime.hasPrivateElement(b, a)
        if (b !is Scriptable) throw typeErrorById("msg.in.not.object")
        return hasObjectElem(b, a, cx)
    }

    /** The relational operators, [op] being one of GE, LE, GT and LT. */
    public fun compare(val1: Any?, val2: Any?, op: Int): Boolean {
        if (val1 is Number && val2 is Number) return compareNumeric(val1, val2, op)
        if (isSymbol(val1) || isSymbol(val2)) throw typeErrorById("msg.compare.symbol")
        val v1 = toPrimitive(val1, NumberClass)
        val v2 = toPrimitive(val2, NumberClass)
        if (v1 is CharSequence) {
            if (v2 is CharSequence) return compareText(v1, v2, op)
            if (v2 is KBigInt) {
                return try { compareTo(toBigInt(v1.toString()).compareTo(v2), op) } catch (e: EcmaError) { false }
            }
        }
        if (v1 is KBigInt && v2 is CharSequence) {
            return try { compareTo(v1.compareTo(toBigInt(v2.toString())), op) } catch (e: EcmaError) { false }
        }
        return compareNumeric(toNumeric(v1), toNumeric(v2), op)
    }

    /** The numeric half, where each side is already a number or a bigint. */
    public fun compareNumeric(val1: Any?, val2: Any?, op: Int): Boolean {
        if (val1 is KBigInt && val2 is KBigInt) return compareTo(pass(val1).compareTo(val2), op)
        if (val1 is KBigInt || val2 is KBigInt) {
            // A bigint against a double, with the infinities settled first.
            if (val1 is KBigInt) {
                val d = numericToDouble(val2)
                if (d.isNaN()) return false
                if (d == Double.POSITIVE_INFINITY) return op == Token.LE || op == Token.LT
                if (d == Double.NEGATIVE_INFINITY) return op == Token.GE || op == Token.GT
                return compareTo(val1.compareToDouble(d), op)
            }
            val d = numericToDouble(val1)
            if (d.isNaN()) return false
            if (d == Double.POSITIVE_INFINITY) return op == Token.GE || op == Token.GT
            if (d == Double.NEGATIVE_INFINITY) return op == Token.LE || op == Token.LT
            return compareTo(-(val2 as KBigInt).compareToDouble(d), op)
        }
        return compareTo(numericToDouble(val1), numericToDouble(val2), op)
    }

    private fun compareText(val1: CharSequence, val2: CharSequence, op: Int): Boolean {
        Context.chargeLongWork(minOf(val1.length, val2.length))
        return compareTo(val1.toString().compareTo(val2.toString()), op)
    }

    private fun compareTo(cmp: Int, op: Int): Boolean = when (op) {
        Token.GE -> cmp >= 0
        Token.LE -> cmp <= 0
        Token.GT -> cmp > 0
        Token.LT -> cmp < 0
        else -> throw Kit.codeBug()
    }

    internal fun compareTo(d1: Double, d2: Double, op: Int): Boolean = when (op) {
        Token.GE -> d1 >= d2
        Token.LE -> d1 <= d2
        Token.GT -> d1 > d2
        Token.LT -> d1 < d2
        else -> throw Kit.codeBug()
    }

    // ---- Property access from script ---------------------------------------------------------

    // A primitive's wrapper is marked, so a getter in strict code sees the primitive (#78).
    private fun asScriptableOrThrowUndefReadError(cx: Context, scope: Scriptable, obj: Any?, elem: Any?): Scriptable =
        (toObjectOrNull(cx, obj, scope) ?: throw undefReadError(obj, elem)).also { if (obj !is Scriptable) markReceiver(it) }

    /** GetV: a property of [value], read so that a getter in strict code sees a primitive `this`. */
    internal fun getV(cx: Context, scope: Scriptable, value: Any?, key: Any): Any? {
        val obj = toReceiver(cx, value, scope) ?: throw undefReadError(value, key)
        return if (key is Symbol) ScriptableObject.getProperty(obj, key) else ScriptableObject.getProperty(obj, key as String)
    }

    private fun asScriptableOrThrowUndefWriteError(cx: Context, scope: Scriptable, obj: Any?, elem: Any?, value: Any?): Scriptable =
        toObjectOrNull(cx, obj, scope) ?: throw undefWriteError(obj, elem, value)

    private fun verifyIsScriptableOrComplainWriteErrorInEs5Strict(obj: Any?, elem: Any?, value: Any?, cx: Context) {
        if (obj !is Scriptable && cx.isStrictMode && cx.languageVersion >= Context.VERSION_1_8) {
            throw undefWriteError(obj, elem, value)
        }
    }

    /**
     * PutValue on a primitive (ECMA-262, 6.2.5.6): its prototypes are searched for a setter or a
     * proxy, which get the primitive itself, and otherwise the write fails, in strict code with a
     * TypeError. Answers false when [obj] is undefined or null, or before ES6.
     */
    private fun setOnPrimitive(cx: Context, scope: Scriptable, obj: Any?, elem: Any?, value: Any?): Boolean {
        if (cx.languageVersion < Context.VERSION_ES6) {
            verifyIsScriptableOrComplainWriteErrorInEs5Strict(obj, elem, value, cx)
            return false
        }
        val wrapper = toObjectOrNull(cx, obj, scope) ?: return false
        if (!AbstractEcmaObjectOperations.set(cx, wrapper, toPropertyKey(elem), value, obj) && cx.isStrictMode) {
            throw undefWriteError(obj, elem, value)
        }
        return true
    }

    public fun undefReadError(obj: Any?, id: Any?): RuntimeException =
        typeErrorById("msg.undef.prop.read", propertyErrorValue(obj), propertyErrorValue(id))

    public fun undefWriteError(obj: Any?, id: Any?, value: Any?): RuntimeException =
        typeErrorById("msg.undef.prop.write", propertyErrorValue(obj), propertyErrorValue(id), propertyErrorValue(value))

    private fun undefDeleteError(obj: Any?, id: Any?): RuntimeException =
        typeErrorById("msg.undef.prop.delete", propertyErrorValue(obj), propertyErrorValue(id))

    /** Diagnostic text must not invoke object conversion hooks or inspect user properties. */
    private fun propertyErrorValue(value: Any?): String = when (value) {
        null -> "null"
        is String -> value
        is ConsString -> value.toString()
        is KBigInt -> bigIntToString(value, 10)
        is SymbolKey -> value.toString()
        is NativeSymbol -> value.toString()
        is PrivateName -> value.description
        is Boolean, is Byte, is Short, is Int, is Long, is Float, is Double -> toString(value)
        else -> if (Undefined.isUndefined(value)) "undefined" else "[object]"
    }

    public fun notFoundError(obj: Scriptable?, property: String): RuntimeException =
        constructError("ReferenceError", getMessageById("msg.is.not.defined", property))

    public fun notFunctionError(obj: Any?, value: Any?, propertyName: String): RuntimeException {
        var objString = toString(obj)
        if (obj is JSFunction) {
            // Show the head of the function's source, not the whole body.
            val paren = objString.indexOf(')')
            val curly = objString.indexOf('{', paren)
            if (curly > -1) objString = objString.substring(0, curly + 1) + "...}"
        }
        if (value === Scriptable.NOT_FOUND) return typeErrorById("msg.function.not.found.in", propertyName, objString)
        return typeErrorById("msg.isnt.function.in", propertyName, objString, typeOf(value))
    }

    public fun getObjectElem(obj: Any?, elem: Any?, cx: Context): Any? = getObjectElem(obj, elem, cx, getTopCallScope(cx))

    public fun getObjectElem(obj: Any?, elem: Any?, cx: Context, scope: Scriptable): Any? {
        // `o.#x` is compiled as an element access whose key is the Private Name.
        if (elem is PrivateName) return ClassRuntime.privateGet(cx, toObject(cx, scope, obj), elem)
        return getObjectElem(asScriptableOrThrowUndefReadError(cx, scope, obj, elem), elem, cx)
    }

    /** The receiver of a read through `super`: only a getter sees it, and strict code has any value as `this`. */
    private fun superReceiver(cx: Context, scope: Scriptable, thisObject: Any?): Scriptable =
        toReceiver(cx, thisObject, scope) ?: Undefined.SCRIPTABLE_UNDEFINED

    /** GetSuperValue for a `this` that is no object: a getter and a proxy trap see it as it is. */
    private fun getSuperOfPrimitive(cx: Context, superObject: Scriptable, key: Any, thisObject: Any?): Any? =
        AbstractEcmaObjectOperations.get(cx, superObject, key, if (Undefined.isUndefined(thisObject)) Undefined.instance else thisObject)

    public fun getSuperElem(superObject: Any?, elem: Any?, cx: Context, scope: Scriptable, thisObject: Any?): Any? {
        val superScriptable = asScriptableOrThrowUndefReadError(cx, scope, superObject, elem)
        if (!isObject(thisObject)) return getSuperOfPrimitive(cx, superScriptable, toPropertyKey(elem), thisObject)
        val thisScriptable = superReceiver(cx, scope, thisObject)
        return getSuperElem(elem, superScriptable, thisScriptable)
    }

    public fun getSuperElem(elem: Any?, superScriptable: Scriptable, thisScriptable: Scriptable): Any? {
        val key = elementKey(elem)
        val result = if (isSymbol(key)) {
            ScriptableObject.getSuperProperty(superScriptable, thisScriptable, key as Symbol)
        } else {
            val s = toStringIdOrIndex(key)
            if (s.stringId == null) ScriptableObject.getSuperProperty(superScriptable, thisScriptable, s.index)
            else ScriptableObject.getSuperProperty(superScriptable, thisScriptable, s.stringId)
        }
        return if (result === Scriptable.NOT_FOUND) Undefined.instance else result
    }

    public fun getObjectProp(obj: Any?, property: String, cx: Context): Any? = getObjectProp(obj, property, cx, getTopCallScope(cx))

    public fun getObjectProp(obj: Any?, property: String, cx: Context, scope: Scriptable): Any? =
        getObjectProp(asScriptableOrThrowUndefReadError(cx, scope, obj, property), property, cx)

    public fun getObjectProp(obj: Scriptable, property: String, cx: Context): Any? {
        val result = ScriptableObject.getProperty(obj, property)
        if (result === Scriptable.NOT_FOUND) {
            if (cx.hasFeature(Context.FEATURE_STRICT_MODE)) {
                Context.reportWarning(getMessageById("msg.ref.undefined.prop", property))
            }
            return Undefined.instance
        }
        return result
    }

    public fun getObjectPropNoWarn(obj: Any?, property: String, cx: Context): Any? =
        getObjectPropNoWarn(obj, property, cx, getTopCallScope(cx))

    public fun getObjectPropNoWarn(obj: Any?, property: String, cx: Context, scope: Scriptable): Any? {
        val sobj = asScriptableOrThrowUndefReadError(cx, scope, obj, property)
        val result = ScriptableObject.getProperty(sobj, property)
        return if (result === Scriptable.NOT_FOUND) Undefined.instance else result
    }

    public fun getSuperProp(superObject: Any?, property: String, cx: Context, scope: Scriptable, thisObject: Any?, noWarn: Boolean): Any? {
        val superScriptable = asScriptableOrThrowUndefReadError(cx, scope, superObject, property)
        if (!isObject(thisObject)) return getSuperOfPrimitive(cx, superScriptable, property, thisObject)
        val thisScriptable = superReceiver(cx, scope, thisObject)
        return getSuperProp(superScriptable, thisScriptable, property, cx, noWarn)
    }

    private fun getSuperProp(superScriptable: Scriptable, thisScriptable: Scriptable, property: String, cx: Context, noWarn: Boolean): Any? {
        val result = ScriptableObject.getSuperProperty(superScriptable, thisScriptable, property)
        if (result === Scriptable.NOT_FOUND) {
            if (noWarn) return Undefined.instance
            if (cx.hasFeature(Context.FEATURE_STRICT_MODE)) {
                Context.reportWarning(getMessageById("msg.ref.undefined.prop", property))
            }
            return Undefined.instance
        }
        return result
    }

    public fun getObjectIndex(obj: Any?, dblIndex: Double, cx: Context): Any? = getObjectIndex(obj, dblIndex, cx, getTopCallScope(cx))

    public fun getObjectIndex(obj: Any?, dblIndex: Double, cx: Context, scope: Scriptable): Any? {
        val sobj = asScriptableOrThrowUndefReadError(cx, scope, obj, dblIndex)
        val index = dblIndex.toInt()
        if (index.toDouble() == dblIndex && index >= 0) return getObjectIndex(sobj, index, cx)
        return getObjectProp(sobj, toString(dblIndex), cx)
    }

    public fun getObjectIndex(obj: Scriptable, index: Int, cx: Context): Any? {
        val result = ScriptableObject.getProperty(obj, index)
        return if (result === Scriptable.NOT_FOUND) Undefined.instance else result
    }

    public fun getSuperIndex(superObject: Any?, dblIndex: Double, cx: Context, scope: Scriptable, thisObject: Any?): Any? {
        val superScriptable = asScriptableOrThrowUndefReadError(cx, scope, superObject, dblIndex)
        if (!isObject(thisObject)) return getSuperOfPrimitive(cx, superScriptable, toPropertyKey(dblIndex), thisObject)
        val thisScriptable = superReceiver(cx, scope, thisObject)
        val index = dblIndex.toInt()
        if (index.toDouble() == dblIndex && index >= 0) {
            val result = ScriptableObject.getSuperProperty(superScriptable, thisScriptable, index)
            return if (result === Scriptable.NOT_FOUND) Undefined.instance else result
        }
        return getSuperProp(superScriptable, thisScriptable, toString(dblIndex), cx, false)
    }

    public fun setObjectElem(obj: Any?, elem: Any?, value: Any?, cx: Context): Any? = setObjectElem(obj, elem, value, cx, getTopCallScope(cx))

    public fun setObjectElem(obj: Any?, elem: Any?, value: Any?, cx: Context, scope: Scriptable): Any? {
        if (elem is PrivateName) {
            ClassRuntime.privateSet(cx, toObject(cx, scope, obj), elem, value)
            return value
        }
        if (obj !is Scriptable && setOnPrimitive(cx, scope, obj, elem, value)) return value
        return setObjectElem(asScriptableOrThrowUndefWriteError(cx, scope, obj, elem, value), elem, value, cx)
    }

    public fun setObjectElem(obj: Scriptable, elem: Any?, value: Any?, cx: Context): Any? {
        val key = elementKey(elem)
        if (isSymbol(key)) {
            ScriptableObject.putProperty(obj, key as Symbol, value)
        } else {
            val s = toStringIdOrIndex(key)
            if (s.stringId == null) ScriptableObject.putProperty(obj, s.index, value)
            else ScriptableObject.putProperty(obj, s.stringId, value)
        }
        return value
    }

    /**
     * PutValue on a super reference (ECMA-262, 6.2.5.6): [[Set]] of the home object's prototype
     * with [thisObject] as the receiver, so a proxy or a typed array on the way takes the write.
     * Upstream looked the property up and then wrote to the receiver.
     */
    private fun setSuper(superObject: Any?, elem: Any?, value: Any?, cx: Context, scope: Scriptable, thisObject: Any?): Any? {
        val superScriptable = asScriptableOrThrowUndefWriteError(cx, scope, superObject, elem, value)
        val key = toPropertyKey(elem)
        val receiver = if (Undefined.isUndefined(thisObject)) Undefined.instance else thisObject
        if (!AbstractEcmaObjectOperations.set(cx, superScriptable, key, value, receiver) && cx.isStrictMode) {
            throw typeErrorById("msg.modify.readonly", key.toString())
        }
        return value
    }

    public fun setSuperElem(superObject: Any?, elem: Any?, value: Any?, cx: Context, scope: Scriptable, thisObject: Any?): Any? =
        setSuper(superObject, elem, value, cx, scope, thisObject)

    public fun setSuperElem(superScriptable: Scriptable, thisScriptable: Scriptable, elem: Any?, value: Any?, cx: Context): Any? {
        val key = elementKey(elem)
        if (isSymbol(key)) {
            ScriptableObject.putSuperProperty(superScriptable, thisScriptable, key as Symbol, value)
        } else {
            val s = toStringIdOrIndex(key)
            if (s.stringId == null) ScriptableObject.putSuperProperty(superScriptable, thisScriptable, s.index, value)
            else ScriptableObject.putSuperProperty(superScriptable, thisScriptable, s.stringId, value)
        }
        return value
    }

    public fun setObjectProp(obj: Any?, property: String, value: Any?, cx: Context): Any? = setObjectProp(obj, property, value, cx, getTopCallScope(cx))

    public fun setObjectProp(obj: Any?, property: String, value: Any?, cx: Context, scope: Scriptable): Any? {
        if (obj !is Scriptable && setOnPrimitive(cx, scope, obj, property, value)) return value
        return setObjectProp(asScriptableOrThrowUndefWriteError(cx, scope, obj, property, value), property, value, cx)
    }

    public fun setObjectProp(obj: Scriptable, property: String, value: Any?, cx: Context): Any? {
        ScriptableObject.putProperty(obj, property, value)
        return value
    }

    public fun setSuperProp(superObject: Any?, property: String, value: Any?, cx: Context, scope: Scriptable, thisObject: Any?): Any? =
        setSuper(superObject, property, value, cx, scope, thisObject)

    public fun setObjectIndex(obj: Any?, dblIndex: Double, value: Any?, cx: Context): Any? = setObjectIndex(obj, dblIndex, value, cx, getTopCallScope(cx))

    public fun setObjectIndex(obj: Any?, dblIndex: Double, value: Any?, cx: Context, scope: Scriptable): Any? {
        if (obj !is Scriptable && setOnPrimitive(cx, scope, obj, dblIndex, value)) return value
        val sobj = asScriptableOrThrowUndefWriteError(cx, scope, obj, dblIndex, value)
        val index = dblIndex.toInt()
        if (index.toDouble() == dblIndex && index >= 0) return setObjectIndex(sobj, index, value, cx)
        return setObjectProp(sobj, toString(dblIndex), value, cx)
    }

    public fun setObjectIndex(obj: Scriptable, index: Int, value: Any?, cx: Context): Any? {
        ScriptableObject.putProperty(obj, index, value)
        return value
    }

    public fun setSuperIndex(superObject: Any?, dblIndex: Double, value: Any?, cx: Context, scope: Scriptable, thisObject: Any?): Any? =
        setSuper(superObject, dblIndex, value, cx, scope, thisObject)

    public fun deleteObjectElem(target: Scriptable, elem: Any?, cx: Context): Boolean {
        if (target is NativeProxy) return target.deleteOrThrow(toPropertyKey(elem))
        val key = elementKey(elem)
        if (isSymbol(key)) {
            val so = ScriptableObject.ensureSymbolScriptable(target)
            val sym = key as Symbol
            so.delete(sym)
            return !so.has(sym, target)
        }
        val s = toStringIdOrIndex(key)
        if (s.stringId == null) {
            target.delete(s.index)
            return !target.has(s.index, target)
        }
        target.delete(s.stringId)
        return !target.has(s.stringId, target)
    }

    public fun hasObjectElem(target: Scriptable, elem: Any?, cx: Context): Boolean {
        val key = elementKey(elem)
        if (isSymbol(key)) return ScriptableObject.hasProperty(target, key as Symbol)
        val s = toStringIdOrIndex(key)
        return if (s.stringId == null) ScriptableObject.hasProperty(target, s.index)
        else ScriptableObject.hasProperty(target, s.stringId)
    }

    public fun refGet(ref: Ref, cx: Context): Any? = ref.get(cx)

    public fun refSet(ref: Ref, value: Any?, cx: Context): Any? = refSet(ref, value, cx, getTopCallScope(cx))

    public fun refSet(ref: Ref, value: Any?, cx: Context, scope: Scriptable): Any? = ref.set(cx, scope, value)

    public fun refDel(ref: Ref, cx: Context): Any? = wrapBoolean(ref.delete(cx))

    public fun specialRef(obj: Any?, specialProperty: String, cx: Context): Ref = specialRef(obj, specialProperty, cx, getTopCallScope(cx))

    public fun specialRef(obj: Any?, specialProperty: String, cx: Context, scope: Scriptable): Ref =
        SpecialRef.createSpecial(cx, scope, obj, specialProperty)

    public fun delete(obj: Any?, id: Any?, cx: Context): Any? = delete(obj, id, cx, false)

    public fun delete(obj: Any?, id: Any?, cx: Context, isName: Boolean): Any? = delete(obj, id, cx, getTopCallScope(cx), isName)

    public fun delete(obj: Any?, id: Any?, cx: Context, scope: Scriptable, isName: Boolean): Any? {
        val sobj = toObjectOrNull(cx, obj, scope)
        if (sobj == null) {
            if (isName) return true
            throw undefDeleteError(obj, id)
        }
        if (isName) {
            // The bindings of a block or a catch clause are permanent.
            var s: Scriptable? = scope
            while (s != null) {
                if (s is NativeWith && s.prototype === sobj) {
                    if (!s.isObjectEnvironment) return false
                    break
                }
                s = s.parentScope
            }
        }
        return wrapBoolean(deleteObjectElem(sobj, id, cx))
    }

    // ---- Names and scopes ----------------------------------------------------------------------

    /** Looks [name] up through the scope chain, the way a bare identifier does. */
    public fun name(cx: Context, scope: Scriptable, name: String): Any? {
        val parent = scope.parentScope
        if (parent == null) {
            val result = topScopeName(cx, scope, name)
            if (result === Scriptable.NOT_FOUND) throw notFoundError(scope, name)
            return result
        }
        return nameOrFunction(cx, scope, parent, name, false, false)
    }

    /** Finds the object in the scope chain that holds [id], for an assignment. Null if none does. */
    public fun bind(cx: Context, scope: Scriptable, id: String): Scriptable? {
        var s = scope
        while (true) {
            val parent = s.parentScope ?: return bindTop(cx, s, id)
            if (s is NativeWith) {
                val withObj = s.prototype!!
                if (scopeHasBinding(s, id)) return withObj
            } else if (ScriptableObject.hasProperty(s, id)) return s
            s = parent
        }
    }

    private fun bindTop(cx: Context, scope: Scriptable, id: String): Scriptable? {
        var s = scope
        if (cx.useDynamicScope) s = checkDynamicScope(cx.topCallScope!!, s)
        return if (ScriptableObject.hasProperty(s, id)) s else null
    }

    public fun setName(bound: Scriptable?, value: Any?, cx: Context, scope: Scriptable, id: String): Any? {
        if (bound != null) {
            checkInitialized(bound, id)
            checkNotConstBinding(bound, id)
            // SetMutableBinding asks HasProperty before the write (ECMAScript 2015, 8.1.1.2.5);
            // outside strict code only a proxy can observe that.
            if (bound is NativeProxy) ScriptableObject.hasProperty(bound, id)
            ScriptableObject.putProperty(bound, id, value)
        } else {
            // Assigning to a name nothing declares creates a global.
            if (cx.hasFeature(Context.FEATURE_STRICT_MODE) || cx.hasFeature(Context.FEATURE_STRICT_VARS)) {
                Context.reportWarning(getMessageById("msg.assn.create.strict", id))
            }
            var b = ScriptableObject.getTopLevelScope(scope)
            if (cx.useDynamicScope) b = checkDynamicScope(cx.topCallScope!!, b)
            b.put(id, b, value)
        }
        return value
    }

    public fun strictSetName(bound: Scriptable?, value: Any?, cx: Context, scope: Scriptable, id: String): Any? {
        if (bound != null) {
            checkInitialized(bound, id)
            checkNotConstBinding(bound, id)
            // A binding that disappeared after it was resolved, deleted by the right-hand side or
            // by an @@unscopables getter, is a ReferenceError in strict code (ECMAScript 2015,
            // 8.1.1.2.5). Upstream recreated it.
            if (!ScriptableObject.hasProperty(bound, id)) throw notFoundError(bound, id)
            ScriptableObject.putProperty(bound, id, value)
            return value
        }
        throw constructError("ReferenceError", "Assignment to undefined \"$id\" in strict mode")
    }

    /**
     * The temporal dead zone of a `let`, `const` or class binding (ECMAScript 2015, 13.3.1): its
     * name cannot be read or written until its declaration has run, and GetBindingValue and
     * SetMutableBinding throw a ReferenceError until then (8.1.1.1.5, 8.1.1.1.6; #137).
     */
    internal fun uninitializedError(name: String): EcmaError =
        constructError("ReferenceError", "Cannot access '$name' before initialization")

    private fun checkInitialized(bound: Scriptable, id: String) {
        if (bound is ScriptableObject && bound.isUninitializedBinding(id)) throw uninitializedError(id)
    }

    /** The declaration's own initialization of a lexical binding, which its dead zone lets through. */
    internal fun initLexical(bound: Scriptable?, value: Any?, cx: Context, scope: Scriptable, id: String): Any? {
        if (bound == null) return setName(null, value, cx, scope, id)
        ScriptableObject.putProperty(bound, id, value)
        return value
    }

    /** Starts the dead zone of the lexical binding [id] that [bound] holds, as entering its scope does. */
    internal fun resetLexical(bound: Scriptable?, id: String) {
        if (bound is ScriptableObject) bound.resetLexicalBinding(id)
    }

    /**
     * ECMAScript 2015, 8.1.1.1.5: assigning to an immutable binding is a TypeError whatever the
     * mode. Upstream lets it pass silently outside strict mode, and in strict code run by `eval`
     *. The message is the one upstream's strict mode gives for the same write.
     */
    private fun checkNotConstBinding(bound: Scriptable, id: String) {
        if (isConstBinding(bound, id)) throw constAssignError(id)
    }

    /**
     * Whether [id] is a const binding held by [holder]. A block's scope object, such as the one a
     * loop gives each pass, sits behind a NativeWith on the scope chain, so that is looked through.
     */
    private fun isConstBinding(holder: Scriptable, id: String): Boolean {
        val target = if (holder is NativeWith) holder.prototype else holder
        return target is ScriptableObject && target.isConstBinding(id)
    }

    internal fun constAssignError(id: String): EcmaError = typeErrorById("msg.modify.readonly", id)

    /**
     * Binds a const that a loop declares, on each pass: ECMAScript 2015, 13.7.5.13 gives every
     * iteration a binding of its own, so the value from an earlier pass must not stand.
     */
    internal fun initConst(bound: Scriptable, value: Any?, id: String): Any? {
        if (bound is ScriptableObject) bound.initConstBinding(id, value) else bound.put(id, bound, value)
        return value
    }

    public fun setConst(bound: Scriptable, value: Any?, cx: Context, id: String): Any? {
        ScriptableObject.putConstProperty(bound, id, value)
        return value
    }

    private fun nameOrFunction(cx: Context, scope: Scriptable, parentScope: Scriptable, name: String, asFunctionCall: Boolean, isOptionalChainingCall: Boolean): Any? {
        var s = scope
        var parent: Scriptable? = parentScope
        var result: Any?
        // Only meaningful when asFunctionCall is true.
        var thisObj: Scriptable = Undefined.SCRIPTABLE_UNDEFINED
        while (true) {
            if (s is NativeWith) {
                val withObj = s.prototype!!
                if (scopeHasBinding(s, name)) {
                    result = withGetBindingValue(cx, withObj, name)
                    if (s.isObjectEnvironment) thisObj = withObj
                    break
                }
            } else if (s is NativeCall) {
                result = s.get(name, s)
                if (result !== Scriptable.NOT_FOUND) {
                    break
                }
            } else {
                result = ScriptableObject.getProperty(s, name)
                if (result !== Scriptable.NOT_FOUND) {
                    break
                }
            }
            s = parent!!
            parent = parent.parentScope
            if (parent == null) {
                result = topScopeName(cx, s, name)
                if (result === Scriptable.NOT_FOUND) throw notFoundError(s, name)
                break
            }
        }
        if (result === UniqueTag.UNINITIALIZED) throw uninitializedError(name)
        if (asFunctionCall) {
            if (result !is Callable) {
                if (isOptionalChainingCall && (result === Scriptable.NOT_FOUND || result == null || Undefined.isUndefined(result))) {
                    storeScriptable(cx, null)
                    return null
                }
                throw notFunctionError(result, name)
            }
            storeScriptable(cx, thisObj)
        }
        return result
    }

    private fun nameOrFunction(cx: Context, scope: Scriptable, parentScope: Scriptable, name: String, isOptionalChainingCall: Boolean): LookupResult? {
        var s = scope
        var parent: Scriptable? = parentScope
        var result: Any?
        var thisObj: Scriptable = Undefined.SCRIPTABLE_UNDEFINED
        while (true) {
            if (s is NativeWith) {
                val withObj = s.prototype!!
                if (scopeHasBinding(s, name)) {
                    result = withGetBindingValue(cx, withObj, name)
                    if (s.isObjectEnvironment) thisObj = withObj
                    break
                }
            } else if (s is NativeCall) {
                result = s.get(name, s)
                if (result !== Scriptable.NOT_FOUND) {
                    break
                }
            } else {
                result = ScriptableObject.getProperty(s, name)
                if (result !== Scriptable.NOT_FOUND) {
                    break
                }
            }
            s = parent!!
            parent = parent.parentScope
            if (parent == null) {
                result = topScopeName(cx, s, name)
                if (result === Scriptable.NOT_FOUND) throw notFoundError(s, name)
                break
            }
        }
        if (result === UniqueTag.UNINITIALIZED) throw uninitializedError(name)
        if (result !is Callable && isOptionalChainingCall && (result === Scriptable.NOT_FOUND || result == null || Undefined.isUndefined(result))) {
            return null
        }
        return LookupResult(result, thisObj, name)
    }

    private fun topScopeName(cx: Context, scope: Scriptable, name: String): Any? {
        var s = scope
        if (cx.useDynamicScope) s = checkDynamicScope(cx.topCallScope!!, s)
        return ScriptableObject.getProperty(s, name)
    }

    /**
     * HasBinding of the object environment a `with` statement makes (ECMAScript 2015,
     * 8.1.1.2.1): the object has the property and its @@unscopables does not block the name.
     * Upstream read the property instead and took anything but NOT_FOUND as a binding, which a
     * proxy answering undefined for a missing name defeats, and never looked at @@unscopables,
     * so `with ([]) { keys }` found Array.prototype.keys. Catch and block scopes sit behind
     * a NativeWith too, but their binding objects have no prototype and no @@unscopables, so for
     * them the check is one missed lookup.
     */
    private fun withHasBinding(withObj: Scriptable, name: String): Boolean {
        if (!ScriptableObject.hasProperty(withObj, name)) return false
        val unscopables = ScriptableObject.getProperty(withObj, SymbolKey.UNSCOPABLES)
        if (!isObject(unscopables)) return true
        val blocked = ScriptableObject.getProperty(unscopables as Scriptable, name)
        return blocked === Scriptable.NOT_FOUND || !toBoolean(blocked)
    }

    private fun scopeHasBinding(scope: NativeWith, name: String): Boolean {
        val holder = scope.prototype!!
        return if (scope.isObjectEnvironment) withHasBinding(holder, name) else holder.has(name, holder)
    }

    /**
     * GetBindingValue of a `with` environment whose HasBinding answered true (ECMAScript 2015,
     * 8.1.1.2.6). It asks HasProperty again, which only a proxy can observe, so only a proxy is
     * asked; for any other object a property that is gone reads as NOT_FOUND. A binding deleted
     * in between, by an @@unscopables getter, is undefined, or a ReferenceError in strict code.
     */
    private fun withGetBindingValue(cx: Context, withObj: Scriptable, name: String): Any? {
        val value = if (withObj is NativeProxy && !ScriptableObject.hasProperty(withObj, name)) {
            Scriptable.NOT_FOUND
        } else {
            ScriptableObject.getProperty(withObj, name)
        }
        if (value !== Scriptable.NOT_FOUND) return value
        if (cx.isStrictMode) throw notFoundError(withObj, name)
        return Undefined.instance
    }

    /** With dynamic scope on, a lookup that reached the static top may continue into the dynamic one. */
    internal fun checkDynamicScope(possibleDynamicScope: Scriptable, staticTopScope: Scriptable): Scriptable {
        if (possibleDynamicScope === staticTopScope) return possibleDynamicScope
        var proto: Scriptable? = possibleDynamicScope
        while (true) {
            proto = proto!!.prototype
            if (proto === staticTopScope) return possibleDynamicScope
            if (proto == null) return staticTopScope
        }
    }

    private fun storeScriptable(cx: Context, value: Scriptable?) {
        check(cx.scratchScriptable == null)
        cx.scratchScriptable = value
    }

    public fun lastStoredScriptable(cx: Context): Scriptable? {
        val result = cx.scratchScriptable
        cx.scratchScriptable = null
        return result
    }

    public fun typeofName(scope: Scriptable, id: String): String {
        val cx = Context.getContext()
        val v = bind(cx, scope, id) ?: return "undefined"
        if (v is NativeProxy) return typeOf(withGetBindingValue(cx, v, id))
        val value = getObjectProp(v, id, cx)
        if (value === UniqueTag.UNINITIALIZED) throw uninitializedError(id)
        return typeOf(value)
    }

    // ---- Function lookups for calls ------------------------------------------------------------

    /** What a call site needs: the callee and the `this` it goes with. */
    public class LookupResult internal constructor(
        public val result: Any?,
        /** The `this` the callee is called with. */
        public val thisObj: Scriptable?,
        private val nameOrIndex: Any?,
    ) {
        public val name: String
            get() = when {
                nameOrIndex == null -> "null"
                Undefined.isUndefined(nameOrIndex) -> "undefined"
                nameOrIndex is Number -> toString(nameOrIndex)
                else -> nameOrIndex.toString()
            }
        public val callable: Callable get() = result as? Callable ?: throw notFunctionError(result, name)
        public fun call(cx: Context, scope: Scriptable, args: Array<Any?>): Any? = callable.call(cx, scope, thisObj, args)
    }

    /** Stands in for a missing method when the object has a `__noSuchMethod__` hook. */
    internal class NoSuchMethodShim(val noSuchMethodMethod: Callable, val methodName: String) : Callable {
        override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
            noSuchMethodMethod.call(cx, scope, thisObj, arrayOf(methodName, newArrayLiteral(args, null, cx, scope)))
    }

    public fun getNameAndThis(name: String, cx: Context, scope: Scriptable): LookupResult? = getNameAndThisInner(name, cx, scope, false)

    public fun getNameAndThisOptional(name: String, cx: Context, scope: Scriptable): LookupResult? = getNameAndThisInner(name, cx, scope, true)

    private fun getNameAndThisInner(name: String, cx: Context, scope: Scriptable, isOptionalChainingCall: Boolean): LookupResult? {
        val parent = scope.parentScope
        if (parent == null) {
            val result = topScopeName(cx, scope, name)
            if (result !is Callable) {
                if (isOptionalChainingCall && (result === Scriptable.NOT_FOUND || result == null || Undefined.isUndefined(result))) return null
                if (result === Scriptable.NOT_FOUND) throw notFoundError(scope, name)
            }
            return LookupResult(result, Undefined.SCRIPTABLE_UNDEFINED, name)
        }
        return nameOrFunction(cx, scope, parent, name, isOptionalChainingCall)
    }

    public fun getElemAndThis(obj: Any?, elem: Any?, cx: Context, scope: Scriptable): LookupResult? = getElemAndThisInner(obj, elem, cx, scope, false)

    public fun getElemAndThisOptional(obj: Any?, elem: Any?, cx: Context, scope: Scriptable): LookupResult? = getElemAndThisInner(obj, elem, cx, scope, true)

    private fun getElemAndThisInner(obj: Any?, elem: Any?, cx: Context, scope: Scriptable, isOptionalChainingCall: Boolean): LookupResult? {
        val value: Any?
        // `o?.[k]()` with a nullish o, like `o?.k()`, short-circuits to undefined.
        if (isOptionalChainingCall && (obj == null || Undefined.isUndefined(obj))) return null
        val thisObj = toReceiver(cx, obj, scope) ?: throw undefCallError(obj, elem)
        if (elem is PrivateName) {
            value = ClassRuntime.privateGet(cx, thisObj, elem)
        } else {
            val key = elementKey(elem)
            if (isSymbol(key)) {
                value = ScriptableObject.getProperty(thisObj, key as Symbol)
            } else {
                val s = toStringIdOrIndex(key)
                if (s.stringId != null) return getPropAndThisHelper(obj, s.stringId, cx, thisObj, isOptionalChainingCall)
                value = ScriptableObject.getProperty(thisObj, s.index)
            }
        }
        if (value !is Callable && isOptionalChainingCall && (value === Scriptable.NOT_FOUND || value == null || Undefined.isUndefined(value))) {
            return null
        }
        if (obj !is Scriptable) markReceiver(thisObj)
        return LookupResult(value, thisObj, elem.toString())
    }

    public fun getPropAndThis(obj: Any?, property: String, cx: Context, scope: Scriptable): LookupResult? = getPropAndThisInner(obj, property, cx, scope, false)

    public fun getPropAndThisOptional(obj: Any?, property: String, cx: Context, scope: Scriptable): LookupResult? = getPropAndThisInner(obj, property, cx, scope, true)

    private fun getPropAndThisInner(obj: Any?, property: String, cx: Context, scope: Scriptable, isOptionalChainingCall: Boolean): LookupResult? =
        getPropAndThisHelper(obj, property, cx, toReceiver(cx, obj, scope), isOptionalChainingCall)

    private fun getPropAndThisHelper(obj: Any?, property: String, cx: Context, thisObj: Scriptable?, isOptionalChainingCall: Boolean): LookupResult? {
        if (thisObj == null) {
            if (isOptionalChainingCall) return null
            throw undefCallError(obj, property)
        }
        var value = ScriptableObject.getProperty(thisObj, property)
        if (value === Scriptable.NOT_FOUND) {
            val noSuchMethod = ScriptableObject.getProperty(thisObj, "__noSuchMethod__")
            if (noSuchMethod is Callable) value = NoSuchMethodShim(noSuchMethod, property)
        }
        if (value !is Callable && isOptionalChainingCall && (value === Scriptable.NOT_FOUND || value == null || Undefined.isUndefined(value))) {
            return null
        }
        // A getter on the way took the mark, and the call that follows needs it again.
        if (obj !is Scriptable) markReceiver(thisObj)
        return LookupResult(value, thisObj, property)
    }

    /** The method `super[key]` of a call, which a getter gives for the `this` as it is, a primitive too. */
    internal fun getSuperAndThis(superObject: Any?, key: Any?, cx: Context, scope: Scriptable, thisObject: Any?): LookupResult {
        val value = if (key is String) getSuperProp(superObject, key, cx, scope, thisObject, true) else getSuperElem(superObject, key, cx, scope, thisObject)
        return LookupResult(value, toReceiver(cx, thisObject, scope) ?: Undefined.SCRIPTABLE_UNDEFINED, key)
    }

    public fun getValueAndThis(value: Any?, cx: Context): LookupResult? = getValueAndThisInner(value, cx, false)

    public fun getValueAndThisOptional(value: Any?, cx: Context): LookupResult? = getValueAndThisInner(value, cx, true)

    private fun getValueAndThisInner(value: Any?, cx: Context, isOptionalChainingCall: Boolean): LookupResult? {
        if (value !is Callable) {
            if (isOptionalChainingCall && (value === Scriptable.NOT_FOUND || value == null || Undefined.isUndefined(value))) return null
            return LookupResult(value, null, value)
        }
        return LookupResult(value, Undefined.SCRIPTABLE_UNDEFINED, null)
    }

    public fun getElemFunctionAndThis(obj: Any?, elem: Any?, cx: Context, scope: Scriptable): Callable? {
        val thisObj = toReceiver(cx, obj, scope) ?: throw undefCallError(obj, elem)
        val value: Any?
        val key = elementKey(elem)
        if (isSymbol(key)) {
            value = ScriptableObject.getProperty(thisObj, key as Symbol)
        } else {
            val s = toStringIdOrIndex(key)
            if (s.stringId != null) {
                val r = getPropAndThisHelper(obj, s.stringId, cx, thisObj, false)!!
                val f = r.result
                if (f !is Callable) throw notFunctionError(r.thisObj, f, s.stringId)
                storeScriptable(cx, r.thisObj)
                return f
            }
            value = ScriptableObject.getProperty(thisObj, s.index)
        }
        if (value !is Callable) throw notFunctionError(value, elem)
        if (obj !is Scriptable) markReceiver(thisObj)
        storeScriptable(cx, thisObj)
        return value
    }

    /** Calls `obj[Symbol.iterator]()`. */
    public fun callIterator(obj: Any?, cx: Context, scope: Scriptable): Any? {
        val getIterator = getElemFunctionAndThis(obj, SymbolKey.ITERATOR, cx, scope)!!
        val iterable = lastStoredScriptable(cx)
        return getIterator.call(cx, scope, iterable, emptyArgs)
    }

    public fun callRef(function: Callable, thisObj: Scriptable?, args: Array<Any?>, cx: Context): Ref {
        if (function is RefCallable) {
            return function.refCall(cx, thisObj, args)
        }
        // The call runs first; only then is its value found to be no reference (ECMA-262, 13.15.2).
        function.call(cx, getTopCallScope(cx), thisObj, args)
        throw constructError("ReferenceError", getMessageById("msg.no.ref.from.function", toString(function)))
    }

    /** A call by the name `eval` or `With`. The real `eval` runs in the scope of the caller. */
    public fun callSpecial(cx: Context, fun_: Callable?, thisObj: Scriptable?, args: Array<Any?>, scope: Scriptable, callerThis: Scriptable?, callType: Int, filename: String?, lineNumber: Int, isOptionalChainingCall: Boolean): Any? {
        if (fun_ == null && isOptionalChainingCall) return Undefined.instance
        when (callType) {
            Node.SPECIALCALL_EVAL -> {
                if (!isOptionalChainingCall && NativeGlobal.isEvalFunction(fun_) &&
                    (fun_ as Function).declarationScope === ScriptableObject.getTopLevelScope(scope)) {
                    return evalSpecial(cx, scope, callerThis, args, filename, lineNumber)
                }
            }
            // Rhino's `With` constructor is not ported, so the name is an ordinary one.
            Node.SPECIALCALL_WITH -> {}
            else -> throw Kit.codeBug()
        }
        return fun_!!.call(cx, scope, thisObj, args)
    }

    public fun newSpecial(cx: Context, fun_: Any?, args: Array<Any?>, scope: Scriptable, callType: Int): Any? {
        when (callType) {
            Node.SPECIALCALL_EVAL -> if (NativeGlobal.isEvalFunction(fun_)) throw typeErrorById("msg.not.ctor", "eval")
            Node.SPECIALCALL_WITH -> {}
            else -> throw Kit.codeBug()
        }
        return newObject(fun_, cx, scope, args)
    }

    /** Direct `eval`: compiles the string in the caller's scope, as strict code when the caller is strict. */
    public fun evalSpecial(cx: Context, scope: Scriptable, thisArg: Any?, args: Array<Any?>, filenameIn: String?, lineNumberIn: Int): Any? =
        performEval(cx, scope, thisArg, args, filenameIn, lineNumberIn, cx.isStrictMode)

    /**
     * Compiles and runs eval code, which is strict when [strictCaller] is or when it starts with
     * its own directive. An indirect `eval` passes false, as no caller makes global code strict;
     * upstream compiled it strict whenever the code calling it was.
     */
    internal fun performEval(cx: Context, scope: Scriptable, thisArg: Any?, args: Array<Any?>, filenameIn: String?, lineNumberIn: Int, strictCaller: Boolean): Any? {
        if (args.isEmpty()) return Undefined.instance
        val x = args[0]
        if (x !is CharSequence) {
            if (cx.hasFeature(Context.FEATURE_STRICT_MODE) || cx.hasFeature(Context.FEATURE_STRICT_EVAL)) {
                throw typeErrorById("msg.eval.nonstring.strict")
            }
            Context.reportWarning(getMessageById("msg.eval.nonstring"))
            return x
        }
        cx.checkCodeFromStrings()
        var filename = filenameIn
        var lineNumber = lineNumberIn
        if (filename == null) {
            val linep = IntArray(1)
            filename = Context.getSourcePositionFromStack(linep)
            if (filename != null) lineNumber = linep[0] else filename = ""
        }
        val sourceName = makeUrlForGeneratedScript(true, filename, lineNumber)
        val reporter = DefaultErrorReporter.forEval(cx.errorReporter)
        val evaluator = Context.createInterpreter()
        // The function eval is called from: a function that calls eval always has an activation,
        // so the nearest one on the scope chain is its own, even from inside a block or a catch.
        var s: Scriptable? = scope
        while (s != null && s !is NativeCall) s = s.parentScope
        val call = s as NativeCall?
        val homeObject = call?.homeObject
        val script = cx.compileString(x.toString(), evaluator, reporter, sourceName, 1, null) { compilerEnvs ->
            compilerEnvs.strictMode = strictCaller
            compilerEnvs.allowSuper = homeObject != null
            // PerformEval (ECMAScript 2022, 19.2.1.1): super() in a derived class constructor,
            // or an arrow function in one, and new.target in any function.
            compilerEnvs.allowSuperCall = call?.thisBinding != null
            compilerEnvs.allowNewTarget = call?.newTarget != null
            compilerEnvs.privateNames = ClassRuntime.privateNamesInScope(scope)
            compilerEnvs.inClassFieldInitializer = ClassRuntime.inClassFieldInitializer(call)
            compilerEnvs.inEval = true
            compilerEnvs.setHomeObject(homeObject)
        }
        val evalScript = script as JSScript
        evalScript.descriptor.generatedBy = Interpreter.currentReferrer(cx)
        val evalScope = EvalScope(scope, evalScript.descriptor.isStrict)
        val thisObject = if (thisArg === Undefined.instance) Undefined.SCRIPTABLE_UNDEFINED else thisArg as Scriptable?
        return evalScript.execEval(cx, evalScope, thisObject)
    }

    // ---- Increment and decrement -----------------------------------------------------------------

    public fun nameIncrDecr(scopeChain: Scriptable, id: String, incrDecrMask: Int): Any? = nameIncrDecr(scopeChain, id, Context.getContext(), incrDecrMask)

    public fun nameIncrDecr(scopeChainIn: Scriptable, id: String, cx: Context, incrDecrMask: Int): Any? {
        var scopeChain: Scriptable? = scopeChainIn
        var target: Scriptable?
        var value: Any?
        do {
            if (cx.useDynamicScope && scopeChain!!.parentScope == null) scopeChain = checkDynamicScope(cx.topCallScope!!, scopeChain)
            if (scopeChain is NativeWith) {
                // A `with` object holds the name only when HasBinding says so.
                val withObj = scopeChain.prototype!!
                if (scopeHasBinding(scopeChain, id)) {
                    value = withGetBindingValue(cx, withObj, id)
                    if (value === UniqueTag.UNINITIALIZED) throw uninitializedError(id)
                    if (isConstBinding(withObj, id)) {
                        if (value !is Number && value !is KBigInt) toNumeric(value)
                        throw constAssignError(id)
                    }
                    return doScriptableIncrDecr(withObj, id, withObj, value, incrDecrMask)
                }
                scopeChain = scopeChain.parentScope
                continue
            }
            target = scopeChain
            do {
                value = target!!.get(id, scopeChain!!)
                if (value !== Scriptable.NOT_FOUND) {
                    if (value === UniqueTag.UNINITIALIZED) throw uninitializedError(id)
                    if (isConstBinding(target, id)) {
                        // The operand is still converted first, as the spec's order asks.
                        if (value !is Number && value !is KBigInt) toNumeric(value)
                        throw constAssignError(id)
                    }
                    return doScriptableIncrDecr(target, id, scopeChain, value, incrDecrMask)
                }
                target = target.prototype
            } while (target != null)
            scopeChain = scopeChain.parentScope
        } while (scopeChain != null)
        throw notFoundError(null, id)
    }

    public fun propIncrDecr(obj: Any?, id: String, cx: Context, incrDecrMask: Int): Any? = propIncrDecr(obj, id, cx, getTopCallScope(cx), incrDecrMask)

    public fun propIncrDecr(obj: Any?, id: String, cx: Context, scope: Scriptable, incrDecrMask: Int): Any? {
        if (obj !is Scriptable && cx.languageVersion >= Context.VERSION_ES6) {
            // The read and the write see the primitive, as `x.y += 1` does.
            val value = getObjectProp(obj, id, cx, scope)
            val number = if (value is Number || value is KBigInt) value else toNumeric(value)
            val result = incrDecrResult(number, incrDecrMask)
            setObjectProp(obj, id, result, cx, scope)
            return if ((incrDecrMask and Node.POST_FLAG) != 0) number else result
        }
        val start = asScriptableOrThrowUndefReadError(cx, scope, obj, id)
        var target: Scriptable? = start
        do {
            val value = target!!.get(id, start)
            if (value !== Scriptable.NOT_FOUND) return doScriptableIncrDecr(target, id, start, value, incrDecrMask)
            target = target.prototype
        } while (target != null)
        start.put(id, start, NaNobj)
        return NaNobj
    }

    private fun incrDecrResult(number: Any?, incrDecrMask: Int): Any = when {
        number is KBigInt -> if ((incrDecrMask and Node.DECR_FLAG) == 0) checked(pass(number).add(KBigInt.ONE)) else checked(pass(number).subtract(KBigInt.ONE))
        isInt(number) -> if ((incrDecrMask and Node.DECR_FLAG) == 0) (number as Int) + 1 else (number as Int) - 1
        else -> if ((incrDecrMask and Node.DECR_FLAG) == 0) toNumber(number) + 1.0 else toNumber(number) - 1.0
    }

    private fun doScriptableIncrDecr(target: Scriptable, id: String, protoChainStart: Scriptable, value: Any?, incrDecrMask: Int): Any? {
        val post = (incrDecrMask and Node.POST_FLAG) != 0
        val number = if (value is Number || value is KBigInt) value else toNumeric(value)
        val result = incrDecrResult(number, incrDecrMask)
        target.put(id, protoChainStart, result)
        return if (post) number else result
    }

    public fun elemIncrDecr(obj: Any?, index: Any?, cx: Context, incrDecrMask: Int): Any? = elemIncrDecr(obj, index, cx, getTopCallScope(cx), incrDecrMask)

    /** `super.x++` and its like (ECMA-262, 13.4.2.1); [key] is a string, an index or a symbol. */
    internal fun superIncrDecr(superObject: Any?, key: Any, cx: Context, scope: Scriptable, thisObject: Any?, incrDecrMask: Int): Any? {
        val number = toNumeric(getSuperElem(superObject, key, cx, scope, thisObject))
        val result = incrDecrResult(number, incrDecrMask)
        setSuperElem(superObject, key, result, cx, scope, thisObject)
        return if ((incrDecrMask and Node.POST_FLAG) != 0) number else result
    }

    public fun elemIncrDecr(obj: Any?, elem: Any?, cx: Context, scope: Scriptable, incrDecrMask: Int): Any? {
        // The read and the write share one key.
        val index = if (elem is Scriptable && obj != null && !Undefined.isUndefined(obj) && !Undefined.isUndefined(elem)) toPropertyKey(elem) else elem
        val value = getObjectElem(obj, index, cx, scope)
        val post = (incrDecrMask and Node.POST_FLAG) != 0
        val number = if (value is Number || value is KBigInt) value else toNumeric(value)
        val result = incrDecrResult(number, incrDecrMask)
        setObjectElem(obj, index, result, cx, scope)
        return if (post) number else result
    }

    public fun refIncrDecr(ref: Ref, cx: Context, incrDecrMask: Int): Any? = refIncrDecr(ref, cx, getTopCallScope(cx), incrDecrMask)

    public fun refIncrDecr(ref: Ref, cx: Context, scope: Scriptable, incrDecrMask: Int): Any? {
        val value = ref.get(cx)
        val post = (incrDecrMask and Node.POST_FLAG) != 0
        val number = if (value is Number || value is KBigInt) value else toNumeric(value)
        val result = incrDecrResult(number, incrDecrMask)
        ref.set(cx, scope, result)
        return if (post) number else result
    }

    // ---- Enumeration (for..in, for..of) -------------------------------------------------------

    public const val ENUMERATE_KEYS: Int = 0
    public const val ENUMERATE_VALUES: Int = 1
    public const val ENUMERATE_ARRAY: Int = 2
    public const val ENUMERATE_KEYS_NO_ITERATOR: Int = 3
    public const val ENUMERATE_VALUES_NO_ITERATOR: Int = 4
    public const val ENUMERATE_ARRAY_NO_ITERATOR: Int = 5
    public const val ENUMERATE_VALUES_IN_ORDER: Int = 6

    /** The state of one `for..in` or `for..of` loop. */
    private class IdEnumeration {
        var obj: Scriptable? = null
        var ids: Array<Any?>? = null
        /** The keys that hide a prototype's property of the same name: the own keys of the objects passed. */
        var used: HashSet<Any?>? = null
        /** Objects passed, each with the keys the loop went through on it, whose keys are not in [used] yet. */
        var passed: ArrayList<Pair<Scriptable, Array<Any?>>>? = null
        /** Keys the loop skipped as deleted before it reached them, which hide nothing. */
        var gone: HashSet<Any?>? = null
        var currentId: Any? = null
        var index = 0
        var enumType = 0
        var enumNumbers = false
        var iterator: Scriptable? = null
        /** The iterator a for-of loop goes through, which a jump or a throw out of the loop closes. */
        var record: OpenIterator? = null
    }

    /** Makes the enumeration hand back Int indices rather than their string form. */
    public fun setEnumNumbers(enumObj: Any?, enumNumbers: Boolean) {
        (enumObj as IdEnumeration).enumNumbers = enumNumbers
    }

    public fun enumInit(value: Any?, cx: Context, enumValues: Boolean): Any =
        enumInit(value, cx, if (enumValues) ENUMERATE_VALUES else ENUMERATE_KEYS)

    public fun enumInit(value: Any?, cx: Context, enumType: Int): Any = enumInit(value, cx, getTopCallScope(cx), enumType)

    public fun enumInit(value: Any?, cx: Context, scope: Scriptable, enumType: Int): Any {
        if (enumType == ENUMERATE_VALUES_IN_ORDER) return enumInitIterator(value, cx, scope, -1)
        val x = IdEnumeration()
        x.obj = toObjectOrNull(cx, value, scope)
        if (x.obj == null) return x
        x.enumType = enumType
        x.iterator = null
        // The `__iterator__` of JavaScript 1.7, which ECMAScript never had (#90).
        if (enumType != ENUMERATE_KEYS_NO_ITERATOR && enumType != ENUMERATE_VALUES_NO_ITERATOR && enumType != ENUMERATE_ARRAY_NO_ITERATOR &&
            cx.languageVersion < Context.VERSION_ES6
        ) {
            x.iterator = toIterator(cx, x.obj!!, enumType == ENUMERATE_KEYS)
        }
        if (x.iterator == null) enumChangeObject(x)
        return x
    }

    /** The start of a for-of loop at [pc]: GetIterator on [value] (ECMAScript 2015, 13.7.5.12). */
    internal fun enumInitIterator(value: Any?, cx: Context, scope: Scriptable, pc: Int): Any {
        val x = IdEnumeration()
        x.enumType = ENUMERATE_VALUES_IN_ORDER
        x.record = OpenIterator.open(cx, scope, value, pc)
        return x
    }

    /** The iterator of a for-of enumeration, or null for any other enumeration. */
    internal fun enumIterator(enumObj: Any?): OpenIterator? = (enumObj as IdEnumeration).record

    /** The legacy `__iterator__` protocol. Null when the object does not use it. */
    public fun toIterator(cx: Context, obj: Scriptable, keyOnly: Boolean): Scriptable? {
        if (ScriptableObject.hasProperty(obj, NativeIterator.ITERATOR_PROPERTY_NAME)) {
            val v = ScriptableObject.getProperty(obj, NativeIterator.ITERATOR_PROPERTY_NAME)
            if (v !is Function) throw typeErrorById("msg.invalid.iterator")
            val r = v.call(cx, v.declarationScope!!, obj, arrayOf(keyOnly))
            if (r !is Scriptable) throw typeErrorById("msg.iterator.primitive")
            return r
        }
        return null
    }

    public fun enumNext(enumObj: Any?): Boolean = enumNext(enumObj, Context.getContext())

    public fun enumNext(enumObj: Any?, cx: Context): Boolean {
        val x = enumObj as IdEnumeration
        x.record?.let { record ->
            val value = record.step(cx, getTopCallScope(cx))
            if (value === Scriptable.NOT_FOUND) return false
            x.currentId = value
            return true
        }
        val iterator = x.iterator
        if (iterator != null) {
            val v = ScriptableObject.getProperty(iterator, "next")
            if (v !is Callable) return false
            val scope = if (v is Function) v.declarationScope!! else cx.topCallScope!!
            try {
                x.currentId = v.call(cx, scope, iterator, emptyArgs)
                return true
            } catch (e: JavaScriptException) {
                if (e.value is NativeIterator.StopIteration) return false
                throw e
            }
        }
        while (true) {
            val obj = x.obj ?: return false
            val ids = x.ids!!
            if (x.index == ids.size) {
                if (obj !is NativeProxy) passedObjects(x).add(obj to ids)
                x.obj = obj.prototype
                enumChangeObject(x)
                continue
            }
            val id = ids[x.index++]
            if (x.used?.contains(id) == true) continue
            if (id is Symbol) continue
            if (obj is NativeProxy || obj is ModuleNamespace) {
                // EnumerateObjectProperties (ES 14.7.5.9) reads a key's attributes from [[GetOwnProperty]]
                // as the loop reaches it: no property, and the key is skipped; one, and it hides the
                // prototypes' key of the same name, and is handed out when it is enumerable. A check with
                // `has` asked the target, which lacks every key the trap makes up (#90).
                val desc = obj.getOwnPropertyDescriptor(cx, id) ?: continue
                (x.used ?: HashSet<Any?>().also { x.used = it }).add(id)
                if (!desc.isEnumerable) continue
                x.currentId = if (id is String) id else (id as Number).toInt().let { if (x.enumNumbers) it else it.toString() }
                return true
            }
            // Deleted since the ids were taken.
            val present = if (id is String) obj.has(id, obj) else obj.has((id as Number).toInt(), obj)
            if (!present) {
                (x.gone ?: HashSet<Any?>().also { x.gone = it }).add(id)
                continue
            }
            x.currentId = if (id is String) id else (id as Number).toInt().let { if (x.enumNumbers) it else it.toString() }
            return true
        }
    }

    private fun passedObjects(x: IdEnumeration): ArrayList<Pair<Scriptable, Array<Any?>>> =
        x.passed ?: ArrayList<Pair<Scriptable, Array<Any?>>>().also { x.passed = it }

    public fun enumId(enumObj: Any?, cx: Context): Any? {
        val x = enumObj as IdEnumeration
        if (x.iterator != null || x.record != null) return x.currentId
        return when (x.enumType) {
            ENUMERATE_KEYS, ENUMERATE_KEYS_NO_ITERATOR -> x.currentId
            ENUMERATE_VALUES, ENUMERATE_VALUES_NO_ITERATOR -> enumValue(enumObj, cx)
            ENUMERATE_ARRAY, ENUMERATE_ARRAY_NO_ITERATOR ->
                cx.newArray(ScriptableObject.getTopLevelScope(x.obj!!), arrayOf(x.currentId, enumValue(enumObj, cx)))
            else -> throw Kit.codeBug()
        }
    }

    public fun enumValue(enumObj: Any?, cx: Context): Any? {
        val x = enumObj as IdEnumeration
        val obj = x.obj!!
        val id = x.currentId
        if (isSymbol(id)) return ScriptableObject.ensureSymbolScriptable(obj).get(id as Symbol, obj)
        val s = toStringIdOrIndex(id)
        return if (s.stringId == null) obj.get(s.index, obj) else obj.get(s.stringId, obj)
    }

    /**
     * Moves the loop on to the first object from [IdEnumeration.obj] up its prototype chain that has
     * keys to go through: the enumerable ones of an ordinary object, and every string key of a proxy,
     * whose attributes [enumNext] reads one key at a time.
     */
    private fun enumChangeObject(x: IdEnumeration) {
        var ids: Array<Any?>? = null
        while (true) {
            val obj = x.obj ?: break
            ids = if (obj is NativeProxy) obj.allIds else obj.getIds()
            if (ids.isNotEmpty()) break
            if (obj !is NativeProxy) passedObjects(x).add(obj to ids)
            x.obj = obj.prototype
        }
        val passed = x.passed
        if (x.obj != null && !passed.isNullOrEmpty()) {
            // Every own key of an object passed hides a prototype's property of the same name, enumerable
            // or not, so a non-enumerable property hides an inherited enumerable one (#90), and so does a
            // key handed out and deleted afterwards. The keys are read only now that a prototype has keys
            // of its own, so a loop that never reaches one reads no more than the enumerable keys.
            val used = x.used ?: HashSet<Any?>().also { x.used = it }
            val gone = x.gone
            for ((o, went) in passed) {
                for (id in went) if (gone == null || id !in gone) used.add(id)
                used.addAll(if (o is ScriptableObject) o.allIds else o.getIds())
            }
            passed.clear()
        }
        x.ids = ids
        x.index = 0
    }

    // ---- Activations, scripts and scopes ------------------------------------------------------

    /** Puts a script's declared variables into [scope] before it runs. */
    public fun initScript(execObj: ScriptOrFn<*>, thisObj: Scriptable?, cx: Context, scope: Scriptable, evalScript: Boolean) {
        if (cx.topCallScope == null) throw IllegalStateException()
        val desc = execObj.descriptor!!
        if (evalScript && scope is EvalScope) {
            scope.instantiate(cx, desc)
            return
        }
        val varCount = desc.paramAndVarCount
        if (varCount != 0) {
            var varScope = scope
            while (varScope is NativeWith) varScope = varScope.parentScope!!
            for (i in varCount - 1 downTo 0) {
                val name = desc.getParamOrVarName(i)
                if (name in desc.annexBOnlyVarNames) {
                    if (EvalScope.canDeclareAnnexBVar(varScope, name) && !varScope.has(name, varScope)) {
                        ScriptableObject.defineProperty(varScope, name, Undefined.instance, if (evalScript) 0 else ScriptableObject.PERMANENT)
                    }
                    continue
                }
                val isConst = desc.getParamOrVarConst(i)
                // A const is lexical, so a name the global only inherits, such as `valueOf`, does not clash.
                val present = if (isConst) scope.has(name, scope) || varScope.has(name, varScope) else ScriptableObject.hasProperty(scope, name)
                if (!present) {
                    if (isConst) {
                        ScriptableObject.defineConstProperty(varScope, name)
                    } else if (!evalScript) {
                        if (desc.hasFunctionNamed(name)) {
                            ScriptableObject.defineProperty(varScope, name, Undefined.instance, ScriptableObject.PERMANENT)
                        }
                    } else {
                        varScope.put(name, varScope, Undefined.instance)
                    }
                } else if (desc.isVarDeclaration(i) && desc.hasFunctionNamed(name)) {
                    // A readonly global property is still a valid var binding. Only an actual
                    // const binding prevents this declaration; do not read an accessor value.
                    val base = ScriptableObject.getBase(scope, name) ?: continue
                    val holder = if (base is NativeWith) base.prototype else base
                    val constBinding = when (holder) {
                        is ScriptableObject -> holder.isConstBinding(name)
                        is ConstProperties -> holder.isConst(name)
                        else -> false
                    }
                    if (constBinding) throw typeErrorById("msg.const.redecl", name)
                } else if (isConst && varScope is ScriptableObject && !varScope.isConstBinding(name) &&
                    (varScope.getAttributes(name) and ScriptableObject.PERMANENT) == 0
                ) {
                    // A configurable global such as `Array` may be shadowed. There is no separate
                    // lexical scope here, so the const takes the global's place, as `let` does.
                    varScope.delete(name)
                    ScriptableObject.defineConstProperty(varScope, name)
                } else {
                    ScriptableObject.redefineProperty(scope, name, isConst)
                }
            }
        }
        EvalScope.recordGlobalLexicalNames(scope, desc)
    }

    public fun createFunctionActivation(funObj: JSFunction, cx: Context, scope: Scriptable, args: Array<Any?>?, isStrict: Boolean, argsHasRest: Boolean, requiresArgumentObject: Boolean = true): Scriptable =
        NativeCall(funObj, cx, scope, args, false, isStrict, argsHasRest, requiresArgumentObject)

    public fun createArrowFunctionActivation(funObj: JSFunction, cx: Context, scope: Scriptable, args: Array<Any?>?, isStrict: Boolean, argsHasRest: Boolean, requiresArgumentObject: Boolean = true): Scriptable =
        NativeCall(funObj, cx, scope, args, true, isStrict, argsHasRest, requiresArgumentObject)

    public fun enterActivationFunction(cx: Context, scope: Scriptable) {
        if (cx.topCallScope == null) throw IllegalStateException()
        val call = scope as NativeCall
        call.parentActivationCall = cx.currentActivationCall
        cx.currentActivationCall = call
    }

    public fun exitActivationFunction(cx: Context) {
        val call = cx.currentActivationCall!!
        cx.currentActivationCall = call.parentActivationCall
        call.parentActivationCall = null
    }

    /** Copies the current block binding to an eligible Annex B variable binding. */
    internal fun copyAnnexBFunction(cx: Context, scope: Scriptable, name: String) {
        var variables = scope
        while (variables is NativeWith) variables = variables.parentScope!!
        val value = name(cx, scope, name)
        if (variables is EvalScope) variables.copyAnnexBFunction(name, value)
        else if (EvalScope.canDeclareAnnexBVar(variables, name)) variables.put(name, variables, value)
    }

    /** Puts a declared function into the scope it belongs to. */
    public fun initFunction(cx: Context, scope: Scriptable, function: JSFunction, type: Int, fromEvalCode: Boolean) {
        if (type == FunctionNode.FUNCTION_STATEMENT) {
            val name = function.descriptor.name
            if (name.isNotEmpty()) {
                if (!fromEvalCode) ScriptableObject.defineProperty(scope, name, function, ScriptableObject.PERMANENT)
                else if (scope is EvalScope) scope.initializeFunction(cx, name, function)
                else scope.put(name, scope, function)
            }
        } else if (type == FunctionNode.FUNCTION_EXPRESSION_STATEMENT) {
            val name = function.functionName
            if (name.isNotEmpty()) {
                var s = scope
                while (s is NativeWith) s = s.parentScope!!
                if (fromEvalCode && s is EvalScope) s.initializeFunction(cx, name, function)
                else s.put(name, s, function)
            }
        } else {
            throw Kit.codeBug()
        }
    }

    /** Builds the scope object a `catch` block runs in, with the caught value bound to its name. */
    /**
     * Builds the script-visible error object for a Java-side exception. `javaException` and
     * `rhinoException` are LiveConnect properties and are not ported.
     */
    public fun wrapException(t: Throwable, scope: Scriptable, cx: Context): Scriptable {
        if (t is EcmaError) return ecmaErrorObject(cx, scope, t)
        val re: RhinoException
        val errorName: String
        val errorMsg: String?
        when (t) {
            is WrappedException -> { re = t; errorName = "InternalError"; errorMsg = t.wrappedException.message }
            is EvaluatorException -> { re = t; errorName = "InternalError"; errorMsg = t.message }
            else -> throw Kit.codeBug()
        }
        val sourceUri = re.sourceName ?: ""
        val line = re.lineNumber
        val args: Array<Any?> = if (line > 0) arrayOf(errorMsg, sourceUri, line) else arrayOf(errorMsg, sourceUri)
        val errorObject = cx.newObject(scope, errorName, args)
        ScriptableObject.putProperty(errorObject, "name", errorName)
        if (errorObject is NativeError) errorObject.setStackProvider(re)
        return errorObject
    }

    /** The one object that stands for [error], wherever a script or the host meets it. */
    internal fun ecmaErrorObject(cx: Context, scope: Scriptable, error: EcmaError): Scriptable {
        error.errorObject?.let { return it }
        val sourceUri = error.sourceName ?: ""
        val args: Array<Any?> = if (error.lineNumber > 0) arrayOf(error.errorMessage, sourceUri, error.lineNumber)
            else arrayOf(error.errorMessage, sourceUri)
        val obj = newNativeError(cx, error.errorRealm ?: scope, TopLevel.NativeErrors.valueOf(error.name), args)
        if (obj is NativeError) obj.setStackProvider(error)
        error.errorObject = obj
        return obj
    }

    /** What a catch clause binds. A `var` of a direct eval may repeat a plain parameter (B.3.4), so it is no conflict. */
    internal class CatchScope : NativeObject()

    public fun newCatchScope(t: Throwable, lastCatchScope: Scriptable?, exceptionName: String?, cx: Context, scope: Scriptable): Scriptable {
        val obj: Any?
        val cacheObj: Boolean
        if (t is JavaScriptException) {
            cacheObj = false
            obj = t.value
        } else if (t is EcmaError) {
            cacheObj = false
            obj = ecmaErrorObject(cx, scope, t)
        } else {
            cacheObj = true
            if (lastCatchScope != null) {
                // A second catch scope for the same throw reuses the error object.
                obj = (lastCatchScope as NativeObject).getAssociatedValue(t) ?: throw Kit.codeBug()
            } else {
                val re: RhinoException
                val type: TopLevel.NativeErrors
                val errorMsg: String?
                when (t) {
                    is WrappedException -> {
                        re = t
                        type = TopLevel.NativeErrors.InternalError
                        errorMsg = t.wrappedException.message
                    }
                    is EvaluatorException -> {
                        re = t
                        type = TopLevel.NativeErrors.InternalError
                        errorMsg = t.message
                    }
                    else -> throw Kit.codeBug()
                }
                val sourceUri = re.sourceName ?: ""
                val line = re.lineNumber
                val args: Array<Any?> = if (line > 0) arrayOf(errorMsg, sourceUri, line) else arrayOf(errorMsg, sourceUri)
                val errorObject = newNativeError(cx, scope, type, args)
                // Feeds the non-standard "stack" property.
                if (errorObject is NativeError) errorObject.setStackProvider(re)
                obj = errorObject
            }
        }
        val catchScopeObject = CatchScope()
        if (exceptionName != null) catchScopeObject.defineProperty(exceptionName, obj, ScriptableObject.PERMANENT)
        if (cacheObj) catchScopeObject.associateValue(t, obj!!)
        return catchScopeObject
    }

    public fun enterWith(obj: Any?, cx: Context, scope: Scriptable): Scriptable {
        val sobj = toObjectOrNull(cx, obj, scope) ?: throw typeErrorById("msg.undef.with", toString(obj))
        return NativeWith.create(scope, sobj)
    }

    public fun leaveWith(scope: Scriptable): Scriptable = (scope as NativeWith).parentScope!!

    public fun newBuiltinObject(cx: Context, scope: Scriptable, type: TopLevel.Builtins, args: Array<Any?>?): Scriptable {
        val top = ScriptableObject.getTopLevelScope(scope)
        val ctor = TopLevel.getBuiltinCtor(cx, top, type)!!
        return ctor.construct(cx, top, args ?: emptyArgs)
    }

    internal fun newNativeError(cx: Context, scope: Scriptable, type: TopLevel.NativeErrors, args: Array<Any?>?): Scriptable {
        val top = ScriptableObject.getTopLevelScope(scope)
        val ctor = TopLevel.getNativeErrorCtor(cx, top, type)!!
        return ctor.construct(cx, top, args ?: emptyArgs)
    }

    // ---- Literals ------------------------------------------------------------------------------

    /** Builds an array from a literal's values, with [skipIndices] naming the holes. */
    public fun newArrayLiteral(objects: Array<Any?>, skipIndices: IntArray?, cx: Context, scope: Scriptable): Scriptable {
        val skipDensity = 2
        val count = objects.size
        val skipCount = skipIndices?.size ?: 0
        val length = count + skipCount
        if (length > 1 && skipCount * skipDensity < length) {
            // Dense enough to build straight from an element array, with NOT_FOUND for holes.
            val sparse: Array<Any?>
            if (skipCount == 0) {
                sparse = objects
            } else {
                sparse = arrayOfNulls(length)
                var skip = 0
                var j = 0
                for (i in 0 until length) {
                    if (skip != skipCount && skipIndices!![skip] == i) {
                        sparse[i] = Scriptable.NOT_FOUND
                        ++skip
                        continue
                    }
                    sparse[i] = objects[j++]
                }
            }
            return cx.newArray(scope, sparse)
        }
        val array = cx.newArray(scope, length)
        var skip = 0
        var j = 0
        for (i in 0 until length) {
            if (skip != skipCount && skipIndices!![skip] == i) {
                ++skip
                continue
            }
            array.put(i, array, objects[j++])
        }
        return array
    }

    public fun newObjectLiteral(propertyIds: Array<Any?>?, propertyValues: Array<Any?>, getterSetters: IntArray?, cx: Context, scope: Scriptable): Scriptable {
        val obj = cx.newObject(scope)
        fillObjectLiteral(obj, propertyIds, propertyValues, getterSetters, cx, scope)
        return obj
    }

    public fun fillObjectLiteral(obj: Scriptable, propertyIds: Array<Any?>?, propertyValues: Array<Any?>, getterSetters: IntArray?, cx: Context, scope: Scriptable) {
        val end = propertyIds?.size ?: 0
        var accessors = false
        for (i in 0 until end) {
            val id = propertyIds!![i]
            val getterSetter = getterSetters?.get(i) ?: 0
            val value = propertyValues[i]
            if (getterSetter == NewLiteralStorage.PROTOTYPE) {
                if (value == null) obj.prototype = null else if (value is Scriptable) NativeObject.js_protoSetter(obj, value)
            } else if (getterSetter == 0 && accessors && cx.languageVersion >= Context.VERSION_ES6) {
                // An accessor before it in the literal is replaced, and not called.
                AbstractEcmaObjectOperations.createDataProperty(cx, obj, if (id is Symbol) id else toPropertyKey(id), value)
            } else if (getterSetter == 0) {
                when {
                    id is Symbol -> (obj as SymbolScriptable).put(id, obj, value)
                    id is Int && id >= 0 -> obj.put(id, obj, value)
                    else -> {
                        val s = toStringIdOrIndex(id)
                        if (s.stringId == null) {
                            obj.put(s.index, obj, value)
                        } else {
                            val stringId = s.stringId
                            if (cx.languageVersion < Context.VERSION_ES6 && isSpecialProperty(stringId)) {
                                specialRef(obj, stringId, cx, scope).set(cx, scope, value)
                            } else {
                                obj.put(stringId, obj, value)
                            }
                        }
                    }
                }
            } else {
                accessors = true
                val so = obj as ScriptableObject
                val getterOrSetter = value as Callable
                val isSetter = getterSetter == 1
                when {
                    isSymbol(id) -> so.setGetterOrSetter(id, 0, getterOrSetter, isSetter)
                    id is Int && id >= 0 -> so.setGetterOrSetter(null, id, getterOrSetter, isSetter)
                    else -> {
                        val s = toStringIdOrIndex(id)
                        so.setGetterOrSetter(s.stringId, if (s.index == -1) 0 else s.index, getterOrSetter, isSetter)
                    }
                }
            }
        }
    }

    public fun wrapRegExp(cx: Context, scope: Scriptable, compiled: Any): Scriptable = checkRegExpProxy(cx).wrapRegExp(cx, scope, compiled)

    /** The frozen strings object a tagged template passes to its tag, built once per call site. */
    public fun getTemplateLiteralCallSite(cx: Context, scope: Scriptable, strings: Array<Any?>, index: Int): Scriptable {
        val callsite = strings[index]
        if (callsite is Scriptable) return callsite
        @Suppress("UNCHECKED_CAST")
        val vals = callsite as Array<String?>
        check((vals.size and 1) == 0)
        val siteObj = cx.newArray(scope, vals.size ushr 1) as ScriptableObject
        val rawObj = cx.newArray(scope, vals.size ushr 1) as ScriptableObject
        siteObj.put("raw", siteObj, rawObj)
        siteObj.setAttributes("raw", ScriptableObject.DONTENUM)
        var i = 0
        while (i < vals.size) {
            val idx = i ushr 1
            siteObj.put(idx, siteObj, vals[i] ?: Undefined.instance)
            rawObj.put(idx, rawObj, vals[i + 1])
            i += 2
        }
        AbstractEcmaObjectOperations.setIntegrityLevel(cx, rawObj, AbstractEcmaObjectOperations.INTEGRITY_LEVEL.FROZEN)
        AbstractEcmaObjectOperations.setIntegrityLevel(cx, siteObj, AbstractEcmaObjectOperations.INTEGRITY_LEVEL.FROZEN)
        strings[index] = siteObj
        return siteObj
    }

    public fun throwDeleteOnSuperPropertyNotAllowed(): Nothing = throw referenceError(getMessageById("msg.delete.super"))
}
