/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.rhino.ScriptableObject.DescriptorInfo
import io.github.yuroyami.kitejs.rhino.typedarrays.NativeTypedArrayView

/** The array methods that also work on typed arrays and other array-likes: iteration, reduce, sort. */
@RhinoInternals
public object ArrayLikeAbstractOperations {

    /** Which of the array methods that walk every element is running. */
    public enum class IterativeOperation {
        EVERY, FILTER, FOR_EACH, MAP, SOME, FIND, FIND_INDEX, FIND_LAST, FIND_LAST_INDEX,
    }

    /** Which direction `reduce` walks in. */
    public enum class ReduceOperation { REDUCE, REDUCE_RIGHT }

    /** Reads the length of an array-like, which differs between arrays and typed arrays. */
    public fun interface LengthAccessor {
        public fun getLength(cx: Context, o: Scriptable): Long
    }

    public fun iterativeMethod(
        cx: Context,
        operation: IterativeOperation,
        scope: Scriptable,
        thisObj: Scriptable?,
        args: Array<Any?>,
        lengthAccessor: LengthAccessor,
    ): Any? = iterativeMethod(cx, null, operation, scope, thisObj, args, lengthAccessor, true)

    public fun iterativeMethod(
        cx: Context,
        fn: IdFunctionObject?,
        operation: IterativeOperation,
        scope: Scriptable,
        thisObj: Scriptable?,
        args: Array<Any?>,
        lengthAccessor: LengthAccessor,
    ): Any? = iterativeMethod(cx, fn, operation, scope, thisObj, args, lengthAccessor, false)

    private fun iterativeMethod(
        cx: Context,
        fn: IdFunctionObject?,
        operation: IterativeOperation,
        scope: Scriptable,
        thisObj: Scriptable?,
        args: Array<Any?>,
        lengthAccessor: LengthAccessor,
        skipCoercibleCheck: Boolean,
    ): Any? {
        val o = ScriptRuntime.toObject(cx, scope, thisObj)
        if (!skipCoercibleCheck) {
            if (isFind(operation)) ScriptRuntimeES6.requireObjectCoercible(cx, o, fn!!)
        }
        val length = lengthAccessor.getLength(cx, o)
        return coercibleIterativeMethod(cx, operation, scope, o, args, length)
    }

    public fun iterativeMethod(
        cx: Context,
        tag: Any?,
        name: String,
        operation: IterativeOperation,
        scope: Scriptable,
        thisObj: Scriptable?,
        args: Array<Any?>,
        lengthAccessor: LengthAccessor,
    ): Any? = iterativeMethod(cx, tag, name, operation, scope, thisObj, args, lengthAccessor, false)

    private fun iterativeMethod(
        cx: Context,
        tag: Any?,
        name: String,
        operation: IterativeOperation,
        scope: Scriptable,
        thisObj: Scriptable?,
        args: Array<Any?>,
        lengthAccessor: LengthAccessor,
        skipCoercibleCheck: Boolean,
    ): Any? {
        val o = ScriptRuntime.toObject(cx, scope, thisObj)
        if (!skipCoercibleCheck) {
            if (isFind(operation)) ScriptRuntimeES6.requireObjectCoercible(cx, o, tag, name)
        }
        val length = lengthAccessor.getLength(cx, o)
        return coercibleIterativeMethod(cx, operation, scope, o, args, length)
    }

    private fun isFind(operation: IterativeOperation): Boolean =
        operation == IterativeOperation.FIND ||
            operation == IterativeOperation.FIND_INDEX ||
            operation == IterativeOperation.FIND_LAST ||
            operation == IterativeOperation.FIND_LAST_INDEX

    public fun coercibleIterativeMethod(
        cx: Context,
        operation: IterativeOperation,
        scope: Scriptable,
        o: Scriptable,
        args: Array<Any?>,
        length: Long,
    ): Any? = coercibleIterativeMethod(cx, operation, scope, o, args, length, readEveryIndex = false)

    /** [readEveryIndex] reads an absent index as undefined, as the `%TypedArray%` methods do; the Array methods skip it. */
    internal fun coercibleIterativeMethod(
        cx: Context,
        operation: IterativeOperation,
        scope: Scriptable,
        o: Scriptable,
        args: Array<Any?>,
        length: Long,
        readEveryIndex: Boolean,
    ): Any? {
        if (operation == IterativeOperation.MAP && length > Int.MAX_VALUE) {
            val msg = ScriptRuntime.getMessageById("msg.arraylength.bad")
            throw ScriptRuntime.rangeError(msg)
        }
        val callbackArg = if (args.isNotEmpty()) args[0] else Undefined.instance
        val f = getCallbackArg(cx, callbackArg)
        val parent = ScriptableObject.getTopLevelScope(f)
        // Converted for each call: the first call takes a primitive's receiver mark (#78).
        val thisValue = if (args.size < 2) Undefined.instance else args[1]
        var array: Scriptable? = null
        if (operation == IterativeOperation.FILTER || operation == IterativeOperation.MAP) {
            array = arraySpeciesCreate(cx, scope, o, if (operation == IterativeOperation.MAP) length.toInt() else 0)
        }
        var j = 0L
        val backwards = operation == IterativeOperation.FIND_LAST || operation == IterativeOperation.FIND_LAST_INDEX
        val start = if (backwards) length - 1 else 0L
        val end = if (backwards) -1L else length
        val increment = if (backwards) -1L else 1L
        var i = start
        while (i != end) {
            cx.addInstructionCount(1)
            val innerArgs = arrayOfNulls<Any?>(3)
            val elem = if (readEveryIndex || isFind(operation)) getElem(o, i) else getRawElem(o, i)
            if (elem === Scriptable.NOT_FOUND) {
                i += increment
                continue
            }
            innerArgs[0] = elem
            innerArgs[1] = i
            innerArgs[2] = o
            val result = f.call(cx, parent, ScriptRuntime.getApplyOrCallThis(cx, scope, thisValue, 1, f), innerArgs)
            when (operation) {
                IterativeOperation.EVERY -> if (!ScriptRuntime.toBoolean(result)) return false
                IterativeOperation.FILTER -> if (ScriptRuntime.toBoolean(result)) defineElem(cx, array!!, j++, innerArgs[0])
                IterativeOperation.FOR_EACH -> {}
                IterativeOperation.MAP -> defineElem(cx, array!!, i, result)
                IterativeOperation.SOME -> if (ScriptRuntime.toBoolean(result)) return true
                IterativeOperation.FIND, IterativeOperation.FIND_LAST -> if (ScriptRuntime.toBoolean(result)) return elem
                IterativeOperation.FIND_INDEX, IterativeOperation.FIND_LAST_INDEX ->
                    if (ScriptRuntime.toBoolean(result)) return ScriptRuntime.wrapNumber(i.toDouble())
            }
            i += increment
        }
        return when (operation) {
            IterativeOperation.EVERY -> true
            IterativeOperation.FILTER, IterativeOperation.MAP -> array
            IterativeOperation.SOME -> false
            IterativeOperation.FIND_INDEX, IterativeOperation.FIND_LAST_INDEX -> ScriptRuntime.wrapNumber(-1.0)
            else -> Undefined.instance
        }
    }

    /** ArraySpeciesCreate: a new array from `o.constructor[Symbol.species]`, or a plain one. */
    internal fun arraySpeciesCreate(cx: Context, scope: Scriptable, o: Scriptable, length: Int): Scriptable {
        if (NativeArray.isArray(o)) {
            var c = ScriptableObject.getProperty(o, "constructor")
            if (c is Scriptable) {
                c = ScriptableObject.getProperty(c, SymbolKey.SPECIES)
                if (c == null || c === Scriptable.NOT_FOUND) c = Undefined.instance
            }
            if (c !== Scriptable.NOT_FOUND && !Undefined.isUndefined(c)) {
                if (c === TopLevel.cachedBuiltinCtor(ScriptableObject.getTopLevelScope(scope), TopLevel.Builtins.Array)) return newArrayLike(cx, scope, o, length)
                if (AbstractEcmaObjectOperations.isConstructor(c)) {
                    return (c as Constructable).construct(cx, scope, arrayOf(length.toDouble()))
                }
                throw ScriptRuntime.typeErrorById("msg.ctor.not.found", o)
            }
        }
        return newArrayLike(cx, scope, o, length)
    }

    /** A new array of [length] holes, which has its storage when [source] shows that so many elements exist. */
    private fun newArrayLike(cx: Context, scope: Scriptable, source: Scriptable, length: Int): Scriptable =
        if (source is NativeArray && length <= source.length && length > 0 && (source.denseOnly || length <= 2 * source.storedCapacity)) {
            cx.newArray(scope, Array(length) { Scriptable.NOT_FOUND })
        } else {
            cx.newArray(scope, length)
        }

    internal fun getCallbackArg(cx: Context, callbackArg: Any?): Function {
        if (callbackArg !is Function) {
            throw ScriptRuntime.notFunctionError(callbackArg)
        }
        if (cx.languageVersion >= Context.VERSION_ES6) {
            val reProxy = ScriptRuntime.getRegExpProxy(cx)
            if (reProxy != null && reProxy.isRegExp(callbackArg)) throw ScriptRuntime.notFunctionError(callbackArg)
        }
        return callbackArg
    }

    internal fun defineElem(cx: Context, target: Scriptable, index: Long, value: Any?) {
        if (!(target is NativeArray && target.denseOnly) && target is ScriptableObject) {
            val desc = DescriptorInfo(true, true, true, value)
            if (!target.defineOwnProperty(cx, index, desc)) {
                throw ScriptRuntime.typeErrorById("msg.modify.readonly", index.toString())
            }
            return
        }
        if (index > Int.MAX_VALUE) {
            val id = index.toString()
            target.put(id, target, value)
        } else {
            target.put(index.toInt(), target, value)
        }
    }

    /** HasProperty for an element, which asks a proxy's `has` trap where a read would not. */
    internal fun hasElem(target: Scriptable, index: Long): Boolean {
        if (index < 0 || index > Int.MAX_VALUE) {
            return ScriptableObject.hasProperty(target, index.toString())
        }
        return ScriptableObject.hasProperty(target, index.toInt())
    }

    /** Get for an element: one that is not there is undefined. */
    internal fun getElem(target: Scriptable, index: Long): Any? {
        if (target is NativeArray) {
            val elem = target.denseElem(index)
            if (elem !== Scriptable.NOT_FOUND) return elem
        }
        val elem = if (index < 0 || index > Int.MAX_VALUE) {
            ScriptableObject.getProperty(target, index.toString())
        } else {
            ScriptableObject.getProperty(target, index.toInt())
        }
        return if (elem === Scriptable.NOT_FOUND) Undefined.instance else elem
    }

    /**
     * HasProperty and then Get for an element, or NOT_FOUND. One lookup does both, except where a
     * proxy takes part: that answers a read whatever it has.
     */
    internal fun getRawElem(target: Scriptable, index: Long): Any? {
        if (target is NativeArray) {
            val elem = target.denseElem(index)
            if (elem !== Scriptable.NOT_FOUND) return elem
        }
        if (hasProxy(target)) return if (hasElem(target, index)) getElem(target, index) else Scriptable.NOT_FOUND
        if (index < 0 || index > Int.MAX_VALUE) {
            return ScriptableObject.getProperty(target, index.toString())
        }
        // A typed array reads undefined past its end, but has no such index, as after a shrink (#114).
        if (target is NativeTypedArrayView && !target.has(index.toInt(), target)) return Scriptable.NOT_FOUND
        return ScriptableObject.getProperty(target, index.toInt())
    }

    private fun hasProxy(target: Scriptable): Boolean {
        var o: Scriptable? = target
        while (o != null) {
            if (o is NativeProxy) return true
            o = o.prototype
        }
        return false
    }

    public fun toSliceIndex(value: Double, length: Long): Long = when {
        value < 0.0 -> if (value + length < 0.0) 0 else (value + length).toLong()
        value > length -> length
        else -> value.toLong()
    }

    public fun reduceMethod(cx: Context, operation: ReduceOperation, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        val o = ScriptRuntime.toObject(cx, scope, thisObj)
        val length = NativeArray.getLengthProperty(cx, o)
        return reduceMethodWithLength(cx, operation, scope, o, args, length)
    }

    public fun reduceMethodWithLength(
        cx: Context,
        operation: ReduceOperation,
        scope: Scriptable,
        o: Scriptable,
        args: Array<Any?>,
        length: Long,
    ): Any? = reduceMethodWithLength(cx, operation, scope, o, args, length, readEveryIndex = false)

    /** [readEveryIndex] as for [coercibleIterativeMethod]. */
    internal fun reduceMethodWithLength(
        cx: Context,
        operation: ReduceOperation,
        scope: Scriptable,
        o: Scriptable,
        args: Array<Any?>,
        length: Long,
        readEveryIndex: Boolean,
    ): Any? {
        val callbackArg = if (args.isNotEmpty()) args[0] else Undefined.instance
        if (callbackArg == null || callbackArg !is Function) {
            throw ScriptRuntime.notFunctionError(callbackArg)
        }
        val parent = ScriptableObject.getTopLevelScope(callbackArg)
        val movingLeft = operation == ReduceOperation.REDUCE
        var value: Any? = if (args.size > 1) args[1] else Scriptable.NOT_FOUND
        for (i in 0 until length) {
            cx.addInstructionCount(1)
            val index = if (movingLeft) i else (length - 1 - i)
            val elem = if (readEveryIndex) getElem(o, index) else getRawElem(o, index)
            if (elem === Scriptable.NOT_FOUND) continue
            if (value === Scriptable.NOT_FOUND) {
                value = elem
            } else {
                val innerArgs = arrayOf(value, elem, index, o)
                value = callbackArg.call(cx, parent, Undefined.SCRIPTABLE_UNDEFINED, innerArgs)
            }
        }
        if (value === Scriptable.NOT_FOUND) {
            throw ScriptRuntime.typeErrorById("msg.empty.array.reduce")
        }
        return value
    }

    /**
     * A stable merge sort, the same on every target. An insertion sort took minutes on 1024 elements
     * in reverse order, and the JVM's TimSort throws on a comparator that breaks its contract.
     */
    internal fun sortStable(a: Array<Any?>, compare: (Any?, Any?) -> Int) {
        if (a.size < 2) return
        var from = a
        var to = arrayOfNulls<Any?>(a.size)
        var width = 1
        while (width < a.size) {
            var lo = 0
            while (lo < a.size) {
                val mid = minOf(lo + width, a.size)
                val hi = minOf(lo + 2 * width, a.size)
                var i = lo
                var j = mid
                var k = lo
                // The right run's element goes first only when the comparator says it is less, asked
                // as V8 asks: later element first. A tie keeps the left one, so the sort is stable, and
                // a comparator that never answers below zero, such as `a > b`, moves nothing, as in V8.
                while (i < mid && j < hi) to[k++] = if (compare(from[j], from[i]) < 0) from[j++] else from[i++]
                while (i < mid) to[k++] = from[i++]
                while (j < hi) to[k++] = from[j++]
                lo = hi
            }
            val swap = from
            from = to
            to = swap
            width *= 2
        }
        if (from !== a) from.copyInto(a)
    }

    public fun getSortComparator(cx: Context, scope: Scriptable, args: Array<Any?>): Comparator<Any?> =
        if (args.isNotEmpty() && Undefined.instance !== args[0]) {
            getSortComparatorFromArguments(cx, scope, args)
        } else {
            DEFAULT_COMPARATOR
        }

    public fun getSortComparatorFromArguments(cx: Context, scope: Scriptable, args: Array<Any?>): ElementComparator {
        val compareFunc = ScriptRuntime.getValueAndThis(args[0], cx)!!
        val compare = compareFunc.callable
        val compareThis = compareFunc.thisObj
        val cmpBuf = arrayOfNulls<Any?>(2) // Buffer for cmp arguments
        return ElementComparator(
            Comparator { x, y ->
                cmpBuf[0] = x
                cmpBuf[1] = y
                val ret = compare.call(cx, scope, compareThis, cmpBuf)
                val d = ScriptRuntime.toNumber(ret)
                // NaN means equal, as SortCompare says. Upstream's Double.compare makes it greater,
                // which lets a stable sort reorder elements the comparator calls equal.
                if (d < 0) -1 else if (d > 0) 1 else 0
            },
        )
    }

    private val STRING_COMPARATOR: Comparator<Any?> = StringLikeComparator()
    private val DEFAULT_COMPARATOR: Comparator<Any?> = ElementComparator()

    /** The default `sort` order: compare the elements as strings. */
    public class StringLikeComparator : Comparator<Any?> {
        override fun compare(a: Any?, b: Any?): Int {
            val x = ScriptRuntime.toString(a)
            val y = ScriptRuntime.toString(b)
            return x.compareTo(y)
        }
    }

    /** Sorts holes last, `undefined` just before them, and everything else by [child]. */
    public class ElementComparator(private val child: Comparator<Any?>) : Comparator<Any?> {

        public constructor() : this(STRING_COMPARATOR)

        override fun compare(a: Any?, b: Any?): Int {
            if (a === Undefined.instance) {
                if (b === Undefined.instance) return 0
                if (b === Scriptable.NOT_FOUND) return -1
                return 1
            } else if (a === Scriptable.NOT_FOUND) {
                return if (b === Scriptable.NOT_FOUND) 0 else 1
            }
            if (b === Scriptable.NOT_FOUND) return -1
            if (b === Undefined.instance) return -1
            return child.compare(a, b)
        }
    }
}
