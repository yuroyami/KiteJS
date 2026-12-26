/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/** The `Map` builtin, over the insertion-ordered [Hashtable]. */
@RhinoInternals
public class NativeMap : ScriptableObject() {

    private val entries = Hashtable()

    /** The entries as they are now, for a host that reads them. */
    internal fun entriesOf(): List<Hashtable.Entry> = entries.toList()

    /** Only an object the constructor built counts as a Map; the prototype itself does not. */
    private var instanceOfMap = false

    override val className: String
        get() = CLASS_NAME

    private fun js_set(k: Any?, v: Any?): Any {
        // The spec folds -0 into +0 for the key.
        var key = k
        if (key is Number && key.toDouble() == ScriptRuntime.negativeZero) key = ScriptRuntime.zeroObj
        entries.put(key, v)
        return this
    }

    /** `getOrInsert` (ECMAScript 2026): the value under [k], or [v] once it is stored there. */
    private fun js_getOrInsert(k: Any?, v: Any?): Any? {
        val entry = entries.getEntry(k)
        if (entry != null) return entry.value()
        js_set(k, v)
        return v
    }

    private fun js_getOrInsertComputed(cx: Context, scope: Scriptable, k: Any?, callback: Any?): Any? {
        if (callback !is Callable) throw ScriptRuntime.notFunctionError(callback)
        val entry = entries.getEntry(k)
        if (entry != null) return entry.value()
        val key = if (k is Number && k.toDouble() == 0.0) ScriptRuntime.zeroObj else k
        val value = callback.call(cx, scope, Undefined.SCRIPTABLE_UNDEFINED, arrayOf(key))
        // The callback may have stored a value of its own, which this replaces.
        js_set(key, value)
        return value
    }

    private fun js_delete(arg: Any?): Any = entries.deleteEntry(arg)

    private fun js_get(arg: Any?): Any? {
        // A stored null is null, not a missing entry.
        val entry = entries.getEntry(arg) ?: return Undefined.instance
        return entry.value()
    }

    private fun js_has(arg: Any?): Any = entries.has(arg)

    private fun js_getSize(): Any = entries.size

    private fun js_clear(): Any {
        entries.clear()
        return Undefined.instance
    }

    private fun js_iterator(scope: Scriptable, type: NativeCollectionIterator.Type): Any =
        NativeCollectionIterator(scope, ITERATOR_TAG, type, entries.iterator())

    private fun js_forEach(cx: Context, scope: Scriptable, arg1: Any?, arg2: Any?): Any {
        if (arg1 !is Callable) {
            throw ScriptRuntime.typeErrorById("msg.isnt.function", arg1, ScriptRuntime.typeOf(arg1))
        }
        for (entry in entries) {
            cx.addInstructionCount(1)
            val thisObj = ScriptRuntime.getApplyOrCallThis(cx, scope, arg2, 1, arg1)
            arg1.call(cx, scope, thisObj, arrayOf(entry.value(), entry.key(), this))
        }
        return Undefined.instance
    }

    public companion object {
        private const val CLASS_NAME = "Map"
        internal const val ITERATOR_TAG = "Map Iterator"

        internal fun init(cx: Context, scope: Scriptable, sealed: Boolean): Any {
            val constructor = LambdaConstructor(
                scope,
                CLASS_NAME,
                0,
                LambdaConstructor.CONSTRUCTOR_NEW,
                SerializableConstructable { _, _, _ -> NativeMap().also { it.instanceOfMap = true } },
            )
            constructor.initializer = { icx, s, map, args -> loadFromIterable(icx, s, map as NativeMap, key(args)) }
            constructor.setPrototypePropertyAttributes(DONTENUM or READONLY or PERMANENT)

            constructor.defineConstructorMethod(scope, "groupBy", 2, SerializableCallable { icx, s, _, args -> jsGroupBy(icx, s, constructor, args) })

            constructor.definePrototypeMethod(scope, "set", 2, SerializableCallable { _, _, thisObj, args -> realThis(thisObj, "set").js_set(key(args), if (args.size > 1) args[1] else Undefined.instance) })
            constructor.definePrototypeMethod(scope, "delete", 1, SerializableCallable { _, _, thisObj, args -> realThis(thisObj, "delete").js_delete(key(args)) })
            constructor.definePrototypeMethod(scope, "get", 1, SerializableCallable { _, _, thisObj, args -> realThis(thisObj, "get").js_get(key(args)) })
            constructor.definePrototypeMethod(scope, "has", 1, SerializableCallable { _, _, thisObj, args -> realThis(thisObj, "has").js_has(key(args)) })
            constructor.definePrototypeMethod(scope, "getOrInsert", 2, SerializableCallable { _, _, thisObj, args -> realThis(thisObj, "getOrInsert").js_getOrInsert(key(args), if (args.size > 1) args[1] else Undefined.instance) })
            constructor.definePrototypeMethod(scope, "getOrInsertComputed", 2, SerializableCallable { icx, s, thisObj, args -> realThis(thisObj, "getOrInsertComputed").js_getOrInsertComputed(icx, s, key(args), if (args.size > 1) args[1] else Undefined.instance) })
            constructor.definePrototypeMethod(scope, "clear", 0, SerializableCallable { _, _, thisObj, _ -> realThis(thisObj, "clear").js_clear() })
            constructor.definePrototypeMethod(scope, "keys", 0, SerializableCallable { _, s, thisObj, _ -> realThis(thisObj, "keys").js_iterator(s, NativeCollectionIterator.Type.KEYS) })
            constructor.definePrototypeMethod(scope, "values", 0, SerializableCallable { _, s, thisObj, _ -> realThis(thisObj, "values").js_iterator(s, NativeCollectionIterator.Type.VALUES) })
            constructor.definePrototypeMethod(scope, "forEach", 1, SerializableCallable { icx, s, thisObj, args ->
                realThis(thisObj, "forEach").js_forEach(icx, s, if (args.isNotEmpty()) args[0] else Undefined.instance, if (args.size > 1) args[1] else Undefined.instance)
            })

            constructor.definePrototypeMethod(scope, "entries", 0, SerializableCallable { _, s, thisObj, _ -> realThis(thisObj, "entries").js_iterator(s, NativeCollectionIterator.Type.BOTH) })
            constructor.definePrototypeAlias("entries", SymbolKey.ITERATOR, DONTENUM)

            // "size" is an accessor with a configurable descriptor, which none of the other
            // helpers here produce, so it is built by hand.
            // A script may have put a "value" or a "set" on Object.prototype, so it inherits nothing.
            val desc = NativeObject()
            desc.put("enumerable", desc, false)
            desc.put("configurable", desc, true)
            val sizeFunc = LambdaFunction(scope, "get size", 0, SerializableCallable { _, _, thisObj, _ -> realThis(thisObj, "size").js_getSize() }, false)
            desc.put("get", desc, sizeFunc)
            constructor.definePrototypeProperty(cx, "size", desc)
            constructor.definePrototypeProperty(cx, NativeSet.GETSIZE, desc)

            constructor.definePrototypeProperty(SymbolKey.TO_STRING_TAG, CLASS_NAME, DONTENUM or READONLY)

            ScriptRuntimeES6.addSymbolSpecies(cx, scope, constructor)
            if (sealed) {
                constructor.sealObject()
                (constructor.prototypeProperty as ScriptableObject).sealObject()
            }
            return constructor
        }

        /**
         * `Map.groupBy` makes a Map of its own realm, so it builds one with [map], the constructor
         * it belongs to. Upstream built it with whatever the global `Map` held and cast the result,
         * which crashed the host with a ClassCastException once a script replaced it.
         */
        private fun jsGroupBy(cx: Context, scope: Scriptable, map: LambdaConstructor, args: Array<Any?>): Any? {
            val items = if (args.isEmpty()) Undefined.instance else args[0]
            val callback = if (args.size < 2) Undefined.instance else args[1]

            val groups = AbstractEcmaObjectOperations.groupBy(
                cx, scope, CLASS_NAME, "groupBy", items, callback,
                AbstractEcmaObjectOperations.KEY_COERCION.COLLECTION,
            )

            val result = map.construct(cx, ScriptableObject.getTopLevelScope(map), ScriptRuntime.emptyArgs) as NativeMap
            for ((k, v) in groups) {
                result.entries.put(k, cx.newArray(scope, v.toTypedArray()))
            }
            return result
        }

        /**
         * Fills a new map from an iterable of `[key, value]` pairs. `set` comes from the map itself,
         * so a subclass that overrides it sees each entry (ECMA-262, 24.1.1.1).
         */
        internal fun loadFromIterable(cx: Context, scope: Scriptable, map: ScriptableObject, arg1: Any?) {
            if (arg1 == null || Undefined.isUndefined(arg1)) return
            val set = adder(map, "set")
            ScriptRuntime.loadFromIterable(cx, scope, arg1) { k, v ->
                set.call(cx, scope, map, arrayOf(k, v))
            }
        }

        /** The method [name] of [collection], which has to be callable. */
        internal fun adder(collection: Scriptable, name: String): Callable {
            val method = getProperty(collection, name)
            return method as? Callable ?: throw ScriptRuntime.notFunctionError(if (method === Scriptable.NOT_FOUND) Undefined.instance else method, name)
        }

        private fun realThis(thisObj: Scriptable?, name: String): NativeMap {
            val nm = LambdaConstructor.convertThisObject<NativeMap>(thisObj)
            // Stands in for the spec's "Map internal data slot" check.
            if (!nm.instanceOfMap) throw ScriptRuntime.typeErrorById("msg.incompat.call", name)
            return nm
        }

        /** The first argument, or undefined. Shared with Set and, later, the weak collections. */
        internal fun key(args: Array<Any?>): Any? = if (args.isNotEmpty()) args[0] else Undefined.instance
    }
}
