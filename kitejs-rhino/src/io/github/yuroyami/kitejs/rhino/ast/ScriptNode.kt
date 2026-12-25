/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.ast

import io.github.yuroyami.kitejs.rhino.RhinoInternals
import io.github.yuroyami.kitejs.rhino.Node
import io.github.yuroyami.kitejs.rhino.Token

/**
 * Base type for [AstRoot] and [FunctionNode], which collect much of the same information.
 */
@RhinoInternals
public open class ScriptNode(pos: Int = -1) : Scope(pos) {

    /** The URI, path or descriptive text naming the origin of this script's source. */
    public var sourceName: String? = null

    /** Start offset of the raw source. Only valid when [rawSource] is non-null. */
    public var rawSourceStart: Int = -1

    /** End offset of the raw source. Only valid when [rawSource] is non-null. */
    public var rawSourceEnd: Int = -1

    /** The raw source, or null if it was not recorded. Used by the code generator. */
    public var rawSource: String? = null

    private var functionList: MutableList<FunctionNode>? = null
    private var regexps: MutableList<RegExpLiteral>? = null
    private var templateLiterals: MutableList<TemplateLiteral>? = null

    /** Every symbol in this script or function, in declaration order. */
    public var symbols: MutableList<Symbol> = ArrayList(4)

    internal val blockFunctionCandidates: MutableList<FunctionNode> = mutableListOf()
    internal val annexBOnlyVarNames: MutableSet<String> = mutableSetOf()

    /** Number of parameters, counted as [Token.LP] symbols arrive. */
    public var paramCount: Int = 0
        private set

    private var variableNames: Array<String>? = null
    private var isConsts: BooleanArray? = null

    private var tempNumber = 0

    public var isInStrictMode: Boolean = false

    public var isMethodDefinition: Boolean = false

    init {
        // During parsing a ScriptNode or FunctionNode's top scope is itself.
        this.top = this
        this.typeField = Token.SCRIPT
    }

    /** Used by the code generator. */
    public fun setRawSourceBounds(start: Int, end: Int) {
        this.rawSourceStart = start
        this.rawSourceEnd = end
    }

    /**
     * Base (starting) line number for this script or function. Setting it is a one-time
     * operation and fails if the line number is already set.
     */
    public var baseLineno: Int
        get() = linenoField
        set(value) {
            if (value < 0 || linenoField >= 0) codeBug()
            linenoField = value
        }

    public var endLineno: Int = -1
        set(value) {
            // One time action.
            if (value < 0 || field >= 0) codeBug()
            field = value
        }

    public val functionCount: Int
        get() = functionList?.size ?: 0

    public fun getFunctionNode(i: Int): FunctionNode = functionList!![i]

    public val functions: List<FunctionNode> get() = functionList ?: emptyList()

    /**
     * Adds a [FunctionNode] to the functions table for codegen. Does not set the parent of
     * the node.
     *
     * @return the index of the function within its parent
     */
    public open fun addFunction(fnNode: FunctionNode): Int {
        if (functionList == null) functionList = mutableListOf()
        functionList!!.add(fnNode)
        return functionList!!.size - 1
    }

    public val regexpCount: Int
        get() = regexps?.size ?: 0

    public fun getRegexpString(index: Int): String? = regexps!![index].value

    internal fun getRegexp(index: Int): RegExpLiteral = regexps!![index]

    public fun getRegexpFlags(index: Int): String? = regexps!![index].flags

    /** Called by IRFactory to add a RegExp to the regexp table. */
    public fun addRegExp(re: RegExpLiteral) {
        if (regexps == null) regexps = mutableListOf()
        regexps!!.add(re)
        re.putIntProp(REGEXP_PROP, regexps!!.size - 1)
    }

    public val templateLiteralCount: Int
        get() = templateLiterals?.size ?: 0

    public fun getTemplateLiteralStrings(index: Int): List<TemplateCharacters> =
        templateLiterals!![index].templateStrings

    /** Called by IRFactory to add a template literal to the table. */
    public fun addTemplateLiteral(templateLiteral: TemplateLiteral) {
        if (templateLiterals == null) templateLiterals = mutableListOf()
        templateLiterals!!.add(templateLiteral)
        templateLiteral.putIntProp(TEMPLATE_LITERAL_PROP, templateLiterals!!.size - 1)
    }

    public fun getIndexForNameNode(nameNode: Node): Int {
        if (variableNames == null) codeBug()
        val node = nameNode.scope
        var symbol: Symbol? = null
        if (node != null && nameNode is Name) {
            symbol = nameNode.identifier?.let { node.getSymbol(it) }
        }
        return symbol?.index ?: -1
    }

    public fun getParamOrVarName(index: Int): String {
        if (variableNames == null) codeBug()
        return variableNames!![index]
    }

    public val paramAndVarCount: Int
        get() {
            if (variableNames == null) codeBug()
            return symbols.size
        }

    public val paramAndVarNames: Array<String>
        get() {
            if (variableNames == null) codeBug()
            return variableNames!!
        }

    public val paramAndVarConst: BooleanArray
        get() {
            if (variableNames == null) codeBug()
            return isConsts!!
        }

    public open val hasRestParameter: Boolean
        get() = false

    public open val defaultParams: List<Any?>?
        get() = null

    public open val destructuringRvalues: List<Array<Node>>?
        get() = null

    public open val isShorthand: Boolean
        get() = false

    /**
     * Records a default [right] that IRFactory transforms later in place inside [left]; [name],
     * when given, is the plain name the default is for, which names an anonymous function or class.
     * Overridden in FunctionNode.
     */
    public open fun putDestructuringRvalues(left: Node, right: Node, name: Name? = null) {}

    internal fun addSymbol(symbol: Symbol) {
        if (variableNames != null) codeBug()
        if (symbol.declType == Token.LP) {
            paramCount++
        }
        symbols.add(symbol)
    }

    /**
     * Assigns every symbol a unique integer index and builds the name and constness arrays
     * that can be indexed by it.
     *
     * @param flattenAllTables true to flatten nested block-scope symbol tables too, false to
     *     flatten just this script's or function's own table.
     */
    public fun flattenSymbolTable(flattenAllTables: Boolean) {
        if (!flattenAllTables) {
            val newSymbols = mutableListOf<Symbol>()
            if (this.symbolTable != null) {
                // Replace "symbols" with the symbols in this object's symbol table. The map
                // alone is not enough: duplicate parameters have to survive.
                for (symbol in symbols) {
                    if (symbol.containingTable === this) {
                        newSymbols.add(symbol)
                    }
                }
            }
            symbols = newSymbols
        }
        variableNames = Array(symbols.size) { symbols[it].name ?: "" }
        isConsts = BooleanArray(symbols.size) { symbols[it].declType == Token.CONST }
        for (i in symbols.indices) {
            symbols[i].index = i
        }
    }

    public var compilerData: Any? = null
        set(value) {
            if (value == null) throw IllegalArgumentException("arg cannot be null")
            // Can only be set once.
            if (field != null) throw IllegalStateException()
            field = value
        }

    /** A name for a variable of the compiler. No script can write one, since it starts with a NUL. */
    public fun getNextTempName(): String = "\u0000$" + tempNumber++

    override fun visit(visitor: NodeVisitor) {
        if (visitor.visit(this)) {
            for (kid in this) {
                (kid as AstNode).visit(visitor)
            }
        }
    }
}
