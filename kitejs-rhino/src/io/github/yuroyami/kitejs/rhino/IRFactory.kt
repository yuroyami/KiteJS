/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.rhino.ast.AbstractObjectProperty
import io.github.yuroyami.kitejs.rhino.ast.ArrayComprehension
import io.github.yuroyami.kitejs.rhino.ast.ArrayComprehensionLoop
import io.github.yuroyami.kitejs.rhino.ast.ArrayLiteral
import io.github.yuroyami.kitejs.rhino.ast.Assignment
import io.github.yuroyami.kitejs.rhino.ast.AwaitExpression
import io.github.yuroyami.kitejs.rhino.ast.AstNode
import io.github.yuroyami.kitejs.rhino.ast.AstRoot
import io.github.yuroyami.kitejs.rhino.ast.BigIntLiteral
import io.github.yuroyami.kitejs.rhino.ast.Block
import io.github.yuroyami.kitejs.rhino.ast.BreakStatement
import io.github.yuroyami.kitejs.rhino.ast.ClassElement
import io.github.yuroyami.kitejs.rhino.ast.ClassNode
import io.github.yuroyami.kitejs.rhino.ast.ComputedPropertyKey
import io.github.yuroyami.kitejs.rhino.ast.ConditionalExpression
import io.github.yuroyami.kitejs.rhino.ast.ContinueStatement
import io.github.yuroyami.kitejs.rhino.ast.DestructuringForm
import io.github.yuroyami.kitejs.rhino.ast.DoLoop
import io.github.yuroyami.kitejs.rhino.ast.ElementGet
import io.github.yuroyami.kitejs.rhino.ast.EmptyExpression
import io.github.yuroyami.kitejs.rhino.ast.ExpressionStatement
import io.github.yuroyami.kitejs.rhino.ast.ForInLoop
import io.github.yuroyami.kitejs.rhino.ast.ForLoop
import io.github.yuroyami.kitejs.rhino.ast.FunctionCall
import io.github.yuroyami.kitejs.rhino.ast.FunctionNode
import io.github.yuroyami.kitejs.rhino.ast.GeneratorExpression
import io.github.yuroyami.kitejs.rhino.ast.GeneratorExpressionLoop
import io.github.yuroyami.kitejs.rhino.ast.GeneratorMethodDefinition
import io.github.yuroyami.kitejs.rhino.ast.IfStatement
import io.github.yuroyami.kitejs.rhino.ast.ImportExpression
import io.github.yuroyami.kitejs.rhino.ast.InfixExpression
import io.github.yuroyami.kitejs.rhino.ast.Jump
import io.github.yuroyami.kitejs.rhino.ast.KeywordLiteral
import io.github.yuroyami.kitejs.rhino.ast.LabeledStatement
import io.github.yuroyami.kitejs.rhino.ast.LetNode
import io.github.yuroyami.kitejs.rhino.ast.Name
import io.github.yuroyami.kitejs.rhino.ast.NewExpression
import io.github.yuroyami.kitejs.rhino.ast.NumberLiteral
import io.github.yuroyami.kitejs.rhino.ast.ObjectLiteral
import io.github.yuroyami.kitejs.rhino.ast.ObjectProperty
import io.github.yuroyami.kitejs.rhino.ast.ParenthesizedExpression
import io.github.yuroyami.kitejs.rhino.ast.PropertyGet
import io.github.yuroyami.kitejs.rhino.ast.RegExpLiteral
import io.github.yuroyami.kitejs.rhino.ast.ReturnStatement
import io.github.yuroyami.kitejs.rhino.ast.Scope
import io.github.yuroyami.kitejs.rhino.ast.ScriptNode
import io.github.yuroyami.kitejs.rhino.ast.Spread
import io.github.yuroyami.kitejs.rhino.ast.SpreadObjectProperty
import io.github.yuroyami.kitejs.rhino.ast.StringLiteral
import io.github.yuroyami.kitejs.rhino.ast.SwitchStatement
import io.github.yuroyami.kitejs.rhino.ast.Symbol
import io.github.yuroyami.kitejs.rhino.ast.TaggedTemplateLiteral
import io.github.yuroyami.kitejs.rhino.ast.TemplateCharacters
import io.github.yuroyami.kitejs.rhino.ast.TemplateLiteral
import io.github.yuroyami.kitejs.rhino.ast.ThrowStatement
import io.github.yuroyami.kitejs.rhino.ast.TryStatement
import io.github.yuroyami.kitejs.rhino.ast.UnaryExpression
import io.github.yuroyami.kitejs.rhino.ast.UpdateExpression
import io.github.yuroyami.kitejs.rhino.ast.VariableDeclaration
import io.github.yuroyami.kitejs.rhino.ast.VariableInitializer
import io.github.yuroyami.kitejs.rhino.ast.WhileLoop
import io.github.yuroyami.kitejs.rhino.ast.WithStatement
import io.github.yuroyami.kitejs.rhino.ast.Yield

/**
 * Lowers the AST into the [Node] IR that the code generator consumes.
 *
 * The transform methods walk the tree the parser built and rewrite the high-level constructs into
 * the flat, jump-based form the interpreter wants. Loops become labeled targets, switches become a
 * jump table plus labels, comprehensions become nested loops, and destructuring becomes a chain of
 * plain assignments.
 *
 * KMP: the E4X transforms are not ported, because E4X is out of scope.
 */
@RhinoInternals
public class IRFactory(
    env: CompilerEnvirons,
    sourceName: String?,
    sourceString: String,
    errorReporter: ErrorReporter = env.errorReporter,
) {

    private val parser = Parser(env, errorReporter)
    private val astNodePos = AstNodePosition(sourceString)
    private var outerScopeIsStrict = false
    private var readsUndefinedAsConstant = false

    public constructor(env: CompilerEnvirons, sourceString: String) :
        this(env, null, sourceString, env.errorReporter)

    init {
        parser.currentPos = astNodePos
        parser.sourceURI = sourceName
    }

    /** Transforms the tree into the lower-level IR the code generator uses. */
    public fun transformTree(root: AstRoot): ScriptNode? {
        parser.currentScriptOrFn = root
        parser.inUseStrictDirective = root.isInStrictMode
        readsUndefinedAsConstant = root.readsUndefinedAsConstant

        astNodePos.push(root)
        return try {
            transform(root) as ScriptNode
        } catch (e: Parser.ParserException) {
            parser.reportErrorsIfExists(root.lineno)
            null
        } finally {
            astNodePos.pop()
        }
    }

    /** Where the script being transformed forgets its value. Null in a function. */
    private var completionValues: CompletionValues? = null

    private fun resetCompletion(): Node = Node(Token.EXPR_RESULT, Node(Token.UNDEFINED))

    private val recursion = RecursionGuard()

    private fun transform(node: AstNode): Node = recursion.deeper { transformAtDepth(node) }

    private fun transformAtDepth(node: AstNode): Node {
        val reset = completionValues != null && node in completionValues!!.resets
        val result = transformNode(node)
        if (reset) return Node(Token.BLOCK, resetCompletion(), result)
        // A chain boundary encloses every continued access/call, including nonoptional links.
        return if (node.getIntProp(Node.OPTIONAL_CHAINING, 0) == Node.OPTIONAL_CHAIN_ROOT) Node(Token.QUESTION_DOT, result) else result
    }

    private fun transformNode(node: AstNode): Node {
        when (node.type) {
            Token.ARRAYCOMP -> return transformArrayComp(node as ArrayComprehension)
            Token.ARRAYLIT -> return transformArrayLiteral(node as ArrayLiteral)
            Token.BIGINT -> return transformBigInt(node as BigIntLiteral)
            Token.BLOCK -> return transformBlock(node)
            Token.BREAK -> return transformBreak(node as BreakStatement)
            Token.CALL -> return transformFunctionCall(node as FunctionCall)
            Token.CONTINUE -> return transformContinue(node as ContinueStatement)
            Token.DO -> return transformDoLoop(node as DoLoop)
            Token.EMPTY, Token.COMMENT -> return node
            Token.FOR -> {
                if (node is ForInLoop) {
                    return transformForInLoop(node)
                }
                return transformForLoop(node as ForLoop)
            }
            Token.FUNCTION -> return transformFunction(node as FunctionNode)
            Token.CLASS -> return transformClass(node as ClassNode)
            Token.NEW_TARGET -> return node
            Token.GENEXPR -> return transformGenExpr(node as GeneratorExpression)
            Token.GETELEM -> return transformElementGet(node as ElementGet)
            Token.GETPROP -> return transformPropertyGet(node as PropertyGet)
            Token.QUESTION_DOT -> {
                return if (node is ElementGet) {
                    transformElementGet(node)
                } else {
                    transformPropertyGet(node as PropertyGet)
                }
            }
            Token.HOOK -> return transformCondExpr(node as ConditionalExpression)
            Token.IF -> return transformIf(node as IfStatement)

            Token.TRUE,
            Token.FALSE,
            Token.THIS,
            Token.NULL,
            Token.UNDEFINED,
            Token.DEBUGGER,
            -> return transformLiteral(node)

            Token.SUPER -> {
                parser.setRequiresActivation()
                return transformLiteral(node)
            }
            Token.NAME -> return transformName(node as Name)
            Token.NUMBER -> return transformNumber(node as NumberLiteral)
            Token.NEW -> return transformNewExpr(node as NewExpression)
            Token.OBJECTLIT -> return transformObjectLiteral(node as ObjectLiteral)
            Token.TEMPLATE_LITERAL -> return transformTemplateLiteral(node as TemplateLiteral)
            Token.TAGGED_TEMPLATE_LITERAL ->
                return transformTemplateLiteralCall(node as TaggedTemplateLiteral)
            Token.REGEXP -> return transformRegExp(node as RegExpLiteral)
            Token.RETURN -> return transformReturn(node as ReturnStatement)
            Token.SCRIPT -> return transformScript(node as ScriptNode)
            Token.STRING -> return transformString(node as StringLiteral)
            Token.SWITCH -> return transformSwitch(node as SwitchStatement)
            Token.THROW -> return transformThrow(node as ThrowStatement)
            Token.TRY -> return transformTry(node as TryStatement)
            Token.WHILE -> return transformWhileLoop(node as WhileLoop)
            Token.WITH -> return transformWith(node as WithStatement)
            Token.YIELD, Token.YIELD_STAR -> return transformYield(node as Yield)
            Token.AWAIT -> return transformAwait(node as AwaitExpression)
            Token.IMPORT -> return transformImport(node as ImportExpression)
        }

        return transformByClass(node)
    }

    private fun transformAwait(node: AwaitExpression): Node =
        Node(Token.AWAIT, transform(node.operand!!), node.lineno, node.column)

    /**
     * The nodes of [transformNode] that its token type does not tell apart. Out of line, as the
     * [Token.AWAIT] case is, so that the frame [transformNode] leaves on the stack at every level
     * of nesting stays small: a debug native build gives every local of a function its own stack
     * slot, and the main thread of Windows has 1 MB (#139).
     */
    private fun transformByClass(node: AstNode): Node {
        return when (node) {
            is ExpressionStatement -> transformExprStmt(node)
            is Assignment -> transformAssignment(node)
            is UnaryExpression -> transformUnary(node)
            is UpdateExpression -> transformUpdate(node)
            is InfixExpression -> transformInfix(node)
            is VariableDeclaration -> transformVariables(node)
            is ParenthesizedExpression -> transformParenExpr(node)
            is ComputedPropertyKey -> transformComputedPropertyKey(node)
            is LabeledStatement -> transformLabeledStatement(node)
            is LetNode -> transformLetNode(node)
            is GeneratorMethodDefinition -> transformGeneratorMethodDefinition(node)
            is Spread -> transformSpread(node)
            else -> throw IllegalArgumentException("Can't transform: $node")
        }
    }

    private fun transformArrayComp(node: ArrayComprehension): Node {
        /*
         * An array comprehension such as
         *     [expr for (x in foo) for each ([y, z] in bar) if (cond)]
         * becomes roughly
         *     new Scope(ARRAYCOMP) {
         *       new Node(BLOCK) {
         *         let tmp1 = new Array;
         *         for (let x in foo) {
         *           for each (let tmp2 in bar) {
         *             if (cond) { tmp1.push([y, z] = tmp2, expr); }
         *           }
         *         }
         *       }
         *       createName(tmp1)
         *     }
         */
        val lineno = node.lineno
        val column = node.column
        val scopeNode = parser.createScopeNode(Token.ARRAYCOMP, lineno, column)
        val arrayName = parser.currentScriptOrFn!!.getNextTempName()
        parser.pushScope(scopeNode)
        try {
            astNodePos.push(node)
            try {
                parser.defineSymbol(Token.LET, arrayName, false)
                val block = Node(Token.BLOCK)
                block.setLineColumnNumber(lineno, column)
                val newArray = createCallOrNew(Token.NEW, parser.createName("Array"))
                val init = Node(
                    Token.EXPR_VOID,
                    createAssignment(Token.ASSIGN, parser.createName(arrayName), newArray),
                    lineno,
                    column,
                )
                block.addChildToBack(init)
                block.addChildToBack(arrayCompTransformHelper(node, arrayName))
                scopeNode.addChildToBack(block)
                scopeNode.addChildToBack(parser.createName(arrayName))
                return scopeNode
            } finally {
                astNodePos.pop()
            }
        } finally {
            parser.popScope()
        }
    }

    private fun arrayCompTransformHelper(node: ArrayComprehension, arrayName: String): Node {
        val lineno = node.lineno
        val column = node.column
        var expr = transform(node.result!!)

        val loops = node.loops
        val numLoops = loops.size

        // Walk the loops, collecting and defining their iterator symbols.
        val iterators = arrayOfNulls<Node>(numLoops)
        val iteratedObjs = arrayOfNulls<Node>(numLoops)

        for (i in 0 until numLoops) {
            val acl = loops[i]
            val iter = acl.iterator!!
            astNodePos.push(iter)
            try {
                val name: String
                if (iter.type == Token.NAME) {
                    name = iter.string!!
                } else {
                    // Destructuring assignment.
                    name = parser.currentScriptOrFn!!.getNextTempName()
                    parser.defineSymbol(Token.LP, name, false)
                    expr = createBinary(
                        Token.COMMA,
                        createAssignment(Token.ASSIGN, iter, parser.createName(name)),
                        expr,
                    )
                }
                val init = parser.createName(name)
                // Define it as a let, so the variable stays scoped to the comprehension.
                parser.defineSymbol(Token.LET, name, false)
                iterators[i] = init
            } finally {
                astNodePos.pop()
            }

            iteratedObjs[i] = transform(acl.iteratedObject!!)
        }

        // Generate tmpArray.push(body).
        val call = createCallOrNew(
            Token.CALL,
            createPropertyGet(parser.createName(arrayName), null, "push", 0, node.type),
        )

        var body: Node = Node(Token.EXPR_VOID, call)
        body.setLineColumnNumber(lineno, column)

        node.filter?.let {
            body = createIf(transform(it), body, null, lineno, column)
        }

        // Walk the loops in reverse to build up the body statement.
        var pushed = 0
        try {
            for (i in numLoops - 1 downTo 0) {
                val acl = loops[i]
                val loop = createLoopNode(null, acl.lineno, acl.column) // no label
                parser.pushScope(loop)
                pushed++
                body = createForIn(
                    Token.LET,
                    loop,
                    iterators[i]!!,
                    iteratedObjs[i]!!,
                    body,
                    acl,
                    acl.isForEach,
                    acl.isForOf,
                )
            }
        } finally {
            for (i in 0 until pushed) {
                parser.popScope()
            }
        }

        // The destructuring forms are accumulated now, so the expression can join the call node.
        // It is pushed on every iteration.
        call.addChildToBack(expr)
        return body
    }

    private fun transformArrayLiteral(node: ArrayLiteral): Node {
        if (node.isDestructuring) {
            return node
        }
        val elems = node.elements
        val array = Node(Token.ARRAYLIT)
        var skipIndexes: MutableList<Int>? = null
        for (i in elems.indices) {
            val elem = elems[i]
            if (elem.type == Token.DOTDOTDOT) {
                val transformedSpreadNode = transform(elem as Spread)
                array.addChildToBack(transformedSpreadNode)
                array.putIntProp(
                    Node.NUMBER_OF_SPREAD,
                    array.getIntProp(Node.NUMBER_OF_SPREAD, 0) + 1,
                )
            } else if (elem.type != Token.EMPTY) {
                array.addChildToBack(transform(elem))
            } else {
                val skips = skipIndexes ?: mutableListOf<Int>().also { skipIndexes = it }
                skips.add(i)
            }
        }
        array.putIntProp(Node.DESTRUCTURING_ARRAY_LENGTH, node.destructuringLength)
        skipIndexes?.let { array.putProp(Node.SKIP_INDEXES_PROP, it.toIntArray()) }
        return array
    }

    private fun transformAssignment(node: Assignment): Node {
        val right = node.right!!
        val originalLeft = node.left!!
        val left = parser.removeParens(originalLeft)
        // Removing parens means the name is not inferred.
        var shouldTryToInferName = originalLeft === left

        val target: Node
        if (isDestructuring(left)) {
            target = left
            shouldTryToInferName = false
        } else {
            target = transform(left)
        }

        astNodePos.push(left)
        try {
            shouldTryToInferName = shouldTryToInferName && Parser.isAnonymousFunctionDefinition(right)
            val transformedRight = transform(right)
            if (shouldTryToInferName) {
                inferNameIfMissing(node.left!!, transformedRight, null)
            }
            return createAssignment(node.type, target, transformedRight)
        } finally {
            astNodePos.pop()
        }
    }

    private fun transformBigInt(node: BigIntLiteral): Node = node

    private fun blockFunctionInitializers(scope: Scope): List<Int> =
        scope.blockFunctions.associateBy { it.name }.values.map { it.blockFunctionIndex }

    private fun transformBlock(node: AstNode): Node {
        if (node is Scope) {
            parser.pushScope(node)
        }
        try {
            return transformBlockChildren(node)
        } finally {
            if (node is Scope) {
                parser.popScope()
            }
        }
    }

    /**
     * The children of [transformBlock], in its scope. The rebuilding of the block is out of line,
     * so that the frame every level of nested blocks leaves on the stack stays small, as
     * [transformByClass] is.
     */
    private fun transformBlockChildren(node: AstNode): Node {
        val kids = mutableListOf<Node>()
        // Function declarations inside blocks are hoisted to the top of the block, so the
        // statements above them can still refer to them.
        val functions = mutableListOf<Node>()

        for (kid in node) {
            if (kid is FunctionNode &&
                kid.functionType == FunctionNode.FUNCTION_EXPRESSION_STATEMENT && kid.blockDeclarationScope == null
            ) {
                functions.add(transform(kid))
            } else {
                kids.add(transform(kid as AstNode))
            }
        }
        return replaceBlockChildren(node, functions, kids)
    }

    /** Gives [node] its transformed children, the hoisted [functions] first. */
    private fun replaceBlockChildren(node: AstNode, functions: List<Node>, kids: List<Node>): Node {
        node.removeChildren()

        for (function in functions) {
            node.addChildToBack(function)
        }
        for (kid in kids) {
            node.addChildToBack(kid)
        }
        if (node is Scope) node.blockFunctionInitializers = blockFunctionInitializers(node)
        return node
    }

    private fun transformBreak(node: BreakStatement): Node = node

    private fun transformCondExpr(node: ConditionalExpression): Node {
        val test = transform(node.testExpression!!)
        val ifTrue = transform(node.trueExpression!!)
        val ifFalse = transform(node.falseExpression!!)
        return createCondExpr(test, ifTrue, ifFalse)
    }

    private fun transformContinue(node: ContinueStatement): Node = node

    private fun transformDoLoop(loop: DoLoop): Node {
        loop.type = Token.LOOP
        parser.pushScope(loop)
        try {
            val body = transform(loop.body!!)
            val cond = transform(loop.condition!!)
            return createLoop(loop, LOOP_DO_WHILE, body, cond, null, null)
        } finally {
            parser.popScope()
        }
    }

    private fun transformElementGet(node: ElementGet): Node {
        // Could be optimized into createPropertyGet when the element is a string that cannot be
        // a number.
        val target = transform(node.target!!)
        val element = transform(node.element!!)
        val getElem = Node(Token.GETELEM, target, element)
        if (node.type == Token.QUESTION_DOT) {
            getElem.putIntProp(Node.OPTIONAL_CHAINING, 1)
        }
        if (target.type == Token.SUPER) {
            getElem.putIntProp(Node.SUPER_PROPERTY_ACCESS, 1)
        }
        return getElem
    }

    private fun transformExprStmt(node: ExpressionStatement): Node {
        val expr = transform(node.expression!!)
        return Node(node.type, expr, node.lineno, node.column)
    }

    private fun transformForInLoop(loop: ForInLoop): Node {
        loop.type = Token.LOOP
        // The iterator of a `for await` lives outside the loop, whose names a let or const head
        // makes fresh on every pass.
        val iteratorName = if (loop.isForAwait) parser.newDestructuringTemp() else null
        parser.pushScope(loop)
        try {
            var declType = -1
            val iter = loop.iterator!!
            if (iter is VariableDeclaration) {
                declType = iter.type
            }
            val lhs = transform(iter)
            val obj = transform(loop.iteratedObject!!)
            val body = transform(loop.body!!)
            if (loop.isForAwait) {
                val forAwait = createForIn(declType, loop, lhs, obj, body, loop, false, true, iteratorName)
                return createForAwaitClose(forAwait, iteratorName!!, loop.lineno, loop.column)
            }
            return createForIn(declType, loop, lhs, obj, body, loop, loop.isForEach, loop.isForOf)
        } finally {
            parser.popScope()
        }
    }

    /**
     * Puts a `for await` loop in a try whose finally closes its iterator, unless it ran out, and
     * awaits what the iterator's `return` answers (ECMAScript 2018, 7.4.7 AsyncIteratorClose). On
     * a throw the interpreter marks the iterator, so the close keeps the throw and ignores its
     * own errors.
     */
    private fun createForAwaitClose(loop: Node, iteratorName: String, lineno: Int, column: Int): Node {
        val result = Node(Token.BLOCK, lineno, column)
        // The finally reads the iterator even when opening it threw, so it starts out undefined.
        result.addChildToBack(Node(Token.EXPR_VOID, Node(Token.SETNAME, parser.createName(Token.BINDNAME, iteratorName, null), Node(Token.UNDEFINED))))
        val settled = Node(Token.AWAIT, parser.destructureStep(Icode.DESTRUCTURE_ASYNC_RESULT, parser.createName(iteratorName)), lineno, column)
        settled.putIntProp(Node.AWAIT_SETTLED_PROP, 1)
        val closed = Node(Token.EXPR_VOID, parser.destructureStep(Icode.DESTRUCTURE_ASYNC_CLOSED, parser.createName(iteratorName), settled))
        val close = createIf(parser.destructureStep(Icode.DESTRUCTURE_ASYNC_CLOSE, parser.createName(iteratorName)), closed, null, lineno, column)
        val finallyBlock = Node(Token.BLOCK, lineno, column)
        finallyBlock.addChildToBack(close)
        result.addChildToBack(createTryCatchFinally(loop, Node(Token.BLOCK), finallyBlock, lineno, column))
        return result
    }

    private fun transformForLoop(loop: ForLoop): Node {
        loop.type = Token.LOOP
        // pushScope and popScope cannot be used here, because createFor may split the scope.
        val savedScope = parser.currentScope
        parser.currentScope = loop
        try {
            val freshBindings = loop.initializer!!.type == Token.LET && parser.compilerEnv.languageVersion >= Context.VERSION_ES6
            var initClosures = false
            if (freshBindings) {
                loop.initializer!!.visit { n ->
                    if (n is FunctionNode || n is FunctionCall) initClosures = true
                    !initClosures
                }
            }
            // The names a const head destructures belong to the loop as well.
            val savedBlockScopedConst = parser.blockScopedConst
            parser.blockScopedConst = loop.initializer!!.type == Token.CONST
            val init = try {
                transform(loop.initializer!!)
            } finally {
                parser.blockScopedConst = savedBlockScopedConst
            }
            // Read now, because the names of a pattern are declared while it is transformed.
            if (freshBindings) loop.iterationBindings = loop.symbolTable?.values?.filter { it.declType == Token.LET }?.map { it.name!! }
            val test = transform(loop.condition!!)
            val incr = transform(loop.increment!!)
            val body = transform(loop.body!!)
            return createFor(loop, init, test, incr, body, initClosures)
        } finally {
            parser.currentScope = savedScope
        }
    }

    private fun transformFunction(fn: FunctionNode): Node {
        val mexpr = decompileFunctionHeader(fn)
        val index = parser.currentScriptOrFn!!.addFunction(fn)

        val savedStrict = outerScopeIsStrict
        outerScopeIsStrict = outerScopeIsStrict || fn.isInStrictMode
        val savedVars = parser.createPerFunctionVariables(fn)
        try {
            val destructuring = fn.getProp(Node.DESTRUCTURING_PARAMS) as Node?
            fn.removeProp(Node.DESTRUCTURING_PARAMS)

            val lineno = fn.body!!.lineno
            val column = fn.body!!.column
            ++parser.nestingOfFunction // only the body, not the params
            val body = transform(fn.body!!)

            // BindingInitialization runs left to right before body declarations exist.
            val nonSimple = fn.defaultParams != null || fn.hasRestParameter || fn.params.any { it !is Name }
            val parameterInit = if (nonSimple && fn.parameterSlotNames.isNotEmpty()) Node(Token.BLOCK) else null
            val inPlace = parameterInit != null && canInitializeInPlace(fn)
            if (parameterInit != null) {
                if (!inPlace) {
                    fn.hasParameterInitialization = true
                    fn.requiresActivation = true
                    fn.parametersCallEval = parameterExpressionsOf(fn).any { mentionsEval(it) }
                }
                val defaultValues = mutableMapOf<String, AstNode>()
                fn.defaultParams?.chunked(2)?.forEach { pair ->
                    defaultValues[pair[0] as String] = pair[1] as AstNode
                }
                val patterns = mutableMapOf<String, Node>()
                var pattern = destructuring?.firstChild
                val boundNames = fn.parameterBindingNames.toSet()
                while (pattern != null) {
                    val next = pattern.next
                    patterns[pattern.getProp(Node.PARAMETER_NAME_PROP) as String] = pattern
                    destructuring!!.removeChild(pattern)
                    if (!inPlace) markParameterBindings(pattern, boundNames)
                    pattern = next
                }
                for ((i, name) in fn.parameterSlotNames.withIndex()) {
                    if (inPlace) {
                        // The frame has the argument under the name of the parameter already.
                        defaultValues[name]?.let { default ->
                            val assignment = createAssignment(Token.ASSIGN, parser.createName(name), transform(default))
                            val isMissing = createBinary(Token.SHEQ, parser.createName(name), Node(Token.UNDEFINED))
                            parameterInit.addChildToBack(createIf(isMissing, Node(Token.EXPR_VOID, assignment, lineno, column), null, lineno, column))
                        }
                        patterns[name]?.let { parameterInit.addChildToBack(Node(Token.EXPR_VOID, it, lineno, column)) }
                        continue
                    }
                    val raw = parser.createName(name)
                    raw.putIntProp(Node.PARAMETER_VALUE_PROP, i)
                    val default = defaultValues[name]
                    val value = if (default == null) raw else {
                        val named = Parser.isAnonymousFunctionDefinition(default)
                        val transformed = transform(default)
                        if (named) inferNameIfMissing(Name(default.position, name), transformed, null)
                        val testRaw = parser.createName(name)
                        testRaw.putIntProp(Node.PARAMETER_VALUE_PROP, i)
                        createCondExpr(createBinary(Token.SHEQ, testRaw, Node(Token.UNDEFINED)), transformed, raw)
                    }
                    val assignment = createAssignment(Token.ASSIGN, parser.createName(name), value)
                    assignment.putIntProp(Node.INITIALIZE_PARAMETER_PROP, 1)
                    parameterInit.addChildToBack(Node(Token.EXPR_VOID, assignment, lineno, column))
                    patterns[name]?.let { parameterInit.addChildToBack(Node(Token.EXPR_VOID, it, lineno, column)) }
                }
                if (!inPlace) {
                    val bodyStart = Node(Token.EMPTY)
                    bodyStart.putIntProp(Node.FUNCTION_BODY_START_PROP, 1)
                    parameterInit.addChildToBack(bodyStart)
                }
            }

            // Transform the nodes used as default parameters.
            fn.destructuringRvalues?.forEach { pair ->
                val a = pair[0]
                val b = pair[1]
                if (b is AstNode) {
                    val named = Parser.isAnonymousFunctionDefinition(b)
                    val transformed = transform(b)
                    a.replaceChild(b, transformed)
                    // A default for a plain name names an anonymous function or class after it.
                    if (named && pair.size > 2) inferNameIfMissing(pair[2], transformed, null)
                }
            }

            if (parameterInit != null) {
                if (fn.isGenerator && !fn.isAsyncFunction) fn.generatorParamInitBlock = parameterInit
                else body.addChildToFront(parameterInit)
            } else if (destructuring != null) {
                body.addChildToFront(Node(Token.EXPR_VOID, destructuring, lineno, column))
            }

            val syntheticType = if (fn.blockDeclarationScope != null) FunctionNode.FUNCTION_EXPRESSION else fn.functionType
            fn.blockFunctionIndex = index
            var pn = initFunction(fn, index, body, syntheticType)
            if (mexpr != null) {
                astNodePos.push(fn)
                try {
                    pn = createAssignment(Token.ASSIGN, mexpr, pn)
                } finally {
                    astNodePos.pop()
                }
                if (syntheticType != FunctionNode.FUNCTION_EXPRESSION) {
                    pn = createExprStatementNoReturn(pn, fn.lineno, fn.column)
                }
            }
            if (fn.blockDeclarationScope != null) {
                return Node(Token.EMPTY, fn.lineno, fn.column).also {
                    if (fn.hasAnnexBCopy) it.annexBFunctionName = fn.name
                }
            }
            return pn
        } finally {
            --parser.nestingOfFunction
            savedVars.restore()
            outerScopeIsStrict = savedStrict
        }
    }

    /** The expressions in the parameter list of [fn]: the defaults, and the patterns with what is inside them. */
    private fun parameterExpressionsOf(fn: FunctionNode): List<AstNode> =
        fn.defaultParams.orEmpty().filterIsInstance<AstNode>() +
            fn.destructuringRvalues.orEmpty().mapNotNull { it[1] as? AstNode } + fn.params.filter { it !is Name }

    private fun mentionsEval(expression: AstNode): Boolean {
        var found = false
        expression.visit { node ->
            if (node is Name && node.identifier == "eval") found = true
            !found
        }
        return found
    }

    /**
     * Whether the parameters of [fn] can be ordinary variables of its body. ECMA-262 gives them a scope
     * of their own (10.2.11), which a function can only notice through a closure or an `eval` in the
     * parameter list, a default that reads a name of the body or a parameter not yet initialized, or
     * the `arguments` object.
     */
    private fun canInitializeInPlace(fn: FunctionNode): Boolean {
        if (fn.isGenerator || fn.isAsync || fn.requiresArgumentObject) return false
        val functionNames = HashSet<String>()
        for (inner in fn.functions) {
            if (inner.functionType == FunctionNode.ARROW_FUNCTION) propagateRequiresArgumentObjectFromNestedArrowFunctions(fn)
            else if (inner.functionType == FunctionNode.FUNCTION_STATEMENT) functionNames.add(inner.name)
        }
        if (fn.requiresArgumentObject) return false
        if (fn.parameterBindingNames.any { it in functionNames || it == "arguments" }) return false
        val hidden = HashSet(functionNames)
        hidden.addAll(fn.bodyVarNames)
        hidden.addAll(fn.parameterLocalNames)
        fn.symbolTable?.keys?.let { hidden.addAll(it) }
        fun isPlain(expression: AstNode, readable: Set<String>): Boolean {
            var plain = true
            expression.visit { node ->
                if (node is FunctionNode || node is ClassNode || node.type == Token.YIELD || node.type == Token.AWAIT) plain = false
                if (node is Name) {
                    val name = node.identifier
                    if (name == "eval" || name == "arguments" || name in hidden && name !in readable) plain = false
                }
                plain
            }
            return plain
        }
        val defaults = HashMap<String, AstNode>()
        fn.defaultParams?.chunked(2)?.forEach { pair -> defaults[pair[0] as String] = pair[1] as AstNode }
        val earlier = HashSet<String>()
        for (name in fn.parameterSlotNames) {
            if (defaults[name]?.let { isPlain(it, earlier) } == false) return false
            earlier.add(name)
        }
        if (fn.destructuringRvalues.orEmpty().any { pair -> (pair[1] as? AstNode)?.let { isPlain(it, emptySet()) } == false }) return false
        for (pattern in fn.params) {
            var hasComputedKey = false
            if (pattern !is Name) pattern.visit { node ->
                if (node is ComputedPropertyKey) hasComputedKey = true
                !hasComputedKey
            }
            if (hasComputedKey) return false
        }
        return true
    }

    private fun markParameterBindings(node: Node, names: Set<String>) {
        if (node.type == Token.SETNAME && node.firstChild?.string in names) {
            node.putIntProp(Node.INITIALIZE_PARAMETER_PROP, 1)
        }
        var child = node.firstChild
        while (child != null) {
            markParameterBindings(child, names)
            child = child.next
        }
    }

    private fun transformFunctionCall(node: FunctionCall): Node {
        astNodePos.push(node)
        try {
            val transformedTarget = transform(node.target!!)
            val call = createCallOrNew(Token.CALL, transformedTarget)
            call.setLineColumnNumber(node.lineno, node.column)
            for (arg in node.arguments) {
                call.addChildToBack(transform(arg))
                // A spread argument makes the count a runtime matter, so the call builds its
                // arguments as an array first (ECMAScript 2015, 12.3.6).
                if (arg.type == Token.DOTDOTDOT) {
                    call.putIntProp(Node.NUMBER_OF_SPREAD, call.getIntProp(Node.NUMBER_OF_SPREAD, 0) + 1)
                }
            }
            if (node.isOptionalCall) {
                call.putIntProp(Node.OPTIONAL_CHAINING, 1)
            }
            if (transformedTarget.getIntProp(Node.SUPER_PROPERTY_ACCESS, 0) == 1) {
                call.putIntProp(Node.SUPER_PROPERTY_ACCESS, 1)
            }
            if (transformedTarget.type == Token.SUPER) {
                call.putIntProp(Node.SUPER_CALL_PROP, 1)
            }
            return call
        } finally {
            astNodePos.pop()
        }
    }

    /**
     * A class becomes one CLASS node: its heritage expression if it has one, then one node per
     * element, a METHOD, GET, SET, FIELD or STATIC_BLOCK whose child is the key and whose
     * FUNCTION_PROP is the function it carries. The class's own FUNCTION_PROP is its constructor.
     * The code generator turns that into the class definition operations.
     */
    private fun transformClass(cls: ClassNode): Node {
        astNodePos.push(cls)
        // Every part of a class is strict mode code, its heritage and computed keys included, so
        // a function written there is strict too (ECMAScript 2015, 10.2.1).
        val savedStrict = outerScopeIsStrict
        outerScopeIsStrict = true
        try {
            val node = Node(Token.CLASS)
            node.setLineColumnNumber(cls.lineno, cls.column)
            var flags = 0
            cls.superClass?.let {
                node.addChildToBack(transform(it))
                flags = flags or Node.CLASS_HAS_HERITAGE
            }
            if (cls.className != null) flags = flags or Node.CLASS_HAS_BINDING
            node.putIntProp(Node.CLASS_FLAGS_PROP, flags)
            if (cls.privateNames.isNotEmpty()) node.putProp(Node.PRIVATE_NAMES_PROP, cls.privateNames.toTypedArray())
            node.putIntProp(Node.FUNCTION_PROP, transformFunction(cls.constructor).getExistingIntProp(Node.FUNCTION_PROP))
            for (e in cls.elements) {
                val element = Node(
                    when (e.kind) {
                        ClassElement.GETTER -> Token.GET
                        ClassElement.SETTER -> Token.SET
                        ClassElement.FIELD -> Token.FIELD
                        ClassElement.STATIC_BLOCK -> Token.STATIC_BLOCK
                        else -> Token.METHOD
                    },
                )
                var elementFlags = if (e.isStatic) Node.CLASS_STATIC else 0
                e.key?.let { element.addChildToBack(transformClassElementKey(it)) }
                val fn = e.value
                if (fn != null) {
                    // A field whose initializer is an anonymous function or class names it after
                    // the field (ECMAScript 2022, 15.7.10, NamedEvaluation).
                    if (e.kind == ClassElement.FIELD && Parser.isAnonymousFunctionDefinition((fn.body!!.firstChild as ReturnStatement).returnValue)) {
                        elementFlags = elementFlags or Node.CLASS_NAMED_INITIALIZER
                    }
                    element.putIntProp(Node.FUNCTION_PROP, transformFunction(fn).getExistingIntProp(Node.FUNCTION_PROP))
                }
                element.putIntProp(Node.CLASS_FLAGS_PROP, elementFlags)
                node.addChildToBack(element)
            }
            return node
        } finally {
            outerScopeIsStrict = savedStrict
            astNodePos.pop()
        }
    }

    /**
     * A key the source spells out becomes a string or number; a computed one, its expression; a
     * private name, the lookup of the Private Name the class scope binds to it.
     */
    private fun transformClassElementKey(key: AstNode): Node = when (key) {
        is Name -> if (key.identifier!!.startsWith('#')) key else Node.newString(key.identifier!!)
        is StringLiteral -> Node.newString(key.value!!)
        is ComputedPropertyKey -> transform(key.expression!!)
        else -> transform(key)
    }

    private fun transformGenExpr(node: GeneratorExpression): Node {
        var pn: Node

        val fn = FunctionNode()
        fn.sourceName = parser.currentScriptOrFn!!.getNextTempName()
        fn.isGenerator = true
        fn.functionType = FunctionNode.FUNCTION_EXPRESSION
        fn.requiresActivation = true

        val mexpr = decompileFunctionHeader(fn)
        val index = parser.currentScriptOrFn!!.addFunction(fn)

        val savedVars = parser.createPerFunctionVariables(fn)
        try {
            val destructuring = fn.getProp(Node.DESTRUCTURING_PARAMS) as Node?
            fn.removeProp(Node.DESTRUCTURING_PARAMS)

            val lineno = node.lineno
            val column = node.column
            ++parser.nestingOfFunction // only the body, not the params
            val body = genExprTransformHelper(node)

            if (destructuring != null) {
                body.addChildToFront(Node(Token.EXPR_VOID, destructuring, lineno, column))
            }

            val syntheticType = fn.functionType
            pn = initFunction(fn, index, body, syntheticType)
            if (mexpr != null) {
                astNodePos.push(fn)
                try {
                    pn = createAssignment(Token.ASSIGN, mexpr, pn)
                } finally {
                    astNodePos.pop()
                }
                if (syntheticType != FunctionNode.FUNCTION_EXPRESSION) {
                    pn = createExprStatementNoReturn(pn, fn.lineno, fn.column)
                }
            }
        } finally {
            --parser.nestingOfFunction
            savedVars.restore()
        }

        val call = createCallOrNew(Token.CALL, pn)
        call.setLineColumnNumber(node.lineno, node.column)
        return call
    }

    private fun genExprTransformHelper(node: GeneratorExpression): Node {
        val lineno = node.lineno
        val column = node.column
        var expr = transform(node.result!!)

        val loops = node.loops
        val numLoops = loops.size

        // Walk the loops, collecting and defining their iterator symbols.
        val iterators = arrayOfNulls<Node>(numLoops)
        val iteratedObjs = arrayOfNulls<Node>(numLoops)

        for (i in 0 until numLoops) {
            val acl = loops[i]

            val iter = acl.iterator!!
            astNodePos.push(iter)
            try {
                val name: String
                if (iter.type == Token.NAME) {
                    name = iter.string!!
                } else {
                    // Destructuring assignment.
                    name = parser.currentScriptOrFn!!.getNextTempName()
                    parser.defineSymbol(Token.LP, name, false)
                    expr = createBinary(
                        Token.COMMA,
                        createAssignment(Token.ASSIGN, iter, parser.createName(name)),
                        expr,
                    )
                }
                val init = parser.createName(name)
                // Define it as a let, so the variable stays scoped to the comprehension.
                parser.defineSymbol(Token.LET, name, false)
                iterators[i] = init
            } finally {
                astNodePos.pop()
            }

            iteratedObjs[i] = transform(acl.iteratedObject!!)
        }

        val yield = Node(Token.YIELD, expr, node.lineno, node.column)

        var body: Node = Node(Token.EXPR_VOID, yield, lineno, column)

        node.filter?.let {
            body = createIf(transform(it), body, null, lineno, column)
        }

        // Walk the loops in reverse to build up the body statement.
        var pushed = 0
        try {
            for (i in numLoops - 1 downTo 0) {
                val acl = loops[i]
                val loop = createLoopNode(null, acl.lineno, acl.column) // no label
                parser.pushScope(loop)
                pushed++
                body = createForIn(
                    Token.LET,
                    loop,
                    iterators[i]!!,
                    iteratedObjs[i]!!,
                    body,
                    acl,
                    acl.isForEach,
                    acl.isForOf,
                )
            }
        } finally {
            for (i in 0 until pushed) {
                parser.popScope()
            }
        }

        return body
    }

    private fun transformIf(n: IfStatement): Node {
        val cond = transform(n.condition!!)
        val ifTrue = transform(n.thenPart!!)
        var ifFalse: Node? = null
        n.elsePart?.let { ifFalse = transform(it) }
        return createIf(cond, ifTrue, ifFalse, n.lineno, n.column)
    }

    private fun transformInfix(node: InfixExpression): Node {
        val left = transform(node.left!!)
        val right = transform(node.right!!)
        val binaryNode = createBinary(node.type, left, right)

        // The node type changes from InfixExpression to Node, so the line and column have to be
        // copied over, but only onto a newly made node. createBinary can fold and hand back one of
        // its operands, as in `true && other`, which already carries the right position.
        val nodeCreated = (binaryNode !== left) && (binaryNode !== right)
        if (nodeCreated) {
            binaryNode.setLineColumnNumber(node.lineno, node.column)
        }

        return binaryNode
    }

    private fun transformLabeledStatement(ls: LabeledStatement): Node {
        val label = ls.firstLabel
        val statement = transform(ls.statement!!)

        // Put a target after the statement node and add the LABEL node, so breaks find the right
        // target.
        val breakTarget = Node.newTarget()
        val block = Node(Token.BLOCK, label, statement, breakTarget)
        label.target = breakTarget

        return block
    }

    private fun transformLetNode(node: LetNode): Node {
        parser.pushScope(node)
        try {
            val vars = transformVariableInitializers(node.variables!!)
            node.addChildToBack(vars)
            node.body?.let { node.addChildToBack(transform(it)) }
            return node
        } finally {
            parser.popScope()
        }
    }

    // The parser has already decided where super() and super.x may stand (HasDirectSuper).
    private fun transformLiteral(node: AstNode): Node = node

    private fun transformName(node: Name): Node =
        if (readsUndefinedAsConstant && node.identifier == "undefined") {
            Node(Token.UNDEFINED).also { it.setLineColumnNumber(node.lineno, node.column) }
        } else {
            node
        }

    private fun transformNewExpr(node: NewExpression): Node {
        val nx = createCallOrNew(Token.NEW, transform(node.target!!))
        nx.setLineColumnNumber(node.lineno, node.column)
        for (arg in node.arguments) {
            nx.addChildToBack(transform(arg))
            if (arg.type == Token.DOTDOTDOT) {
                nx.putIntProp(Node.NUMBER_OF_SPREAD, nx.getIntProp(Node.NUMBER_OF_SPREAD, 0) + 1)
            }
        }
        node.initializer?.let { nx.addChildToBack(transformObjectLiteral(it)) }
        return nx
    }

    private fun transformNumber(node: NumberLiteral): Node = node

    private fun transformObjectLiteral(node: ObjectLiteral): Node {
        if (node.isDestructuring) {
            return node
        }
        // The literal is rewritten into object creation plus property entries, so the later
        // compiler stages never see an object literal.
        val elems = node.elements
        val object_ = Node(Token.OBJECTLIT)
        object_.setLineColumnNumber(node.lineno, node.column)
        val properties: Array<Any?>
        if (elems.isEmpty()) {
            properties = ScriptRuntime.emptyArgs
        } else {
            properties = arrayOfNulls(elems.size)
            var i = 0
            for (abstractProp in elems) {
                if (abstractProp is SpreadObjectProperty) {
                    val transformedSpreadNode = transform(abstractProp.spreadNode)
                    properties[i++] = transformedSpreadNode
                    object_.putIntProp(
                        Node.NUMBER_OF_SPREAD,
                        object_.getIntProp(Node.NUMBER_OF_SPREAD, 0) + 1,
                    )
                    object_.addChildToBack(transformedSpreadNode)
                } else {
                    val prop = abstractProp as ObjectProperty
                    val propKey = Parser.getPropKey(prop.key)
                    var inferrableName: Node? = null
                    if (propKey == null) {
                        properties[i++] = transform(prop.key!!)
                    } else {
                        properties[i++] = propKey
                        inferrableName = parser.createName(propKey.toString())
                        inferrableName.setLineColumnNumber(prop.key!!.lineno, prop.key!!.column)
                    }

                    // Only a function or class written directly as the value takes the property's
                    // name. The literal itself names it when the key is computed.
                    val definition = if (prop.setsPrototype) null else Parser.anonymousFunctionDefinition(prop.value)
                    definition?.takesPropertyName = true
                    var right = transform(prop.value!!)
                    if (inferrableName != null && definition != null) {
                        inferNameIfMissing(
                            inferrableName,
                            right,
                            if (prop.isGetterMethod) {
                                "get "
                            } else if (prop.isSetterMethod) {
                                "set "
                            } else {
                                null
                            },
                        )
                    }

                    if (prop.isGetterMethod) {
                        right = createUnary(Token.GET, right)
                    } else if (prop.isSetterMethod) {
                        right = createUnary(Token.SET, right)
                    } else if (prop.isNormalMethod) {
                        right = createUnary(Token.METHOD, right)
                    } else if (prop.setsPrototype) {
                        right = Node(Token.METHOD, right)
                        right.putIntProp(Node.SETS_PROTOTYPE_PROP, 1)
                    }
                    object_.addChildToBack(right)
                }
            }
        }
        object_.putProp(Node.OBJECT_IDS_PROP, properties)
        return object_
    }

    private fun transformParenExpr(node: ParenthesizedExpression): Node {
        var expr: AstNode = node.expression!!
        while (expr is ParenthesizedExpression) {
            expr = expr.expression!!
        }
        val result = transform(expr)
        result.putProp(Node.PARENTHESIZED_PROP, true)
        return result
    }

    private fun transformComputedPropertyKey(node: ComputedPropertyKey): Node {
        val transformedExpression = transform(node.expression!!)
        return Node(node.type, transformedExpression)
    }

    private fun transformPropertyGet(node: PropertyGet): Node {
        val target = transform(node.target!!)
        val name = node.property!!.identifier!!
        return createPropertyGet(target, null, name, 0, node.type)
    }

    private fun transformTemplateLiteral(node: TemplateLiteral): Node {
        val elems = node.elements
        // Start with an empty string, which forces ToString on every substitution.
        var pn = Node.newString("")
        for (elem in elems) {
            if (elem.type != Token.TEMPLATE_CHARS) {
                pn = createBinary(Token.STRING_CONCAT, pn, transform(elem))
            } else {
                // Skip the empty parts, as in `xx${expr}xx` where xx is the empty string.
                val value = (elem as TemplateCharacters).value!!
                if (value.isNotEmpty()) {
                    pn = createBinary(Token.STRING_CONCAT, pn, Node.newString(value))
                }
            }
        }
        return pn
    }

    private fun transformTemplateLiteralCall(node: TaggedTemplateLiteral): Node {
        val transformedTarget = transform(node.target!!)
        val call = createCallOrNew(Token.CALL, transformedTarget)
        call.setLineColumnNumber(node.lineno, node.column)
        if (transformedTarget.getIntProp(Node.SUPER_PROPERTY_ACCESS, 0) == 1) {
            call.putIntProp(Node.SUPER_PROPERTY_ACCESS, 1)
        }
        val templateLiteral = node.templateLiteral as TemplateLiteral
        val elems = templateLiteral.elements
        call.addChildToBack(templateLiteral)
        for (elem in elems) {
            if (elem.type != Token.TEMPLATE_CHARS) {
                call.addChildToBack(transform(elem))
            }
        }
        parser.currentScriptOrFn!!.addTemplateLiteral(templateLiteral)
        return call
    }

    private fun transformRegExp(node: RegExpLiteral): Node {
        parser.currentScriptOrFn!!.addRegExp(node)
        return node
    }

    private fun transformReturn(node: ReturnStatement): Node {
        val rv = node.returnValue
        var value = if (rv == null) null else transform(rv)
        // An async generator awaits what it returns (ECMAScript 2018, 13.10.1).
        if (value != null && inAsyncGenerator()) value = Node(Token.AWAIT, value, node.lineno, node.column)
        return if (rv == null) {
            Node(Token.RETURN, node.lineno, node.column)
        } else {
            Node(Token.RETURN, value!!, node.lineno, node.column)
        }
    }

    private fun transformScript(node: ScriptNode): Node {
        if (parser.currentScope != null) Kit.codeBug()
        parser.currentScope = node
        outerScopeIsStrict = node.isInStrictMode
        if (parser.compilerEnv.completionResets && parser.compilerEnv.languageVersion >= Context.VERSION_ES6) completionValues = CompletionValues.of(node)
        val body = Node(Token.BLOCK)
        for (kid in node) {
            body.addChildToBack(transform(kid as AstNode))
        }
        node.removeChildren()

        body.firstChild?.let { node.addChildrenToBack(it) }
        return node
    }

    private fun transformString(node: StringLiteral): Node {
        val stringNode = Node.newString(node.value!!)
        stringNode.setLineColumnNumber(node.lineno, node.column)
        return stringNode
    }

    private fun transformSwitch(node: SwitchStatement): Node {
        /*
         * The switch is rewritten from
         *     switch (expr) { case test1: statements1; ... default: statementsDefault; ...
         *                     case testN: statementsN; }
         * to
         *     { switch (expr) { case test1: goto label1; ... case testN: goto labelN; }
         *       goto labelDefault;
         *     label1: statements1; ... labelDefault: statementsDefault; ...
         *     labelN: statementsN; breakLabel: }
         * where every unlabeled "break;" inside the switch becomes "goto breakLabel".
         *
         * A switch with no default gets "goto breakLabel" in place of "goto labelDefault".
         */
        val block = Scope.splitScope(node)
        block.setLineColumnNumber(node.lineno, node.column)
        block.addChildToBack(node)
        node.parentScope = block

        // pushScope and popScope cannot be used here, since splitScope moved the symbol table.
        // currentScope becomes 'node', not 'block', so nested scopes can still be pushed: their
        // parent pointers were set to 'node' during parsing. Variable lookup still works, because
        // it walks the parentScope chain and node.parentScope is block.
        val savedScope = parser.currentScope
        parser.currentScope = node
        try {
            val switchExpr = transform(node.expression!!)
            node.addChildToBack(switchExpr)

            for (sc in node.cases) {
                val expr = sc.expression
                var caseExpr: Node? = null

                if (expr != null) {
                    caseExpr = transform(expr)
                }

                val stmts = sc.statements
                val body: Node = Block()
                stmts?.forEach { body.addChildToBack(transform(it)) }
                addSwitchCase(block, caseExpr, body)
            }
            closeSwitch(block)
            if (block.symbolTable?.isNotEmpty() == true) {
                block.blockFunctionInitializers = blockFunctionInitializers(node)
                // The discriminant is evaluated before the CaseBlock environment exists.
                val local = Node(Token.LOCAL_BLOCK)
                val load = Node(Token.LOCAL_LOAD).also { it.putProp(Node.LOCAL_BLOCK_PROP, local) }
                node.replaceChild(switchExpr, load)
                val save = Node(Token.EMPTY, switchExpr).also { it.localStoreBlock = local }
                local.addChildToBack(Node(Token.EXPR_VOID, save))
                local.addChildToBack(block)
                return local
            }
            return block
        } finally {
            parser.currentScope = savedScope
        }
    }

    private fun transformThrow(node: ThrowStatement): Node {
        val value = transform(node.expression!!)
        value.setLineColumnNumber(node.lineno, node.column)
        val nx = Node(Token.THROW, value)
        nx.setLineColumnNumber(node.lineno, node.column)
        return nx
    }

    private fun transformTry(node: TryStatement): Node {
        val tryBlock = transform(node.tryBlock!!)

        val catchBlocks: Node = Block()
        for (cc in node.catchClauses) {
            val varName = cc.varName
            var catchCond: Node? = null
            var varNameNode: Node? = null
            var catchBody = cc.body!!

            if (varName != null) {
                if (varName is Name) {
                    // Simple identifier.
                    varNameNode = parser.createName(varName.identifier!!)

                    val ccc = cc.catchCondition
                    catchCond = if (ccc != null) transform(ccc) else EmptyExpression()
                } else if (varName is ArrayLiteral || varName is ObjectLiteral) {
                    /*
                     * Destructuring pattern. This rewrites
                     *     catch ( {message} ) { body }
                     * into
                     *     catch ( $tempname ) { let {message} = $tempname; body }
                     */
                    val tempVarName = parser.currentScriptOrFn!!.getNextTempName()
                    varNameNode = parser.createName(tempVarName)

                    val letStatement = VariableDeclaration()
                    letStatement.type = Token.LET

                    val letVar = VariableInitializer()
                    letStatement.addVariable(letVar)

                    // Left side: the destructuring declaration.
                    letVar.target = varName

                    // Right side: the temp name, wrapped in a fresh name node.
                    val tempVarNameNode = Name()
                    tempVarNameNode.identifier = tempVarName
                    letVar.initializer = tempVarNameNode

                    // The parameter has a scope of its own around the block (ECMA-262, 14.15.2).
                    val paramScope = Scope(catchBody.position)
                    paramScope.top = catchBody.top
                    paramScope.parentScope = catchBody.parentScope
                    catchBody.parentScope = paramScope
                    paramScope.addChildToBack(letStatement)
                    paramScope.addChildToBack(catchBody)
                    catchBody = paramScope

                    // The non-standard catch condition is rejected at parse time for a
                    // destructuring binding, so it can be forced empty here.
                    catchCond = EmptyExpression()
                } else {
                    throw IllegalArgumentException(
                        "Unexpected catch parameter type: ${varName::class.simpleName}",
                    )
                }
            }

            val body = transform(catchBody)

            catchBlocks.addChildToBack(
                createCatch(varNameNode, catchCond, body, cc.lineno, cc.column),
            )
        }
        var finallyBlock: Node? = null
        node.finallyBlock?.let { finallyBlock = transform(it) }
        return createTryCatchFinally(
            tryBlock,
            catchBlocks,
            finallyBlock,
            node.lineno,
            node.column,
            keepsResult = completionValues != null && node.finallyBlock in completionValues!!.leftByJump,
        )
    }

    private fun transformImport(node: ImportExpression): Node {
        val specifier = node.specifier ?: return parser.createName(ModuleSyntax.META_BINDING)
        val result = Node(Token.IMPORT, transform(specifier), node.options?.let { transform(it) } ?: Node(Token.UNDEFINED))
        result.setLineColumnNumber(node.lineno, node.column)
        return result
    }

    private fun transformUnary(node: UnaryExpression): Node {
        val type = node.type
        if (type == Token.DEFAULTNAMESPACE) {
            // KMP: E4X is out of scope.
            parser.reportError("msg.XML.not.available")
            return node
        }

        val child = transform(node.operand!!)
        return createUnary(type, child)
    }

    private fun transformUpdate(node: UpdateExpression): Node {
        val type = node.type
        val child = transform(node.operand!!)
        return createIncDec(type, node.isPostfix, child)
    }

    private fun transformVariables(node: VariableDeclaration): Node {
        transformVariableInitializers(node)
        return node
    }

    private fun transformVariableInitializers(node: VariableDeclaration): Node {
        for (v in node.variables) {
            val target = v.target!!
            val init = v.initializer

            val left: Node = if (v.isDestructuring) target else transform(target)

            var right: Node? = null
            var inferName = false
            if (init != null) {
                inferName = Parser.isAnonymousFunctionDefinition(init)
                right = transform(init)
            }

            if (v.isDestructuring) {
                if (right == null) {
                    node.addChildToBack(left)
                } else {
                    astNodePos.push(v)
                    // The names a block's const destructures belong to the block too.
                    val freshConst = node.getIntProp(Node.FRESH_CONST_PROP, 0) == 1
                    val savedBlockScopedConst = parser.blockScopedConst
                    if (freshConst) parser.blockScopedConst = true
                    try {
                        val d = parser.createDestructuringAssignment(
                            node.type,
                            left,
                            right,
                            Parser.Transformer { transform(it) },
                        )
                        if (freshConst) markFreshConsts(d)
                        node.addChildToBack(d)
                    } finally {
                        parser.blockScopedConst = savedBlockScopedConst
                        astNodePos.pop()
                    }
                }
            } else {
                if (inferName) inferNameIfMissing(left, right, null)
                if (right != null) {
                    left.addChildToBack(right)
                }
                node.addChildToBack(left)
            }
        }
        return node
    }

    private fun transformWhileLoop(loop: WhileLoop): Node {
        loop.type = Token.LOOP
        parser.pushScope(loop)
        try {
            val cond = transform(loop.condition!!)
            val body = transform(loop.body!!)
            return createLoop(loop, LOOP_WHILE, body, cond, null, null)
        } finally {
            parser.popScope()
        }
    }

    private fun transformWith(node: WithStatement): Node {
        val expr = transform(node.expression!!)
        val stmt = transform(node.statement!!)
        return createWith(expr, stmt, node.lineno, node.column)
    }

    private fun transformYield(node: Yield): Node {
        var kid = node.value?.let { transform(it) }
        // An async generator awaits what it yields, though not what `yield*` passes on
        // (ECMAScript 2018, 27.6.3.8 AsyncGeneratorYield).
        if (node.type == Token.YIELD && inAsyncGenerator()) kid = Node(Token.AWAIT, kid ?: Node(Token.UNDEFINED), node.lineno, node.column)
        if (kid != null) return Node(node.type, kid, node.lineno, node.column)
        return Node(node.type, node.lineno, node.column)
    }

    private fun inAsyncGenerator(): Boolean = (parser.currentScriptOrFn as? FunctionNode)?.let { it.isAsync && it.isES6Generator } == true

    private fun transformSpread(node: Spread): Node {
        val kid = transform(node.expression!!)
        return Node(node.type, kid, node.lineno, node.column)
    }

    private fun transformGeneratorMethodDefinition(node: GeneratorMethodDefinition): Node =
        // Unwrap the temporary AST node.
        transform(node.methodName!!)

    private fun createCatch(
        varName: Node?,
        catchCond: Node?,
        stmts: Node,
        lineno: Int,
        column: Int,
    ): Node {
        val name = varName ?: Node(Token.EMPTY)
        val cond = catchCond ?: Node(Token.EMPTY)
        return Node(Token.CATCH, name, cond, stmts, lineno, column)
    }

    private fun initFunction(
        fnNode: FunctionNode,
        functionIndex: Int,
        statements: Node,
        functionType: Int,
    ): Node {
        fnNode.functionType = functionType
        fnNode.addChildToBack(statements)

        if (outerScopeIsStrict && !fnNode.isInStrictMode) {
            fnNode.isInStrictMode = true
        }

        if (fnNode.functionCount != 0) {
            // A function holding other functions needs an activation object.
            fnNode.requiresActivation = true
            propagateRequiresArgumentObjectFromNestedArrowFunctions(fnNode)
        }

        // A class binds its own name in a scope of its own, not inside its constructor.
        if (functionType == FunctionNode.FUNCTION_EXPRESSION && fnNode.classConstructorKind == FunctionNode.NOT_CLASS_CONSTRUCTOR && fnNode.blockDeclarationScope == null) {
            val name = fnNode.functionName
            // The name lives in a scope of its own around the function, made with each closure, so
            // a parameter or var of the same name shadows it and an assignment cannot change it.
            if (name != null && name.length() != 0) fnNode.bindsOwnName = true
        }

        // Add a return at the end when one is missing.
        val lastStmt = statements.lastChild
        if (lastStmt == null || lastStmt.type != Token.RETURN) {
            statements.addChildToBack(Node(Token.RETURN))
        }

        val result = Node.newString(Token.FUNCTION, fnNode.name)
        result.putIntProp(Node.FUNCTION_PROP, functionIndex)
        return result
    }

    /**
     * Creates a loop node. The code generator later calls createWhile, createDoWhile, createFor or
     * createForIn to finish the loop.
     */
    private fun createLoopNode(loopLabel: Node?, lineno: Int, column: Int): Scope {
        val result = parser.createScopeNode(Token.LOOP, lineno, column)
        if (loopLabel != null) {
            (loopLabel as Jump).loop = result
        }
        return result
    }

    /** Generates IR for a for..in loop. */
    private fun createForIn(
        declType: Int,
        loop: Node,
        lhs: Node,
        obj: Node,
        body: Node,
        ast: AstNode,
        isForEach: Boolean,
        isForOf: Boolean,
        awaitIterator: String? = null,
    ): Node {
        astNodePos.push(ast)
        try {
            // A let or const the head declares gets a binding of its own on every pass, so a
            // closure made in the body keeps the value of its own iteration (ECMAScript 2015,
            // 13.7.5.13). The names move from the loop into a block around the body, which
            // becomes a fresh scope each time the body is entered.
            // A comprehension passes LET with a plain name, which this leaves as it was.
            val declares = lhs.type == Token.LET || lhs.type == Token.CONST
            val iterationScope =
                if (declares && (declType == Token.LET || declType == Token.CONST)) newIterationScope(loop as Scope) else null
            var destructuring = -1
            var destructuringLen = 0
            val lvalue: Node
            var type = lhs.type
            if (type == Token.VAR || type == Token.LET || type == Token.CONST) {
                val kid = lhs.lastChild!!
                val kidType = kid.type
                if (kidType == Token.ARRAYLIT || kidType == Token.OBJECTLIT) {
                    type = kidType
                    destructuring = kidType
                    lvalue = kid
                    destructuringLen = if (kid is ArrayLiteral) kid.destructuringLength else 0
                } else if (kidType == Token.NAME) {
                    lvalue = Node.newString(Token.NAME, kid.string!!)
                } else {
                    parser.reportError("msg.bad.for.in.lhs")
                    // KMP: upstream returns null here and the caller dereferences it. Unwinding
                    // instead abandons the subtree cleanly in IDE mode.
                    throw Parser.ParserException()
                }
            } else if (type == Token.ARRAYLIT || type == Token.OBJECTLIT) {
                destructuring = type
                lvalue = lhs
                destructuringLen = if (lhs is ArrayLiteral) lhs.destructuringLength else 0
            } else {
                lvalue = makeReference(lhs) ?: run {
                    parser.reportError("msg.bad.for.in.lhs")
                    throw Parser.ParserException()
                }
            }

            // ES6 applies the pattern to each key string. Only the older language versions
            // interpret a destructuring for-in head as a [key, value] pair.
            val legacyKeyValue = destructuring != -1 && !isForEach && !isForOf &&
                parser.compilerEnv.languageVersion < Context.VERSION_ES6
            val localBlock = Node(Token.LOCAL_BLOCK)
            val initType = when {
                isForEach -> Token.ENUM_INIT_VALUES
                isForOf -> Token.ENUM_INIT_VALUES_IN_ORDER
                legacyKeyValue -> Token.ENUM_INIT_ARRAY
                else -> Token.ENUM_INIT_KEYS
            }
            val init: Node
            val cond: Node
            val id: Node
            if (awaitIterator != null) {
                // Each pass awaits what `next` answers (ECMAScript 2018, 14.7.5.7).
                val open = parser.destructureStep(Icode.DESTRUCTURE_ASYNC_OPEN, obj)
                init = Node(Token.EXPR_VOID, Node(Token.SETNAME, parser.createName(Token.BINDNAME, awaitIterator, null), open))
                val next = Node(Token.AWAIT, parser.destructureStep(Icode.DESTRUCTURE_ASYNC_NEXT, parser.createName(awaitIterator)), loop.lineno, loop.column)
                cond = parser.destructureStep(Icode.DESTRUCTURE_ASYNC_STEP, parser.createName(awaitIterator), next)
                id = parser.destructureStep(Icode.DESTRUCTURE_ASYNC_VALUE, parser.createName(awaitIterator))
            } else {
                init = Node(initType, obj)
                init.putProp(Node.LOCAL_BLOCK_PROP, localBlock)
                cond = Node(Token.ENUM_NEXT)
                cond.putProp(Node.LOCAL_BLOCK_PROP, localBlock)
                id = Node(Token.ENUM_ID)
                id.putProp(Node.LOCAL_BLOCK_PROP, localBlock)
            }

            val newBody = iterationScope ?: Node(Token.BLOCK)
            val assign: Node
            if (destructuring != -1) {
                // The names the pattern declares belong to the iteration's own scope too.
                val savedScope = parser.currentScope
                val savedBlockScopedConst = parser.blockScopedConst
                if (iterationScope != null) parser.currentScope = iterationScope
                parser.blockScopedConst = declType == Token.CONST
                try {
                    assign = parser.createDestructuringAssignment(
                        declType,
                        lvalue,
                        id,
                        Parser.Transformer { transform(it) },
                    )
                } finally {
                    parser.currentScope = savedScope
                    parser.blockScopedConst = savedBlockScopedConst
                }
                if (legacyKeyValue && (destructuring == Token.OBJECTLIT || destructuringLen != 2)) {
                    // The legacy pair form needs exactly two elements for the key and value.
                    parser.reportError("msg.bad.for.in.destruct")
                }
            } else if (declType == Token.CONST) {
                assign = Node(Token.SETCONST, Node.newString(Token.BINDNAME, lvalue.string!!), id)
            } else {
                assign = parser.simpleAssignment(lvalue, id)
            }
            if (declType == Token.CONST) markFreshConsts(assign)
            newBody.addChildToBack(Node(Token.EXPR_VOID, assign))
            newBody.addChildToBack(body)

            val builtLoop = createLoop(loop as Jump, LOOP_WHILE, newBody, cond, null, null)
            builtLoop.addChildToFront(init)
            if (type == Token.VAR || type == Token.LET) builtLoop.addChildToFront(lhs)
            if (iterationScope != null && parser.compilerEnv.hasLexicalDeadZones) {
                // The body binds the head's names on each pass; the head itself initializes none.
                lhs.putIntProp(Node.LEXICAL_BINDING_PROP, Node.LEXICAL_HEAD)
                if (declType == Token.LET && destructuring == -1) assign.putIntProp(Node.LEXICAL_BINDING_PROP, Node.LEXICAL_INIT)
            }
            if (awaitIterator != null) return builtLoop
            localBlock.addChildToBack(builtLoop)

            return localBlock
        } finally {
            astNodePos.pop()
        }
    }

    /**
     * A block for the body of a loop whose head declares a let or const. It takes over the
     * loop's names, and the scopes inside the loop now hang off it, so the names resolve to it.
     */
    private fun newIterationScope(loop: Scope): Scope {
        val scope = parser.createScopeNode(Token.BLOCK, loop.lineno, loop.column)
        loop.childScopes?.toList()?.forEach { scope.addChildScope(it) }
        loop.addChildScope(scope)
        if (loop.symbolTable != null) {
            Scope.joinScopes(loop, scope)
            loop.symbolTable = null
        }
        return scope
    }

    /**
     * Builds the try/catch/finally IR. Most of the shape lives in the tree; the code generator
     * only adds the handlers, and a goto around them. Either TARGET or FINALLY may be absent, but
     * not both.
     */
    private fun createTryCatchFinally(
        tryBlock: Node,
        catchBlocks: Node,
        finallyBlock: Node?,
        lineno: Int,
        column: Int,
        keepsResult: Boolean = false,
    ): Node {
        val hasFinally = finallyBlock != null &&
            (finallyBlock.type != Token.BLOCK || finallyBlock.hasChildren())

        // Short circuit.
        if (tryBlock.type == Token.BLOCK && !tryBlock.hasChildren() && !hasFinally) {
            return tryBlock
        }

        val hasCatch = catchBlocks.hasChildren()

        // Short circuit, because the finally may be an empty block.
        if (!hasFinally && !hasCatch) {
            return tryBlock
        }

        val handlerBlock = Node(Token.LOCAL_BLOCK)
        val pn = Jump(Token.TRY, tryBlock)
        pn.setLineColumnNumber(lineno, column)
        pn.putProp(Node.LOCAL_BLOCK_PROP, handlerBlock)

        if (hasCatch) {
            // Jump around the catch code.
            val endCatch = Node.newTarget()
            pn.addChildToBack(makeJump(Token.GOTO, endCatch))

            // A TARGET for the catch that the try node knows about.
            val catchTarget = Node.newTarget()
            pn.target = catchTarget
            pn.addChildToBack(catchTarget)

            /*
             * Given
             *     try { tryBlock; }
             *     catch (e if condition1) { something1; }
             *     ...
             *     catch (e if conditionN) { somethingN; }
             *     catch (e) { somethingDefault; }
             * this rewrites to
             *     try { tryBlock; goto after_catch: }
             *     catch (x) {
             *         with (newCatchScope(e, x)) {
             *             if (condition1) { something1; goto after_catch; }
             *         }
             *         ...
             *         with (newCatchScope(e, x)) { somethingDefault; goto after_catch; }
             *     }
             *   after_catch:
             *
             * With no default catch, the last "with" block becomes a rethrow instead. The catch
             * handler is expected to store the exception object in the handlerBlock register.
             */

            // A block with a local for the exception scope objects.
            val catchScopeBlock = Node(Token.LOCAL_BLOCK)

            // The catchBlocks children come in (cond, block) pairs.
            var cb = catchBlocks.firstChild
            var hasDefault = false
            var scopeIndex = 0
            while (cb != null) {
                val catchLineno = cb.lineno
                val catchColumn = cb.column

                val name = cb.firstChild!!
                val cond = name.next!!
                val catchStatement = cond.next!!
                cb.removeChild(name)
                cb.removeChild(cond)
                cb.removeChild(catchStatement)

                // A block that declares names becomes a scope object of its own, which the jump
                // has to leave first, so the jump goes outside the block. Upstream put it inside,
                // and the catch parameter stayed visible after the statement.
                val catchCode = if ((catchStatement as? Scope)?.symbolTable != null) Node(Token.BLOCK, catchStatement) else catchStatement

                // Add a goto so the catch statement jumps out, prefixed with LEAVEWITH because
                // try/catch produces "with" code that scopes the exception object.
                catchCode.addChildToBack(Node(Token.LEAVEWITH))
                catchCode.addChildToBack(makeJump(Token.GOTO, endCatch))

                // Build the condition "if" when there is one.
                val condStmt: Node
                if (cond.type == Token.EMPTY) {
                    condStmt = catchCode
                    hasDefault = true
                } else {
                    condStmt = createIf(cond, catchCode, null, catchLineno, catchColumn)
                }

                // Create the scope object and store it in the catchScopeBlock register.
                val catchScope = Node(Token.CATCH_SCOPE, name, createUseLocal(handlerBlock))
                catchScope.putProp(Node.LOCAL_BLOCK_PROP, catchScopeBlock)
                catchScope.putIntProp(Node.CATCH_SCOPE_PROP, scopeIndex)
                catchScopeBlock.addChildToBack(catchScope)

                // Add the "with" statement over the catch scope object.
                val with = createWith(createUseLocal(catchScopeBlock), condStmt, catchLineno, catchColumn)
                with.firstChild!!.putIntProp(Node.LEXICAL_SCOPE_PROP, 1)
                catchScopeBlock.addChildToBack(with)

                cb = cb.next
                ++scopeIndex
            }
            pn.addChildToBack(catchScopeBlock)
            if (!hasDefault) {
                // Rethrow when no catch clause ran.
                val rethrow = Node(Token.RETHROW)
                rethrow.putProp(Node.LOCAL_BLOCK_PROP, handlerBlock)
                pn.addChildToBack(rethrow)
            }

            pn.addChildToBack(endCatch)
        }

        if (hasFinally) {
            val finallyTargetNode = Node.newTarget()
            pn.finallyTarget = finallyTargetNode

            // Add the jsr to the finally in the try block.
            pn.addChildToBack(makeJump(Token.JSR, finallyTargetNode))

            // Jump around the finally code.
            val finallyEnd = Node.newTarget()
            pn.addChildToBack(makeJump(Token.GOTO, finallyEnd))

            pn.addChildToBack(finallyTargetNode)
            val fBlock = Node(Token.FINALLY, finallyBlock)
            if (keepsResult) fBlock.putIntProp(Node.KEEPS_RESULT_PROP, 1)
            fBlock.putProp(Node.LOCAL_BLOCK_PROP, handlerBlock)
            pn.addChildToBack(fBlock)

            pn.addChildToBack(finallyEnd)
        }
        handlerBlock.addChildToBack(pn)
        return handlerBlock
    }

    private fun createWith(obj: Node, body: Node, lineno: Int, column: Int): Node {
        parser.setRequiresActivation()
        val result = Node(Token.BLOCK, lineno, column)
        result.addChildToBack(Node(Token.ENTERWITH, obj))
        val bodyNode = Node(Token.WITH, body, lineno, column)
        result.addChildrenToBack(bodyNode)
        result.addChildToBack(Node(Token.LEAVEWITH))
        return result
    }

    /**
     * Only a call whose callee is the plain name `eval` can be a direct eval (ES 13.3.6.1), so
     * `this.eval(src)` or `other.eval(src)` is an indirect one that runs in the global scope of
     * the eval function's realm. Upstream also made a direct eval of a property call named eval
     * on a global object, which let `this.eval('x')` in a sloppy function read the function's
     * locals and made another realm's eval run in the caller's realm.
     */
    private fun createCallOrNew(nodeType: Int, child: Node): Node {
        var type = Node.NON_SPECIALCALL
        if (child.type == Token.NAME) {
            val name = child.string
            if ("eval" == name) {
                type = Node.SPECIALCALL_EVAL
            } else if ("With" == name) {
                type = Node.SPECIALCALL_WITH
            }
        }
        val node = Node(nodeType, child)
        if (type != Node.NON_SPECIALCALL) {
            // Calls to these need activation objects.
            parser.setRequiresActivation()
            node.putIntProp(Node.SPECIALCALL_PROP, type)
        }
        return node
    }

    private fun createPropertyGet(
        target: Node?,
        namespace: String?,
        name: String,
        memberTypeFlags: Int,
        type: Int,
    ): Node {
        var flags = memberTypeFlags
        if (namespace == null && flags == 0) {
            if (target == null) {
                return parser.createName(name)
            }
            parser.checkActivationName(name, Token.GETPROP)

            if (parser.compilerEnv.languageVersion < Context.VERSION_ES6 &&
                ScriptRuntime.isSpecialProperty(name)
            ) {
                val ref = Node(Token.REF_SPECIAL, target)
                ref.putProp(Node.NAME_PROP, name)
                val getRef = Node(Token.GET_REF, ref)
                if (type == Token.QUESTION_DOT) {
                    ref.putIntProp(Node.OPTIONAL_CHAINING, 1)
                    getRef.putIntProp(Node.OPTIONAL_CHAINING, 1)
                }
                return getRef
            }

            val node = Node(Token.GETPROP, target, Node.newString(name))
            if (type == Token.QUESTION_DOT) {
                node.putIntProp(Node.OPTIONAL_CHAINING, 1)
            }
            if (target.type == Token.SUPER) {
                node.putIntProp(Node.SUPER_PROPERTY_ACCESS, 1)
            }
            return node
        }
        val elem = Node.newString(name)
        flags = flags or Node.PROPERTY_FLAG
        return createMemberRefGet(target, namespace, elem, flags)
    }

    private fun createMemberRefGet(
        target: Node?,
        namespace: String?,
        elem: Node,
        memberTypeFlags: Int,
    ): Node {
        var nsNode: Node? = null
        if (namespace != null) {
            // See 11.1.2 in ECMA 357.
            nsNode = if ("*" == namespace) Node(Token.NULL) else parser.createName(namespace)
        }
        val ref: Node = if (target == null) {
            if (namespace == null) {
                Node(Token.REF_NAME, elem)
            } else {
                Node(Token.REF_NS_NAME, nsNode!!, elem)
            }
        } else {
            if (namespace == null) {
                Node(Token.REF_MEMBER, target, elem)
            } else {
                Node(Token.REF_NS_MEMBER, target, nsNode!!, elem)
            }
        }
        if (memberTypeFlags != 0) {
            ref.putIntProp(Node.MEMBER_TYPE_PROP, memberTypeFlags)
        }
        return Node(Token.GET_REF, ref)
    }

    private fun createAssignment(assignType: Int, left: Node, right: Node): Node {
        val ref = makeReference(left)
        if (ref == null) {
            if (left.type == Token.ARRAYLIT || left.type == Token.OBJECTLIT) {
                if (assignType != Token.ASSIGN) {
                    parser.reportError("msg.bad.destruct.op")
                    return right
                }
                return parser.createDestructuringAssignment(
                    -1,
                    left,
                    right,
                    Parser.Transformer { transform(it) },
                )
            }
            parser.reportError("msg.bad.assign.left")
            return right
        }
        val lhs = ref

        val assignOp: Int = when (assignType) {
            Token.ASSIGN -> return propagateSuperFromLhs(parser.simpleAssignment(lhs, right), lhs)
            Token.ASSIGN_BITOR -> Token.BITOR
            Token.ASSIGN_LOGICAL_OR -> Token.OR
            Token.ASSIGN_BITXOR -> Token.BITXOR
            Token.ASSIGN_BITAND -> Token.BITAND
            Token.ASSIGN_LOGICAL_AND -> Token.AND
            Token.ASSIGN_LSH -> Token.LSH
            Token.ASSIGN_RSH -> Token.RSH
            Token.ASSIGN_URSH -> Token.URSH
            Token.ASSIGN_ADD -> Token.ADD
            Token.ASSIGN_SUB -> Token.SUB
            Token.ASSIGN_MUL -> Token.MUL
            Token.ASSIGN_DIV -> Token.DIV
            Token.ASSIGN_MOD -> Token.MOD
            Token.ASSIGN_EXP -> Token.EXP
            Token.ASSIGN_NULLISH -> Token.NULLISH_COALESCING
            else -> throw Kit.codeBug()
        }

        when (lhs.type) {
            Token.NAME -> {
                if (assignType == Token.ASSIGN_LOGICAL_OR || assignType == Token.ASSIGN_LOGICAL_AND ||
                    assignType == Token.ASSIGN_NULLISH
                ) {
                    // ES2021, 13.15.2: a logical assignment writes only when it does not short
                    // circuit, so `a ||= b` is `a || (a = b)`. Upstream writes either way, which
                    // a const notices once a write to it throws.
                    val write = Node(Token.SETNAME, Node.newString(Token.BINDNAME, lhs.string!!), right)
                    return propagateSuperFromLhs(Node(assignOp, lhs, write), lhs)
                }
                val op = Node(assignOp, lhs, right)
                val lvalueLeft = Node.newString(Token.BINDNAME, lhs.string!!)
                return propagateSuperFromLhs(Node(Token.SETNAME, lvalueLeft, op), lhs)
            }
            Token.GETPROP, Token.GETELEM -> {
                val obj = lhs.firstChild!!
                val id = lhs.lastChild!!

                val type =
                    if (lhs.type == Token.GETPROP) Token.SETPROP_OP else Token.SETELEM_OP

                val opLeft = Node(Token.USE_STACK)
                val op = Node(assignOp, opLeft, right)
                return propagateSuperFromLhs(Node(type, obj, id, op), lhs)
            }
            Token.GET_REF -> {
                val innerRef = lhs.firstChild!!
                parser.checkMutableReference(innerRef)
                val opLeft = Node(Token.USE_STACK)
                val op = Node(assignOp, opLeft, right)
                return propagateSuperFromLhs(Node(Token.SET_REF_OP, innerRef, op), lhs)
            }
        }

        throw Kit.codeBug()
    }

    private fun inferNameIfMissing(left: Any?, right: Node?, prefix: String?) {
        parser.inferNameIfMissing(left, right, prefix)
    }

    private fun propagateSuperFromLhs(result: Node, left: Node): Node {
        if (left.getIntProp(Node.SUPER_PROPERTY_ACCESS, 0) == 1) {
            result.putIntProp(Node.SUPER_PROPERTY_ACCESS, 1)
        }
        return result
    }

    /** True when [n] is the target of a destructuring bind. */
    internal fun isDestructuring(n: Node): Boolean =
        n is DestructuringForm && n.isDestructuring

    internal fun decompileFunctionHeader(fn: FunctionNode): Node? {
        if (fn.functionName != null) {
            return null
        } else if (fn.memberExprNode != null) {
            return transform(fn.memberExprNode!!)
        }
        return null
    }

    /** Reports the source position of the AST node currently being transformed. */
    public class AstNodePosition(private val sourceString: String) : Parser.CurrentPositionReporter {

        private val stack = ArrayDeque<AstNode>()

        private var savedLineno = -1
        private var savedLine: String? = null
        private var savedLineOffset = 0

        public fun push(node: AstNode) {
            stack.addFirst(node)
        }

        public fun pop() {
            stack.removeFirst()
        }

        override val position: Int
            get() = stack.first().absolutePosition

        override val length: Int
            get() = stack.first().length

        override val lineno: Int
            get() = stack.first().lineno

        private fun cutAndSaveLine() {
            val lineno = lineno
            if (savedLineno == lineno) {
                return
            }

            var l = 1
            var isPrevCR = false
            var begin = 0
            while (begin < sourceString.length) {
                val c = sourceString[begin]
                if (isPrevCR && c == '\n') {
                    begin++
                    continue
                }
                isPrevCR = c == '\r'

                if (l == lineno) {
                    break
                }
                if (ScriptRuntime.isJSLineTerminator(c.code)) {
                    l++
                }
                begin++
            }

            var end = begin
            while (end < sourceString.length) {
                if (ScriptRuntime.isJSLineTerminator(sourceString[end].code)) {
                    break
                }
                end++
            }

            savedLineno = lineno
            if (end == 0) {
                savedLine = ""
                savedLineOffset = 0
            } else {
                savedLine = sourceString.substring(begin, end)
                savedLineOffset = position - begin + 1
            }
        }

        override val line: String?
            get() {
                cutAndSaveLine()
                return savedLine
            }

        override val offset: Int
            get() {
                cutAndSaveLine()
                return savedLineOffset
            }
    }

    public companion object {
        private const val LOOP_DO_WHILE = 0
        private const val LOOP_WHILE = 1
        private const val LOOP_FOR = 2

        private const val ALWAYS_TRUE_BOOLEAN = 1
        private const val ALWAYS_FALSE_BOOLEAN = -1

        /** If [caseExpression] is null this is the default label. */
        private fun addSwitchCase(switchBlock: Node, caseExpression: Node?, statements: Node) {
            if (switchBlock.type != Token.BLOCK) throw Kit.codeBug()
            val switchNode = switchBlock.firstChild as Jump
            if (switchNode.type != Token.SWITCH) throw Kit.codeBug()

            val gotoTarget = Node.newTarget()
            if (caseExpression != null) {
                val caseNode = Jump(Token.CASE, caseExpression)
                caseNode.target = gotoTarget
                switchNode.addChildToBack(caseNode)
            } else {
                switchNode.defaultTarget = gotoTarget
            }
            switchBlock.addChildToBack(gotoTarget)
            switchBlock.addChildToBack(statements)
        }

        private fun closeSwitch(switchBlock: Node) {
            if (switchBlock.type != Token.BLOCK) throw Kit.codeBug()
            val switchNode = switchBlock.firstChild as Jump
            if (switchNode.type != Token.SWITCH) throw Kit.codeBug()

            val switchBreakTarget = Node.newTarget()
            // switchNode.target is only used by NodeTransformer, to find the switch end.
            switchNode.target = switchBreakTarget

            val defaultTarget = switchNode.defaultTarget ?: switchBreakTarget

            switchBlock.addChildAfter(makeJump(Token.GOTO, defaultTarget), switchNode)
            switchBlock.addChildToBack(switchBreakTarget)
        }

        private fun createExprStatementNoReturn(expr: Node, lineno: Int, column: Int): Node =
            Node(Token.EXPR_VOID, expr, lineno, column)

        private fun propagateRequiresArgumentObjectFromNestedArrowFunctions(fnNode: FunctionNode) {
            if (fnNode.requiresArgumentObject) {
                return
            }

            // A nested lambda that needs arguments forces the outer function to need them too.
            val toVisit = ArrayDeque(fnNode.functions)
            while (toVisit.isNotEmpty()) {
                val nestedFunction = toVisit.removeFirst()
                if (nestedFunction.functionType == FunctionNode.ARROW_FUNCTION) {
                    if (nestedFunction.requiresArgumentObject) {
                        fnNode.requiresArgumentObject = true
                        return
                    }

                    // Every nested arrow function, recursively.
                    toVisit.addAll(nestedFunction.functions)
                }
            }
        }

        /** Marks every const store under [node] as one that binds afresh on each pass. */
        private fun markFreshConsts(node: Node) {
            if (node.type == Token.SETCONST) node.putIntProp(Node.FRESH_CONST_PROP, 1)
            var child = node.firstChild
            while (child != null) {
                markFreshConsts(child)
                child = child.next
            }
        }

        private fun createFor(loop: Scope, init: Node, test: Node, incr: Node, body: Node, initClosures: Boolean): Node {
            if (init.type == Token.CONST) {
                // for (const i = s; ...): the const belongs to a block around the loop, and is
                // bound afresh each time the loop starts.
                val block = Scope.splitScope(loop)
                loop.parentScope = block
                init.putIntProp(Node.FRESH_CONST_PROP, 1)
                markFreshConsts(init)
                block.addChildToBack(init)
                block.addChildToBack(createLoop(loop, LOOP_FOR, body, test, Node(Token.EMPTY), incr))
                return block
            }
            if (init.type == Token.LET && loop.iterationBindings != null) {
                // for (let i = s; ...): s is evaluated where i is in scope (ECMA-262, 14.7.4.2).
                val block = Scope.splitScope(loop)
                loop.parentScope = block
                block.addChildToBack(init)
                // A closure s makes keeps the first bindings, which the loop does not change.
                if (initClosures) block.addChildToBack(Node(Token.EMPTY).also { it.iterationBindings = loop.iterationBindings })
                block.addChildToBack(createLoop(loop, LOOP_FOR, body, test, Node(Token.EMPTY), incr))
                return block
            }
            if (init.type == Token.LET) {
                // JavaScript 1.7. Rewrite "for (let i=s; i < N; i++)..." as "let (i=s) { for (; i < N; i++)..."
                // so that "s" is evaluated outside the scope of the for.
                val let = Scope.splitScope(loop)
                let.type = Token.LET
                let.addChildrenToBack(init)
                let.addChildToBack(
                    createLoop(loop, LOOP_FOR, body, test, Node(Token.EMPTY), incr),
                )
                return let
            }
            return createLoop(loop, LOOP_FOR, body, test, init, incr)
        }

        private fun createLoop(
            loop: Jump,
            loopType: Int,
            body: Node,
            cond: Node,
            init: Node?,
            incr: Node?,
        ): Node {
            var condition = cond
            val bodyTarget = Node.newTarget()
            val condTarget = Node.newTarget()
            if (loopType == LOOP_FOR && condition.type == Token.EMPTY) {
                condition = Node(Token.TRUE)
            }
            val ifeq = Jump(Token.IFEQ, condition)
            ifeq.target = bodyTarget
            val breakTarget = Node.newTarget()

            loop.addChildToBack(bodyTarget)
            loop.addChildrenToBack(body)
            if (loopType == LOOP_WHILE || loopType == LOOP_FOR) {
                // Propagate the line number to the condition.
                loop.addChildrenToBack(Node(Token.EMPTY, loop.lineno, loop.column))
            }
            loop.addChildToBack(condTarget)
            loop.addChildToBack(ifeq)
            loop.addChildToBack(breakTarget)

            loop.target = breakTarget
            var continueTarget = condTarget

            if (loopType == LOOP_WHILE || loopType == LOOP_FOR) {
                // A do..while just gets a GOTO to the condition.
                loop.addChildToFront(makeJump(Token.GOTO, condTarget))

                if (loopType == LOOP_FOR) {
                    var initNode = init!!
                    val initType = initNode.type
                    if (initType != Token.EMPTY) {
                        if (initType != Token.VAR && initType != Token.LET) {
                            initNode = Node(Token.EXPR_VOID, initNode)
                        }
                        loop.addChildToFront(initNode)
                    }
                    val incrTarget = Node.newTarget()
                    loop.addChildAfter(incrTarget, body)
                    var incrNode = incr!!
                    if (incrNode.type != Token.EMPTY) {
                        incrNode = Node(Token.EXPR_VOID, incrNode)
                        loop.addChildAfter(incrNode, incrTarget)
                    }
                    if (loop.iterationBindings?.isNotEmpty() == true) {
                        loop.addChildAfter(Node(Token.EMPTY).also { it.iterationBindings = loop.iterationBindings }, incrTarget)
                    }
                    continueTarget = incrTarget
                }
            }

            loop.continueTarget = continueTarget
            return loop
        }

        private fun createIf(
            cond: Node,
            ifTrue: Node,
            ifFalse: Node?,
            lineno: Int,
            column: Int,
        ): Node {
            val condStatus = isAlwaysDefinedBoolean(cond)
            if (condStatus == ALWAYS_TRUE_BOOLEAN) {
                return ifTrue
            } else if (condStatus == ALWAYS_FALSE_BOOLEAN) {
                if (ifFalse != null) {
                    return ifFalse
                }
                // Replace "if (false) xxx" with an empty block.
                return Node(Token.BLOCK, lineno, column)
            }

            val result = Node(Token.BLOCK, lineno, column)
            val ifNotTarget = Node.newTarget()
            val ifne = Jump(Token.IFNE, cond)
            ifne.target = ifNotTarget

            result.addChildToBack(ifne)
            result.addChildrenToBack(ifTrue)

            if (ifFalse != null) {
                val endTarget = Node.newTarget()
                result.addChildToBack(makeJump(Token.GOTO, endTarget))
                result.addChildToBack(ifNotTarget)
                result.addChildrenToBack(ifFalse)
                result.addChildToBack(endTarget)
            } else {
                result.addChildToBack(ifNotTarget)
            }

            // The condition runs under the line of its leftmost operand that has one. A property
            // read has none, so `item.p === x` used to run under the previous statement's line.
            var first = cond.firstChild
            while (first != null && first.lineno < 0) first = first.firstChild
            if (first != null) result.setLineColumnNumber(first.lineno, first.column)

            return result
        }

        private fun createCondExpr(cond: Node, ifTrue: Node, ifFalse: Node): Node {
            val condStatus = isAlwaysDefinedBoolean(cond)
            if (condStatus == ALWAYS_TRUE_BOOLEAN) {
                return foldedValue(ifTrue)
            } else if (condStatus == ALWAYS_FALSE_BOOLEAN) {
                return foldedValue(ifFalse)
            }
            return Node(Token.HOOK, cond, ifTrue, ifFalse)
        }

        // Conditional/logical expressions perform GetValue. Folding one must not turn its
        // result back into a reference (a method receiver, with binding, or direct eval).
        private fun foldedValue(node: Node): Node = when (node.type) {
            Token.NAME, Token.GETPROP, Token.GETELEM, Token.GET_REF, Token.QUESTION_DOT ->
                Node(Token.COMMA, Node(Token.NULL), node)
            else -> node
        }

        private fun createUnary(nodeType: Int, child: Node): Node {
            val childType = child.type
            when (nodeType) {
                Token.DELPROP -> {
                    if (childType == Token.QUESTION_DOT) {
                        val expression = child.firstChild!!
                        child.removeChild(expression)
                        child.addChildToBack(createUnary(nodeType, expression))
                        child.putIntProp(Node.OPTIONAL_CHAINING, Node.OPTIONAL_CHAIN_DELETE)
                        return child
                    }
                    val n: Node
                    if (childType == Token.NAME) {
                        // Delete(Name "a") becomes Delete(Bind("a"), String("a")).
                        child.type = Token.BINDNAME
                        val right = Node.newString(child.string!!)
                        n = Node(nodeType, child, right)
                    } else if (childType == Token.UNDEFINED) {
                        val name = Node.newString(Token.BINDNAME, "undefined")
                        val right = Node.newString("undefined")
                        n = Node(nodeType, name, right)
                    } else if (childType == Token.GETPROP || childType == Token.GETELEM) {
                        val left = child.firstChild!!
                        val right = child.lastChild!!
                        child.removeChild(left)
                        child.removeChild(right)
                        n = Node(nodeType, left, right)
                    } else if (childType == Token.GET_REF) {
                        val ref = child.firstChild!!
                        child.removeChild(ref)
                        n = Node(Token.DEL_REF, ref)
                    } else if (child.getIntProp(Node.OPTIONAL_CHAINING, 0) == 1) {
                        // delete f?.(): the call may short-circuit with nothing else on the
                        // stack, so it runs first and true follows.
                        return Node(Token.COMMA, child, Node(Token.TRUE))
                    } else {
                        // Always evaluate the delete operand. See ES5 11.4.1 and bug 726121.
                        n = Node(nodeType, Node(Token.TRUE), child)
                    }
                    if ((childType == Token.GETPROP || childType == Token.GETELEM) && child.getIntProp(Node.SUPER_PROPERTY_ACCESS, 0) == 1) {
                        n.putIntProp(Node.SUPER_PROPERTY_ACCESS, 1)
                    }
                    if (child.getIntProp(Node.OPTIONAL_CHAINING, 0) == 1) {
                        n.putIntProp(Node.OPTIONAL_CHAINING, 1)
                    }
                    return n
                }
                Token.TYPEOF -> {
                    if (childType == Token.NAME) {
                        child.type = Token.TYPEOFNAME
                        return child
                    }
                }
                Token.BITNOT -> {
                    if (childType == Token.NUMBER) {
                        val value = ScriptRuntime.toInt32(child.double)
                        child.double = value.inv().toDouble()
                        return child
                    }
                }
                Token.NEG -> {
                    if (childType == Token.NUMBER) {
                        child.double = -child.double
                        return child
                    }
                }
                Token.NOT -> {
                    val status = isAlwaysDefinedBoolean(child)
                    if (status != 0) {
                        val type =
                            if (status == ALWAYS_TRUE_BOOLEAN) Token.FALSE else Token.TRUE
                        if (childType == Token.TRUE || childType == Token.FALSE) {
                            child.type = type
                            return child
                        }
                        return Node(type)
                    }
                }
            }
            return Node(nodeType, child)
        }

        private fun createIncDec(nodeType: Int, post: Boolean, child: Node): Node {
            // The parser has turned away what is no reference.
            val ref = makeReference(child) ?: throw Kit.codeBug()
            when (ref.type) {
                Token.NAME, Token.GETPROP, Token.GETELEM, Token.GET_REF -> {
                    val n = Node(nodeType, ref)
                    var incrDecrMask = 0
                    if (nodeType == Token.DEC) {
                        incrDecrMask = incrDecrMask or Node.DECR_FLAG
                    }
                    if (post) {
                        incrDecrMask = incrDecrMask or Node.POST_FLAG
                    }
                    n.putIntProp(Node.INCRDECR_PROP, incrDecrMask)
                    return n
                }
            }
            throw Kit.codeBug()
        }

        private fun createBinary(nodeType: Int, left: Node, right: Node): Node {
            when (nodeType) {
                Token.ADD -> {
                    // Numeric addition and string concatenation.
                    if (left.type == Token.STRING) {
                        val s2: String
                        if (right.type == Token.STRING) {
                            s2 = right.string!!
                        } else if (right.type == Token.NUMBER) {
                            s2 = ScriptRuntime.numberToString(right.double, 10)
                        } else {
                            return Node(nodeType, left, right)
                        }
                        left.string = left.string!! + s2
                        return left
                    } else if (left.type == Token.NUMBER) {
                        if (right.type == Token.NUMBER) {
                            left.double = left.double + right.double
                            return left
                        } else if (right.type == Token.STRING) {
                            val s1 = ScriptRuntime.numberToString(left.double, 10)
                            right.string = s1 + right.string!!
                            return right
                        }
                    }
                    // Nothing can be folded without knowing both types, since 0 + object has to
                    // call toString and concatenate rather than add.
                }

                Token.SUB -> {
                    if (left.type == Token.NUMBER) {
                        val ld = left.double
                        if (right.type == Token.NUMBER) {
                            left.double = ld - right.double
                            return left
                        }
                    } else if (right.type == Token.NUMBER) {
                        if (right.double == 0.0 && 1 / right.double > 0) {
                            // x - 0 becomes +x, though x - -0 does not. It cannot become plain x, because the result has
                            // to be a number.
                            return Node(Token.POS, left)
                        }
                    }
                }

                Token.MUL -> {
                    if (left.type == Token.NUMBER) {
                        val ld = left.double
                        if (right.type == Token.NUMBER) {
                            left.double = ld * right.double
                            return left
                        } else if (ld == 1.0) {
                            // 1 * x becomes +x.
                            return Node(Token.POS, right)
                        }
                    } else if (right.type == Token.NUMBER) {
                        if (right.double == 1.0) {
                            // x * 1 becomes +x.
                            return Node(Token.POS, left)
                        }
                    }
                    // x * 0 cannot be folded: Infinity * 0 is NaN, not 0.
                }

                Token.DIV -> {
                    if (right.type == Token.NUMBER) {
                        val rd = right.double
                        if (left.type == Token.NUMBER) {
                            // Both constant, so just divide and let the platform handle x/0.
                            left.double = left.double / rd
                            return left
                        } else if (rd == 1.0) {
                            // x / 1 becomes +x, not plain x, to force the number conversion.
                            return Node(Token.POS, left)
                        }
                    }
                }

                Token.AND -> {
                    // x && y gives x, not false, when Boolean(x) is false, and y, not Boolean(y),
                    // when Boolean(x) is true, so it can only be folded when x is defined.
                    // See bug 309957.
                    val leftStatus = isAlwaysDefinedBoolean(left)
                    if (leftStatus == ALWAYS_FALSE_BOOLEAN) {
                        return left
                    } else if (leftStatus == ALWAYS_TRUE_BOOLEAN) {
                        return foldedValue(right)
                    }
                }

                Token.OR -> {
                    // Mirror of the AND case above.
                    val leftStatus = isAlwaysDefinedBoolean(left)
                    if (leftStatus == ALWAYS_TRUE_BOOLEAN) {
                        return left
                    } else if (leftStatus == ALWAYS_FALSE_BOOLEAN) {
                        return foldedValue(right)
                    }
                }
            }

            return Node(nodeType, left, right)
        }

        private fun createUseLocal(localBlock: Node): Node {
            if (Token.LOCAL_BLOCK != localBlock.type) throw Kit.codeBug()
            val result = Node(Token.LOCAL_LOAD)
            result.putProp(Node.LOCAL_BLOCK_PROP, localBlock)
            return result
        }

        private fun makeJump(type: Int, target: Node): Jump {
            val n = Jump(type)
            n.target = target
            return n
        }

        private fun makeReference(node: Node): Node? {
            when (node.type) {
                Token.NAME, Token.GETPROP, Token.GETELEM, Token.GET_REF ->
                    return node
                // The name again, for a write to it.
                Token.UNDEFINED -> return Node.newString(Token.NAME, "undefined")
                Token.CALL -> {
                    node.type = Token.REF_CALL
                    return Node(Token.GET_REF, node)
                }
            }
            // Signal the caller to report an error.
            return null
        }

        /** Whether the node always reads as true or false in a boolean context. */
        private fun isAlwaysDefinedBoolean(node: Node): Int {
            when (node.type) {
                Token.FALSE, Token.NULL, Token.UNDEFINED -> return ALWAYS_FALSE_BOOLEAN
                Token.TRUE -> return ALWAYS_TRUE_BOOLEAN
                Token.NUMBER -> {
                    val num = node.double
                    if (!num.isNaN() && num != 0.0) {
                        return ALWAYS_TRUE_BOOLEAN
                    }
                    return ALWAYS_FALSE_BOOLEAN
                }
            }
            return 0
        }
    }
}
