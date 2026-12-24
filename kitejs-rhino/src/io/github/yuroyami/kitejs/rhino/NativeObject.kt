/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.rhino.ScriptableObject.DescriptorInfo

/**
 * The JavaScript `Object` builtin: the plain object class, its constructor and the methods on
 * both.
 *
 * Upstream also makes every NativeObject a `java.util.Map`; that view is not ported.
 */
@RhinoInternals
public open class NativeObject : ScriptableObject {

    public constructor() : super()

    public constructor(scope: Scriptable, prototype: Scriptable?) : super(scope, prototype)

    override val className: String
        get() = "Object"

    override fun toString(): String = ScriptRuntime.defaultObjectToString(this)

    public companion object {
        private const val OBJECT_TAG = "Object"

        public const val CLASS_NAME: String = "Object"

        public const val PROTO_PROPERTY: String = "__proto__"

        public const val PARENT_PROPERTY: String = "__parent__"

        internal fun init(cx: Context, s: Scriptable, sealed: Boolean): LambdaConstructor {
            val ctor = object : LambdaConstructor(s, CLASS_NAME, 1, ::js_constructorCall, ::js_constructor) {
                override fun construct(cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable =
                    js_constructor(cx, scope, args)

                /** With another newTarget, Object ignores its argument and makes an ordinary object (ES 20.1.1.1 step 1). */
                override fun construct(cx: Context, scope: Scriptable, args: Array<Any?>, newTarget: Scriptable): Scriptable {
                    if (newTarget === this) return construct(cx, scope, args)
                    val obj = NativeObject()
                    obj.prototype = AbstractEcmaObjectOperations.getPrototypeFromConstructor(cx, newTarget) { getObjectPrototype(it) }
                    obj.parentScope = ScriptableObject.getTopLevelScope(scope)
                    return obj
                }
            }
            val proto = NativeObject()
            proto.parentScope = s
            ctor.setPrototypeProperty(proto)
            proto.defineProperty("constructor", ctor, DONTENUM)
            defOnCtor(ctor, s, "getPrototypeOf", 1, ::js_getPrototypeOf)
            if (Context.getCurrentContext()!!.languageVersion >= Context.VERSION_ES6) {
                defOnCtor(ctor, s, "setPrototypeOf", 2, ::js_setPrototypeOf)
                defOnCtor(ctor, s, "entries", 1, ::js_entries)
                defOnCtor(ctor, s, "fromEntries", 1, ::js_fromEntries)
                defOnCtor(ctor, s, "values", 1, ::js_values)
                defOnCtor(ctor, s, "hasOwn", 2, ::js_hasOwn)
            }
            defOnCtor(ctor, s, "keys", 1, ::js_keys)
            defOnCtor(ctor, s, "getOwnPropertyNames", 1, ::js_getOwnPropertyNames)
            defOnCtor(ctor, s, "getOwnPropertySymbols", 1, ::js_getOwnPropertySymbols)
            defOnCtor(ctor, s, "getOwnPropertyDescriptor", 2, ::js_getOwnPropDesc)
            defOnCtor(ctor, s, "getOwnPropertyDescriptors", 1, ::js_getOwnPropDescs)
            defOnCtor(ctor, s, "defineProperty", 3, ::js_defineProperty)
            defOnCtor(ctor, s, "isExtensible", 1, ::js_isExtensible)
            defOnCtor(ctor, s, "preventExtensions", 1, ::js_preventExtensions)
            defOnCtor(ctor, s, "defineProperties", 2, ::js_defineProperties)
            defOnCtor(ctor, s, "create", 2, ::js_create)
            defOnCtor(ctor, s, "isSealed", 1, ::js_isSealed)
            defOnCtor(ctor, s, "isFrozen", 1, ::js_isFrozen)
            defOnCtor(ctor, s, "seal", 1, ::js_seal)
            defOnCtor(ctor, s, "freeze", 1, ::js_freeze)
            defOnCtor(ctor, s, "assign", 2, ::js_assign)
            defOnCtor(ctor, s, "is", 2, ::js_is)
            defOnCtor(ctor, s, "groupBy", 2, ::js_groupBy)
            defOnProto(ctor, s, "toString", 0, ::js_toString)
            defOnProto(ctor, s, "toLocaleString", 0, ::js_toLocaleString)
            defOnProto(ctor, s, "__lookupGetter__", 1, ::js_lookupGetter)
            defOnProto(ctor, s, "__lookupSetter__", 1, ::js_lookupSetter)
            defOnProto(ctor, s, "__defineGetter__", 2, ::js_defineGetter)
            defOnProto(ctor, s, "__defineSetter__", 2, ::js_defineSetter)
            defOnProto(ctor, s, "hasOwnProperty", 1, ::js_hasOwnProperty)
            defOnProto(ctor, s, "propertyIsEnumerable", 1, ::js_propertyIsEnumerable)
            defOnProto(ctor, s, "valueOf", 0, ::js_valueOf)
            defOnProto(ctor, s, "isPrototypeOf", 1, ::js_isPrototypeOf)
            defOnProto(ctor, s, "toSource", 0, ScriptRuntime::defaultObjectToSource)
            ctor.setPrototypePropertyAttributes(PERMANENT or READONLY or DONTENUM)
            defineProperty(s, CLASS_NAME, ctor, DONTENUM)
            if (cx.languageVersion >= Context.VERSION_ES6) {
                ctor.definePrototypeProperty(
                    cx,
                    PROTO_PROPERTY,
                    LambdaGetterFunction { thisObj -> js_protoGetter(thisObj) },
                    LambdaSetterFunction { thisObj, proto -> js_protoSetter(thisObj, proto) },
                    DONTENUM or READONLY,
                )
            }
            if (sealed) {
                ctor.sealObject()
                (ctor.prototypeProperty as NativeObject).sealObject()
            }
            return ctor
        }

        private fun defOnCtor(constructor: LambdaConstructor, scope: Scriptable, name: String, length: Int, target: SerializableCallable) {
            constructor.defineConstructorMethod(scope, name, length, null, target, DONTENUM, DONTENUM or READONLY)
        }

        private fun defOnProto(constructor: LambdaConstructor, scope: Scriptable, name: String, length: Int, target: SerializableCallable) {
            constructor.definePrototypeMethod(scope, name, length, target)
        }

        private fun js_constructorCall(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            if (args.isEmpty() || args[0] == null || Undefined.isUndefined(args[0])) {
                return cx.newObject(scope)
            }
            return ScriptRuntime.toObject(cx, scope, args[0])
        }

        private fun js_constructor(cx: Context, scope: Scriptable, args: Array<Any?>): Scriptable {
            if (args.isEmpty() || args[0] == null || Undefined.isUndefined(args[0])) {
                return cx.newObject(scope)
            }
            return ScriptRuntime.toObject(cx, scope, args[0])
        }

        private fun js_toLocaleString(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            if (thisObj == null) {
                throw ScriptRuntime.notFunctionError(null)
            }
            val toString = getProperty(thisObj, "toString")
            if (toString !is Callable) {
                throw ScriptRuntime.notFunctionError(toString)
            }
            return toString.call(cx, scope, thisObj, ScriptRuntime.emptyArgs)
        }

        private fun js_toString(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            if (cx.hasFeature(Context.FEATURE_TO_STRING_AS_SOURCE)) {
                var s = ScriptRuntime.defaultObjectToSource(cx, scope, thisObj, args)
                val l = s.length
                if (l != 0 && s[0] == '(' && s[l - 1] == ')') {
                    s = s.substring(1, l - 1)
                }
                return s
            }
            return ScriptRuntime.defaultObjectToString(thisObj)
        }

        private fun js_valueOf(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            if (cx.languageVersion >= Context.VERSION_1_8 && (thisObj == null || Undefined.isUndefined(thisObj))) {
                throw ScriptRuntime.typeErrorById("msg." + (if (thisObj == null) "null" else "undef") + ".to.object")
            }
            return thisObj
        }

        /** Object.prototype.hasOwnProperty: ToPropertyKey comes before ToObject(this) (ES 20.1.3.2). */
        private fun js_hasOwnProperty(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val key = ScriptRuntime.toPropertyKey(if (args.isEmpty()) Undefined.instance else args[0])
            if (cx.languageVersion >= Context.VERSION_1_8 && (thisObj == null || Undefined.isUndefined(thisObj))) {
                throw ScriptRuntime.typeErrorById("msg." + (if (thisObj == null) "null" else "undef") + ".to.object")
            }
            return AbstractEcmaObjectOperations.hasOwnPropertyKey(cx, ScriptableObject.ensureScriptable(thisObj), key)
        }

        private fun js_propertyIsEnumerable(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            // ToPropertyKey comes before ToObject(this), so a key whose conversion throws wins
            // over a missing this, and a wrapper converting to a symbol is looked up as that symbol.
            val key = ScriptRuntime.toPropertyKey(if (args.isEmpty()) Undefined.instance else args[0])
            if (cx.languageVersion >= Context.VERSION_1_8 && (thisObj == null || Undefined.isUndefined(thisObj))) {
                throw ScriptRuntime.typeErrorById("msg." + (if (thisObj == null) "null" else "undef") + ".to.object")
            }
            var result: Boolean
            // A proxy answers through [[GetOwnProperty]], its getOwnPropertyDescriptor trap; upstream
            // asked the has trap, which also sees inherited properties.
            if (thisObj is NativeProxy) {
                return ScriptRuntime.wrapBoolean(AbstractEcmaObjectOperations.isOwnEnumerable(cx, thisObj, key))
            }
            if (key is Symbol) {
                result = (thisObj as SymbolScriptable).has(key, thisObj)
                result = result && isEnumerable(key, thisObj)
            } else {
                val s = ScriptRuntime.toStringIdOrIndex(key)
                try {
                    val stringId = s.stringId
                    if (stringId == null) {
                        result = thisObj!!.has(s.index, thisObj)
                        result = result && isEnumerable(s.index, thisObj)
                    } else {
                        result = thisObj!!.has(stringId, thisObj)
                        result = result && isEnumerable(stringId, thisObj)
                    }
                } catch (ee: EvaluatorException) {
                    val prefix = ScriptRuntime.getMessageById("msg.prop.not.found", s.stringId ?: s.index.toString())
                    if (ee.message.startsWith(prefix)) {
                        result = false
                    } else {
                        throw ee
                    }
                }
            }
            return ScriptRuntime.wrapBoolean(result)
        }

        private fun js_isPrototypeOf(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            // What is no object has no prototype to look for, whatever `this` is.
            if (args.isEmpty() || !ScriptRuntime.isObject(args[0])) return false
            if (cx.languageVersion >= Context.VERSION_1_8 && (thisObj == null || Undefined.isUndefined(thisObj))) {
                throw ScriptRuntime.typeErrorById("msg." + (if (thisObj == null) "null" else "undef") + ".to.object")
            }
            var result = false
            if (args[0] is Scriptable) {
                var v: Scriptable? = args[0] as Scriptable
                do {
                    v = v!!.prototype
                    if (v === thisObj) {
                        result = true
                        break
                    }
                } while (v != null)
            }
            return ScriptRuntime.wrapBoolean(result)
        }

        /**
         * The `__proto__` getter (ES B.2.2.1.1): ToObject(this), then its prototype. An undefined
         * `this` is a TypeError; upstream cast it to an object and crashed with a host
         * ClassCastException.
         */
        private fun js_protoGetter(thisObj: Scriptable?): Any? {
            // 1. Let O be ? ToObject(this value).  2. Return ? O.[[GetPrototypeOf]](). Upstream
            // cast without the check, so a null or undefined this crashed with a host exception.
            if (thisObj == null || Undefined.isUndefined(thisObj)) {
                throw ScriptRuntime.typeErrorById(if (thisObj == null) "msg.null.to.object" else "msg.undef.to.object")
            }
            return ScriptRuntime.toObject(thisObj, thisObj).prototype
        }

        /** `obj.__proto__ = proto` with the spec's checks. */
        public fun js_protoSetter(thisObj: Scriptable?, proto: Any?) {
            // 1. Let O be ? RequireObjectCoercible(this value).
            // 2. If proto is not an Object and proto is not null, return undefined.
            // 3. If O is not an Object, return undefined.
            // 4. Let status be ? O.[[SetPrototypeOf]](proto). 5. If status is false, throw a TypeError.
            val o = ScriptRuntimeES6.requireObjectCoercible(null, thisObj, CLASS_NAME, PROTO_PROPERTY)
            if (proto !is Scriptable && proto != null) return
            if (ScriptRuntime.isSymbol(proto)) return
            if (o !is ScriptableObject || !ScriptRuntime.isObject(o)) return
            if (!o.setPrototypeOf(Context.getContext(), proto as Scriptable?)) throw o.prototypeRefusedError(proto as Scriptable?)
        }

        private fun js_defineGetter(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
            js_defineGetterOrSetter(cx, scope, false, thisObj, args)

        private fun js_defineSetter(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
            js_defineGetterOrSetter(cx, scope, true, thisObj, args)

        /** ToObject for the `this` of the four legacy accessor methods. */
        private fun accessorHolder(thisObj: Scriptable?): Scriptable {
            if (thisObj == null || Undefined.isUndefined(thisObj)) {
                throw ScriptRuntime.typeErrorById(if (thisObj == null) "msg.null.to.object" else "msg.undef.to.object")
            }
            return thisObj
        }

        /**
         * `__defineGetter__` and `__defineSetter__` (ECMA-262, B.2.2.2 and B.2.2.3), through
         * DefinePropertyOrThrow. Upstream 1.9.1 wrote to the slots of the object itself.
         */
        private fun js_defineGetterOrSetter(cx: Context, scope: Scriptable, isSetter: Boolean, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val obj = accessorHolder(thisObj)
            val accessor = args.getOrElse(1) { Undefined.instance }
            if (accessor !is Callable) throw ScriptRuntime.notFunctionError(accessor)
            val absent = Scriptable.NOT_FOUND
            val desc = DescriptorInfo(true, absent, true, if (isSetter) absent else accessor, if (isSetter) accessor else absent, absent)
            val key = ScriptRuntime.toPropertyKey(args[0])
            if (!ensureScriptableObject(obj).defineOwnProperty(cx, key, desc)) {
                throw ScriptRuntime.typeErrorById("msg.define.refused", ScriptRuntime.toString(if (key is Symbol) key.toString() else key))
            }
            return Undefined.instance
        }

        private fun js_lookupGetter(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
            js_lookupGetterOrSetter(cx, scope, false, thisObj, args)

        private fun js_lookupSetter(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? =
            js_lookupGetterOrSetter(cx, scope, true, thisObj, args)

        /** `__lookupGetter__` and `__lookupSetter__` (ECMA-262, B.2.2.4 and B.2.2.5): the nearest property with the key decides. */
        private fun js_lookupGetterOrSetter(cx: Context, scope: Scriptable, isSetter: Boolean, thisObj: Scriptable?, args: Array<Any?>): Any? {
            var obj: Scriptable? = accessorHolder(thisObj)
            val key = ScriptRuntime.toPropertyKey(args.getOrElse(0) { Undefined.instance })
            while (obj != null) {
                val desc = obj.getOwnPropertyDescriptor(cx, key)
                if (desc != null) {
                    val accessor = if (isSetter) desc.setter else desc.getter
                    return if (accessor === Scriptable.NOT_FOUND || accessor == null) Undefined.instance else accessor
                }
                obj = obj.prototype
            }
            return Undefined.instance
        }

        private fun js_getPrototypeOf(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = getCompatibleObject(cx, scope, arg)
            return obj.prototype
        }

        /**
         * Object.setPrototypeOf: the object is checked for null and undefined first, then the
         * prototype for being an object or null, and the object's [[SetPrototypeOf]] refusing is a
         * TypeError (ES 20.1.2.23). Upstream checked the prototype first and decided the refusal
         * itself, missing a proxy's trap answer and Object.prototype's immutable prototype.
         */
        private fun js_setPrototypeOf(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            if (args.size < 2) {
                throw ScriptRuntime.typeErrorById("msg.method.missing.parameter", "Object.setPrototypeOf", "2", args.size.toString())
            }
            val arg0 = args[0]
            if (cx.languageVersion >= Context.VERSION_ES6) {
                ScriptRuntimeES6.requireObjectCoercible(cx, arg0, OBJECT_TAG, "setPrototypeOf")
            }
            val proto = args[1]
            if (proto != null && (proto !is Scriptable || !ScriptRuntime.isObject(proto))) {
                throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(proto))
            }
            if (!ScriptRuntime.isObject(arg0)) return arg0
            val obj = arg0 as Scriptable
            if (!obj.setPrototypeOf(cx, proto as Scriptable?)) {
                if (obj is ScriptableObject) throw obj.prototypeRefusedError(proto)
                throw ScriptRuntime.typeError("Object refused to set its prototype")
            }
            return arg0
        }

        private fun js_keys(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = getCompatibleObject(cx, scope, arg)
            val ids: Array<Any?> = AbstractEcmaObjectOperations.ownKeysForEnumeration(obj, false)
                .filter { AbstractEcmaObjectOperations.isOwnEnumerable(cx, obj, it!!) }
                .map { ScriptRuntime.toString(it) }.toTypedArray()
            return cx.newArray(scope, ids)
        }

        /**
         * Object.entries and Object.values: EnumerableOwnProperties, which asks [[GetOwnProperty]]
         * for each key just before reading it. Upstream checked every key with `has` instead, which
         * for a proxy called the has trap the spec never calls and no getOwnPropertyDescriptor trap
         * at all.
         */
        private fun js_entries(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = getCompatibleObject(cx, scope, arg)
            val result = ArrayList<Any?>()
            for (key in AbstractEcmaObjectOperations.ownKeysForEnumeration(obj, false)) {
                if (!AbstractEcmaObjectOperations.isOwnEnumerable(cx, obj, key!!)) continue
                val value = AbstractEcmaObjectOperations.getForEnumeration(cx, obj, key)
                result.add(cx.newArray(scope, arrayOf(ScriptRuntime.toString(key), value)))
            }
            return cx.newArray(scope, result.toTypedArray())
        }

        private fun js_fromEntries(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            var arg = if (args.isEmpty()) Undefined.instance else args[0]
            arg = getCompatibleObject(cx, scope, arg)
            val obj = cx.newObject(scope)
            ScriptRuntime.loadFromIterable(cx, scope, arg) { key, value ->
                AbstractEcmaObjectOperations.rawPut(obj, ScriptRuntime.toPropertyKey(key), obj, value)
            }
            return obj
        }

        private fun js_values(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = getCompatibleObject(cx, scope, arg)
            val result = ArrayList<Any?>()
            for (key in AbstractEcmaObjectOperations.ownKeysForEnumeration(obj, false)) {
                if (!AbstractEcmaObjectOperations.isOwnEnumerable(cx, obj, key!!)) continue
                result.add(AbstractEcmaObjectOperations.getForEnumeration(cx, obj, key))
            }
            return cx.newArray(scope, result.toTypedArray())
        }

        private fun js_hasOwn(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val propertyName = if (args.size < 2) Undefined.instance else args[1]
            val obj = getCompatibleObject(cx, scope, arg)
            return AbstractEcmaObjectOperations.hasOwnPropertyKey(cx, obj, ScriptRuntime.toPropertyKey(propertyName))
        }

        private fun js_getOwnPropertyNames(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = getCompatibleObject(cx, scope, arg)
            val ids: Array<Any?> = obj.ownPropertyKeys().filter { it !is Symbol }.map { ScriptRuntime.toString(it) }.toTypedArray()
            return cx.newArray(scope, ids)
        }

        private fun js_getOwnPropertySymbols(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = getCompatibleObject(cx, scope, arg)
            val ids = obj.ownPropertyKeys()
            val syms = ArrayList<Any?>()
            for (o in ids) {
                if (o is Symbol) syms.add(o)
            }
            return cx.newArray(scope, syms.toTypedArray())
        }

        private fun js_getOwnPropDesc(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = getCompatibleObject(cx, scope, arg)
            val nameArg = if (args.size < 2) Undefined.instance else args[1]
            val desc = obj.getOwnPropertyDescriptor(cx, ScriptRuntime.toPropertyKey(nameArg))
            return desc?.toObject(scope) ?: Undefined.instance
        }

        private fun js_getOwnPropDescs(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = getCompatibleObject(cx, scope, arg)
            val descs = cx.newObject(scope) as ScriptableObject
            val ids = obj.ownPropertyKeys()
            for (key in ids) {
                val desc = obj.getOwnPropertyDescriptor(cx, key) ?: continue
                AbstractEcmaObjectOperations.createDataProperty(cx, descs, ScriptRuntime.toPropertyKey(key), desc.toObject(scope))
            }
            return descs
        }

        private fun js_defineProperty(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = AbstractEcmaObjectOperations.ensureObject(arg)
            // The key is converted before the descriptor is read, and only once (ES2015 19.1.2.4).
            val key = ScriptRuntime.toPropertyKey(if (args.size < 2) Undefined.instance else args[1])
            val descArg = if (args.size < 3) Undefined.instance else args[2]
            val desc = DescriptorInfo(AbstractEcmaObjectOperations.ensureObject(descArg))
            checkPropertyDefinition(desc)
            // DefinePropertyOrThrow: a refusal, which a typed array or a proxy can answer, is a
            // TypeError.
            val defined = if (obj is ScriptableObject) {
                // Retain the existing detailed diagnostics for ordinary engine objects.
                obj.defineOwnProperty(cx, key, desc)
            } else {
                obj.defineOwnPropertyOrFalse(cx, key, desc)
            }
            if (!defined) {
                throw ScriptRuntime.typeErrorById("msg.define.refused", if (key is Symbol) key.toString() else ScriptRuntime.toString(key))
            }
            return obj
        }

        private fun js_isExtensible(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            if (cx.languageVersion >= Context.VERSION_ES6 && !ScriptRuntime.isObject(arg)) {
                return false
            }
            val obj = AbstractEcmaObjectOperations.ensureObject(arg)
            return obj.isExtensible
        }

        private fun js_preventExtensions(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            if (cx.languageVersion >= Context.VERSION_ES6 && !ScriptRuntime.isObject(arg)) {
                return arg
            }
            val obj = AbstractEcmaObjectOperations.ensureObject(arg)
            if (!obj.preventExtensions()) {
                throw ScriptRuntime.typeError("Object.preventExtensions is not allowed")
            }
            return obj
        }

        private fun js_defineProperties(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = AbstractEcmaObjectOperations.ensureObject(arg)
            val propsObj = if (args.size < 2) Undefined.instance else args[1]
            val props = ScriptRuntime.toObject(scope, propsObj)
            AbstractEcmaObjectOperations.defineOwnProperties(cx, obj, props)
            return obj
        }

        private fun js_create(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            val obj = if (arg == null) null else ensureScriptable(arg)
            val newObject = NativeObject()
            newObject.parentScope = scope
            newObject.prototype = obj
            if (args.size > 1 && !Undefined.isUndefined(args[1])) {
                val props = ScriptRuntime.toObject(scope, args[1])
                AbstractEcmaObjectOperations.defineOwnProperties(cx, newObject, props)
            }
            return newObject
        }

        private fun js_isSealed(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            if (cx.languageVersion >= Context.VERSION_ES6 && !ScriptRuntime.isObject(arg)) {
                return true
            }
            return AbstractEcmaObjectOperations.testIntegrityLevel(cx, arg, AbstractEcmaObjectOperations.INTEGRITY_LEVEL.SEALED)
        }

        private fun js_isFrozen(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            if (cx.languageVersion >= Context.VERSION_ES6 && !ScriptRuntime.isObject(arg)) {
                return true
            }
            return AbstractEcmaObjectOperations.testIntegrityLevel(cx, arg, AbstractEcmaObjectOperations.INTEGRITY_LEVEL.FROZEN)
        }

        private fun js_seal(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            if (cx.languageVersion >= Context.VERSION_ES6 && !ScriptRuntime.isObject(arg)) {
                return arg
            }
            val status = AbstractEcmaObjectOperations.setIntegrityLevel(cx, arg, AbstractEcmaObjectOperations.INTEGRITY_LEVEL.SEALED)
            if (!status) {
                throw ScriptRuntime.typeError("Object is not sealable")
            }
            return arg
        }

        private fun js_freeze(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val arg = if (args.isEmpty()) Undefined.instance else args[0]
            if (cx.languageVersion >= Context.VERSION_ES6 && !ScriptRuntime.isObject(arg)) {
                return arg
            }
            val status = AbstractEcmaObjectOperations.setIntegrityLevel(cx, arg, AbstractEcmaObjectOperations.INTEGRITY_LEVEL.FROZEN)
            if (!status) {
                throw ScriptRuntime.typeError("Object is not freezable")
            }
            return arg
        }

        /**
         * Object.assign: each source's own keys in [[OwnPropertyKeys]] order, symbols among them,
         * each asked [[GetOwnProperty]] and, when enumerable, read and written with Set(to, key,
         * value, true). Upstream walked the strings and then the symbols, asked `has` before the
         * descriptor, and did not throw when a proxy's set trap or an accessor without a setter
         * refused the write.
         */
        private fun js_assign(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val targetObj = if (args.isNotEmpty()) {
                ScriptRuntime.toObject(cx, scope, args[0])
            } else {
                ScriptRuntime.toObject(cx, scope, Undefined.instance)
            }
            for (i in 1 until args.size) {
                val source = args[i]
                if (source == null || Undefined.isUndefined(source)) continue
                val sourceObj = ScriptRuntime.toObject(cx, scope, source)
                for (key in AbstractEcmaObjectOperations.ownKeysForEnumeration(sourceObj, true)) {
                    if (!AbstractEcmaObjectOperations.isOwnEnumerable(cx, sourceObj, key!!)) continue
                    val v = AbstractEcmaObjectOperations.getForEnumeration(cx, sourceObj, key)
                    AbstractEcmaObjectOperations.setOrThrow(cx, targetObj, key, v)
                }
            }
            return targetObj
        }

        private fun js_is(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val a1 = if (args.isEmpty()) Undefined.instance else args[0]
            val a2 = if (args.size < 2) Undefined.instance else args[1]
            return ScriptRuntime.wrapBoolean(ScriptRuntime.same(a1, a2))
        }

        private fun js_groupBy(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
            val items = if (args.isEmpty()) Undefined.instance else args[0]
            val callback = if (args.size < 2) Undefined.instance else args[1]
            val groups = AbstractEcmaObjectOperations.groupBy(
                cx, scope, OBJECT_TAG, "groupBy", items, callback, AbstractEcmaObjectOperations.KEY_COERCION.PROPERTY,
            )
            val obj = cx.newObject(scope) as NativeObject
            obj.prototype = null
            for ((key, values) in groups) {
                val elements = cx.newArray(scope, values.toTypedArray())
                val desc = cx.newObject(scope) as ScriptableObject
                desc.put("enumerable", desc, true)
                desc.put("configurable", desc, true)
                desc.put("value", desc, elements)
                obj.defineOwnProperty(cx, key, desc)
            }
            return obj
        }

        private fun isEnumerable(index: Int, obj: Any?): Boolean {
            if (obj is ScriptableObject) {
                return try {
                    val attrs = obj.getAttributes(index)
                    (attrs and DONTENUM) == 0
                } catch (re: RhinoException) {
                    true
                }
            }
            return true
        }

        private fun isEnumerable(key: String, obj: Any?): Boolean {
            if (obj is ScriptableObject) {
                return try {
                    val attrs = obj.getAttributes(key)
                    (attrs and DONTENUM) == 0
                } catch (re: RhinoException) {
                    true
                }
            }
            return true
        }

        private fun isEnumerable(sym: Symbol, obj: Any?): Boolean {
            if (obj is ScriptableObject) {
                return try {
                    val attrs = obj.getAttributes(sym)
                    (attrs and DONTENUM) == 0
                } catch (re: RhinoException) {
                    true
                }
            }
            return true
        }

        private fun getCompatibleObject(cx: Context, scope: Scriptable, arg: Any?): Scriptable {
            if (cx.languageVersion >= Context.VERSION_ES6) {
                val s = ScriptRuntime.toObject(cx, scope, arg)
                return ensureScriptable(s)
            }
            return ensureScriptable(arg)
        }
    }
}
