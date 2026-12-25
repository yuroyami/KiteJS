/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.rhino.ast.FunctionNode

/**
 * Everything known about a compiled script or function that does not change per call: its code,
 * its names, its flags and its nested functions. Built once by the code generator through
 * [Builder], then shared by every function object made from it.
 *
 * Upstream also implements the debugger's `DebuggableScript` here. That interface is not ported;
 * the same members exist as plain methods.
 */
@RhinoInternals
public class JSDescriptor<T : ScriptOrFn<T>> private constructor(
    public val code: JSCode<T>?,
    public val constructor: JSCode<T>?,
    public val parent: JSDescriptor<*>?,
    private val paramAndVarNames: Array<String>,
    private val paramIsConst: BooleanArray,
    private val paramIsVar: BooleanArray,
    private val paramIsLexical: BooleanArray,
    internal val parameterSlotNames: List<String>,
    internal val parameterBindingNames: Set<String>,
    internal val parameterLocalNames: List<String>,
    internal val bodyVarNames: Set<String>,
    internal val hasParameterExpressions: Boolean,
    internal val hasParameterInitialization: Boolean,
    internal val parametersCallEval: Boolean,
    internal val annexBOnlyVarNames: Set<String>,
    private val flags: Int,
    public val sourceName: String?,
    private val wholeSource: String?,
    private val rawSourceStart: Int,
    private val rawSourceEnd: Int,
    private val parametersSourceStart: Int,
    public val name: String,
    public val languageVersion: Int,
    public val paramAndVarCount: Int,
    public val paramCount: Int,
    public val arity: Int,
    public val securityDomain: Any?,
    public val functionType: Int,
) {

    public var nestedFunctions: List<JSDescriptor<JSFunction>>? = null
        private set

    /** The module specifiers of generated code are relative to the file that made it, which this names. */
    internal var generatedBy: String? = null

    /** What `import()` in this code resolves its specifier against. */
    internal val referrer: String?
        get() {
            var top: JSDescriptor<*> = this
            while (top.generatedBy == null) top = top.parent ?: return sourceName
            return top.generatedBy
        }

    public val isStrict: Boolean get() = (flags and IS_STRICT_FLAG) != 0
    public val isScript: Boolean get() = (flags and IS_SCRIPT_FLAG) != 0
    public val isTopLevel: Boolean get() = (flags and IS_TOP_LEVEL_FLAG) != 0
    public val isFunction: Boolean get() = functionType != 0
    public val isES6Generator: Boolean get() = (flags and IS_ES6_GENERATOR_FLAG) != 0

    /** An async function or async generator (ECMAScript 2017, 14.7; ECMAScript 2018, 14.5). */
    public val isAsync: Boolean get() = (flags and IS_ASYNC_FLAG) != 0

    /** An async function that is no generator, whose call returns a promise. */
    public val isAsyncFunction: Boolean get() = (flags and (IS_ASYNC_FLAG or IS_ES6_GENERATOR_FLAG)) == IS_ASYNC_FLAG
    public val isShorthand: Boolean get() = (flags and IS_SHORTHAND_FLAG) != 0
    public val hasPrototype: Boolean get() = (flags and HAS_PROTOTYPE_FLAG) != 0
    public val hasLexicalThis: Boolean get() = (flags and HAS_LEXICAL_THIS_FLAG) != 0
    public val isEvalFunction: Boolean get() = (flags and IS_EVAL_FUNCTION_FLAG) != 0
    public val hasRestArg: Boolean get() = (flags and HAS_REST_ARG_FLAG) != 0
    public val hasDefaultParameters: Boolean get() = (flags and HAS_DEFAULT_PARAMETERS_FLAG) != 0
    internal val hasSimpleParameters: Boolean get() = (flags and NON_SIMPLE_PARAMETERS_FLAG) == 0
    public val requiresActivationFrame: Boolean get() = (flags and REQUIRES_ACTIVATION_FRAME_FLAG) != 0
    /** Every name that the parameter list binds, for a scope of the parameters. */
    internal val parameterNames: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) { parameterBindingNames + parameterSlotNames }

    /** The names that the body declares with `var` or as a function. */
    internal val bodyNames: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val names = LinkedHashSet(bodyVarNames)
        for (i in 0 until functionCount) {
            val fn = getFunction(i)
            if (fn.functionType == FunctionNode.FUNCTION_STATEMENT) names.add(fn.functionName)
        }
        names
    }

    public val requiresArgumentObject: Boolean get() = (flags and REQUIRES_ARGUMENT_OBJECT_FLAG) != 0
    public val declaredAsFunctionExpression: Boolean get() = (flags and DECLARED_AS_FUNCTION_EXPRESSION_FLAG) != 0

    /** A named function expression, whose closure gets a read-only binding of its name. */
    internal val bindsOwnName: Boolean get() = (flags and BINDS_OWN_NAME_FLAG) != 0

    /** A function an object literal names after its key. */
    internal val takesPropertyName: Boolean get() = (flags and TAKES_PROPERTY_NAME_FLAG) != 0

    /** A class constructor, which [[Call]] refuses and [[Construct]] runs with class semantics. */
    public val isClassConstructor: Boolean get() = (flags and IS_CLASS_CONSTRUCTOR_FLAG) != 0

    /** The constructor of a class with `extends`, whose `this` is only bound by super(). */
    public val isDerivedConstructor: Boolean get() = (flags and IS_DERIVED_CONSTRUCTOR_FLAG) != 0

    /** A constructor the class did not write. */
    public val isDefaultConstructor: Boolean get() = (flags and IS_DEFAULT_CONSTRUCTOR_FLAG) != 0

    /** The function that computes a class field's initial value. */
    public val isClassFieldInitializer: Boolean get() = (flags and IS_CLASS_FIELD_INITIALIZER_FLAG) != 0

    public val rawSource: String get() = wholeSource!!.substring(rawSourceStart, rawSourceEnd)

    /** The original parameter list and body, without a function or method's name. */
    internal val parametersAndBodySource: String?
        get() = if (parametersSourceStart < 0) null else wholeSource?.substring(parametersSourceStart, rawSourceEnd)

    public fun getParamOrVarConst(index: Int): Boolean = paramIsConst[index]

    internal fun isVarDeclaration(index: Int): Boolean = paramIsVar[index]

    internal fun isLexicalDeclaration(index: Int): Boolean = paramIsLexical[index]

    internal fun hasLexicalDeclaration(name: String): Boolean =
        paramAndVarNames.indices.any { paramIsLexical[it] && paramAndVarNames[it] == name }

    public fun getParamOrVarName(index: Int): String = paramAndVarNames[index]

    /** False when a nested function declaration (not expression) is named [name]. */
    public fun hasFunctionNamed(name: String): Boolean {
        for (f in 0 until functionCount) {
            val functionData = getFunction(f)
            if (!functionData.declaredAsFunctionExpression && name == functionData.name) return false
        }
        return true
    }

    public val functionCount: Int get() = nestedFunctions?.size ?: 0

    public fun getFunction(index: Int): JSDescriptor<JSFunction> = nestedFunctions!![index]

    public val functionName: String
        get() = name

    public val isGeneratedScript: Boolean
        get() = ScriptRuntime.isGeneratedScript(sourceName!!)

    public val lineNumbers: IntArray get() = Interpreter.getLineNumbers(this)

    /** Collects what the code generator learns, then makes the descriptor. */
    public class Builder<T : ScriptOrFn<T>> {
        public var code: JSCode.Builder<T>? = null
        public var constructor: JSCode.Builder<T>? = null
        public var parent: Builder<*>? = null
        public val nestedFunctions: ArrayList<Builder<JSFunction>> = ArrayList()
        public var paramAndVarNames: Array<String>? = null
        public var paramIsConst: BooleanArray? = null
        internal var paramIsVar: BooleanArray? = null
        internal var paramIsLexical: BooleanArray? = null
        internal var parameterSlotNames: List<String> = emptyList()
        internal var parameterBindingNames: Set<String> = emptySet()
        internal var parameterLocalNames: List<String> = emptyList()
        internal var bodyVarNames: Set<String> = emptySet()
        internal var hasParameterExpressions: Boolean = false
        internal var hasParameterInitialization: Boolean = false
        internal var parametersCallEval: Boolean = false
        internal var annexBOnlyVarNames: Set<String> = emptySet()
        public var isStrict: Boolean = false
        public var isScript: Boolean = false
        public var isTopLevel: Boolean = false
        public var isES6Generator: Boolean = false
        public var isAsync: Boolean = false
        public var isShorthand: Boolean = false
        internal var takesPropertyName: Boolean = false
        public var hasPrototype: Boolean = false
        public var hasLexicalThis: Boolean = false
        public var isEvalFunction: Boolean = false
        public var hasRestArg: Boolean = false
        public var sourceFile: String? = null
        public var rawSource: String? = null
        public var rawSourceStart: Int = 0
        public var rawSourceEnd: Int = 0
        internal var parametersSourceStart: Int = -1
        public var name: String? = null
        public var languageVersion: Int = 0
        public var paramAndVarCount: Int = 0
        public var paramCount: Int = 0
        public var arity: Int = 0
        public var hasDefaultParameters: Boolean = false
        internal var nonSimpleParameters: Boolean = false
        public var requiresActivationFrame: Boolean = false
        public var requiresArgumentObject: Boolean = false
        public var declaredAsFunctionExpression: Boolean = false
        public var isClassConstructor: Boolean = false
        public var isDerivedConstructor: Boolean = false
        public var isDefaultConstructor: Boolean = false
        public var isClassFieldInitializer: Boolean = false
        internal var bindsOwnName: Boolean = false
        public var securityDomain: Any? = null
        public var functionType: Int = 0

        public constructor()

        private constructor(parent: Builder<*>) {
            this.parent = parent
            languageVersion = parent.languageVersion
            rawSource = parent.rawSource
            sourceFile = parent.sourceFile
            isStrict = parent.isStrict
            securityDomain = parent.securityDomain
        }

        public fun createChildBuilder(): Builder<JSFunction> {
            val child = Builder<JSFunction>(this)
            nestedFunctions.add(child)
            return child
        }

        /** Builds the whole tree. [consumer] sees each descriptor as it is made, parent first. */
        public fun build(consumer: (JSDescriptor<*>) -> Unit): JSDescriptor<T> {
            check(parent == null)
            return build(null, consumer)
        }

        private fun build(parent: JSDescriptor<*>?, consumer: (JSDescriptor<*>) -> Unit): JSDescriptor<T> {
            var f = 0
            f = f or (if (isStrict) IS_STRICT_FLAG else 0)
            f = f or (if (isScript) IS_SCRIPT_FLAG else 0)
            f = f or (if (isTopLevel) IS_TOP_LEVEL_FLAG else 0)
            f = f or (if (isES6Generator) IS_ES6_GENERATOR_FLAG else 0)
            f = f or (if (isAsync) IS_ASYNC_FLAG else 0)
            f = f or (if (isShorthand) IS_SHORTHAND_FLAG else 0)
            f = f or (if (hasPrototype) HAS_PROTOTYPE_FLAG else 0)
            f = f or (if (hasLexicalThis) HAS_LEXICAL_THIS_FLAG else 0)
            f = f or (if (isEvalFunction) IS_EVAL_FUNCTION_FLAG else 0)
            f = f or (if (hasRestArg) HAS_REST_ARG_FLAG else 0)
            f = f or (if (hasDefaultParameters) HAS_DEFAULT_PARAMETERS_FLAG else 0)
            f = f or (if (nonSimpleParameters) NON_SIMPLE_PARAMETERS_FLAG else 0)
            f = f or (if (requiresActivationFrame) REQUIRES_ACTIVATION_FRAME_FLAG else 0)
            f = f or (if (requiresArgumentObject) REQUIRES_ARGUMENT_OBJECT_FLAG else 0)
            f = f or (if (declaredAsFunctionExpression) DECLARED_AS_FUNCTION_EXPRESSION_FLAG else 0)
            f = f or (if (isClassConstructor) IS_CLASS_CONSTRUCTOR_FLAG else 0)
            f = f or (if (isDerivedConstructor) IS_DERIVED_CONSTRUCTOR_FLAG else 0)
            f = f or (if (isDefaultConstructor) IS_DEFAULT_CONSTRUCTOR_FLAG else 0)
            f = f or (if (isClassFieldInitializer) IS_CLASS_FIELD_INITIALIZER_FLAG else 0)
            f = f or (if (bindsOwnName) BINDS_OWN_NAME_FLAG else 0)
            f = f or (if (takesPropertyName) TAKES_PROPERTY_NAME_FLAG else 0)

            val result = JSDescriptor<T>(
                code!!.build(),
                constructor!!.build(),
                parent,
                paramAndVarNames!!,
                paramIsConst!!,
                paramIsVar ?: BooleanArray(paramAndVarCount),
                paramIsLexical ?: BooleanArray(paramAndVarCount),
                parameterSlotNames, parameterBindingNames, parameterLocalNames, bodyVarNames,
                hasParameterExpressions, hasParameterInitialization, parametersCallEval,
                annexBOnlyVarNames,
                f,
                sourceFile,
                rawSource,
                rawSourceStart,
                rawSourceEnd,
                parametersSourceStart,
                name ?: "",
                languageVersion,
                paramAndVarCount,
                paramCount,
                arity,
                securityDomain,
                functionType,
            )
            consumer(result)
            result.nestedFunctions = nestedFunctions.map { it.build(result, consumer) }
            return result
        }
    }

    private companion object {
        const val IS_STRICT_FLAG = 1
        const val IS_SCRIPT_FLAG = 1 shl 1
        const val IS_TOP_LEVEL_FLAG = 1 shl 2
        const val IS_ES6_GENERATOR_FLAG = 1 shl 3
        const val IS_SHORTHAND_FLAG = 1 shl 4
        const val HAS_PROTOTYPE_FLAG = 1 shl 5
        const val HAS_LEXICAL_THIS_FLAG = 1 shl 6
        const val IS_EVAL_FUNCTION_FLAG = 1 shl 7
        const val HAS_REST_ARG_FLAG = 1 shl 8
        const val HAS_DEFAULT_PARAMETERS_FLAG = 1 shl 9
        const val REQUIRES_ACTIVATION_FRAME_FLAG = 1 shl 10
        const val REQUIRES_ARGUMENT_OBJECT_FLAG = 1 shl 11
        const val DECLARED_AS_FUNCTION_EXPRESSION_FLAG = 1 shl 12
        const val IS_CLASS_CONSTRUCTOR_FLAG = 1 shl 13
        const val IS_DERIVED_CONSTRUCTOR_FLAG = 1 shl 14
        const val IS_DEFAULT_CONSTRUCTOR_FLAG = 1 shl 15
        const val IS_CLASS_FIELD_INITIALIZER_FLAG = 1 shl 16
        const val IS_ASYNC_FLAG = 1 shl 17
        const val NON_SIMPLE_PARAMETERS_FLAG = 1 shl 18
        const val BINDS_OWN_NAME_FLAG = 1 shl 19
        const val TAKES_PROPERTY_NAME_FLAG = 1 shl 20
    }
}
