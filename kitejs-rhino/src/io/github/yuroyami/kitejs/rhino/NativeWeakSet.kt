/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/** `WeakSet`: the same weak keys as [NativeWeakMap], kept the same way, with nothing stored against them. */
@RhinoInternals
public class NativeWeakSet : ScriptableObject() {

    private var instanceOfWeakSet = false

    private val entries = WeakEntries(this)

    override val className: String
        get() = CLASS_NAME

    private fun js_add(key: Any?): Any {
        if (!isValidValue(key)) {
            throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(key))
        }
        entries.put(key!!, true)
        return this
    }

    private fun js_delete(key: Any?): Any {
        if (!isValidValue(key)) return false
        return entries.remove(key!!)
    }

    private fun js_has(key: Any?): Any {
        if (!isValidValue(key)) return false
        return entries.get(key!!) != null
    }

    public companion object {
        private const val CLASS_NAME = "WeakSet"

        internal fun init(cx: Context, scope: Scriptable, sealed: Boolean): Any {
            val constructor = LambdaConstructor(
                scope,
                CLASS_NAME,
                0,
                LambdaConstructor.CONSTRUCTOR_NEW,
                SerializableConstructable { _, _, _ -> NativeWeakSet().also { it.instanceOfWeakSet = true } },
            )
            constructor.initializer = { icx, s, set, args -> NativeSet.loadFromIterable(icx, s, set as NativeWeakSet, NativeMap.key(args)) }
            constructor.setPrototypePropertyAttributes(DONTENUM or READONLY or PERMANENT)

            constructor.definePrototypeMethod(scope, "add", 1, SerializableCallable { _, _, thisObj, args ->
                realThis(thisObj, "add").js_add(NativeMap.key(args))
            })
            // Upstream names all three of these "add" in the incompatible-call error; kept as is.
            constructor.definePrototypeMethod(scope, "delete", 1, SerializableCallable { _, _, thisObj, args ->
                realThis(thisObj, "add").js_delete(NativeMap.key(args))
            })
            constructor.definePrototypeMethod(scope, "has", 1, SerializableCallable { _, _, thisObj, args ->
                realThis(thisObj, "add").js_has(NativeMap.key(args))
            })

            constructor.definePrototypeProperty(SymbolKey.TO_STRING_TAG, CLASS_NAME, DONTENUM or READONLY)

            if (sealed) {
                constructor.sealObject()
                (constructor.prototypeProperty as ScriptableObject).sealObject()
            }
            return constructor
        }

        private fun isValidValue(v: Any?): Boolean =
            ScriptRuntime.isUnregisteredSymbol(v) || ScriptRuntime.isObject(v)

        private fun realThis(thisObj: Scriptable?, name: String): NativeWeakSet {
            val ns = LambdaConstructor.convertThisObject<NativeWeakSet>(thisObj)
            if (!ns.instanceOfWeakSet) throw ScriptRuntime.typeErrorById("msg.incompat.call", name)
            return ns
        }
    }
}
