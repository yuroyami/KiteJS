/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/**
 * The `arguments` object of a call. In sloppy mode its indexed slots alias the named parameters,
 * so writing one shows through the other.
 */
internal open class Arguments(private val activation: NativeCall, cx: Context) : ScriptableObject() {

    private var calleeObj: Any?
    private val lengthObj: Any
    private var args: Array<Any?>
    private val mapped = !activation.isStrict && activation.function?.descriptor?.hasSimpleParameters != false

    init {
        val parent = activation.parentScope!!
        parentScope = parent
        prototype = getObjectPrototype(parent)
        args = activation.originalArgs
        lengthObj = args.size
        val f = activation.function
        calleeObj = f
        // Without the standard objects there is no Array.prototype.values to borrow. Upstream never
        // runs in that state; this port does during the tests that come before phase 3.8.
        val arrayProto = TopLevel.getBuiltinPrototype(getTopLevelScope(parent), TopLevel.Builtins.Array)
        if (arrayProto != null) defineProperty(SymbolKey.ITERATOR, arrayProto.get("values", parent), DONTENUM)
        defineProperty("length", lengthObj, DONTENUM)
        if (!mapped) {
            val typeErrorThrower = ScriptRuntime.typeErrorThrower(parent)
            val version = cx.languageVersion
            if (version <= Context.VERSION_1_8) {
                setGetterOrSetter("caller", 0, typeErrorThrower, true)
                setGetterOrSetter("caller", 0, typeErrorThrower, false)
                setGetterOrSetter("callee", 0, typeErrorThrower, true)
                setGetterOrSetter("callee", 0, typeErrorThrower, false)
                setAttributes("caller", DONTENUM or PERMANENT)
                setAttributes("callee", DONTENUM or PERMANENT)
            } else {
                setGetterOrSetter("callee", 0, typeErrorThrower, true)
                setGetterOrSetter("callee", 0, typeErrorThrower, false)
                setAttributes("callee", DONTENUM or PERMANENT)
            }
            calleeObj = null
        } else {
            defineProperty("callee", calleeObj, DONTENUM)
            val version = cx.languageVersion
            if (version <= Context.VERSION_1_3 && version != Context.VERSION_DEFAULT) {
                defineProperty("caller", null, DONTENUM)
            }
        }
    }

    override val className: String
        get() = CLASS_NAME

    private fun arg(index: Int): Any? = if (index < 0 || args.size <= index) Scriptable.NOT_FOUND else args[index]

    private fun putIntoActivation(index: Int, value: Any?) {
        val argName = activation.function!!.getParamOrVarName(index)
        activation.put(argName, activation, value)
    }

    private fun getFromActivation(index: Int): Any? {
        val argName = activation.function!!.getParamOrVarName(index)
        return activation.get(argName, activation)
    }

    private fun replaceArg(index: Int, value: Any?) {
        if (sharedWithActivation(index)) putIntoActivation(index, value)
        if (args === activation.originalArgs) args = args.copyOf()
        args[index] = value
    }

    private fun removeArg(index: Int) {
        if (args[index] !== Scriptable.NOT_FOUND) {
            if (args === activation.originalArgs) args = args.copyOf()
            args[index] = Scriptable.NOT_FOUND
        }
    }

    override fun has(index: Int, start: Scriptable): Boolean {
        if (arg(index) !== Scriptable.NOT_FOUND) return true
        return super.has(index, start)
    }

    override fun get(index: Int, start: Scriptable): Any? {
        val value = arg(index)
        if (value === Scriptable.NOT_FOUND) return super.get(index, start)
        if (sharedWithActivation(index)) return getFromActivation(index)
        return value
    }

    /**
     * Whether slot [index] is the same variable as a named parameter. Only the arguments of a
     * sloppy function with simple parameters are mapped, whoever reads them; upstream asked
     * whether the reading code was strict.
     */
    private fun sharedWithActivation(index: Int): Boolean {
        if (!mapped) return false
        val f = activation.function
        if (f == null || f.hasDefaultParameters()) return false
        val definedCount = f.paramCount
        if (index < definedCount) {
            // A later parameter with the same name takes the slot.
            if (index < definedCount - 1) {
                val argName = f.getParamOrVarName(index)
                for (i in index + 1 until definedCount) {
                    if (argName == f.getParamOrVarName(i)) return false
                }
            }
            return true
        }
        return false
    }

    override fun put(index: Int, start: Scriptable, value: Any?) {
        // An object that inherits from this one gets a property of its own (ECMA-262, 10.4.4.4).
        if (start !== this || arg(index) === Scriptable.NOT_FOUND) super.put(index, start, value) else replaceArg(index, value)
    }

    override fun delete(index: Int) {
        super.delete(index)
        // A property made permanent stays, with its value.
        if (index in args.indices && !super.has(index, this)) removeArg(index)
    }

    override fun getIds(map: CompoundOperationMap, getNonEnumerable: Boolean, getSymbols: Boolean): Array<Any?> {
        var ids = super.getIds(map, getNonEnumerable, getSymbols)
        if (args.isNotEmpty()) {
            val present = BooleanArray(args.size)
            var extraCount = args.size
            for (id in ids) {
                if (id is Int && id in args.indices && !present[id]) {
                    present[id] = true
                    extraCount--
                }
            }
            for (i in args.indices) {
                if (!present[i] && args[i] === Scriptable.NOT_FOUND) {
                    present[i] = true
                    extraCount--
                }
            }
            if (!getNonEnumerable) {
                // A deleted slot that was then given a non-enumerable property stays out.
                for (i in present.indices) {
                    if (!present[i] && super.has(i, this)) {
                        present[i] = true
                        extraCount--
                    }
                }
            }
            if (extraCount != 0) {
                val tmp = arrayOfNulls<Any?>(extraCount + ids.size)
                ids.copyInto(tmp, extraCount)
                ids = tmp
                var offset = 0
                for (i in args.indices) {
                    if (!present[i]) ids[offset++] = i
                }
                if (offset != extraCount) throw Kit.codeBug()
                // A redefined argument comes from the slot map, and indexes go first, in order.
                if (ids.asList().subList(offset, ids.size).any { it is Int }) {
                    ids = (ids.filterIsInstance<Int>().sorted() + ids.filter { it !is Int }).toTypedArray()
                }
            }
        }
        return ids
    }

    override fun getOwnPropertyDescriptor(cx: Context, id: Any?): DescriptorInfo? {
        val index = argIndex(id)
        if (index < 0) return super.getOwnPropertyDescriptor(cx, id)
        var value = arg(index)
        if (sharedWithActivation(index)) value = getFromActivation(index)
        if (super.has(index, this)) {
            // The slot was given attributes through defineProperty, so keep them.
            val desc = super.getOwnPropertyDescriptor(cx, id)!!
            desc.value = value
            return desc
        }
        return buildDataDescriptor(value, EMPTY)
    }

    override fun defineOwnProperty(cx: Context, id: Any?, desc: DescriptorInfo, checkValid: Boolean): Boolean {
        val index = argIndex(id)
        if (index >= 0 && !super.has(index, this)) {
            // The argument is an own property already, kept outside the slot map, so it gets its
            // slot first and the definition is checked against it. Upstream treated it as a new
            // property, which a non-extensible arguments object refuses, so freezing one threw,
            // and a partial descriptor took defaults for every field it left out.
            super.defineOwnProperty(cx, id, getOwnPropertyDescriptor(cx, id)!!, false)
        }
        super.defineOwnProperty(cx, id, desc, checkValid)
        if (index < 0) return true
        if (desc.isAccessorDescriptor) {
            removeArg(index)
            return true
        }
        val newValue = desc.value
        if (newValue !== Scriptable.NOT_FOUND) replaceArg(index, newValue)
        // A mapping ends once the property is read-only, with or without a new value (ES2015
        // 9.4.4.2); the slot holds the value from then on.
        if (desc.hasWritable() && !ScriptRuntime.toBoolean(desc.writable)) removeArg(index)
        return true
    }

    /** The index [id] names when it is a live argument, or -1. */
    private fun argIndex(id: Any?): Int {
        if (ScriptRuntime.isSymbol(id) || id is Scriptable) return -1
        val key = ScriptRuntime.toStringIdOrIndex(id)
        if (key.stringId != null) return -1
        val index = key.index
        return if (arg(index) === Scriptable.NOT_FOUND) -1 else index
    }

    /** What `<function>.arguments` gives in ES6: a copy that refuses every write. */
    internal class ReadonlyArguments(arguments: Arguments, cx: Context) : Arguments(arguments.activation, cx) {
        private val initialized = true

        override fun put(index: Int, start: Scriptable, value: Any?) {
            if (initialized) return
            super.put(index, start, value)
        }

        override fun put(name: String, start: Scriptable, value: Any?) {
            if (initialized) return
            super.put(name, start, value)
        }

        override fun put(key: Symbol, start: Scriptable, value: Any?) {
            if (initialized) return
            super.put(key, start, value)
        }

        override fun delete(index: Int) {
            if (initialized) return
            super.delete(index)
        }

        override fun delete(name: String) {
            if (initialized) return
            super.delete(name)
        }

        override fun delete(key: Symbol) {
            if (initialized) return
            super.delete(key)
        }
    }

    private companion object {
        const val CLASS_NAME = "Arguments"
    }
}
