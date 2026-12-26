/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/** The `Set` builtin, including the ES2025 set algebra methods. */
@RhinoInternals
public class NativeSet : ScriptableObject() {

    private val entries = Hashtable()

    /** The entries as they are now, for a host that reads them. */
    internal fun entriesOf(): List<Hashtable.Entry> = entries.toList()

    /** Only an object the constructor built counts as a Set; the prototype itself does not. */
    private var instanceOfSet = false

    override val className: String
        get() = CLASS_NAME

    private fun js_add(k: Any?): Any {
        // The spec folds -0 into +0.
        if (k is Number && k.toDouble() == ScriptRuntime.negativeZero) {
            entries.put(ScriptRuntime.zeroObj, ScriptRuntime.zeroObj)
            return this
        }
        entries.put(k, k)
        return this
    }

    private fun js_delete(arg: Any?): Any = entries.deleteEntry(arg)

    private fun js_has(arg: Any?): Boolean {
        if (arg is Number && arg.toDouble() == ScriptRuntime.negativeZero) {
            return entries.has(ScriptRuntime.zeroObj)
        }
        return entries.has(arg)
    }

    private fun js_clear(): Any {
        entries.clear()
        return Undefined.instance
    }

    private fun js_getSize(): Any = entries.size

    private fun js_iterator(scope: Scriptable, type: NativeCollectionIterator.Type): Any =
        NativeCollectionIterator(scope, ITERATOR_TAG, type, entries.iterator())

    private fun js_forEach(cx: Context, scope: Scriptable, arg1: Any?, arg2: Any?): Any {
        if (arg1 !is Callable) throw ScriptRuntime.notFunctionError(arg1)
        for (entry in entries) {
            cx.addInstructionCount(1)
            val thisObj = ScriptRuntime.getApplyOrCallThis(cx, scope, arg2, 1, arg1)
            arg1.call(cx, scope, thisObj, arrayOf(entry.value(), entry.value(), this))
        }
        return Undefined.instance
    }

    // ---- The set algebra -----------------------------------------------------------------------
    //
    // Every one of these takes a "set-like" object, not only a real Set: anything with a `size`
    // property and callable `has` and `keys`. Which side gets walked depends on the two sizes, so
    // the number of calls into the other object stays proportional to the smaller one.

    private fun js_intersection(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val other = getSetRecord(NativeMap.key(args))
        val result = newSet(cx, scope)
        if (entries.size <= other.size) {
            for (entry in entries) {
                // Read before `has` runs: that may delete the entry, which blanks its key.
                val key = entry.key()
                if (other.has(cx, scope, key)) result.js_add(key)
            }
        } else {
            other.keys(cx, scope).use { it -> for (key in it) if (js_has(key)) result.js_add(key) }
        }
        return result
    }

    private fun js_union(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val other = getSetRecord(NativeMap.key(args))
        return other.keys(cx, scope).use { it ->
            val result = copy(cx, scope)
            for (key in it) result.js_add(key)
            result
        }
    }

    private fun js_difference(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val other = getSetRecord(NativeMap.key(args))
        // The copy is walked and thinned out, so a change to this set on the way does not show.
        val result = copy(cx, scope)
        if (entries.size <= other.size) {
            for (entry in result.entries) {
                val key = entry.key()
                if (other.has(cx, scope, key)) result.js_delete(key)
            }
        } else {
            other.keys(cx, scope).use { it -> for (key in it) result.js_delete(key) }
        }
        return result
    }

    private fun js_symmetricDifference(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val other = getSetRecord(NativeMap.key(args))
        return other.keys(cx, scope).use { it ->
            val result = copy(cx, scope)
            // Membership is asked of this set as it is now, which `next` may have changed.
            for (key in it) if (js_has(key)) result.js_delete(key) else result.js_add(key)
            result
        }
    }

    private fun js_isSubsetOf(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val other = getSetRecord(NativeMap.key(args))
        // A bigger set can never be a subset.
        if (entries.size > other.size) return false
        for (entry in entries) if (!other.has(cx, scope, entry.key())) return false
        return true
    }

    private fun js_isSupersetOf(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val other = getSetRecord(NativeMap.key(args))
        if (entries.size < other.size) return false
        other.keys(cx, scope).use { it -> for (key in it) if (!js_has(key)) return false }
        return true
    }

    private fun js_isDisjointFrom(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val other = getSetRecord(NativeMap.key(args))
        if (entries.size <= other.size) {
            for (entry in entries) if (other.has(cx, scope, entry.key())) return false
        } else {
            other.keys(cx, scope).use { it -> for (key in it) if (js_has(key)) return false }
        }
        return true
    }

    private fun copy(cx: Context, scope: Scriptable): NativeSet {
        val result = newSet(cx, scope)
        cx.addInstructionCount(entries.size)
        for (entry in entries) result.entries.put(entry.key(), entry.value())
        return result
    }

    public companion object {
        private const val CLASS_NAME = "Set"
        internal const val ITERATOR_TAG = "Set Iterator"

        /** The private key `Map` and `Set` both hang their size getter on. */
        internal val GETSIZE: SymbolKey = SymbolKey("[Symbol.getSize]", Symbol.Kind.REGULAR)

        internal fun init(cx: Context, scope: Scriptable, sealed: Boolean): Any {
            val constructor = LambdaConstructor(
                scope,
                CLASS_NAME,
                0,
                LambdaConstructor.CONSTRUCTOR_NEW,
                SerializableConstructable { _, _, _ -> NativeSet().also { it.instanceOfSet = true } },
            )
            constructor.initializer = { icx, s, set, args -> loadFromIterable(icx, s, set as NativeSet, NativeMap.key(args)) }
            Intrinsics.register(scope, CLASS_NAME, constructor)
            constructor.setPrototypePropertyAttributes(DONTENUM or READONLY or PERMANENT)

            val propAttrs = DONTENUM or READONLY
            constructor.definePrototypeMethod(scope, "add", 1, SerializableCallable { _, _, thisObj, args -> realThis(thisObj, "add").js_add(NativeMap.key(args)) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "delete", 1, SerializableCallable { _, _, thisObj, args -> realThis(thisObj, "add").js_delete(NativeMap.key(args)) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "has", 1, SerializableCallable { _, _, thisObj, args -> realThis(thisObj, "add").js_has(NativeMap.key(args)) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "clear", 0, SerializableCallable { _, _, thisObj, _ -> realThis(thisObj, "add").js_clear() }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "values", 0, SerializableCallable { _, s, thisObj, _ -> realThis(thisObj, "values").js_iterator(s, NativeCollectionIterator.Type.VALUES) }, DONTENUM, propAttrs)
            constructor.definePrototypeAlias("values", "keys", DONTENUM)
            constructor.definePrototypeAlias("values", SymbolKey.ITERATOR, DONTENUM)

            constructor.definePrototypeMethod(scope, "forEach", 1, SerializableCallable { icx, s, thisObj, args ->
                realThis(thisObj, "forEach").js_forEach(icx, s, NativeMap.key(args), if (args.size > 1) args[1] else Undefined.instance)
            }, DONTENUM, propAttrs)

            constructor.definePrototypeMethod(scope, "entries", 0, SerializableCallable { _, s, thisObj, _ -> realThis(thisObj, "values").js_iterator(s, NativeCollectionIterator.Type.BOTH) }, DONTENUM, propAttrs)

            constructor.definePrototypeMethod(scope, "intersection", 1, SerializableCallable { icx, s, thisObj, args -> realThis(thisObj, "intersection").js_intersection(icx, s, args) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "union", 1, SerializableCallable { icx, s, thisObj, args -> realThis(thisObj, "union").js_union(icx, s, args) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "difference", 1, SerializableCallable { icx, s, thisObj, args -> realThis(thisObj, "difference").js_difference(icx, s, args) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "symmetricDifference", 1, SerializableCallable { icx, s, thisObj, args -> realThis(thisObj, "symmetricDifference").js_symmetricDifference(icx, s, args) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "isSubsetOf", 1, SerializableCallable { icx, s, thisObj, args -> realThis(thisObj, "isSubsetOf").js_isSubsetOf(icx, s, args) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "isSupersetOf", 1, SerializableCallable { icx, s, thisObj, args -> realThis(thisObj, "isSupersetOf").js_isSupersetOf(icx, s, args) }, DONTENUM, propAttrs)
            constructor.definePrototypeMethod(scope, "isDisjointFrom", 1, SerializableCallable { icx, s, thisObj, args -> realThis(thisObj, "isDisjointFrom").js_isDisjointFrom(icx, s, args) }, DONTENUM, propAttrs)

            // "size" is an accessor with a configurable descriptor, which none of the other
            // helpers here produce, so it is built by hand.
            // A script may have put a "value" or a "set" on Object.prototype, so it inherits nothing.
            val desc = NativeObject()
            desc.put("enumerable", desc, false)
            desc.put("configurable", desc, true)
            val sizeFunc = LambdaFunction(scope, "get size", 0, SerializableCallable { _, _, thisObj, _ -> realThis(thisObj, "add").js_getSize() })
            desc.put("get", desc, sizeFunc)
            constructor.definePrototypeProperty(cx, "size", desc)
            constructor.definePrototypeProperty(cx, GETSIZE, desc)

            constructor.definePrototypeProperty(SymbolKey.TO_STRING_TAG, CLASS_NAME, DONTENUM or READONLY)

            ScriptRuntimeES6.addSymbolSpecies(cx, scope, constructor)
            if (sealed) {
                constructor.sealObject()
                (constructor.prototypeProperty as ScriptableObject).sealObject()
            }
            return constructor
        }

        /** An empty set of [scope]'s realm, made without asking the global `Set` (ECMA-262, 24.2.4). */
        private fun newSet(cx: Context, scope: Scriptable): NativeSet {
            val result = NativeSet()
            result.instanceOfSet = true
            result.parentScope = getTopLevelScope(scope)
            result.prototype = (Intrinsics.constructor(cx, scope, CLASS_NAME) as BaseFunction).prototypeProperty as Scriptable?
            return result
        }

        /**
         * Fills a new set from an iterable. `add` comes from the set itself, so a subclass that
         * overrides it sees each entry (ECMA-262, 24.2.2.1).
         */
        internal fun loadFromIterable(cx: Context, scope: Scriptable, set: ScriptableObject, arg1: Any?) {
            if (arg1 == null || Undefined.isUndefined(arg1)) return
            val add = NativeMap.adder(set, "add")
            IteratorLikeIterable(cx, scope, ScriptRuntime.callIterator(arg1, cx, scope)).use { it ->
                for (value in it) add.call(cx, scope, set, arrayOf(value))
            }
        }

        private fun realThis(thisObj: Scriptable?, name: String): NativeSet {
            val ns = LambdaConstructor.convertThisObject<NativeSet>(thisObj)
            // Stands in for the spec's "Set internal data slot" check.
            if (!ns.instanceOfSet) throw ScriptRuntime.typeErrorById("msg.incompat.call", name)
            return ns
        }

        /** GetSetRecord (ECMA-262, 24.2.1.2): `size` is read and converted before `has` and `keys` are read. */
        private fun getSetRecord(obj: Any?): SetRecord {
            if (obj !is Scriptable || !ScriptRuntime.isObject(obj)) {
                throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(obj))
            }
            val rawSize = getProperty(obj, "size")
            val size = if (rawSize === Scriptable.NOT_FOUND) Double.NaN else ScriptRuntime.toNumber(rawSize)
            if (size.isNaN()) throw ScriptRuntime.typeError("size is not a number")
            val intSize = ScriptRuntime.toInteger(size)
            if (intSize < 0) throw ScriptRuntime.rangeError("size is negative")
            return SetRecord(obj, intSize, NativeMap.adder(obj, "has"), NativeMap.adder(obj, "keys"))
        }

        /** A set-like object: its `has`, its `keys` and how many entries it claims. */
        private class SetRecord(
            private val obj: Scriptable,
            val size: Double,
            private val hasMethod: Callable,
            private val keysMethod: Callable,
        ) {
            fun has(cx: Context, scope: Scriptable, key: Any?): Boolean {
                cx.addInstructionCount(1)
                return ScriptRuntime.toBoolean(hasMethod.call(cx, scope, obj, arrayOf(key)))
            }

            /** What `keys()` returns only has to be an object with `next`; it need not be iterable. */
            fun keys(cx: Context, scope: Scriptable): IteratorLikeIterable {
                val iterator = keysMethod.call(cx, scope, obj, ScriptRuntime.emptyArgs)
                if (!ScriptRuntime.isObject(iterator)) {
                    throw ScriptRuntime.typeErrorById("msg.iterator.result.not.object", ScriptRuntime.toString(iterator))
                }
                return IteratorLikeIterable(cx, scope, iterator)
            }
        }
    }
}
