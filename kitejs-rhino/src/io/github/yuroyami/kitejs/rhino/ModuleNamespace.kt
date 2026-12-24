/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/**
 * A module namespace exotic object (ECMAScript 2015, 10.4.6): it has a property for each export, in
 * the order of their names, which reads the binding of the module as it is at that time. Nothing can be
 * added, changed or deleted.
 */
internal class ModuleNamespace(private val exports: Map<String, ModuleRecord.ResolvedBinding>, realm: Scriptable) : ScriptableObject() {

    init {
        parentScope = realm
        super.put(SymbolKey.TO_STRING_TAG, this, "Module")
        setAttributes(SymbolKey.TO_STRING_TAG, DONTENUM or READONLY or PERMANENT)
        super.preventExtensions()
    }

    override val className: String get() = "Module"

    private fun read(name: String): Any? {
        val binding = exports[name] ?: return Scriptable.NOT_FOUND
        val value = binding.read(Context.getContext())
        if (value === UniqueTag.UNINITIALIZED) throw ScriptRuntime.uninitializedError(name)
        return value
    }

    override fun has(name: String, start: Scriptable): Boolean = name in exports

    override fun has(index: Int, start: Scriptable): Boolean = index.toString() in exports

    override fun get(name: String, start: Scriptable): Any? = read(name)

    override fun get(index: Int, start: Scriptable): Any? = read(index.toString())

    override fun put(name: String, start: Scriptable, value: Any?) = refuse(name)

    override fun put(index: Int, start: Scriptable, value: Any?) = refuse(index)

    override fun put(key: Symbol, start: Scriptable, value: Any?) = refuse(key)

    private fun refuse(key: Any) {
        if (Context.isCurrentContextStrict) throw ScriptRuntime.typeErrorById("msg.modify.readonly", key.toString())
    }

    override fun delete(name: String) = refuseDelete(name)

    override fun delete(index: Int) = refuseDelete(index.toString())

    private fun refuseDelete(name: String) {
        if (name in exports && Context.isCurrentContextStrict) throw ScriptRuntime.typeErrorById("msg.delete.property.with.configurable.false", name)
    }

    override fun endsLookup(name: String): Boolean = true

    override fun endsLookup(index: Int): Boolean = true

    override fun endsLookup(key: Symbol): Boolean = true

    override fun getAttributes(name: String): Int = if (name in exports) PERMANENT else super.getAttributes(name)

    override fun getAttributes(index: Int): Int = getAttributes(index.toString())

    override fun getIds(map: CompoundOperationMap, getNonEnumerable: Boolean, getSymbols: Boolean): Array<Any?> {
        // Listing the keys of an enumeration asks for each property, whose binding must have a value.
        val names = exports.keys.map { ScriptRuntime.toStringIdOrIndex(it).let { id -> id.stringId ?: id.index } }.toTypedArray<Any?>()
        return arrayOf(*names, *super.getIds(map, getNonEnumerable, getSymbols))
    }

    override fun getOwnPropertyDescriptor(cx: Context, id: Any?): DescriptorInfo? {
        if (id is Symbol) return super.getOwnPropertyDescriptor(cx, id)
        val value = read(ScriptRuntime.toString(id))
        return if (value === Scriptable.NOT_FOUND) null else DescriptorInfo(true, true, false, value)
    }

    override fun defineOwnPropertyOrFalse(cx: Context, id: Any?, desc: DescriptorInfo): Boolean {
        if (id is Symbol) return super.defineOwnPropertyOrFalse(cx, id, desc)
        val current = getOwnPropertyDescriptor(cx, id) ?: return false
        if (isTrue(desc.configurable) || desc.enumerable == false || desc.isAccessorDescriptor || desc.writable == false) return false
        return desc.value === Scriptable.NOT_FOUND || AbstractEcmaObjectOperations.sameValue(desc.value, current.value)
    }

    override fun defineOwnProperty(cx: Context, id: Any?, desc: DescriptorInfo, checkValid: Boolean): Boolean {
        if (id is Symbol) return super.defineOwnProperty(cx, id, desc, checkValid)
        if (!defineOwnPropertyOrFalse(cx, id, desc)) throw ScriptRuntime.typeErrorById("msg.modify.readonly", ScriptRuntime.toString(id))
        return true
    }

    override fun setPrototypeOf(cx: Context, proto: Scriptable?): Boolean = proto == null
}
