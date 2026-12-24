/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/** One frame of a captured stack, as handed to `Error.prepareStackTrace`. */
@RhinoInternals
public class NativeCallSite private constructor() : IdScriptableObject() {

    private var element: ScriptStackElement? = null

    internal fun setElement(elt: ScriptStackElement?) {
        element = elt
    }

    override val className: String
        get() = "CallSite"

    override fun initPrototypeId(id: Int) {
        val s: String
        val arity = 0
        when (id) {
            Id_getThis -> s = "getThis"
            Id_getTypeName -> s = "getTypeName"
            Id_getFunction -> s = "getFunction"
            Id_getFunctionName -> s = "getFunctionName"
            Id_getMethodName -> s = "getMethodName"
            Id_getFileName -> s = "getFileName"
            Id_getLineNumber -> s = "getLineNumber"
            Id_getColumnNumber -> s = "getColumnNumber"
            Id_getEvalOrigin -> s = "getEvalOrigin"
            Id_isToplevel -> s = "isToplevel"
            Id_isEval -> s = "isEval"
            Id_isNative -> s = "isNative"
            Id_isConstructor -> s = "isConstructor"
            Id_toString -> s = "toString"
            else -> throw IllegalArgumentException(id.toString())
        }
        initPrototypeMethod(CALLSITE_TAG, id, s, arity)
    }

    override fun execIdCall(f: IdFunctionObject, cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
        if (!f.hasTag(CALLSITE_TAG)) {
            return super.execIdCall(f, cx, scope, thisObj, args)
        }
        return when (f.methodId()) {
            Id_getFunctionName -> getFunctionName(thisObj)
            Id_getFileName -> getFileName(thisObj)
            Id_getLineNumber -> getLineNumber(thisObj)
            Id_getThis, Id_getTypeName, Id_getFunction, Id_getColumnNumber -> Undefined.instance
            Id_getMethodName -> null
            Id_getEvalOrigin, Id_isEval, Id_isConstructor, Id_isNative, Id_isToplevel -> false
            Id_toString -> js_toString(thisObj)
            else -> throw IllegalArgumentException(f.methodId().toString())
        }
    }

    override fun toString(): String = element?.toString() ?: ""

    override fun findPrototypeId(name: String): Int = when (name) {
        "getThis" -> Id_getThis
        "getTypeName" -> Id_getTypeName
        "getFunction" -> Id_getFunction
        "getFunctionName" -> Id_getFunctionName
        "getMethodName" -> Id_getMethodName
        "getFileName" -> Id_getFileName
        "getLineNumber" -> Id_getLineNumber
        "getColumnNumber" -> Id_getColumnNumber
        "getEvalOrigin" -> Id_getEvalOrigin
        "isToplevel" -> Id_isToplevel
        "isEval" -> Id_isEval
        "isNative" -> Id_isNative
        "isConstructor" -> Id_isConstructor
        "toString" -> Id_toString
        else -> 0
    }

    public companion object {
        private const val CALLSITE_TAG = "CallSite"

        internal fun init(scope: Scriptable, sealed: Boolean) {
            // Parked on the scope: a script has no use for a constructor that only makes empty sites.
            val prototype = NativeCallSite()
            prototype.parentScope = scope
            prototype.prototype = getObjectPrototype(scope)
            prototype.activatePrototypeMap(MAX_PROTOTYPE_ID)
            if (sealed) prototype.sealObject()
            (scope as ScriptableObject).associateValue(CALLSITE_TAG, prototype)
        }

        internal fun make(scope: Scriptable): NativeCallSite {
            val top = getTopLevelScope(scope)
            val cs = NativeCallSite()
            cs.parentScope = top
            cs.prototype = getTopScopeValue(top, CALLSITE_TAG) as Scriptable
            return cs
        }

        /** Walks up to the first CallSite in the prototype chain, if any. */
        private fun realSite(obj: Scriptable?): NativeCallSite? {
            var o = obj
            while (o != null && o !is NativeCallSite) o = o.prototype
            return o
        }

        private fun js_toString(obj: Scriptable?): Any? {
            val cs = realSite(obj) ?: return Scriptable.NOT_FOUND
            val sb = StringBuilder()
            cs.element!!.renderJavaStyle(sb)
            return sb.toString()
        }

        private fun getFunctionName(obj: Scriptable?): Any? {
            val cs = realSite(obj) ?: return Scriptable.NOT_FOUND
            return cs.element?.functionName
        }

        private fun getFileName(obj: Scriptable?): Any? {
            val cs = realSite(obj) ?: return Scriptable.NOT_FOUND
            return cs.element?.fileName
        }

        private fun getLineNumber(obj: Scriptable?): Any? {
            val cs = realSite(obj) ?: return Scriptable.NOT_FOUND
            val element = cs.element
            if (element == null || element.lineNumber < 0) return Undefined.instance
            return element.lineNumber
        }

        private const val Id_getThis = 1
        private const val Id_getTypeName = 2
        private const val Id_getFunction = 3
        private const val Id_getFunctionName = 4
        private const val Id_getMethodName = 5
        private const val Id_getFileName = 6
        private const val Id_getLineNumber = 7
        private const val Id_getColumnNumber = 8
        private const val Id_getEvalOrigin = 9
        private const val Id_isToplevel = 10
        private const val Id_isEval = 11
        private const val Id_isNative = 12
        private const val Id_isConstructor = 13
        private const val Id_toString = 14
        private const val MAX_PROTOTYPE_ID = 14
    }
}
