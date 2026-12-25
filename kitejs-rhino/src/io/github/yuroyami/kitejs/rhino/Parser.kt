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
import io.github.yuroyami.kitejs.rhino.ast.CatchClause
import io.github.yuroyami.kitejs.rhino.ast.ClassElement
import io.github.yuroyami.kitejs.rhino.ast.ClassNode
import io.github.yuroyami.kitejs.rhino.ast.Comment
import io.github.yuroyami.kitejs.rhino.ast.ComputedPropertyKey
import io.github.yuroyami.kitejs.rhino.ast.ConditionalExpression
import io.github.yuroyami.kitejs.rhino.ast.ContinueStatement
import io.github.yuroyami.kitejs.rhino.ast.DestructuringForm
import io.github.yuroyami.kitejs.rhino.ast.DoLoop
import io.github.yuroyami.kitejs.rhino.ast.ElementGet
import io.github.yuroyami.kitejs.rhino.ast.EmptyExpression
import io.github.yuroyami.kitejs.rhino.ast.EmptyStatement
import io.github.yuroyami.kitejs.rhino.ast.ErrorNode
import io.github.yuroyami.kitejs.rhino.ast.ExpressionStatement
import io.github.yuroyami.kitejs.rhino.ast.ForInLoop
import io.github.yuroyami.kitejs.rhino.ast.ForLoop
import io.github.yuroyami.kitejs.rhino.ast.FunctionCall
import io.github.yuroyami.kitejs.rhino.ast.FunctionNode
import io.github.yuroyami.kitejs.rhino.ast.GeneratorExpression
import io.github.yuroyami.kitejs.rhino.ast.GeneratorExpressionLoop
import io.github.yuroyami.kitejs.rhino.ast.GeneratorMethodDefinition
import io.github.yuroyami.kitejs.rhino.ast.IdeErrorReporter
import io.github.yuroyami.kitejs.rhino.ast.IfStatement
import io.github.yuroyami.kitejs.rhino.ast.ImportExpression
import io.github.yuroyami.kitejs.rhino.ast.InfixExpression
import io.github.yuroyami.kitejs.rhino.ast.Jump
import io.github.yuroyami.kitejs.rhino.ast.KeywordLiteral
import io.github.yuroyami.kitejs.rhino.ast.Label
import io.github.yuroyami.kitejs.rhino.ast.LabeledStatement
import io.github.yuroyami.kitejs.rhino.ast.LetNode
import io.github.yuroyami.kitejs.rhino.ast.Loop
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
import io.github.yuroyami.kitejs.rhino.ast.SwitchCase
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
 * The JavaScript parser, based on the SpiderMonkey sources jsparse.c and jsparse.h.
 *
 * It produces an [AstRoot] parse tree that mirrors the source exactly: no tree rewriting
 * happens here, so the tree stays useful for IDEs and pretty-printers.
 *
 * A Parser is single use. Calling [parse] twice throws.
 *
 * Not ported: the Reader-based source path and the E4X methods, so `defaultXmlNamespace`,
 * `xmlInitializer`, `attributeAccess` and the XML branches of `propertyName` and `memberExprTail`
 * report "XML not available" instead of parsing E4X syntax.
 */
@RhinoInternals
public class Parser(
    internal val compilerEnv: CompilerEnvirons = CompilerEnvirons(),
    private val errorReporter: ErrorReporter = compilerEnv.errorReporter,
) {

    private val errorCollector: IdeErrorReporter? = errorReporter as? IdeErrorReporter

    public var sourceURI: String? = null

    private var sourceChars: CharArray? = null

    /** Ugly, but faithful: Context sets this directly. */
    internal var calledByCompileFunction = false

    /** Set when the parse finishes, so a reused parser can be rejected. */
    private var parseFinished = false

    private lateinit var ts: TokenStream

    internal lateinit var currentPos: CurrentPositionReporter

    private var currentFlaggedToken = Token.EOF
    internal var currentToken = 0
    private var syntaxErrorCount = 0

    private var scannedComments: MutableList<Comment>? = null
    private var currentJsDocComment: Comment? = null

    internal var nestingOfFunction = 0

    /**
     * How deep the recursive descent is. Upstream catches `StackOverflowError` and reports "Too
     * deep recursion while parsing". Common Kotlin cannot catch a stack overflow, and a native
     * target ends the process on one, so the port counts the depth instead and reports the same
     * error past [MAX_PARSE_DEPTH] on every target (#139).
     */
    private var parseDepth = 0
    internal var nestingOfFunctionParams = 0
    private var currentLabel: LabeledStatement? = null
    private var inDestructuringAssignment = false

    /**
     * Where the first `a = 1` of a `{ a = 1 }` stands that is not yet known to be part of a
     * pattern, or -1. A `=`, `=>`, `of` or `in` after the literal settles that; anything else
     * makes it an error (ECMA-262, 13.2.5.1, CoverInitializedName).
     */
    private var coverInitializer = -1

    /** Whether the [assignExpr] about to start may turn out to be part of a pattern. */
    private var patternPossible = false

    internal var inUseStrictDirective = false
    private var inFunctionParameters = false

    // The following are per function variables, saved and restored around function parsing.
    // See PerFunctionVariables below.
    internal var currentScriptOrFn: ScriptNode? = null
    private var insideMethod = false

    /** Set in a derived class constructor and the arrow functions in it, where `super(...)` may be called. */
    private var superCallAllowed = false

    /** Set in a function that is not an arrow function, where `new.target` means something. */
    private var newTargetAllowed = false

    /**
     * Set in a class field initializer or static block, and the arrow functions in them, where
     * `arguments` and `yield` are early errors (ECMAScript 2022, 15.7.1).
     */
    private var inClassInitializer = false

    /** Set in a class static block outside any function in it, where `return` is an early error. */
    private var inStaticBlock = false

    /**
     * What `await` is here (ECMAScript 2017, 12.1.1 and 14.7): a name ([AWAIT_NAME]), the operator
     * of an async function body ([AWAIT_OPERATOR]), or a reserved word that no await expression
     * may use, in an async function's parameters ([AWAIT_IN_PARAMS]) and in a class static
     * block ([AWAIT_IN_STATIC_BLOCK]). A function or a non-async arrow body sets its own.
     */
    private var awaitContext = AWAIT_NAME

    /**
     * Where the last `await` spelled as an identifier began, outside the bodies of the functions
     * parsed since: an async arrow function checks that none came in its parameters, which it only
     * knows to be parameters once it reaches its `=>` (ECMAScript 2017, 14.7.1).
     */
    private var lastAwaitNamePos = -1

    /** Whether the argument list just parsed ended with a comma, which no rest parameter may take. */
    private var argumentsTrailingComma = false
    internal var currentScope: Scope? = null
    private var endFlags = 0
    private var inForInit = false // bound temporarily during forStatement()

    /** Set while the clause of an `if` about to be parsed is a function declaration. */
    private var ifClauseFunction = false

    /**
     * Set while the names a `for` head declares with `const` are defined. Such a const belongs to
     * the loop, as a `let` there does, rather than to the whole function.
     */
    internal var blockScopedConst = false
    private var labelSet: MutableMap<String, LabeledStatement>? = null
    private var loopSet: MutableList<Loop>? = null
    private var loopAndSwitchSet: MutableList<Jump>? = null
    /**
     * Whether the name `undefined` may mean something else than the global property: the source
     * declares it, or has a `with` or a direct eval. IRFactory reads it as the constant otherwise.
     */
    private var undefinedMayBeShadowed = false
    // end of per function variables

    // Lacking two-token lookahead, labels are a problem. These hold the token info of the last
    // matched name, but only when it was not the last matched token.
    private var prevNameTokenStart = 0
    private var prevNameTokenString = ""
    private var prevNameTokenLineno = 0
    private var prevNameTokenColumn = 0
    private var lastTokenLineno = -1
    private var lastTokenColumn = -1

    /** Exception used to unwind out of a failed parse. */
    public class ParserException : RuntimeException()

    /** Lowers an AST node to an IR node. Implemented by IRFactory. */
    internal fun interface Transformer {
        fun transform(node: AstNode): Node
    }

    // Add a strict warning on the last matched token.
    internal fun addStrictWarning(messageId: String, messageArg: String?) {
        addStrictWarning(messageId, messageArg, currentPos.position, currentPos.length)
    }

    internal fun addStrictWarning(
        messageId: String,
        messageArg: String?,
        position: Int,
        length: Int,
    ) {
        if (compilerEnv.strictMode) addWarning(messageId, messageArg, position, length)
    }

    internal fun addWarning(messageId: String, messageArg: String?) {
        addWarning(messageId, messageArg, currentPos.position, currentPos.length)
    }

    internal fun addWarning(messageId: String, position: Int, length: Int) {
        addWarning(messageId, null, position, length)
    }

    internal fun addWarning(
        messageId: String,
        messageArg: String?,
        position: Int,
        length: Int,
    ) {
        val message = lookupMessage(messageId, messageArg)
        if (compilerEnv.reportWarningAsError()) {
            addError(messageId, messageArg, position, length)
        } else if (errorCollector != null) {
            errorCollector.warning(message, sourceURI, position, length)
        } else {
            errorReporter.warning(
                message,
                sourceURI,
                currentPos.lineno,
                currentPos.line,
                currentPos.offset,
            )
        }
    }

    internal fun addError(messageId: String) {
        addError(messageId, currentPos.position, currentPos.length)
    }

    internal fun addError(messageId: String, position: Int, length: Int) {
        addError(messageId, null, position, length)
    }

    internal fun addError(messageId: String, messageArg: String?) {
        addError(messageId, messageArg, currentPos.position, currentPos.length)
    }

    internal fun addError(messageId: String, c: Int) {
        addError(messageId, c.toChar().toString())
    }

    internal fun addError(messageId: String, messageArg: String?, position: Int, length: Int) {
        ++syntaxErrorCount
        val message = lookupMessage(messageId, messageArg)
        if (errorCollector != null) {
            errorCollector.error(message, sourceURI, position, length)
        } else {
            errorReporter.error(
                message,
                sourceURI,
                currentPos.lineno,
                currentPos.line,
                currentPos.offset,
            )
        }
    }

    private fun addStrictWarning(
        messageId: String,
        messageArg: String?,
        position: Int,
        length: Int,
        line: Int,
        lineSource: String?,
        lineOffset: Int,
    ) {
        if (compilerEnv.strictMode) {
            addWarning(messageId, messageArg, position, length, line, lineSource, lineOffset)
        }
    }

    private fun addWarning(
        messageId: String,
        messageArg: String?,
        position: Int,
        length: Int,
        line: Int,
        lineSource: String?,
        lineOffset: Int,
    ) {
        val message = lookupMessage(messageId, messageArg)
        if (compilerEnv.reportWarningAsError()) {
            addError(messageId, messageArg, position, length, line, lineSource, lineOffset)
        } else if (errorCollector != null) {
            errorCollector.warning(message, sourceURI, position, length)
        } else {
            errorReporter.warning(message, sourceURI, line, lineSource, lineOffset)
        }
    }

    private fun addError(
        messageId: String,
        messageArg: String?,
        position: Int,
        length: Int,
        line: Int,
        lineSource: String?,
        lineOffset: Int,
    ) {
        ++syntaxErrorCount
        val message = lookupMessage(messageId, messageArg)
        if (errorCollector != null) {
            errorCollector.error(message, sourceURI, position, length)
        } else {
            errorReporter.error(message, sourceURI, line, lineSource, lineOffset)
        }
    }

    internal fun lookupMessage(messageId: String): String = lookupMessage(messageId, null)

    internal fun lookupMessage(messageId: String, messageArg: String?): String =
        if (messageArg == null) {
            ScriptRuntime.getMessageById(messageId)
        } else {
            ScriptRuntime.getMessageById(messageId, messageArg)
        }

    internal fun reportError(messageId: String) {
        reportError(messageId, null)
    }

    internal fun reportError(messageId: String, messageArg: String?) {
        reportError(messageId, messageArg, currentPos.position, currentPos.length)
    }

    internal fun reportError(messageId: String, position: Int, length: Int) {
        reportError(messageId, null, position, length)
    }

    internal fun reportError(messageId: String, messageArg: String?, position: Int, length: Int) {
        addError(messageId, messageArg, position, length)

        if (!compilerEnv.recoverFromErrors) {
            throw ParserException()
        }
    }

    private fun recordComment(lineno: Int, column: Int, comment: String) {
        val comments = scannedComments ?: mutableListOf<Comment>().also { scannedComments = it }
        val commentNode = Comment(ts.tokenBeg, ts.length, ts.commentType!!, comment)
        if (ts.commentType == Token.CommentType.JSDOC &&
            compilerEnv.recordingLocalJsDocComments
        ) {
            currentJsDocComment =
                Comment(ts.tokenBeg, ts.length, ts.commentType!!, comment).apply {
                    setLineColumnNumber(lineno, column)
                }
        }
        commentNode.setLineColumnNumber(lineno, column)
        comments.add(commentNode)
    }

    private fun getAndResetJsDoc(): Comment? {
        val saved = currentJsDocComment
        currentJsDocComment = null
        return saved
    }

    private fun lastScannedComment(): Comment = scannedComments!!.last()

    /**
     * Returns the next token without consuming it. If the previous token was not consumed this
     * returns it again, so the call is idempotent.
     *
     * It never returns [Token.EOL]: newlines are gobbled and the following token is flagged as
     * coming right after one. It never returns [Token.COMMENT] either; comments are recorded in
     * the scanned-comments list instead.
     *
     * The returned token is always unflagged. The flags live in `currentFlaggedToken`.
     */
    private fun peekToken(): Int {
        // By far the most common case: the last token was not consumed, so return it.
        if (currentFlaggedToken != Token.EOF) {
            return currentToken
        }

        var tt = ts.getToken()
        var sawEOL = false

        // Process comments and whitespace.
        while (tt == Token.EOL || tt == Token.COMMENT) {
            if (tt == Token.EOL) {
                sawEOL = true
                tt = ts.getToken()
            } else {
                if (ts.commentSpansLines) sawEOL = true
                if (compilerEnv.recordingComments) {
                    val comment = ts.getAndResetCurrentComment()
                    recordComment(ts.tokenStartLineno, ts.tokenColumn, comment)
                    break
                }
                tt = ts.getToken()
            }
        }

        currentToken = tt
        currentFlaggedToken = tt or (if (sawEOL) TI_AFTER_EOL else 0)
        return currentToken // return unflagged token
    }

    private fun lineNumber(): Int = lastTokenLineno

    private fun columnNumber(): Int = lastTokenColumn

    private fun peekFlaggedToken(): Int {
        peekToken()
        return currentFlaggedToken
    }

    /** Where the last consumed token ends. */
    private var lastTokenEnd = 0

    private fun consumeToken() {
        lastTokenEnd = ts.textEnd
        currentFlaggedToken = Token.EOF
        lastTokenLineno = ts.tokenStartLineno
        lastTokenColumn = ts.tokenColumn
    }

    private fun nextToken(): Int {
        val tt = peekToken()
        consumeToken()
        return tt
    }

    private fun matchToken(toMatch: Int, ignoreComment: Boolean): Boolean {
        var tt = peekToken()
        while (tt == Token.COMMENT && ignoreComment) {
            consumeToken()
            tt = peekToken()
        }
        if (tt != toMatch) {
            return false
        }
        consumeToken()
        return true
    }

    /**
     * Returns [Token.EOL] when the current token follows a newline, else the current token. Used
     * where a newline makes a token invalid, such as the postfix `++` that has to sit on the same
     * line as its operand.
     */
    private fun peekTokenOrEOL(): Int {
        val tt = peekToken()
        // Check the flags on the last peeked token.
        return if ((currentFlaggedToken and TI_AFTER_EOL) != 0) Token.EOL else tt
    }

    private fun mustMatchToken(toMatch: Int, messageId: String, ignoreComment: Boolean): Boolean =
        mustMatchToken(toMatch, messageId, ts.tokenBeg, ts.tokenEnd - ts.tokenBeg, ignoreComment)

    private fun mustMatchToken(
        toMatch: Int,
        msgId: String,
        pos: Int,
        len: Int,
        ignoreComment: Boolean,
    ): Boolean {
        if (matchToken(toMatch, ignoreComment)) {
            return true
        }
        reportError(msgId, pos, len)
        return false
    }

    private fun mustHaveXML() {
        if (!compilerEnv.xmlAvailable) {
            reportError("msg.XML.not.available")
        }
    }

    public fun eof(): Boolean = ts.eof

    internal fun insideFunctionBody(): Boolean = nestingOfFunction != 0

    internal fun insideFunctionParams(): Boolean = nestingOfFunctionParams != 0

    internal fun pushScope(scope: Scope) {
        val parent = scope.parentScope
        // During codegen the parent scope chain may already be set up, in which case only the
        // currentScope variable needs updating.
        if (parent != null) {
            if (parent !== currentScope) codeBug()
        } else {
            currentScope!!.addChildScope(scope)
        }
        currentScope = scope
    }

    internal fun popScope() {
        currentScope = currentScope!!.parentScope
    }

    private fun tooDeep(): EvaluatorException =
        lookupMessage("msg.too.deep.parser.recursion").let {
            // A collector of errors makes no exception.
            if (errorCollector == null) errorReporter.runtimeError(it, sourceURI, ts.lineno, null, 0)
            else Context.reportRuntimeError(it, sourceURI, ts.lineno, null, 0)
        }

    /**
     * Runs [body] one level deeper, and reports the source as too deeply nested past [MAX_PARSE_DEPTH],
     * or sooner where the native stack runs short. A level of parentheses goes through the whole
     * precedence chain, so [MAX_PARSE_DEPTH] levels took about 4 MB of stack in a debug native build,
     * and the main thread of a Windows program has 1 MB: the depth test ended the mingwX64 run with
     * STATUS_STACK_OVERFLOW. So every [STACK_CHECK_INTERVAL] levels the parser also asks the context's
     * stack probe, which leaves room for the error on the platforms that have one.
     */
    private inline fun <T> nested(body: () -> T): T {
        enterNested()
        try {
            return body()
        } finally {
            --parseDepth
        }
    }

    /** For the recursions that a long flat expression reaches, which may be far longer than [MAX_PARSE_DEPTH]. */
    private val recursion = RecursionGuard()

    /** The check of [nested], out of line so that every frame it is inlined into stays small. */
    private fun enterNested() {
        if (++parseDepth > MAX_PARSE_DEPTH ||
            (parseDepth % STACK_CHECK_INTERVAL == 0 && Context.getCurrentContext()?.hasNativeStackSpace() == false)
        ) {
            throw tooDeep()
        }
    }

    private fun enterLoop(loop: Loop) {
        val loops = loopSet ?: mutableListOf<Loop>().also { loopSet = it }
        loops.add(loop)
        val both = loopAndSwitchSet ?: mutableListOf<Jump>().also { loopAndSwitchSet = it }
        both.add(loop)
        pushScope(loop)
        currentLabel?.let { label ->
            label.statement = loop
            label.firstLabel.loop = loop
            // This is the only place during parsing where a node's parent is set before its
            // children are parsed. To keep the child offsets right, the loop's reported position
            // goes back to an absolute source offset and is restored by
            // restoreRelativeLoopPosition, called just before setBody.
            loop.setRelative(-label.position)
        }
    }

    private fun exitLoop() {
        loopSet!!.removeAt(loopSet!!.size - 1)
        loopAndSwitchSet!!.removeAt(loopAndSwitchSet!!.size - 1)
        popScope()
    }

    private fun restoreRelativeLoopPosition(loop: Loop) {
        loop.parent?.let { loop.setRelative(it.position) } // see the comment in enterLoop
    }

    private fun enterSwitch(node: SwitchStatement) {
        val both = loopAndSwitchSet ?: mutableListOf<Jump>().also { loopAndSwitchSet = it }
        both.add(node)
    }

    private fun exitSwitch() {
        loopAndSwitchSet!!.removeAt(loopAndSwitchSet!!.size - 1)
    }

    /**
     * Builds a parse tree from [sourceString].
     *
     * @return the parsed program. A failed parse reports through the [ErrorReporter] configured in
     *     [CompilerEnvirons].
     */
    public fun parse(sourceString: String, sourceURI: String?, lineno: Int): AstRoot {
        check(!parseFinished) { "parser reused" }
        this.sourceURI = sourceURI
        if (compilerEnv.ideMode) {
            this.sourceChars = sourceString.toCharArray()
        }
        ts = TokenStream(this, sourceString, lineno)
        currentPos = ts
        try {
            return parse()
        } catch (t: Throwable) {
            // As upstream reports a StackOverflowError, where the host lets one be caught.
            if (isHostStackOverflow(t)) throw tooDeep()
            throw t
        } finally {
            parseFinished = true
        }
    }

    /** The import and export declarations of the module being parsed, null for a script. */
    private var module: ModuleSyntax? = null

    internal val isModule: Boolean get() = module != null

    /** The function the body of the module becomes. */
    private var moduleBody: FunctionNode? = null

    /** The functions declared at the top level of the module, which are lexical there (16.2.1.5). */
    private val moduleFunctions = HashSet<String>()

    /** The names the `var` patterns of the module bind. */
    private val moduleVarPatternNames = HashSet<String>()

    /** Set while the function of an `export default` is parsed, which needs no name. */
    private var defaultExportFunction = false

    /**
     * Parses a module. The tree is a script whose one statement is an async arrow function with the
     * body of the module, and [syntax] takes what its imports and exports say. The body starts with
     * an `await` that is not in the source: the call that links the module stops there, with the
     * scope made and the functions in it, and evaluating the module goes on behind it.
     */
    internal fun parseModule(sourceString: String, sourceURI: String?, syntax: ModuleSyntax): AstRoot {
        module = syntax
        return parse(sourceString, sourceURI, 1)
    }

    private fun parseModuleBody(): AstRoot {
        val syntax = module!!
        val root = AstRoot(0)
        currentScriptOrFn = root
        currentScope = root
        root.isInStrictMode = true
        inUseStrictDirective = true
        val baseLineno = ts.lineno
        val function = FunctionNode(0)
        moduleBody = function
        function.functionType = FunctionNode.ARROW_FUNCTION
        function.isAsync = true
        function.isInStrictMode = true
        function.requiresActivation = true
        function.setParens(0, 0)
        function.parsingBody = true
        val body = Block(0)
        body.setLineColumnNumber(1, 0)
        val start = AwaitExpression(0, 0, KeywordLiteral(0, 0, Token.NULL))
        start.setLineColumnNumber(1, 0)
        body.addStatement(ExpressionStatement(start, false))
        val savedVars = PerFunctionVariables(function)
        awaitContext = AWAIT_OPERATOR
        try {
            while (peekToken() > Token.EOF) {
                val n = try {
                    moduleItem(syntax)
                } catch (e: ParserException) {
                    break
                }
                body.addStatement(n)
            }
            finishBlockFunctionDeclarations(function, true)
        } finally {
            awaitContext = AWAIT_NAME
            savedVars.restore()
        }
        finishModuleSyntax(syntax, function)
        val end = maxOf(ts.tokenEnd, 0)
        body.length = end
        function.body = body
        function.length = end
        function.setRawSourceBounds(0, end)
        function.sourceName = sourceURI
        function.baseLineno = 1
        function.endLineno = ts.lineno
        function.setLineColumnNumber(1, 0)
        reportErrorsIfExists(baseLineno)
        val statement = ExpressionStatement(function, true)
        statement.setLineColumnNumber(1, 0)
        root.addChildToBack(statement)
        statement.parent = root
        root.length = end
        root.sourceName = sourceURI
        root.baseLineno = baseLineno
        root.endLineno = ts.lineno
        return root
    }

    /** ModuleItem (ECMAScript 2015, 16.2): a statement list item, an import or an export. */
    private fun moduleItem(syntax: ModuleSyntax): AstNode {
        val tt = peekToken()
        if (tt == Token.FUNCTION) {
            consumeToken()
            return function(FunctionNode.FUNCTION_STATEMENT)
        }
        if (tt == Token.NAME && asyncFunctionFollows()) return asyncFunction(FunctionNode.FUNCTION_STATEMENT)
        if (tt == Token.RESERVED && !ts.identifierEscaped) {
            if (ts.string == "export") return exportDeclaration(syntax)
            if (ts.string == "import" && !ts.dotOrParenFollows(ts.textEnd)) return importDeclaration(syntax)
        }
        return statementListItem()
    }

    private fun isContextualWord(tt: Int, word: String): Boolean = tt == Token.NAME && word == ts.string && !ts.identifierEscaped

    private fun moduleSyntaxError(): Nothing {
        reportError("msg.syntax")
        throw ParserException()
    }

    private fun mustMatchWord(word: String) {
        if (!isContextualWord(peekToken(), word)) moduleSyntaxError()
        consumeToken()
    }

    /** An empty statement for a declaration that has nothing to run. */
    private fun endOfModuleDeclaration(pos: Int): AstNode {
        val statement = EmptyStatement(pos, ts.tokenEnd - pos)
        statement.setLineColumnNumber(lineNumber(), columnNumber())
        autoInsertSemicolon(statement)
        return statement
    }

    private fun importDeclaration(syntax: ModuleSyntax): AstNode {
        consumeToken()
        val pos = ts.tokenBeg
        if (peekToken() == Token.STRING) {
            syntax.requests.add(moduleSpecifier())
            return endOfModuleDeclaration(pos)
        }
        val names = ArrayList<Pair<String?, String>>() // the imported name, null for the namespace, and the local one
        var more = true
        if (peekToken() == Token.NAME) {
            names.add("default" to importedBinding())
            more = matchToken(Token.COMMA, true)
        }
        if (more) {
            if (matchToken(Token.MUL, true)) {
                mustMatchWord("as")
                names.add(null to importedBinding())
            } else {
                if (!matchToken(Token.LC, true)) moduleSyntaxError()
                while (!matchToken(Token.RC, true)) {
                    val plain = peekToken() == Token.NAME
                    val nameStart = ts.tokenBeg
                    val name = moduleExportName()
                    if (isContextualWord(peekToken(), "as")) {
                        consumeToken()
                        names.add(name to importedBinding())
                    } else {
                        if (!plain) moduleSyntaxError()
                        checkImportedBinding(nameStart, name)
                        names.add(name to name)
                    }
                    if (!matchToken(Token.COMMA, true) && peekToken() != Token.RC) moduleSyntaxError()
                }
            }
        }
        mustMatchWord("from")
        val request = moduleSpecifier()
        syntax.requests.add(request)
        for ((name, local) in names) {
            if (syntax.imports.put(local, ModuleSyntax.Binding(request, name)) != null) addError("msg.let.redecl", local)
        }
        return endOfModuleDeclaration(pos)
    }

    private fun importedBinding(): String {
        if (peekToken() != Token.NAME) moduleSyntaxError()
        consumeToken()
        val name = ts.string!!
        checkImportedBinding(ts.tokenBeg, name)
        return name
    }

    private fun checkImportedBinding(pos: Int, name: String) {
        rejectEscapedReservedWord(pos, name)
        if (name == "eval" || name == "arguments") reportError("msg.bad.id.strict", name)
        if (name == "undefined") undefinedMayBeShadowed = true
    }

    /** The specifier after `from`, with its import attributes, none of which is supported. */
    private fun moduleSpecifier(): String {
        if (peekToken() != Token.STRING) moduleSyntaxError()
        consumeToken()
        val specifier = createStringLiteral().value!!
        if (matchToken(Token.WITH, true)) {
            if (!matchToken(Token.LC, true)) moduleSyntaxError()
            val keys = HashSet<String>()
            while (!matchToken(Token.RC, true)) {
                val key = moduleExportName()
                if (!keys.add(key)) reportError("msg.syntax")
                if (!matchToken(Token.COLON, true) || !matchToken(Token.STRING, true)) moduleSyntaxError()
                reportError("msg.import.attribute", key)
                if (!matchToken(Token.COMMA, true) && peekToken() != Token.RC) moduleSyntaxError()
            }
        }
        return specifier
    }

    /** ModuleExportName: any identifier name, or a string without a lone surrogate. */
    private fun moduleExportName(): String {
        val tt = peekToken()
        if (tt != Token.NAME && tt != Token.STRING && !isKeywordToken(tt)) moduleSyntaxError()
        consumeToken()
        val name = ts.string!!
        if (tt == Token.STRING && !NativeString.isWellFormed(name)) reportError("msg.export.name")
        return name
    }

    private fun exportDeclaration(syntax: ModuleSyntax): AstNode {
        consumeToken()
        val pos = ts.tokenBeg
        val tt = peekToken()
        when {
            tt == Token.MUL -> {
                consumeToken()
                var name: String? = null
                if (isContextualWord(peekToken(), "as")) {
                    consumeToken()
                    name = moduleExportName()
                }
                mustMatchWord("from")
                val request = moduleSpecifier()
                syntax.requests.add(request)
                if (name == null) syntax.starExports.add(request) else addExport(syntax, name) { syntax.indirectExports[name] = ModuleSyntax.Binding(request, null) }
                return endOfModuleDeclaration(pos)
            }
            tt == Token.LC -> return exportClause(syntax, pos)
            tt == Token.DEFAULT -> {
                consumeToken()
                return exportDefault(syntax)
            }
            tt == Token.VAR || tt == Token.CONST || tt == Token.LET || tt == Token.CLASS || tt == Token.NAME && letDeclarationFollows(true) -> {
                val declaration = statementListItem()
                if (declaration !is VariableDeclaration) moduleSyntaxError()
                val names = ArrayList<String>()
                for (variable in declaration.variables) boundNames(variable.target, names)
                for (name in names) addLocalExport(syntax, name, name)
                return declaration
            }
            tt == Token.FUNCTION || tt == Token.NAME && asyncFunctionFollows() -> {
                val function = moduleItem(syntax) as FunctionNode
                function.functionName?.identifier?.let { addLocalExport(syntax, it, it) }
                return function
            }
            else -> moduleSyntaxError()
        }
    }

    private inline fun addExport(syntax: ModuleSyntax, name: String, add: () -> Unit) {
        if (syntax.exports(name)) addError("msg.export.dup", name) else add()
    }

    private fun addLocalExport(syntax: ModuleSyntax, name: String, local: String) = addExport(syntax, name) { syntax.localExports[name] = local }

    private fun exportClause(syntax: ModuleSyntax, pos: Int): AstNode {
        consumeToken()
        class Item(val source: String, val exported: String, val start: Int, val isName: Boolean)
        val items = ArrayList<Item>()
        while (!matchToken(Token.RC, true)) {
            val isName = peekToken() == Token.NAME
            val start = ts.tokenBeg
            val source = moduleExportName()
            var exported = source
            if (isContextualWord(peekToken(), "as")) {
                consumeToken()
                exported = moduleExportName()
            }
            items.add(Item(source, exported, start, isName))
            if (!matchToken(Token.COMMA, true) && peekToken() != Token.RC) moduleSyntaxError()
        }
        if (isContextualWord(peekToken(), "from")) {
            consumeToken()
            val request = moduleSpecifier()
            syntax.requests.add(request)
            for (item in items) addExport(syntax, item.exported) { syntax.indirectExports[item.exported] = ModuleSyntax.Binding(request, item.source) }
        } else {
            for (item in items) {
                if (item.isName) rejectEscapedReservedWord(item.start, item.source) else reportError("msg.syntax", item.start, item.source.length)
                addLocalExport(syntax, item.exported, item.source)
            }
        }
        return endOfModuleDeclaration(pos)
    }

    private fun exportDefault(syntax: ModuleSyntax): AstNode {
        val tt = peekToken()
        if (tt == Token.FUNCTION || tt == Token.NAME && asyncFunctionFollows()) {
            defaultExportFunction = true
            val function = moduleItem(syntax) as FunctionNode
            addLocalExport(syntax, "default", function.functionName!!.identifier!!)
            return function
        }
        val pos = ts.tokenBeg
        val value: AstNode
        val isClass = tt == Token.CLASS
        if (isClass) {
            consumeToken()
            val declaration = classDeclaration(needsName = false)
            if (declaration is VariableDeclaration) {
                addLocalExport(syntax, "default", (declaration.variables[0].target as Name).identifier!!)
                return declaration
            }
            value = declaration
        } else {
            value = assignExpr()
        }
        addLocalExport(syntax, "default", ModuleSyntax.DEFAULT_BINDING)
        val length = getNodeEnd(value) - pos
        defineSymbol(Token.CONST, ModuleSyntax.DEFAULT_BINDING)
        val declaration = VariableDeclaration(pos, length)
        declaration.type = Token.CONST
        declaration.isStatement = true
        val init = VariableInitializer(pos, length)
        val target = Name(pos, ModuleSyntax.DEFAULT_BINDING)
        target.setLineColumnNumber(value.lineno, value.column)
        init.target = target
        init.initializer = value
        init.setLineColumnNumber(value.lineno, value.column)
        declaration.addVariable(init)
        declaration.setLineColumnNumber(value.lineno, value.column)
        if (!isClass) autoInsertSemicolon(declaration)
        return declaration
    }

    /** The checks that need the whole module, and an export of an import becomes an indirect one. */
    private fun finishModuleSyntax(syntax: ModuleSyntax, function: FunctionNode) {
        fun isDeclared(name: String) = 
            function.getSymbol(name) != null || name in moduleVarPatternNames || function.patternNames?.contains(name) == true
        for (name in syntax.imports.keys) if (isDeclared(name)) addError("msg.let.redecl", name)
        for ((exported, local) in syntax.localExports.entries.toList()) {
            val import = syntax.imports[local]
            if (import != null) {
                syntax.localExports.remove(exported)
                syntax.indirectExports[exported] = import
            } else if (!isDeclared(local)) {
                addError("msg.export.undeclared", local)
            }
        }
    }

    /** What `await` is in a function that is not async: a name in a script, and no name in a module. */
    private val awaitOutsideAsync: Int get() = if (module == null) AWAIT_NAME else AWAIT_IN_STATIC_BLOCK

    /** `import(specifier)`, `import(specifier, options)` or `import.meta`, after the `import`. */
    private fun importExpression(): AstNode {
        val pos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        var specifier: AstNode? = null
        var options: AstNode? = null
        if (matchToken(Token.DOT, true)) {
            if (!isContextualWord(peekToken(), "meta")) moduleSyntaxError()
            consumeToken()
            if (module == null) reportError("msg.import.meta")
        } else {
            if (!matchToken(Token.LP, true)) {
                reportError("msg.import.top")
                return makeErrorNode()
            }
            allowingIn {
                specifier = assignExpr()
                if (matchToken(Token.COMMA, true) && peekToken() != Token.RP) {
                    options = assignExpr()
                    matchToken(Token.COMMA, true)
                }
            }
            mustMatchToken(Token.RP, "msg.no.paren.arg", true)
        }
        val node = ImportExpression(pos, ts.tokenEnd - pos, specifier, options)
        node.setLineColumnNumber(lineno, column)
        return node
    }

    private fun parse(): AstRoot {
        if (module != null) return parseModuleBody()
        val pos = 0
        val root = AstRoot(pos)
        currentScriptOrFn = root
        currentScope = root

        val baseLineno = ts.lineno // line number where the source starts
        prevNameTokenLineno = ts.lineno
        prevNameTokenColumn = ts.tokenColumn
        var end = pos // in case the source is empty

        var inDirectivePrologue = true
        val savedStrictMode = inUseStrictDirective

        inUseStrictDirective = compilerEnv.strictMode
        if (inUseStrictDirective) {
            root.isInStrictMode = true
        }
        superCallAllowed = compilerEnv.allowSuperCall
        newTargetAllowed = compilerEnv.allowNewTarget
        inClassInitializer = compilerEnv.inClassFieldInitializer

        try {
            while (true) {
                val tt = peekToken()
                if (tt <= Token.EOF) {
                    break
                }

                val n: AstNode
                if (tt == Token.FUNCTION) {
                    inDirectivePrologue = false
                    consumeToken()
                    n = try {
                        function(
                            if (calledByCompileFunction) {
                                FunctionNode.FUNCTION_EXPRESSION
                            } else {
                                FunctionNode.FUNCTION_STATEMENT
                            },
                        )
                    } catch (e: ParserException) {
                        break
                    }
                } else if (tt == Token.NAME && asyncFunctionFollows()) {
                    inDirectivePrologue = false
                    n = try {
                        asyncFunction(
                            if (calledByCompileFunction) FunctionNode.FUNCTION_EXPRESSION else FunctionNode.FUNCTION_STATEMENT,
                        )
                    } catch (e: ParserException) {
                        break
                    }
                } else if (tt == Token.COMMENT) {
                    n = lastScannedComment()
                    consumeToken()
                } else {
                    n = statementListItem()
                    if (inDirectivePrologue) {
                        val directive = getDirective(n)
                        if (directive == null) {
                            inDirectivePrologue = false
                        } else if ("use strict" == directive) {
                            if (octalEscapePosition >= 0) reportError("msg.no.octal.escape.strict")
                            inUseStrictDirective = true
                            root.isInStrictMode = true
                        }
                    }
                }
                end = getNodeEnd(n)
                root.addChildToBack(n)
                n.parent = root
            }
        } finally {
            inUseStrictDirective = savedStrictMode
        }

        finishBlockFunctionDeclarations(root, root.isInStrictMode)
        reportErrorsIfExists(baseLineno)

        // Add comments to the root in lexical order.
        scannedComments?.let { comments ->
            // A comment past the last statement or function extends the root bounds.
            end = maxOf(end, getNodeEnd(comments[comments.size - 1]))
            for (c in comments) {
                root.addComment(c)
            }
        }

        root.length = end - pos
        root.sourceName = sourceURI
        root.baseLineno = baseLineno
        root.endLineno = ts.lineno
        root.readsUndefinedAsConstant = !undefinedMayBeShadowed && !compilerEnv.inEval
        return root
    }

    /**
     * Where the expression that is the body of the last arrow function ends. The node itself does
     * not know, as upstream gives the operand's bounds to a unary expression.
     */
    private var expressionBodyEnd = 0

    private fun parseFunctionBody(type: Int, fnNode: FunctionNode): AstNode {
        fnNode.parameterSlotNames = fnNode.symbolTable?.values?.filter { it.declType == Token.LP }?.map { it.name!! } ?: emptyList()
        fnNode.parameterBindingNames = fnNode.symbolTable?.values?.filter { it.declType == Token.LP || it.declType == Token.VAR }
            ?.map { it.name!! } ?: emptyList()
        fnNode.parameterLocalNames = fnNode.symbolTable?.values?.filter { it.declType == Token.LET }?.map { it.name!! } ?: emptyList()
        fnNode.hasParameterExpressions = fnNode.defaultParams != null || fnNode.destructuringRvalues != null || fnNode.hasParameterExpressions
        fnNode.parsingBody = true
        var isExpressionClosure = false
        if (!matchToken(Token.LC, true)) {
            // An expression closure is JavaScript 1.8's, which ECMAScript never took over.
            if (type != FunctionNode.ARROW_FUNCTION &&
                (compilerEnv.languageVersion < Context.VERSION_1_8 || compilerEnv.languageVersion >= Context.VERSION_ES6)
            ) {
                reportError("msg.no.brace.body")
            } else {
                isExpressionClosure = true
            }
        }
        val isArrow = type == FunctionNode.ARROW_FUNCTION
        ++nestingOfFunction
        val pos = ts.tokenBeg
        val pn = Block(pos) // starts at the LC position

        // Code supplied as the last argument to the Function, Generator and AsyncFunction
        // constructors is strict mode code when that argument is a function body whose directive
        // prologue holds a use strict directive.
        var inDirectivePrologue = true
        val savedStrictMode = inUseStrictDirective

        pn.setLineColumnNumber(lineNumber(), columnNumber())
        try {
            if (isExpressionClosure) {
                val returnValue = assignExpr()
                expressionBodyEnd = lastTokenEnd
                val n = ReturnStatement(returnValue.position, returnValue.length, returnValue)
                // The expression closure flag is required on both nodes.
                n.putProp(Node.EXPRESSION_CLOSURE_PROP, true)
                n.setLineColumnNumber(returnValue.lineno, returnValue.column)
                pn.putProp(Node.EXPRESSION_CLOSURE_PROP, true)
                if (isArrow) {
                    n.putProp(Node.ARROW_FUNCTION_PROP, true)
                }
                pn.addStatement(n)
                pn.length = n.length
            } else {
                bodyLoop@ while (true) {
                    val n: AstNode
                    val next = peekToken()
                    if (next == Token.NAME && asyncFunctionFollows()) {
                        inDirectivePrologue = false
                        n = asyncFunction(FunctionNode.FUNCTION_STATEMENT)
                    } else when (next) {
                        Token.ERROR, Token.EOF, Token.RC -> break@bodyLoop
                        Token.COMMENT -> {
                            consumeToken()
                            n = lastScannedComment()
                        }
                        Token.FUNCTION -> {
                            inDirectivePrologue = false
                            consumeToken()
                            n = function(FunctionNode.FUNCTION_STATEMENT)
                        }
                        else -> {
                            n = statementListItem()
                            if (inDirectivePrologue) {
                                val directive = getDirective(n)
                                if (directive == null) {
                                    inDirectivePrologue = false
                                } else if ("use strict" == directive) {
                                    if (octalEscapePosition > pos) reportError("msg.no.octal.escape.strict")
                                    // Only a simple parameter list may sit before the directive
                                    // (ECMAScript 2016, 14.1.2). Upstream checked defaults alone.
                                    if (fnNode.defaultParams != null || fnNode.hasRestParameter ||
                                        fnNode.getProp(Node.DESTRUCTURING_PARAMS) != null
                                    ) {
                                        reportError("msg.use.strict.non.simple")
                                    }
                                    checkNamesOfStrictFunction(fnNode)
                                    inUseStrictDirective = true
                                    fnNode.isInStrictMode = true
                                    if (!savedStrictMode) {
                                        setRequiresActivation()
                                    }
                                }
                            }
                        }
                    }
                    pn.addStatement(n)
                }
                var end = ts.tokenEnd
                if (mustMatchToken(Token.RC, "msg.no.brace.after.body", true)) end = ts.tokenEnd
                pn.length = end - pos
            }
        } catch (e: ParserException) {
            // Ignore it.
        } finally {
            --nestingOfFunction
            inUseStrictDirective = savedStrictMode
        }

        getAndResetJsDoc()
        finishBlockFunctionDeclarations(fnNode, savedStrictMode || fnNode.isInStrictMode)
        return pn
    }

    private fun parseFunctionParams(fnNode: FunctionNode) {
        ++nestingOfFunctionParams
        try {
            if (matchToken(Token.RP, true)) {
                fnNode.rp = ts.tokenBeg - fnNode.position
                return
            }
            // Would prefer to defer createDestructuringAssignment to codegen, but the symbol
            // definitions have to happen now, before the body is parsed.
            var destructuring: MutableMap<String, Node>? = null
            var destructuringDefault: MutableMap<String, AstNode>? = null

            val paramNames = HashSet<String>()
            // Every name the list binds, patterns included, for the duplicate check at the end.
            val boundParamNames = ArrayList<String>()
            do {
                val tt = peekToken()
                if (tt == Token.RP) {
                    if (fnNode.hasRestParameter) {
                        // Error: parameter after rest parameter.
                        reportError("msg.parm.after.rest", ts.tokenBeg, ts.tokenEnd - ts.tokenBeg)
                    }

                    fnNode.hasTrailingComma = true
                    break
                }
                if (tt == Token.LB || tt == Token.LC) {
                    if (fnNode.hasRestParameter) {
                        // Error: parameter after rest parameter.
                        reportError("msg.parm.after.rest", ts.tokenBeg, ts.tokenEnd - ts.tokenBeg)
                    }

                    val expr = destructuringAssignExpr()
                    if (destructuring == null) {
                        destructuring = LinkedHashMap()
                    }

                    if (expr is Assignment) {
                        fnNode.hasParameterExpressions = true
                        // Default arguments inside destructured function parameters, as in
                        // f([x = 1] = [2]) { ... }, become:
                        // f(x) {
                        //      if ($1 == undefined)
                        //          var $1 = [2];
                        //      if (x == undefined)
                        //          if (($1[0]) == undefined)
                        //              var x = 1;
                        //          else
                        //              var x = $1[0];
                        // }
                        val lhs = expr.left!! // [x = 1]
                        val rhs = expr.right!! // [2]
                        markDestructuring(lhs)
                        checkStrictTarget(lhs)
                        boundNames(lhs, boundParamNames)
                        fnNode.noteDefaultedPattern()
                        fnNode.addParam(lhs)
                        val pname = currentScriptOrFn!!.getNextTempName()
                        defineSymbol(Token.LP, pname, false)
                        if (destructuringDefault == null) {
                            destructuringDefault = HashMap()
                        }
                        destructuring[pname] = lhs
                        destructuringDefault[pname] = rhs
                    } else {
                        markDestructuring(expr)
                        checkStrictTarget(expr)
                        boundNames(expr, boundParamNames)
                        fnNode.addParam(expr)
                        // Destructuring assignment for parameters: add a dummy parameter name and
                        // a statement in the body that initializes the real variables from it.
                        val pname = currentScriptOrFn!!.getNextTempName()
                        defineSymbol(Token.LP, pname, false)
                        destructuring[pname] = expr
                    }
                } else {
                    var wasRest = false
                    var restStartLineno = -1
                    var restStartColumn = -1
                    if (tt == Token.DOTDOTDOT) {
                        if (fnNode.hasRestParameter) {
                            // Error: parameter after rest parameter.
                            reportError(
                                "msg.parm.after.rest",
                                ts.tokenBeg,
                                ts.tokenEnd - ts.tokenBeg,
                            )
                        }

                        fnNode.hasRestParameter = true
                        wasRest = true
                        consumeToken()
                        restStartLineno = lineNumber()
                        restStartColumn = columnNumber()

                        val next = peekToken()
                        if ((next == Token.LB || next == Token.LC) &&
                            compilerEnv.languageVersion >= Context.VERSION_ES6
                        ) {
                            // A pattern after the dots takes the rest array apart (ECMAScript
                            // 2016, 14.1: BindingRestElement), and has no default. Upstream took
                            // only a name.
                            val pattern = destructuringPrimaryExpr()
                            if (peekToken() == Token.ASSIGN) reportError("msg.rest.default")
                            markDestructuring(pattern)
                            checkStrictTarget(pattern)
                            boundNames(pattern, boundParamNames)
                            fnNode.addParam(pattern)
                            val pname = currentScriptOrFn!!.getNextTempName()
                            defineSymbol(Token.LP, pname, false)
                            if (destructuring == null) destructuring = LinkedHashMap()
                            destructuring[pname] = pattern
                            continue
                        }
                    }

                    if (mustMatchToken(Token.NAME, "msg.no.parm", true)
                    ) {
                        if (!wasRest && fnNode.hasRestParameter) {
                            // Error: parameter after rest parameter.
                            reportError(
                                "msg.parm.after.rest",
                                ts.tokenBeg,
                                ts.tokenEnd - ts.tokenBeg,
                            )
                        }

                        val paramNameNode = rejectEscapedReservedWord(createNameNode())
                        if (wasRest) {
                            paramNameNode.setLineColumnNumber(restStartLineno, restStartColumn)
                        }
                        getAndResetJsDoc()?.let { paramNameNode.jsDocNode = it }
                        fnNode.addParam(paramNameNode)
                        val paramName = ts.string!!
                        boundParamNames.add(paramName)
                        defineSymbol(Token.LP, paramName)
                        if (this.inUseStrictDirective) {
                            if ("eval" == paramName || "arguments" == paramName) {
                                reportError("msg.bad.id.strict", paramName)
                            }
                            if (paramNames.contains(paramName)) {
                                addError("msg.dup.param.strict", paramName)
                            }
                            paramNames.add(paramName)
                        }

                        if (matchToken(Token.ASSIGN, true)) {
                            if (wasRest) reportError("msg.rest.default")
                            if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
                                fnNode.putDefaultParams(paramName, assignExpr())
                            } else {
                                reportError("msg.default.args")
                            }
                        }
                    } else {
                        fnNode.addParam(makeErrorNode())
                    }
                }
            } while (matchToken(Token.COMMA, true))

            // A list with a default, a pattern or a rest parameter, and the list of a method, may
            // not bind a name twice, in sloppy code too (ECMAScript 2015, 14.1.2 and 14.3.1).
            // Upstream checked plain lists in strict code only.
            if (fnNode.isMethodDefinition || fnNode.defaultParams != null || fnNode.hasRestParameter || destructuring != null) {
                firstDuplicate(boundParamNames)?.let { addError("msg.dup.param.strict", it) }
            }

            if (destructuring != null) {
                val destructuringNode = Node(Token.COMMA)
                // Add an assignment helper for each destructuring parameter.
                for ((key, value) in destructuring) {
                    val defaultValue = destructuringDefault?.get(key)
                    val assign =
                        createDestructuringAssignment(
                            Token.VAR,
                            value,
                            createName(key),
                            defaultValue,
                        )
                    assign.putProp(Node.PARAMETER_NAME_PROP, key)
                    destructuringNode.addChildToBack(assign)
                }
                fnNode.putProp(Node.DESTRUCTURING_PARAMS, destructuringNode)
            }

            if (mustMatchToken(Token.RP, "msg.no.paren.after.parms", true)) {
                fnNode.rp = ts.tokenBeg - fnNode.position
            }
        } finally {
            --nestingOfFunctionParams
        }
    }

    private fun function(type: Int): FunctionNode = function(type, false)

    /**
     * [sourceStart] is where a method's source text starts, which is its name or the `get`,
     * `set` or `*` before it rather than the parenthesis this is called at; -1 for a function,
     * whose text starts at the current token. Only the raw source bounds take it: the node keeps
     * upstream's position. [classConstructorKind] marks a class constructor.
     */
    private fun function(
        type: Int,
        isMethodDefiniton: Boolean,
        sourceStart: Int = -1,
        classConstructorKind: Int = FunctionNode.NOT_CLASS_CONSTRUCTOR,
        isGeneratorMethod: Boolean = false,
        isAsync: Boolean = false,
        asyncStart: Int = -1,
    ): FunctionNode {
        var isGenerator = false
        var syntheticType = type
        val inIfClause = ifClauseFunction
        ifClauseFunction = false
        // An `await` in a function, its name included, is no business of an async arrow head
        // around it.
        val savedLastAwaitNamePos = lastAwaitNamePos
        val baseLineno = lineNumber() // line number where the source starts
        // The start of the "function" keyword, or of the `async` before it.
        val functionSourceStart = if (asyncStart >= 0) asyncStart else ts.tokenBeg
        val functionTextStart = if (sourceStart >= 0) sourceStart else functionSourceStart
        val functionStartColumn = columnNumber()
        var name: Name? = null
        var memberExprNode: AstNode? = null

        do {
            val yieldNameAllowed = type == FunctionNode.FUNCTION_EXPRESSION && !isGenerator &&
                !inUseStrictDirective && compilerEnv.languageVersion >= Context.VERSION_ES6
            // The same holds for `await` in a class static block or an async function.
            val awaitNameAllowed = type == FunctionNode.FUNCTION_EXPRESSION && !isAsync
            if (!isMethodDefiniton && (matchToken(Token.NAME, true) ||
                    yieldNameAllowed && matchToken(Token.YIELD, true))
            ) {
                name = createNameNode(true, Token.NAME)
                // An ordinary function expression's own name uses Yield=false even when the
                // enclosing function is a generator; declarations use the surrounding grammar.
                if (!(yieldNameAllowed && name.identifier == "yield") && !(awaitNameAllowed && name.identifier == "await")) {
                    rejectEscapedReservedWord(name)
                }
                if (inUseStrictDirective) {
                    val id = name.identifier
                    if ("eval" == id || "arguments" == id) {
                        reportError("msg.bad.id.strict", id)
                    }
                }
                if (!matchToken(Token.LP, true)) {
                    if (compilerEnv.allowMemberExprAsFunctionName) {
                        val memberExprHead: AstNode = name
                        name = null
                        memberExprNode = memberExprTail(false, memberExprHead)
                    }
                    mustMatchToken(Token.LP, "msg.no.paren.parms", true)
                }
            } else if (matchToken(Token.LP, true)) {
                // Anonymous function: leave the name null.
            } else if (!isGenerator && !isMethodDefiniton && matchToken(Token.MUL, true) &&
                compilerEnv.languageVersion >= Context.VERSION_ES6
            ) {
                // ES6 generator function.
                isGenerator = true
                continue
            } else {
                if (compilerEnv.allowMemberExprAsFunctionName) {
                    // memberExpr cannot start with '(' as in function (1+2).toString(), because
                    // "function (" has already been processed as an anonymous function.
                    memberExprNode = memberExpr(false)
                }
                mustMatchToken(Token.LP, "msg.no.paren.parms", true)
            }
            break
        } while (isGenerator)
        val lpPos = if (currentToken == Token.LP) ts.tokenBeg else -1

        if (memberExprNode != null) {
            syntheticType = FunctionNode.FUNCTION_EXPRESSION
        }

        if (defaultExportFunction) {
            defaultExportFunction = false
            if (name == null) name = Name(functionSourceStart, ModuleSyntax.DEFAULT_BINDING)
        }
        if (syntheticType != FunctionNode.FUNCTION_EXPRESSION && name == null) {
            reportError("msg.no.function.name")
        }

        if (syntheticType != FunctionNode.FUNCTION_EXPRESSION &&
            name != null &&
            name.length() > 0
        ) {
            // Function statements define a symbol in the enclosing scope.
            defineSymbol(Token.FUNCTION, name.identifier!!, false, inIfClause, plainFunction = !isGenerator && !isAsync)
        }

        // An async function expression's own name is bound inside it, where `await` is reserved
        // (ECMAScript 2017, 14.7: BindingIdentifier[+Await]).
        if (isAsync && type == FunctionNode.FUNCTION_EXPRESSION && "await" == name?.identifier) {
            reportError("msg.reserved.id", "await")
        }
        // A generator expression's own name is in its generator grammar context. A
        // declaration's name instead belongs to the surrounding context.
        if (isGenerator && type == FunctionNode.FUNCTION_EXPRESSION && "yield" == name?.identifier) {
            reportError("msg.reserved.id", "yield")
        }

        val fnNode = FunctionNode(functionSourceStart, name)
        if (compilerEnv.languageVersion >= Context.VERSION_ES6 &&
            syntheticType != FunctionNode.FUNCTION_EXPRESSION && name != null &&
            currentScope !== currentScriptOrFn
        ) {
            fnNode.blockDeclarationScope = currentScope
            currentScope!!.blockFunctions.add(fnNode)
            currentScriptOrFn!!.blockFunctionCandidates.add(fnNode)
        }
        fnNode.isMethodDefinition = isMethodDefiniton
        fnNode.functionType = type
        fnNode.classConstructorKind = classConstructorKind
        if (isAsync) fnNode.isAsync = true
        // A generator method is known to be one before its body, which may not use `yield` as a
        // name either.
        if (isGenerator || isGeneratorMethod) {
            fnNode.isES6Generator = true
        }
        if (lpPos != -1) fnNode.lp = lpPos - functionSourceStart
        fnNode.parametersSourceStart = lpPos

        fnNode.jsDocNode = getAndResetJsDoc()

        val savedVars = PerFunctionVariables(fnNode)
        val wasInsideMethod = insideMethod
        val savedSuperCallAllowed = superCallAllowed
        val savedNewTargetAllowed = newTargetAllowed
        val savedInClassInitializer = inClassInitializer
        val savedInStaticBlock = inStaticBlock
        val savedAwaitContext = awaitContext
        insideMethod = isMethodDefiniton
        superCallAllowed = classConstructorKind == FunctionNode.DERIVED_CLASS_CONSTRUCTOR
        newTargetAllowed = true
        inClassInitializer = false
        inStaticBlock = false
        try {
            awaitContext = if (isAsync) AWAIT_IN_PARAMS else awaitOutsideAsync
            inFunctionParameters = true
            parseFunctionParams(fnNode)
            inFunctionParameters = false
            awaitContext = if (isAsync) AWAIT_OPERATOR else awaitOutsideAsync
            val body = recursion.deeper { parseFunctionBody(type, fnNode) }
            fnNode.body = body
            val end = functionSourceStart + body.position + body.length
            fnNode.setRawSourceBounds(functionTextStart, end)
            fnNode.length = end - functionSourceStart

            if (compilerEnv.strictMode && !fnNode.body!!.hasConsistentReturnUsage()) {
                val msg =
                    if (name != null && name.length() > 0) {
                        "msg.no.return.value"
                    } else {
                        "msg.anon.no.return.value"
                    }
                addStrictWarning(msg, if (name == null) "" else name.identifier)
            }
        } finally {
            savedVars.restore()
            insideMethod = wasInsideMethod
            superCallAllowed = savedSuperCallAllowed
            newTargetAllowed = savedNewTargetAllowed
            inClassInitializer = savedInClassInitializer
            inStaticBlock = savedInStaticBlock
            awaitContext = savedAwaitContext
            lastAwaitNamePos = savedLastAwaitNamePos
        }

        if (memberExprNode != null) {
            // TODO(stevey): fix missing functionality
            Kit.codeBug()
        }

        fnNode.sourceName = sourceURI
        fnNode.setLineColumnNumber(baseLineno, functionStartColumn)
        fnNode.endLineno = lineNumber()

        // Set the parent scope. This has to wait until after the function is parsed, because
        // defineSymbol needs the defining-scope check to stop at the function boundary while
        // looking for redeclarations.
        if (compilerEnv.ideMode) {
            fnNode.parentScope = currentScope
        }
        return fnNode
    }

    /**
     * An async function declaration or expression of [type], from its `async`, which
     * [asyncFunctionFollows] has seen is next (ECMAScript 2017, 14.7).
     */
    private fun asyncFunction(type: Int): FunctionNode {
        consumeToken()
        val asyncStart = ts.tokenBeg
        mustMatchToken(Token.FUNCTION, "msg.syntax", true)
        return function(type, false, isAsync = true, asyncStart = asyncStart)
    }

    /**
     * The arrow function whose parameters, parsed as an expression, are [params]. With an
     * [asyncStart], where its `async` begins, it is an async arrow function and [params] is the
     * `x` of `async x` or the call `async(...)` whose arguments become its parameters (ECMAScript
     * 2017, 14.7).
     */
    private fun arrowFunction(params: AstNode?, startLine: Int, startColumn: Int, asyncStart: Int = -1): AstNode {
        val baseLineno = lineNumber() // line number where the source starts
        val isAsync = asyncStart >= 0
        val functionSourceStart = if (isAsync) asyncStart else params?.position ?: -1

        val fnNode = FunctionNode(functionSourceStart)
        fnNode.functionType = FunctionNode.ARROW_FUNCTION
        fnNode.jsDocNode = getAndResetJsDoc()
        if (isAsync) fnNode.isAsync = true

        // No arrow function takes an await expression in its parameters, and an async one no
        // `await` at all, as an identifier there would be one in its own body (ECMAScript 2017,
        // 14.2.1 and 14.7.1).
        if (params != null && containsAwaitExpression(params) || isAsync && lastAwaitNamePos > asyncStart) {
            reportError("msg.await.params")
        }
        // Nor does it take a yield of the generator around it (ECMA-262, 15.3.1).
        if (params != null && contains(params) { it is Yield }) reportError("msg.bad.yield")

        // Would prefer to defer createDestructuringAssignment to codegen, but the symbol
        // definitions have to happen now, before the body is parsed.
        val destructuring = LinkedHashMap<String, Node>()
        val destructuringDefault = HashMap<String, AstNode>()
        val paramNames = HashSet<String>()

        val savedVars = PerFunctionVariables(fnNode)
        // Intentionally not overwriting insideMethod: it propagates from the enclosing function,
        // and so do super(), new.target and the restrictions of a class initializer. Only a
        // return is the arrow function's own again.
        val savedInStaticBlock = inStaticBlock
        val savedAwaitContext = awaitContext
        val savedLastAwaitNamePos = lastAwaitNamePos
        inStaticBlock = false
        try {
            // An async arrow function binds no `await` among its parameters.
            if (isAsync) awaitContext = AWAIT_IN_PARAMS
            if (isAsync && params is FunctionCall) {
                asyncArrowParams(fnNode, params, destructuring, destructuringDefault, paramNames)
            } else if (params is ParenthesizedExpression) {
                fnNode.setParens(0, params.length)
                if (params.getIntProp(Node.TRAILING_COMMA, 0) == 1) {
                    fnNode.hasTrailingComma = true
                }
                val p = params.expression
                if (p !is EmptyExpression) {
                    arrowFunctionParams(fnNode, p, destructuring, destructuringDefault, paramNames)
                }
            } else {
                // Without parentheses there is one parameter, a plain name.
                if (params !is Name) reportError("msg.no.parm", params!!.position, params.length)
                arrowFunctionParams(fnNode, params, destructuring, destructuringDefault, paramNames)
            }

            if (destructuring.isNotEmpty()) {
                val destructuringNode = Node(Token.COMMA)
                // Add an assignment helper for each destructuring parameter.
                for ((key, value) in destructuring) {
                    val defaultValue = destructuringDefault[key]
                    val assign =
                        createDestructuringAssignment(
                            Token.VAR,
                            value,
                            createName(key),
                            defaultValue,
                        )
                    assign.putProp(Node.PARAMETER_NAME_PROP, key)
                    destructuringNode.addChildToBack(assign)
                }
                fnNode.putProp(Node.DESTRUCTURING_PARAMS, destructuringNode)
            }

            // The body of a plain arrow function takes `await` as a name even inside an async
            // function; only its parameters are the enclosing function's (ECMAScript 2017, 14.2).
            awaitContext = if (isAsync) AWAIT_OPERATOR else awaitOutsideAsync
            val body = recursion.deeper { parseFunctionBody(FunctionNode.ARROW_FUNCTION, fnNode) }
            fnNode.body = body
            val end =
                if (body.getProp(Node.EXPRESSION_CLOSURE_PROP) != null) expressionBodyEnd
                else functionSourceStart + body.position + body.length
            fnNode.setRawSourceBounds(functionSourceStart, end)
            fnNode.length = end - functionSourceStart
        } finally {
            savedVars.restore()
            inStaticBlock = savedInStaticBlock
            awaitContext = savedAwaitContext
            lastAwaitNamePos = savedLastAwaitNamePos
        }

        if (fnNode.isGenerator && !fnNode.isAsync) {
            reportError("msg.arrowfunction.generator")
            return makeErrorNode()
        }

        fnNode.sourceName = sourceURI
        fnNode.baseLineno = baseLineno
        fnNode.endLineno = lineNumber()
        fnNode.setLineColumnNumber(startLine, startColumn)

        return fnNode
    }

    /**
     * The parameters of `async(...) =>`, from the arguments of the call they were parsed as. A
     * spread argument is the rest parameter, which comes last, with no comma after it.
     */
    private fun asyncArrowParams(
        fnNode: FunctionNode,
        call: FunctionCall,
        destructuring: MutableMap<String, Node>,
        destructuringDefault: MutableMap<String, AstNode>,
        paramNames: MutableSet<String>,
    ) {
        fnNode.setParens(call.lp, call.rp)
        if (call.getIntProp(Node.ARGUMENTS_COMMA_PROP, 0) == 1) fnNode.hasTrailingComma = true
        val args = call.arguments
        for ((i, arg) in args.withIndex()) {
            if (arg is Spread) {
                if (i != args.size - 1 || fnNode.hasTrailingComma) {
                    reportError("msg.parm.after.rest", arg.position, arg.length)
                }
                val rest = arg.expression!!
                if (rest is Assignment) reportError("msg.rest.default")
                fnNode.hasRestParameter = true
                arrowFunctionParams(fnNode, rest, destructuring, destructuringDefault, paramNames)
            } else {
                arrowFunctionParams(fnNode, arg, destructuring, destructuringDefault, paramNames)
            }
        }
    }

    /** Whether [node] holds an await expression outside any function nested in it. */
    private fun containsAwaitExpression(node: AstNode): Boolean = contains(node) { it is AwaitExpression }

    private fun contains(node: AstNode, test: (AstNode) -> Boolean): Boolean {
        var found = false
        node.visit { n ->
            if (test(n)) found = true
            !found && n !is FunctionNode
        }
        return found
    }

    private fun arrowFunctionParams(
        fnNode: FunctionNode,
        params: AstNode?,
        destructuring: MutableMap<String, Node>,
        destructuringDefault: MutableMap<String, AstNode>,
        paramNames: MutableSet<String>,
    ) {
        if (params is Spread) {
            // The rest parameter, which the parenthesized list only lets come last.
            val rest = params.expression!!
            if (rest is Assignment) reportError("msg.rest.default")
            if (rest !is Name && rest !is ArrayLiteral && rest !is ObjectLiteral) {
                reportError("msg.no.parm", params.position, params.length)
                return
            }
            fnNode.hasRestParameter = true
            arrowFunctionParams(fnNode, rest, destructuring, destructuringDefault, paramNames)
            return
        }
        if (params is ArrayLiteral || params is ObjectLiteral) {
            markDestructuring(params)
            checkStrictTarget(params)
            arrowPatternNames(params, paramNames)
            fnNode.addParam(params)
            val pname = currentScriptOrFn!!.getNextTempName()
            defineSymbol(Token.LP, pname, false)
            destructuring[pname] = params
        } else if (params is InfixExpression && params.type == Token.COMMA) {
            arrowFunctionParams(
                fnNode,
                params.left,
                destructuring,
                destructuringDefault,
                paramNames,
            )
            arrowFunctionParams(
                fnNode,
                params.right,
                destructuring,
                destructuringDefault,
                paramNames,
            )
        } else if (params is Name) {
            fnNode.addParam(params)
            val paramName = params.identifier!!
            defineSymbol(Token.LP, paramName)

            if (this.inUseStrictDirective) {
                if ("eval" == paramName || "arguments" == paramName) {
                    reportError("msg.bad.id.strict", paramName)
                }
                if (paramNames.contains(paramName)) addError("msg.dup.param.strict", paramName)
                paramNames.add(paramName)
            } else if (!paramNames.add(paramName)) {
                // An arrow function's parameters are unique in sloppy code too (ECMAScript 2015,
                // 14.2.1). Upstream checked them in strict code only.
                addError("msg.dup.param.strict", paramName)
            }
        } else if (params is Assignment && params.type == Token.ASSIGN) {
            if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
                val rhs = params.right!!
                val lhs = params.left!!

                // Copy the default values for use in the IR.
                fnNode.hasParameterExpressions = true
                if (lhs is Name) {
                    val paramName = lhs.identifier!!
                    fnNode.putDefaultParams(paramName, rhs)
                    arrowFunctionParams(
                        fnNode,
                        lhs,
                        destructuring,
                        destructuringDefault,
                        paramNames,
                    )
                } else if (lhs is ArrayLiteral || lhs is ObjectLiteral) {
                    markDestructuring(lhs)
                    arrowPatternNames(lhs, paramNames)
                    fnNode.noteDefaultedPattern()
                    fnNode.addParam(lhs)
                    val pname = currentScriptOrFn!!.getNextTempName()
                    defineSymbol(Token.LP, pname, false)
                    destructuring[pname] = lhs
                    destructuringDefault[pname] = rhs
                } else {
                    reportError("msg.no.parm", params.position, params.length)
                    fnNode.addParam(makeErrorNode())
                }
            } else {
                reportError("msg.default.args")
            }
        } else {
            reportError("msg.no.parm", params!!.position, params.length)
            fnNode.addParam(makeErrorNode())
        }
    }

    /**
     * Does not match the closing RC: the caller matches it so it can produce a suitable error
     * message. That means the caller also sets the node length to include the closing RC. The
     * node start is an absolute buffer position, which the caller fixes up to be relative to the
     * parent. Every child gets a relative start position and a correct length.
     */
    private fun statements(parent: AstNode?): AstNode {
        if (currentToken != Token.LC && !compilerEnv.ideMode) {
            // The assertion can be invalid in bad code.
            codeBug()
        }
        val pos = ts.tokenBeg
        val block = parent ?: Block(pos)
        block.setLineColumnNumber(lineNumber(), columnNumber())

        var tt = peekToken()
        while (tt > Token.EOF && tt != Token.RC) {
            block.addChild(statementListItem())
            tt = peekToken()
        }
        block.length = ts.tokenBeg - pos
        return block
    }

    private fun statements(): AstNode = statements(null)

    private class ConditionData {
        var condition: AstNode? = null
        var lp = -1
        var rp = -1
    }

    // Parse and return a parenthesized expression.
    private fun condition(): ConditionData {
        val data = ConditionData()

        if (mustMatchToken(Token.LP, "msg.no.paren.cond", true)) data.lp = ts.tokenBeg

        data.condition = expr(false)

        if (mustMatchToken(Token.RP, "msg.no.paren.after.cond", true)) data.rp = ts.tokenBeg

        // Strict warning on code like "if (a = 7) ...", suppressed when the condition is
        // parenthesized as in "if ((a = 7)) ...".
        val condition = data.condition!!
        if (condition is Assignment) {
            addStrictWarning("msg.equal.as.assign", "", condition.position, condition.length)
        }
        return data
    }

    /**
     * A statement where a declaration may stand too (ECMAScript 2015, 13, StatementListItem):
     * in a block, a function or script body, a case clause or a static block, but not as the
     * body of an if, a loop, a label or a with.
     */
    private fun statementListItem(): AstNode {
        listItemPending = true
        return statement()
    }

    /** Set by [statementListItem] for the [statement] it calls, which takes it and clears it. */
    private var listItemPending = false

    /** Whether the statement being parsed is a StatementListItem. */
    private var inStatementListItem = false

    private fun statement(): AstNode = nested { statementAtDepth() }

    private fun statementAtDepth(): AstNode {
        val pos = ts.tokenBeg
        inStatementListItem = listItemPending
        listItemPending = false
        try {
            val pn = statementHelper()
            if (pn != null) return finishStatement(pn)
        } catch (e: ParserException) {
            // An ErrorNode was added to the ErrorReporter.
        }
        return skipStatement(pos)
    }

    /**
     * The checks of [statementAtDepth] on a statement it parsed. They and [skipStatement] are out
     * of line so that the frame every level of nested statements leaves on the stack stays small:
     * a debug native build gives every local of a function its own stack slot, and the main
     * thread of Windows has 1 MB (#139).
     */
    private fun finishStatement(pn: AstNode): AstNode {
        if (compilerEnv.strictMode && !pn.hasSideEffects()) {
            var beg = pn.position
            beg = maxOf(beg, lineBeginningFor(beg))
            addStrictWarning(
                if (pn is EmptyStatement) {
                    "msg.extra.trailing.semi"
                } else {
                    "msg.no.side.effects"
                },
                "",
                beg,
                nodeEnd(pn) - beg,
            )
        }
        val ntt = peekToken()
        if (ntt == Token.COMMENT && pn.lineno == lastScannedComment().lineno) {
            pn.inlineComment = lastScannedComment()
            consumeToken()
        }
        return pn
    }

    /** After a statement [statementAtDepth] could not parse, which started at [pos]. */
    private fun skipStatement(pos: Int): AstNode {
        // Error: skip ahead to a probable statement boundary.
        guessingStatementEnd@ while (true) {
            val tt = peekTokenOrEOL()
            consumeToken()
            when (tt) {
                Token.ERROR, Token.EOF, Token.EOL, Token.SEMI -> break@guessingStatementEnd
            }
        }
        // Error nodes are not made part of the tree; they are reported to the ErrorReporter.
        return EmptyStatement(pos, ts.tokenBeg - pos)
    }

    private fun statementHelper(): AstNode? {
        // If the statement is set, it has been told its label by now.
        if (currentLabel != null && currentLabel!!.statement != null) currentLabel = null

        // The statements that hold statements are here; the rest are out of line, so that the
        // frame every level of nested statements leaves on the stack stays small, as
        // [finishStatement] is.
        val tt = peekToken()
        // A `continue` finds the loop the label stands on, not one inside its statement.
        if (tt != Token.FOR && tt != Token.WHILE && tt != Token.DO && tt != Token.COMMENT) currentLabel = null
        when (tt) {
            Token.IF -> return ifStatement()

            Token.SWITCH -> return switchStatement()

            Token.WHILE -> return whileLoop()

            Token.DO -> return doLoop()

            Token.FOR -> return forLoop()

            Token.TRY -> return tryStatement()

            Token.WITH -> {
                if (this.inUseStrictDirective) {
                    reportError("msg.no.with.strict")
                }
                return withStatement()
            }

            Token.LC -> return block()

            else -> return simpleStatement(tt)
        }
    }

    /** A statement of [statementHelper] that starts with [tt] and is not a compound statement. */
    private fun simpleStatement(tt: Int): AstNode {
        var pn: AstNode? = null
        var pos = ts.tokenBeg
        val lineno: Int
        val column: Int

        when (tt) {
            Token.THROW -> pn = throwStatement()

            Token.BREAK -> pn = breakStatement()

            Token.CONTINUE -> pn = continueStatement()

            Token.CONST, Token.VAR -> {
                if (tt == Token.CONST && !inStatementListItem && compilerEnv.languageVersion >= Context.VERSION_ES6) {
                    reportError("msg.const.decl.not.in.block")
                }
                consumeToken()
                lineno = lineNumber()
                column = columnNumber()
                pn = variables(currentToken, ts.tokenBeg, true)
                pn.setLineColumnNumber(lineno, column)
            }

            Token.LET -> {
                pn = letStatement()
                // A let declaration ends the way any statement does, so `let x 0` is an error
                // (ECMAScript 2015, 11.9). Upstream skipped the check unless a semicolon followed.
                if (pn !is VariableDeclaration) return pn
            }

            // Since ECMAScript 2015 a yield is an expression like any other, so a statement can
            // go on past it, as in `yield 1, yield 2;`.
            Token.RETURN, Token.YIELD -> if (tt == Token.YIELD && compilerEnv.languageVersion >= Context.VERSION_ES6) {
                lineno = ts.lineno
                column = ts.tokenColumn
                pn = ExpressionStatement(expr(false), !insideFunctionBody())
                pn.setLineColumnNumber(lineno, column)
            } else {
                pn = returnOrYield(tt, false)
            }

            Token.DEBUGGER -> {
                consumeToken()
                pn = KeywordLiteral(ts.tokenBeg, ts.tokenEnd - ts.tokenBeg, tt)
                pn.setLineColumnNumber(lineNumber(), columnNumber())
            }

            Token.ERROR -> {
                consumeToken()
                return makeErrorNode()
            }

            Token.SEMI -> {
                consumeToken()
                pos = ts.tokenBeg
                val empty = EmptyStatement(pos, ts.tokenEnd - pos)
                empty.setLineColumnNumber(lineNumber(), columnNumber())
                return empty
            }

            Token.FUNCTION -> {
                consumeToken()
                return function(FunctionNode.FUNCTION_EXPRESSION_STATEMENT)
            }

            Token.CLASS -> {
                consumeToken()
                if (!inStatementListItem) reportError("msg.class.not.in.block")
                return classDeclaration()
            }

            Token.DEFAULT -> pn = defaultXmlNamespace()

            Token.NAME -> {
                if (letDeclarationFollows()) {
                    pn = letStatement()
                } else {
                    if (asyncFunctionFollows()) {
                        // A declaration, which no single-statement context takes, Annex B's `if`
                        // clause and label included (ECMAScript 2017, 13.1).
                        if (!inStatementListItem) reportError("msg.async.decl.not.in.block")
                        return asyncFunction(FunctionNode.FUNCTION_EXPRESSION_STATEMENT)
                    }
                    pn = nameOrLabel()
                    if (pn !is ExpressionStatement) return pn // LabeledStatement
                }
            }

            Token.COMMENT -> {
                // Do not consume the token here.
                return lastScannedComment()
            }

            else -> {
                // Intentionally not calling lineNumber/columnNumber here: no token has been
                // consumed yet, so the position would be wrong.
                lineno = ts.lineno
                column = ts.tokenColumn
                pn = ExpressionStatement(expr(false), !insideFunctionBody())
                pn.setLineColumnNumber(lineno, column)
            }
        }

        autoInsertSemicolon(pn)
        return pn
    }

    private fun autoInsertSemicolon(pn: AstNode) {
        val ttFlagged = peekFlaggedToken()
        val pos = pn.position
        when (ttFlagged and CLEAR_TI_MASK) {
            Token.SEMI -> {
                // Consume ';' as part of the expression.
                consumeToken()
                // Extend the node bounds to include the semicolon.
                pn.length = ts.tokenEnd - pos
            }
            Token.ERROR, Token.EOF, Token.RC -> {
                // Auto-insert the semicolon. Token.EOF can produce a negative length and a
                // negative nodeEnd, so keep the end at least pos + 1.
                warnMissingSemi(pos, maxOf(pos + 1, nodeEnd(pn)))
            }
            else -> {
                if ((ttFlagged and TI_AFTER_EOL) == 0) {
                    // Report an error when there is no EOL, otherwise auto-insert.
                    reportError("msg.no.semi.stmt")
                } else {
                    warnMissingSemi(pos, nodeEnd(pn))
                }
            }
        }
    }

    private fun ifStatement(): IfStatement {
        if (currentToken != Token.IF) codeBug()
        consumeToken()
        val pos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        var elsePos = -1
        val pn = IfStatement(pos)
        val data = condition()
        ifClauseFunction = peekToken() == Token.FUNCTION
        val ifTrue = getNextStatementAfterInlineComments(pn, ifClause = true)
        ifClauseFunction = false
        checkControlBody(ifTrue, isIfBody = true)
        var ifFalse: AstNode? = null
        if (matchToken(Token.ELSE, true)) {
            if (peekToken() == Token.COMMENT) {
                pn.elseKeyWordInlineComment = lastScannedComment()
                consumeToken()
            }
            elsePos = ts.tokenBeg - pos
            ifClauseFunction = peekToken() == Token.FUNCTION
            ifFalse = getNextStatementAfterInlineComments(null, ifClause = true)
            ifClauseFunction = false
            checkControlBody(ifFalse, isIfBody = true)
        }
        val end = getNodeEnd(ifFalse ?: ifTrue)
        pn.length = end - pos
        pn.condition = data.condition
        pn.setParens(data.lp - pos, data.rp - pos)
        pn.thenPart = ifTrue
        pn.elsePart = ifFalse
        pn.elsePosition = elsePos
        pn.setLineColumnNumber(lineno, column)
        return pn
    }

    private fun switchStatement(): SwitchStatement {
        if (currentToken != Token.SWITCH) codeBug()
        consumeToken()
        val pos = ts.tokenBeg

        val pn = SwitchStatement(pos)
        pn.setLineColumnNumber(lineNumber(), columnNumber())
        pushScope(pn)
        try {
            if (mustMatchToken(Token.LP, "msg.no.paren.switch", true)) pn.lp = ts.tokenBeg - pos

            val discriminant = expr(false)
            pn.expression = discriminant
            enterSwitch(pn)

            try {
                if (mustMatchToken(Token.RP, "msg.no.paren.after.switch", true)) {
                    pn.rp = ts.tokenBeg - pos
                }

                mustMatchToken(Token.LC, "msg.no.brace.switch", true)

                var hasDefault = false
                switchLoop@ while (true) {
                    var tt = nextToken()
                    val casePos = ts.tokenBeg
                    val caseLineno = lineNumber()
                    val caseColumn = columnNumber()
                    var caseExpression: AstNode? = null
                    when (tt) {
                        Token.RC -> {
                            pn.length = ts.tokenEnd - pos
                            break@switchLoop
                        }

                        Token.CASE -> {
                            caseExpression = expr(false)
                            mustMatchToken(Token.COLON, "msg.no.colon.case", true)
                        }

                        Token.DEFAULT -> {
                            if (hasDefault) {
                                reportError("msg.double.switch.default")
                            }
                            hasDefault = true
                            mustMatchToken(Token.COLON, "msg.no.colon.case", true)
                        }

                        Token.COMMENT -> {
                            pn.addChild(lastScannedComment())
                            continue@switchLoop
                        }

                        else -> {
                            reportError("msg.bad.switch")
                            break@switchLoop
                        }
                    }

                    val caseNode = SwitchCase(casePos)
                    caseNode.expression = caseExpression
                    caseNode.length = ts.tokenEnd - pos // include the colon
                    caseNode.setLineColumnNumber(caseLineno, caseColumn)

                    tt = peekToken()
                    while (tt != Token.RC &&
                        tt != Token.CASE &&
                        tt != Token.DEFAULT &&
                        tt != Token.EOF
                    ) {
                        if (tt == Token.COMMENT) {
                            val inlineComment = lastScannedComment()
                            if (caseNode.inlineComment == null &&
                                inlineComment.lineno == caseNode.lineno
                            ) {
                                caseNode.inlineComment = inlineComment
                            } else {
                                caseNode.addStatement(inlineComment)
                            }
                            consumeToken()
                            tt = peekToken()
                            continue
                        }
                        caseNode.addStatement(statementListItem()) // updates the length
                        tt = peekToken()
                    }
                    pn.addCase(caseNode)
                }
            } finally {
                exitSwitch()
            }
            return pn
        } finally {
            popScope()
        }
    }

    private fun whileLoop(): WhileLoop {
        if (currentToken != Token.WHILE) codeBug()
        consumeToken()
        val pos = ts.tokenBeg
        val pn = WhileLoop(pos)
        pn.setLineColumnNumber(lineNumber(), columnNumber())
        enterLoop(pn)
        try {
            val data = condition()
            pn.condition = data.condition
            pn.setParens(data.lp - pos, data.rp - pos)
            val body = getNextStatementAfterInlineComments(pn)
            checkControlBody(body, isIfBody = false)
            pn.length = getNodeEnd(body) - pos
            restoreRelativeLoopPosition(pn)
            pn.body = body
        } finally {
            exitLoop()
        }
        return pn
    }

    private fun doLoop(): DoLoop {
        if (currentToken != Token.DO) codeBug()
        consumeToken()
        val pos = ts.tokenBeg
        var end: Int
        val pn = DoLoop(pos)
        pn.setLineColumnNumber(lineNumber(), columnNumber())
        enterLoop(pn)
        try {
            val body = getNextStatementAfterInlineComments(pn)
            checkControlBody(body, isIfBody = false)
            mustMatchToken(Token.WHILE, "msg.no.while.do", true)
            pn.whilePosition = ts.tokenBeg - pos
            val data = condition()
            pn.condition = data.condition
            pn.setParens(data.lp - pos, data.rp - pos)
            end = getNodeEnd(body)
            restoreRelativeLoopPosition(pn)
            pn.body = body
        } finally {
            exitLoop()
        }
        // Always auto-insert the semicolon, following SpiderMonkey: ECMAScript requires it but
        // the rest of the world ignores it. See bug 238945.
        if (matchToken(Token.SEMI, true)) {
            end = ts.tokenEnd
        }
        pn.length = end - pos
        return pn
    }

    private fun peekUntilNonComment(tt: Int): Int {
        var t = tt
        while (t == Token.COMMENT) {
            consumeToken()
            t = peekToken()
        }
        return t
    }

    private fun getNextStatementAfterInlineComments(pn: AstNode?, ifClause: Boolean = false): AstNode {
        fun clause(): AstNode {
            if (!ifClause || peekToken() != Token.FUNCTION || compilerEnv.languageVersion < Context.VERSION_ES6) return statement()
            val block = Scope(ts.tokenBeg)
            pushScope(block)
            try {
                val function = statement()
                checkControlBody(function, isIfBody = true)
                block.position = function.position
                block.length = function.length
                block.setLineColumnNumber(function.lineno, function.column)
                block.addChildToBack(function)
                function.parent = block
                return block
            } finally {
                popScope()
            }
        }
        var body = clause()
        if (Token.COMMENT == body.type) {
            val commentNode = body
            body = clause()
            if (pn != null) {
                pn.inlineComment = commentNode
            } else {
                body.inlineComment = commentNode
            }
        }
        return body
    }

    /**
     * The body of a loop, a `with` or an `if` is a statement, and a function declaration is not
     * one, labelled or not (ECMAScript 2015, 13.6.1 and 13.7.1.1). Annex B.3.4 lets the body of
     * an `if` in sloppy code be a plain function declaration, which is what browsers keep.
     * Upstream accepts all of these; older language versions still do.
     */
    private fun checkControlBody(body: AstNode, isIfBody: Boolean) {
        if (compilerEnv.languageVersion < Context.VERSION_ES6) return
        val function = when {
            body is FunctionNode -> {
                if (isIfBody && !inUseStrictDirective && !body.isGenerator) return
                body
            }
            body is LabeledStatement && body.statement is FunctionNode -> body
            else -> return
        }
        addError("msg.func.decl.not.in.block", function.position, function.length)
    }

    private fun forLoop(): Loop {
        if (currentToken != Token.FOR) codeBug()
        consumeToken()
        val forPos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        var isForEach = false
        var isForIn = false
        var isForOf = false
        var isForAwait = false
        var eachPos = -1
        var inPos = -1
        var lp = -1
        var rp = -1
        val init: AstNode? // init is also foo in 'foo in object'
        var cond: AstNode? = null // cond is also object in 'foo in object'
        var incr: AstNode? = null
        val pn: Loop

        val tempScope = Scope()
        pushScope(tempScope) // decide below which AST class to use
        try {
            // See whether this is a "for each ()" rather than just a "for ()".
            if (matchToken(Token.NAME, true)) {
                if ("await" == ts.string && !ts.identifierEscaped && awaitContext == AWAIT_OPERATOR) {
                    // `for await` belongs to async functions and async generators (ECMAScript 2018, 14.7.5).
                    isForAwait = true
                    noteModuleAwait()
                } else if ("each" == ts.string && compilerEnv.languageVersion < Context.VERSION_ES6) {
                    isForEach = true
                    eachPos = ts.tokenBeg - forPos
                } else {
                    reportError("msg.no.paren.for")
                }
            }

            if (mustMatchToken(Token.LP, "msg.no.paren.for", true)) lp = ts.tokenBeg - forPos
            val tt = peekToken()
            val startsWithLet = tt == Token.NAME && ts.string == "let" && !ts.identifierEscaped &&
                compilerEnv.languageVersion >= Context.VERSION_ES6
            forAwaitHead = isForAwait && tt == Token.NAME && ts.string == "async"
            init = forLoopInit(tt)
            forAwaitHead = false
            if (matchToken(Token.IN, true)) {
                coverInitializer = -1
                isForIn = true
                inPos = ts.tokenBeg - forPos
                markDestructuring(init)
                cond = expr(false) // object being iterated
            } else if (compilerEnv.languageVersion >= Context.VERSION_ES6 &&
                peekToken() == Token.NAME &&
                "of" == ts.string && !ts.identifierEscaped
            ) {
                consumeToken()
                coverInitializer = -1
                if (startsWithLet && init !is VariableDeclaration) reportError("msg.bad.for.in.lhs")
                isForOf = true
                inPos = ts.tokenBeg - forPos
                markDestructuring(init)
                cond = assignExpr() // object being iterated, with no comma (ECMA-262, 14.7.5)
            } else { // ordinary for loop
                if (coverInitializer >= 0) {
                    coverInitializer = -1
                    reportError("msg.syntax")
                }
                // Ordinary for declarations require destructuring and const initializers;
                // for-in and for-of declarations take their values from iteration instead.
                if (init is VariableDeclaration) {
                    for (vi in init.variables) {
                        if (vi.initializer == null) {
                            if (vi.isDestructuring) reportError("msg.destruct.assign.no.init")
                            else if (init.isConst) reportError("msg.const.no.init")
                        }
                    }
                }

                mustMatchToken(Token.SEMI, "msg.no.semi.for", true)
                if (peekToken() == Token.SEMI) {
                    // No loop condition.
                    cond = EmptyExpression(ts.tokenBeg, 1)
                    // The token is not consumed, so use the CURRENT lexer position.
                    cond.setLineColumnNumber(ts.lineno, ts.tokenColumn)
                } else {
                    cond = expr(false)
                }

                mustMatchToken(Token.SEMI, "msg.no.semi.for.cond", true)
                val tmpPos = ts.tokenEnd
                if (peekToken() == Token.RP) {
                    incr = EmptyExpression(tmpPos, 1)
                    // The token is not consumed, so use the CURRENT lexer position.
                    incr.setLineColumnNumber(ts.lineno, ts.tokenColumn)
                } else {
                    incr = expr(false)
                }
            }

            if (isForAwait && !isForOf) reportError("msg.for.await.of")
            if (mustMatchToken(Token.RP, "msg.no.paren.for.ctrl", true)) rp = ts.tokenBeg - forPos

            if (isForIn || isForOf) {
                if (init is ImportExpression) reportError("msg.bad.for.in.lhs")
                if (init is ParenthesizedExpression && removeParens(init) is DestructuringForm) reportError("msg.bad.for.in.lhs")
                val fis = ForInLoop(forPos)
                if (inUseStrictDirective) {
                    val names = ArrayList<String>()
                    if (init is VariableDeclaration) {
                        for (variable in init.variables) boundNames(variable.target, names)
                    } else {
                        boundNames(init, names)
                    }
                    for (name in names) {
                        if (name == "eval" || name == "arguments") reportError("msg.bad.id.strict", name)
                    }
                }
                if (init is VariableDeclaration) {
                    // Check that only one variable was given.
                    if (init.variables.size > 1) {
                        reportError("msg.mult.index")
                    }
                    // A head takes each value as it comes, so it has no initializer. Annex B keeps
                    // one for a plain `var` name of a sloppy for-in only.
                    if (init.variables.any { it.initializer != null }) {
                        val annexB = isForIn && init.type == Token.VAR && !inUseStrictDirective &&
                            init.variables.none { it.isDestructuring }
                        if (init.type == Token.CONST || (!annexB && compilerEnv.languageVersion >= Context.VERSION_ES6)) {
                            reportError("msg.bad.for.in.lhs")
                        }
                    }
                }
                if (isForOf && isForEach) {
                    reportError("msg.invalid.for.each")
                }
                fis.iterator = init
                fis.iteratedObject = cond
                fis.inPosition = inPos
                fis.isForEach = isForEach
                fis.eachPosition = eachPos
                fis.isForOf = isForOf
                fis.isForAwait = isForAwait
                pn = fis
            } else {
                val fl = ForLoop(forPos)
                fl.initializer = init
                fl.condition = cond
                fl.increment = incr
                pn = fl
            }

            // Replace the temp scope with the new loop object.
            currentScope!!.replaceWith(pn)
            popScope()

            // The body has to be parsed after the loop node exists, so that the node is in
            // loopSet and break/continue can find the enclosing loop.
            enterLoop(pn)
            try {
                val body = getNextStatementAfterInlineComments(pn)
                checkControlBody(body, isIfBody = false)
                pn.length = getNodeEnd(body) - forPos
                restoreRelativeLoopPosition(pn)
                pn.body = body
            } finally {
                exitLoop()
            }
        } finally {
            if (currentScope === tempScope) {
                popScope()
            }
        }
        pn.setParens(lp, rp)
        pn.setLineColumnNumber(lineno, column)
        return pn
    }

    /** True while the token after `for await (` is `async`. */
    private var forAwaitHead = false

    private fun forLoopInit(tt: Int): AstNode {
        try {
            inForInit = true // checked by variables() and relExpr()
            val init: AstNode
            if (tt == Token.SEMI) {
                init = EmptyExpression(ts.tokenBeg, 1)
                // The token is not consumed, so use the CURRENT lexer position.
                init.setLineColumnNumber(ts.lineno, ts.tokenColumn)
            } else if (tt == Token.VAR || tt == Token.LET || (tt == Token.NAME && letDeclarationFollows(true))) {
                val declType = if (tt == Token.NAME) Token.LET else tt
                consumeToken()
                init = variables(declType, ts.tokenBeg, false)
            } else if (tt == Token.CONST && compilerEnv.languageVersion >= Context.VERSION_ES6) {
                consumeToken()
                val saved = blockScopedConst
                blockScopedConst = true
                try {
                    init = variables(tt, ts.tokenBeg, false)
                } finally {
                    blockScopedConst = saved
                }
            } else {
                patternPossible = true
                init = exprTail(assignExpr(), allowTrailingComma = false, allowRest = false)
            }
            return init
        } finally {
            inForInit = false
        }
    }

    private fun tryStatement(): TryStatement {
        if (currentToken != Token.TRY) codeBug()
        consumeToken()

        // Pull out the JSDoc info and reset it before recursing.
        val jsdocNode = getAndResetJsDoc()

        val tryPos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        var finallyPos = -1

        val pn = TryStatement(tryPos)
        // Comments are handled here because there cannot be a try without an LC.
        var lctt = peekToken()
        while (lctt == Token.COMMENT) {
            pn.inlineComment = lastScannedComment()
            consumeToken()
            lctt = peekToken()
        }
        if (lctt != Token.LC) {
            reportError("msg.no.brace.try")
        }
        val tryBlock = getNextStatementAfterInlineComments(pn)
        var tryEnd = getNodeEnd(tryBlock)

        var clauses: MutableList<CatchClause>? = null

        var sawDefaultCatch = false
        var peek = peekToken()
        while (peek == Token.COMMENT) {
            pn.inlineComment = lastScannedComment()
            consumeToken()
            peek = peekToken()
        }

        if (peek == Token.CATCH) {
            while (matchToken(Token.CATCH, true)) {
                if (sawDefaultCatch) {
                    reportError("msg.catch.unreachable")
                }
                val catchPos = ts.tokenBeg
                var lp = -1
                var rp = -1
                var guardPos = -1
                val catchLine = lineNumber()
                val catchColumn = columnNumber()
                var varName: AstNode? = null
                var catchCond: AstNode? = null

                when (peekToken()) {
                    Token.LP -> {
                        matchToken(Token.LP, true)
                        lp = ts.tokenBeg

                        val tt = peekToken()
                        if (tt == Token.LB || tt == Token.LC) {
                            // Destructuring pattern.
                            if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
                                varName = destructuringPrimaryExpr()
                                markDestructuring(varName)
                                checkStrictTarget(varName)
                            } else {
                                reportError("msg.catch.destructuring.requires.es6")
                            }
                        } else {
                            // Simple identifier.
                            mustMatchToken(Token.NAME, "msg.bad.catchcond", true)

                            varName = rejectEscapedReservedWord(createNameNode())
                            getAndResetJsDoc()?.let { varName.jsDocNode = it }
                            val varNameString = varName.identifier
                            if ("undefined" == varNameString) undefinedMayBeShadowed = true
                            if (inUseStrictDirective) {
                                if ("eval" == varNameString || "arguments" == varNameString) {
                                    reportError("msg.bad.id.strict", varNameString)
                                }
                            }
                        }

                        // Non-standard extension: "catch (e if cond)", in the old language versions.
                        if (varName is Name && compilerEnv.languageVersion < Context.VERSION_ES6 && matchToken(Token.IF, true)) {
                            guardPos = ts.tokenBeg
                            catchCond = expr(false)
                        } else {
                            sawDefaultCatch = true
                        }

                        if (mustMatchToken(Token.RP, "msg.bad.catchcond", true)) {
                            rp = ts.tokenBeg
                        }
                        mustMatchToken(Token.LC, "msg.no.brace.catchblock", true)
                    }

                    Token.LC -> {
                        if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
                            matchToken(Token.LC, true)
                        } else {
                            reportError("msg.no.paren.catch")
                        }
                    }

                    else -> reportError("msg.no.paren.catch")
                }

                val catchScope = Scope(catchPos)
                val catchNode = CatchClause(catchPos)
                catchNode.setLineColumnNumber(catchLine, catchColumn)
                pushScope(catchScope)
                val parameterNames = ArrayList<String>()
                boundNames(varName, parameterNames)
                try {
                    statements(catchScope)
                } finally {
                    popScope()
                }
                parameterNames.firstOrNull { catchScope.patternNames?.contains(it) == true }?.let { addError("msg.let.redecl", it) }
                // The catch parameter conflicts with a let, const, class or function the block
                // declares directly (ECMAScript 2015, 13.15.1), though not with a var (B.3.5). The
                // names of a pattern conflict with a var too.
                if (varName is Name) {
                    val paramName = varName.identifier!!
                    val clash = when (catchScope.getSymbol(paramName)?.declType) {
                        Token.LET -> "msg.let.redecl"
                        Token.CONST -> "msg.const.redecl"
                        else -> if (catchScope.functionNamesWithin?.contains(paramName) == true) "msg.fn.redecl" else null
                    }
                    if (clash != null) addError(clash, paramName)
                } else if (varName != null) {
                    // A function deeper in the block is no var of the function around it either.
                    notePatternNames(catchScope, varName)
                    parameterNames.firstOrNull { catchScope.getSymbol(it) != null || clashesWithBlock(catchScope, it) }?.let { addError("msg.let.redecl", it) }
                }

                tryEnd = getNodeEnd(catchScope)
                catchNode.varName = varName
                catchNode.catchCondition = catchCond
                catchNode.body = catchScope
                if (guardPos != -1) {
                    catchNode.ifPosition = guardPos - catchPos
                }
                catchNode.setParens(lp, rp)

                if (mustMatchToken(Token.RC, "msg.no.brace.after.body", true)) tryEnd = ts.tokenEnd
                catchNode.length = tryEnd - catchPos
                val list = clauses ?: mutableListOf<CatchClause>().also { clauses = it }
                list.add(catchNode)
            }
        } else if (peek != Token.FINALLY) {
            mustMatchToken(Token.FINALLY, "msg.try.no.catchfinally", true)
        }

        var finallyBlock: AstNode? = null
        if (matchToken(Token.FINALLY, true)) {
            finallyPos = ts.tokenBeg
            var next = peekToken()
            while (next == Token.COMMENT) {
                consumeToken()
                next = peekToken()
            }
            if (next != Token.LC) reportError("msg.no.brace.block")
            finallyBlock = statement()
            tryEnd = getNodeEnd(finallyBlock)
        }

        pn.length = tryEnd - tryPos
        pn.tryBlock = tryBlock
        pn.setCatchClauses(clauses)
        pn.finallyBlock = finallyBlock
        if (finallyPos != -1) {
            pn.finallyPosition = finallyPos - tryPos
        }
        pn.setLineColumnNumber(lineno, column)

        if (jsdocNode != null) {
            pn.jsDocNode = jsdocNode
        }

        return pn
    }

    private fun throwStatement(): ThrowStatement {
        if (currentToken != Token.THROW) codeBug()
        consumeToken()
        val pos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        if (peekTokenOrEOL() == Token.EOL) {
            // ECMAScript does not allow a newline before the throw expression, see bug 256617.
            reportError("msg.bad.throw.eol")
        }
        val expr = expr(false)
        val pn = ThrowStatement(pos, expr)
        pn.setLineColumnNumber(lineno, column)
        return pn
    }

    /**
     * Matches a NAME, consumes it and returns the statement carrying that label. Reports an error
     * when the name does not match an existing label. Returns null when the peeked token was not
     * a name. Side effect: sets the scanner token info for the label identifier.
     */
    private fun matchJumpLabelName(): LabeledStatement? {
        var label: LabeledStatement? = null

        if (peekTokenOrEOL() == Token.NAME) {
            consumeToken()
            label = labelSet?.get(ts.string)
            if (label == null) {
                reportError("msg.undef.label")
            }
        }

        return label
    }

    private fun breakStatement(): BreakStatement {
        if (currentToken != Token.BREAK) codeBug()
        consumeToken()
        val lineno = lineNumber()
        val pos = ts.tokenBeg
        var end = ts.tokenEnd
        val column = columnNumber()
        var breakLabel: Name? = null
        if (peekTokenOrEOL() == Token.NAME) {
            breakLabel = rejectEscapedReservedWord(createNameNode())
            end = getNodeEnd(breakLabel)
        }

        // matchJumpLabelName only matches when there is one.
        val labels = matchJumpLabelName()
        // Always use the first label as the target.
        var breakTarget: Jump? = labels?.firstLabel

        if (breakTarget == null && breakLabel == null) {
            val set = loopAndSwitchSet
            if (set == null || set.size == 0) {
                reportError("msg.bad.break", pos, end - pos)
            } else {
                breakTarget = set[set.size - 1]
            }
        }

        breakLabel?.setLineColumnNumber(lineNumber(), columnNumber())

        val pn = BreakStatement(pos, end - pos)
        pn.breakLabel = breakLabel
        // Can be null for a bad break in error-recovery mode.
        if (breakTarget != null) pn.setBreakTarget(breakTarget)
        pn.setLineColumnNumber(lineno, column)
        return pn
    }

    private fun continueStatement(): ContinueStatement {
        if (currentToken != Token.CONTINUE) codeBug()
        consumeToken()
        val lineno = lineNumber()
        val pos = ts.tokenBeg
        var end = ts.tokenEnd
        val column = columnNumber()
        var label: Name? = null
        if (peekTokenOrEOL() == Token.NAME) {
            label = rejectEscapedReservedWord(createNameNode())
            end = getNodeEnd(label)
        }

        // matchJumpLabelName only matches when there is one.
        val labels = matchJumpLabelName()
        var target: Loop? = null
        if (labels == null && label == null) {
            val set = loopSet
            if (set == null || set.size == 0) {
                reportError("msg.continue.outside")
            } else {
                target = set[set.size - 1]
            }
        } else {
            if (labels == null || labels.statement !is Loop) {
                reportError("msg.continue.nonloop", pos, end - pos)
            }
            target = labels?.statement as Loop?
        }

        label?.setLineColumnNumber(lineNumber(), columnNumber())

        val pn = ContinueStatement(pos, end - pos)
        // Can be null in error-recovery mode.
        if (target != null) pn.targetLoop = target
        pn.label = label
        pn.setLineColumnNumber(lineno, column)
        return pn
    }

    private fun withStatement(): WithStatement {
        if (currentToken != Token.WITH) codeBug()
        consumeToken()

        val withComment = getAndResetJsDoc()

        val lineno = lineNumber()
        val column = columnNumber()
        val pos = ts.tokenBeg
        var lp = -1
        var rp = -1
        if (mustMatchToken(Token.LP, "msg.no.paren.with", true)) lp = ts.tokenBeg

        val obj = expr(false)

        if (mustMatchToken(Token.RP, "msg.no.paren.after.with", true)) rp = ts.tokenBeg

        val pn = WithStatement(pos)

        undefinedMayBeShadowed = true
        val body = getNextStatementAfterInlineComments(pn)
        checkControlBody(body, isIfBody = false)

        pn.length = getNodeEnd(body) - pos
        pn.jsDocNode = withComment
        pn.expression = obj
        pn.statement = body
        pn.setParens(lp, rp)
        pn.setLineColumnNumber(lineno, column)

        return pn
    }

    private fun letStatement(): AstNode {
        if (currentToken != Token.LET && currentToken != Token.NAME) codeBug()
        if (compilerEnv.languageVersion >= Context.VERSION_ES6 && !inStatementListItem) {
            reportError("msg.let.decl.not.in.block")
        }
        consumeToken()
        val lineno = lineNumber()
        val pos = ts.tokenBeg
        val column = columnNumber()
        val pn: AstNode = if (compilerEnv.languageVersion < Context.VERSION_ES6 && peekToken() == Token.LP) {
            let(true, pos)
        } else {
            variables(Token.LET, pos, true) // else, e.g.: let x=6, y=7;
        }
        pn.setLineColumnNumber(lineno, column)
        return pn
    }

    private fun returnOrYield(tt: Int, exprContext: Boolean): AstNode {
        if (!insideFunctionBody()) {
            reportError(if (tt == Token.RETURN) "msg.bad.return" else "msg.bad.yield")
        }
        // A static block is a body of its own but no function a script calls, and a class
        // initializer is no generator (ECMAScript 2022, 15.7.1).
        if (tt == Token.RETURN && inStaticBlock) reportError("msg.bad.return")
        if (tt == Token.YIELD && inClassInitializer) reportError("msg.bad.yield")
        if (tt == Token.YIELD && compilerEnv.languageVersion >= Context.VERSION_ES6 &&
            (inFunctionParameters || (currentScriptOrFn as? FunctionNode)?.isES6Generator != true)
        ) {
            reportError("msg.bad.yield")
        }
        // An async function is no generator, so it cannot yield (ECMAScript 2017, 14.7).
        if (tt == Token.YIELD && insideFunctionBody() && (currentScriptOrFn as FunctionNode).isAsyncFunction) {
            reportError("msg.async.yield")
        }
        consumeToken()
        val lineno = lineNumber()
        val column = columnNumber()
        val pos = ts.tokenBeg
        var end = ts.tokenEnd

        var yieldStar = false
        // No line break may come between `yield` and its `*` (ECMAScript 2015, 14.4).
        if (tt == Token.YIELD &&
            compilerEnv.languageVersion >= Context.VERSION_ES6 &&
            peekTokenOrEOL() == Token.MUL
        ) {
            yieldStar = true
            consumeToken()
        }

        var e: AstNode? = null
        val es6Yield = tt == Token.YIELD && compilerEnv.languageVersion >= Context.VERSION_ES6
        if (yieldStar) {
            // `yield*` always has an operand, which may start on the next line.
            e = assignExpr()
            end = getNodeEnd(e)
        } else {
            // Ugly, but a semicolon must not be required here.
            when (val next = peekTokenOrEOL()) {
                Token.SEMI, Token.RC, Token.RB, Token.RP, Token.EOF, Token.EOL, Token.ERROR -> {}
                // Nor can a comma or colon start the operand of a yield, as in `yield, yield` or
                // `a ? yield : yield`.
                Token.COMMA, Token.COLON -> if (!es6Yield) {
                    e = expr(false)
                    end = getNodeEnd(e)
                }
                else -> {
                    // Take extra care to preserve language compatibility for a bare "yield".
                    if (!(next == Token.YIELD &&
                            compilerEnv.languageVersion < Context.VERSION_ES6)
                    ) {
                        // The operand of a yield is one AssignmentExpression (ECMAScript 2015,
                        // 14.4), so `yield 1, yield 2` yields twice; a return takes a whole
                        // Expression.
                        e = if (es6Yield) assignExpr() else expr(false)
                        end = getNodeEnd(e)
                    }
                }
            }
        }

        val before = endFlags
        var ret: AstNode

        if (tt == Token.RETURN) {
            endFlags = endFlags or (if (e == null) Node.END_RETURNS else Node.END_RETURNS_VALUE)
            ret = ReturnStatement(pos, end - pos, e)

            // See whether a strict-mode warning is needed.
            if (nowAllSet(before, endFlags, Node.END_RETURNS or Node.END_RETURNS_VALUE)) {
                addStrictWarning("msg.return.inconsistent", "", pos, end - pos)
            }
        } else {
            if (!insideFunctionBody()) reportError("msg.bad.yield")
            endFlags = endFlags or Node.END_YIELDS
            ret = Yield(pos, end - pos, e, yieldStar)
            setRequiresActivation()
            setIsGenerator()
            if (!exprContext) {
                ret.setLineColumnNumber(lineno, column)
                ret = ExpressionStatement(ret)
            }
        }

        // See whether yields and value returns are being mixed.
        if (insideFunctionBody() &&
            nowAllSet(before, endFlags, Node.END_YIELDS or Node.END_RETURNS_VALUE)
        ) {
            val fn = currentScriptOrFn as FunctionNode
            if (!fn.isES6Generator) {
                val name = fn.functionName
                if (name == null || name.length() == 0) {
                    addError("msg.anon.generator.returns", "")
                } else {
                    addError("msg.generator.returns", name.identifier)
                }
            }
        }

        ret.setLineColumnNumber(lineno, column)
        return ret
    }

    private fun block(): AstNode {
        if (currentToken != Token.LC) codeBug()
        consumeToken()
        val pos = ts.tokenBeg
        val block = Scope(pos)
        block.setLineColumnNumber(lineNumber(), columnNumber())
        pushScope(block)
        try {
            statements(block)
            mustMatchToken(Token.RC, "msg.no.brace.block", true)
            block.length = ts.tokenEnd - pos
            return block
        } finally {
            popScope()
        }
    }

    /**
     * KMP: E4X is out of scope, so this reports "XML not available" through [mustHaveXML] and
     * never parses a `default xml namespace` declaration.
     */
    private fun defaultXmlNamespace(): AstNode {
        if (currentToken != Token.DEFAULT) codeBug()
        consumeToken()
        mustHaveXML()
        setRequiresActivation()
        val lineno = lineNumber()
        val column = columnNumber()
        val pos = ts.tokenBeg

        if (!(matchToken(Token.NAME, true) && "xml" == ts.string)) {
            reportError("msg.bad.namespace")
        }
        if (!(matchToken(Token.NAME, true) && "namespace" == ts.string)) {
            reportError("msg.bad.namespace")
        }
        if (!matchToken(Token.ASSIGN, true)) {
            reportError("msg.bad.namespace")
        }

        val e = expr(false)
        val dxmln = UnaryExpression(pos, getNodeEnd(e) - pos)
        dxmln.operator = Token.DEFAULTNAMESPACE
        dxmln.operand = e
        dxmln.setLineColumnNumber(lineno, column)

        return ExpressionStatement(dxmln, true)
    }

    private fun recordLabel(label: Label, bundle: LabeledStatement) {
        // The current token should be the colon that primaryExpr left untouched.
        if (peekToken() != Token.COLON) codeBug()
        consumeToken()
        val name = label.name!!
        val set = labelSet
        if (set == null) {
            labelSet = HashMap()
        } else {
            val ls = set[name]
            if (ls != null) {
                if (compilerEnv.ideMode) {
                    val dup = ls.getLabelByName(name)!!
                    reportError("msg.dup.label", dup.absolutePosition, dup.length)
                }
                reportError("msg.dup.label", label.position, label.length)
            }
        }
        bundle.addLabel(label)
        labelSet!![name] = bundle
    }

    /**
     * Found a name in a statement context. When it is a label, the following labels and the next
     * non-label statement are gathered into a [LabeledStatement] bundle. Otherwise the expression
     * is parsed and wrapped in an [ExpressionStatement].
     */
    private fun nameOrLabel(): AstNode {
        if (currentToken != Token.NAME) throw codeBug()
        val pos = ts.tokenBeg

        // Set the label check and call down to primaryExpr.
        currentFlaggedToken = currentFlaggedToken or TI_CHECK_LABEL
        var expr = expr(false)

        if (expr.type != Token.LABEL) {
            val n = ExpressionStatement(expr, !insideFunctionBody())
            n.setLineColumnNumber(expr.lineno, expr.column)
            return n
        }

        val bundle = LabeledStatement(pos)
        recordLabel(expr as Label, bundle)
        bundle.setLineColumnNumber(expr.lineno, expr.column)
        // Look for more labels.
        var stmt: AstNode? = null
        while (peekToken() == Token.NAME) {
            // An async function declaration is no labelled statement; statementHelper says so.
            if (asyncFunctionFollows()) break
            if (compilerEnv.languageVersion >= Context.VERSION_ES6 && ts.string == "let" &&
                !ts.identifierEscaped && ts.lexicalBindingFollows(ts.tokenBeg + 3, false)) break
            currentFlaggedToken = currentFlaggedToken or TI_CHECK_LABEL
            expr = expr(false)
            if (expr.type != Token.LABEL) {
                stmt = ExpressionStatement(expr, !insideFunctionBody())
                autoInsertSemicolon(stmt)
                break
            }
            recordLabel(expr as Label, bundle)
        }

        // No more labels; now parse the labeled statement, which is no list item of its own.
        try {
            currentLabel = bundle
            if (stmt == null) {
                inStatementListItem = false
                stmt = statementHelper()
                val ntt = peekToken()
                if (ntt == Token.COMMENT && stmt!!.lineno == lastScannedComment().lineno) {
                    stmt.inlineComment = lastScannedComment()
                    consumeToken()
                }
            }
        } finally {
            currentLabel = null
            // Remove this statement's labels from the global set.
            for (lb in bundle.labels) {
                labelSet!!.remove(lb.name)
            }
        }

        // A labelled function is Annex B.3.2's, for sloppy code, and never a generator.
        if (stmt is FunctionNode && compilerEnv.languageVersion >= Context.VERSION_ES6 &&
            (inUseStrictDirective || stmt.isGenerator)
        ) {
            addError("msg.func.decl.not.in.block", stmt.position, stmt.length)
        }

        // When stmt already has a parent its position is relative. See bug #710225.
        val body = stmt!!
        bundle.length = if (body.parent == null) getNodeEnd(body) - pos else getNodeEnd(body)
        bundle.statement = body
        return bundle
    }

    /**
     * Parses a `var` or `const` statement, or a `var` init list in a for statement.
     *
     * @param declType VAR, CONST or LET, depending on the context.
     * @param pos where the node starts. Sometimes the var/const/let keyword, other times the start
     *     of the first token of the first variable declaration.
     */
    private fun variables(declType: Int, pos: Int, isStatement: Boolean): VariableDeclaration {
        // A let below the function or script body can run again, in a loop or a switch, and one
        // without an initializer must then be reset to undefined.
        if (declType == Token.LET && isStatement && currentScope !== currentScriptOrFn &&
            compilerEnv.languageVersion >= Context.VERSION_ES6
        ) {
            return variablesIn(declType, pos, isStatement).also { it.putIntProp(Node.RESET_LET_PROP, 1) }
        }
        // A const in a block belongs to the block, as a let does, and is bound afresh each time
        // its declaration runs, so one in a loop body takes the value of each pass.
        val blockConst = declType == Token.CONST && !blockScopedConst && isInLexicalBlockBody()
        if (!blockConst) return variablesIn(declType, pos, isStatement)
        val saved = blockScopedConst
        blockScopedConst = true
        try {
            val pn = variablesIn(declType, pos, isStatement)
            pn.putIntProp(Node.FRESH_CONST_PROP, 1)
            return pn
        } finally {
            blockScopedConst = saved
        }
    }

    /**
     * Whether a declaration here sits in a block statement or a switch CaseBlock, rather than
     * directly in a function or script body. Loop heads select their own lexical const handling.
     */
    private fun isInLexicalBlockBody(): Boolean {
        val scope = currentScope ?: return false
        return compilerEnv.languageVersion >= Context.VERSION_ES6 &&
            scope !== currentScriptOrFn &&
            (scope is SwitchStatement || (scope::class == Scope::class && scope.type == Token.BLOCK))
    }

    private fun notePatternNames(scope: Scope, pattern: AstNode) {
        val names = ArrayList<String>()
        boundNames(pattern, names)
        (scope.patternNames ?: HashSet<String>().also { scope.patternNames = it }).addAll(names)
    }

    /**
     * Checks the names of a declared pattern against what is around it. They get their symbols only
     * in IRFactory, after the scopes that decide this are gone.
     */
    private fun declarePatternNames(declType: Int, pattern: AstNode) {
        val names = ArrayList<String>()
        boundNames(pattern, names)
        val scope = currentScope!!
        for (name in names) {
            if (declType == Token.VAR) {
                lexicalDeclarationAround(name)?.let { addError(it, name) }
                noteVarNameInBlocks(name)
                if (moduleBody != null && currentScriptOrFn === moduleBody) {
                    if (name in moduleFunctions) addError("msg.fn.redecl", name)
                    moduleVarPatternNames.add(name)
                }
            } else if (scope.varNamesWithin?.contains(name) == true) {
                addError("msg.var.redecl", name)
            }
        }
        if (declType != Token.VAR) (scope.patternNames ?: HashSet<String>().also { scope.patternNames = it }).addAll(names)
    }

    private fun variablesIn(declType: Int, pos: Int, isStatement: Boolean): VariableDeclaration {
        var end: Int
        val pn = VariableDeclaration(pos)
        pn.type = declType
        pn.setLineColumnNumber(lineNumber(), columnNumber())
        getAndResetJsDoc()?.let { pn.jsDocNode = it }
        // Example:
        // var foo = {a: 1, b: 2}, bar = [3, 4];
        // var {b: s2, a: s1} = foo, x = 6, y, [s3, s4] = bar;
        while (true) {
            var destructuring: AstNode? = null
            var name: Name? = null
            val tt = peekToken()
            val kidPos = ts.tokenBeg
            end = ts.tokenEnd

            if (tt == Token.LB || tt == Token.LC) {
                // Destructuring assignment, e.g. var [a,b] = ...
                // TODO: support default values inside a destructured assignment,
                // as in for (let { x = 3 } = {}) ...
                destructuring = destructuringPrimaryExpr()
                end = getNodeEnd(destructuring)

                if (destructuring !is DestructuringForm) {
                    reportError("msg.bad.assign.left", kidPos, end - kidPos)
                }
                markDestructuring(destructuring)
                checkStrictTarget(destructuring)
                declarePatternNames(declType, destructuring)
            } else {
                // Simple variable name.
                val matchedName = mustMatchToken(Token.NAME, "msg.bad.var", true)
                name = createNameNode()
                if (matchedName) rejectEscapedReservedWord(name)
                name.setLineColumnNumber(lineNumber(), columnNumber())
                if (inUseStrictDirective) {
                    val id = ts.string
                    if ("eval" == id || "arguments" == ts.string) {
                        reportError("msg.bad.id.strict", id)
                    }
                }
                defineSymbol(declType, ts.string, inForInit, validateBindingName = matchedName)
            }

            val lineno = lineNumber()
            val column = columnNumber()

            val jsdocNode = getAndResetJsDoc()

            var init: AstNode? = null
            if (matchToken(Token.ASSIGN, true)) {
                init = assignExpr()
                end = getNodeEnd(init)
            }

            if (init == null && !inForInit && declType == Token.CONST &&
                tt == Token.NAME
            ) {
                reportError("msg.const.no.init")
            }

            val vi = VariableInitializer(kidPos, end - kidPos)
            if (destructuring != null) {
                if (init == null && !inForInit) {
                    reportError("msg.destruct.assign.no.init")
                }
                vi.target = destructuring
            } else {
                vi.target = name
            }
            vi.initializer = init
            vi.type = declType
            vi.jsDocNode = jsdocNode
            vi.setLineColumnNumber(lineno, column)
            pn.addVariable(vi)

            if (!matchToken(Token.COMMA, true)) break
        }
        pn.length = end - pos
        pn.isStatement = isStatement
        return pn
    }

    // The 'let' keyword position has to be passed in so the child offsets come out right.
    private fun let(isStatement: Boolean, pos: Int): AstNode {
        val pn = LetNode(pos)
        pn.setLineColumnNumber(lineNumber(), columnNumber())
        if (mustMatchToken(Token.LP, "msg.no.paren.after.let", true)) pn.lp = ts.tokenBeg - pos
        pushScope(pn)
        try {
            val vars = variables(Token.LET, ts.tokenBeg, isStatement)
            pn.variables = vars
            if (mustMatchToken(Token.RP, "msg.no.paren.let", true)) {
                pn.rp = ts.tokenBeg - pos
            }
            if (isStatement && peekToken() == Token.LC) {
                // let statement
                consumeToken()
                val beg = ts.tokenBeg // position the statement at the LC
                val stmt = statements()
                mustMatchToken(Token.RC, "msg.no.curly.let", true)
                stmt.length = ts.tokenEnd - beg
                pn.length = ts.tokenEnd - pos
                pn.body = stmt
                pn.type = Token.LET
            } else {
                // let expression
                val expr = expr(false)
                pn.length = getNodeEnd(expr) - pos
                pn.body = expr
                if (isStatement) {
                    // A let expression in statement context.
                    val es = ExpressionStatement(pn, !insideFunctionBody())
                    es.setLineColumnNumber(pn.lineno, pn.column)
                    return es
                }
            }
        } finally {
            popScope()
        }
        return pn
    }

    internal fun defineSymbol(declType: Int, name: String?) {
        defineSymbol(declType, name, false)
    }

    /**
     * [ifClause] marks a function declared as the clause of an `if`, which Annex B.3.4 treats as
     * if it sat in a block of its own: it is lexical in no block the parser has open.
     * [plainFunction] is false for a generator or async function declaration.
     */
    internal fun defineSymbol(
        declType: Int,
        name: String?,
        ignoreNotInBlock: Boolean,
        ifClause: Boolean = false,
        plainFunction: Boolean = true,
        validateBindingName: Boolean = true,
    ) {
        if (name == null) {
            if (compilerEnv.ideMode) { // stay robust in IDE mode
                return
            }
            codeBug()
        } else if ("undefined" == name) {
            undefinedMayBeShadowed = true
        } else if ("await" == name && awaitContext != AWAIT_NAME) {
            // A binding named `await` in an async function or a static block (ECMAScript 2017,
            // 12.1.1), whichever pattern or declaration it comes from.
            reportError("msg.reserved.id", name)
        }
        if (validateBindingName && name == "let" && compilerEnv.languageVersion >= Context.VERSION_ES6 &&
            (declType == Token.LET || declType == Token.CONST)) reportError("msg.reserved.id", name)
        (currentScriptOrFn as? FunctionNode)?.let { fn ->
            if (declType == Token.VAR && fn.parsingBody && name != null) fn.bodyVarNames.add(name)
        }
        val scope = currentScope!!.let { it.splitInto ?: it }
        if (moduleBody != null && currentScriptOrFn === moduleBody && (declType == Token.VAR || declType == Token.FUNCTION && scope === moduleBody)) {
            val declared = name!! in moduleFunctions || declType == Token.FUNCTION && (scope.getSymbol(name) != null || name in moduleVarPatternNames)
            if (declared) {
                addError("msg.fn.redecl", name)
                return
            }
            if (declType == Token.FUNCTION) moduleFunctions.add(name)
        }
        if (declType == Token.FUNCTION && scope !== currentScriptOrFn &&
            compilerEnv.languageVersion >= Context.VERSION_ES6
        ) {
            val existing = scope.getSymbol(name!!)
            val duplicatePlain = name in (scope.functionNamesWithin ?: emptySet()) &&
                !inUseStrictDirective && plainFunction && name !in (scope.nonPlainFunctionNamesWithin ?: emptySet())
            if ((existing != null && !duplicatePlain) || scope.varNamesWithin?.contains(name) == true) {
                addError("msg.fn.redecl", name)
                return
            }
            (scope.functionNamesWithin ?: HashSet<String>().also { scope.functionNamesWithin = it }).add(name)
            if (!plainFunction) (scope.nonPlainFunctionNamesWithin ?: HashSet<String>().also { scope.nonPlainFunctionNamesWithin = it }).add(name)
            if (existing == null) scope.putSymbol(Symbol(Token.LET, name))
            return
        }
        val definingScope = scope.getDefiningScope(name!!)
        val symbol = definingScope?.getSymbol(name)
        val symDeclType = symbol?.declType ?: -1
        // A const a for head or a block declares shadows an outer name the way a let does, but
        // not a var or function declared inside its own block.
        val loopConst = declType == Token.CONST && blockScopedConst
        val inBlock = scope !== currentScriptOrFn
        val conflicts =
            if (loopConst) {
                definingScope === scope || clashesWithBlock(scope, name)
            } else {
                // A let or class in a block shadows a const of the code around it. A var or a
                // function would hoist past that const. Upstream 1.9 refused all of them.
                (symDeclType == Token.CONST && (declType != Token.LET || definingScope === scope)) ||
                    declType == Token.CONST ||
                    (definingScope === scope && symDeclType == Token.LET) ||
                    // A let or class conflicts with whatever else its own scope declares, a var
                    // or function included, with a var declared in a block inside it and with a
                    // function declared in its own block (ECMAScript 2015, 13.2.1.1); upstream
                    // lets all of them through.
                    (declType == Token.LET && ((definingScope === scope && !symbol!!.onlyFromBlocks) || clashesWithBlock(scope, name))) ||
                    // A function declared in a block is lexical there, so a var of the block or
                    // of a block inside it conflicts with it.
                    (declType == Token.FUNCTION && inBlock && !ifClause && scope.varNamesWithin?.contains(name) == true)
            }
        if (symbol != null && conflicts) {
            addError(
                when (symDeclType) {
                    Token.CONST -> "msg.const.redecl"
                    Token.LET -> "msg.let.redecl"
                    Token.VAR -> "msg.var.redecl"
                    Token.FUNCTION -> "msg.fn.redecl"
                    else -> "msg.parm.redecl"
                },
                name,
            )
            return
        }
        // A var conflicts with a let, const, class or block function of every block it hoists
        // out of, and with a let, const or class of the function body itself.
        if (declType == Token.VAR) {
            lexicalDeclarationAround(name)?.let { addError(it, name); return }
        }
        if (loopConst) {
            scope.putSymbol(Symbol(declType, name))
            return
        }
        when (declType) {
            Token.LET -> {
                if (!ignoreNotInBlock &&
                    (scope.type == Token.IF || scope is Loop)
                ) {
                    addError("msg.let.decl.not.in.block")
                    return
                }
                scope.putSymbol(Symbol(declType, name))
            }

            Token.VAR, Token.CONST, Token.FUNCTION -> {
                if (declType == Token.VAR) noteVarNameInBlocks(name)
                val fromBlock = declType == Token.FUNCTION && inBlock
                if (fromBlock && !ifClause) {
                    // Two functions of one block may share a name only when both are plain and
                    // the code is sloppy (ECMAScript 2015, 13.2.1.1 and Annex B.3.3.4).
                    if (scope.functionNamesWithin?.contains(name) == true &&
                        (inUseStrictDirective || !plainFunction || scope.nonPlainFunctionNamesWithin?.contains(name) == true)
                    ) {
                        addError("msg.fn.redecl", name)
                        return
                    }
                    (scope.functionNamesWithin ?: HashSet<String>().also { scope.functionNamesWithin = it }).add(name)
                    if (!plainFunction) {
                        (scope.nonPlainFunctionNamesWithin ?: HashSet<String>().also { scope.nonPlainFunctionNamesWithin = it }).add(name)
                    }
                }
                if (symbol != null) {
                    if (symDeclType == Token.VAR) {
                        addStrictWarning("msg.var.redecl", name)
                    } else if (symDeclType == Token.LP) {
                        addStrictWarning("msg.var.hides.arg", name)
                    }
                    if (!fromBlock) symbol.onlyFromBlocks = false
                } else {
                    currentScriptOrFn!!.putSymbol(Symbol(declType, name).also { it.onlyFromBlocks = fromBlock })
                }
            }

            Token.LP -> {
                if (symbol != null) {
                    // Must be a duplicate parameter. The second one hides the first, so add it.
                    addWarning("msg.dup.parms", name)
                }
                currentScriptOrFn!!.putSymbol(Symbol(declType, name))
            }

            else -> throw codeBug()
        }
    }

    /** Whether a var inside [scope], or a function declared directly in it, already uses [name]. */
    private fun clashesWithBlock(scope: Scope, name: String): Boolean =
        scope.varNamesWithin?.contains(name) == true || scope.functionNamesWithin?.contains(name) == true

    /** Annex B eligibility uses the complete enclosing body, including later lexical names. */
    private fun finishBlockFunctionDeclarations(tree: ScriptNode, strict: Boolean) {
        if (strict) return
        for (function in tree.blockFunctionCandidates) {
            if (function.isES6Generator || function.isAsync) continue
            val name = function.name
            if (tree is FunctionNode && name in tree.parameterBindingNames) continue
            var scope = function.blockDeclarationScope!!.parentScope
            var eligible = true
            while (scope != null) {
                val declaration = scope.getSymbol(name)?.declType
                val plainBlockFunction = name in (scope.functionNamesWithin ?: emptySet()) &&
                    name !in (scope.nonPlainFunctionNamesWithin ?: emptySet())
                if ((declaration == Token.LET || declaration == Token.CONST) && !plainBlockFunction || scope.patternNames?.contains(name) == true) {
                    eligible = false
                    break
                }
                if (scope === tree) break
                scope = scope.parentScope
            }
            if (!eligible) continue
            function.hasAnnexBCopy = true
            if (tree.getSymbol(name) == null) {
                tree.annexBOnlyVarNames.add(name)
                tree.putSymbol(Symbol(Token.VAR, name).also { it.onlyFromBlocks = true })
            }
            if (tree is FunctionNode) tree.bodyVarNames.add(name)
        }
    }

    /**
     * The message for a lexical declaration of [name] that a var declared here would hoist past:
     * a let, const or class of any scope up to the function body, or a function declared directly
     * in a block on the way. Null when there is none. The walk stops at the nearest function or
     * script, which IRFactory relies on when it declares a destructured var after parsing.
     */
    private fun lexicalDeclarationAround(name: String): String? {
        var s = currentScope
        while (s != null) {
            when (s.getSymbol(name)?.declType) {
                Token.LET -> return "msg.let.redecl"
                Token.CONST -> if (s !is ScriptNode) return "msg.const.redecl"
            }
            if (s.patternNames?.contains(name) == true) return "msg.let.redecl"
            if (s is ScriptNode) break
            if (s.functionNamesWithin?.contains(name) == true) return "msg.fn.redecl"
            s = s.parentScope
        }
        return null
    }

    /** Records a var name in every block between here and the function body. */
    private fun noteVarNameInBlocks(name: String) {
        var scope = currentScope
        while (scope != null && scope !== currentScriptOrFn && scope !is ScriptNode) {
            val names = scope.varNamesWithin ?: HashSet<String>().also { scope.varNamesWithin = it }
            names.add(name)
            scope = scope.parentScope
        }
    }

    private fun expr(allowTrailingComma: Boolean, allowRest: Boolean = false): AstNode {
        if (allowRest && peekToken() == Token.DOTDOTDOT) return restElement()
        patternPossible = allowTrailingComma
        val pn = assignExpr()
        return exprTail(pn, allowTrailingComma, allowRest)
    }

    /**
     * The rest of [expr] after its first operand. Each level of parentheses has [expr] on the
     * stack, so the work after the operand is out of line: a debug native build gives every local
     * of a function its own stack slot, and the main thread of Windows has 1 MB (#139).
     */
    private fun exprTail(first: AstNode, allowTrailingComma: Boolean, allowRest: Boolean): AstNode {
        var pn = first
        val pos = pn.position
        while (matchToken(Token.COMMA, true)) {
            val opPos = ts.tokenBeg
            if (compilerEnv.strictMode && !pn.hasSideEffects()) {
                addStrictWarning("msg.no.side.effects", "", pos, nodeEnd(pn) - pos)
            }
            // JavaScript 1.7 wanted a yield after a comma parenthesized; ECMAScript 2015 takes
            // `yield 1, yield 2` as it is.
            if (peekToken() == Token.YIELD && compilerEnv.languageVersion < Context.VERSION_ES6) {
                reportError("msg.yield.parenthesized")
            }
            if (allowTrailingComma && peekToken() == Token.RP) {
                pn.putIntProp(Node.TRAILING_COMMA, 1)
                return pn
            }
            if (allowRest && peekToken() == Token.DOTDOTDOT) {
                return InfixExpression(Token.COMMA, pn, restElement(), opPos)
            }
            patternPossible = allowTrailingComma
            pn = InfixExpression(Token.COMMA, pn, assignExpr(), opPos)
        }
        return pn
    }

    /**
     * `... BindingIdentifier` or `... BindingPattern` at the end of a parenthesized list, which
     * only an arrow function's parameters may have (ECMAScript 2015, 12.2, the cover grammar
     * CoverParenthesizedExpressionAndArrowParameterList). The list has to end right after it.
     */
    private fun restElement(): AstNode {
        consumeToken()
        val spreadPos = ts.tokenBeg
        val spread = Spread(spreadPos, 0)
        spread.setLineColumnNumber(lineNumber(), columnNumber())
        patternPossible = true
        val target = assignExpr()
        spread.expression = target
        spread.length = ts.tokenEnd - spreadPos
        if (peekToken() != Token.RP) reportError("msg.parm.after.rest")
        return spread
    }

    /** Whether [e], a parenthesized list, ends in a rest element. */
    private fun endsInRest(e: AstNode): Boolean =
        e is Spread || (e is InfixExpression && e.type == Token.COMMA && e.right is Spread)

    private fun assignExpr(): AstNode = nested { assignExprAtDepth() }

    private fun assignExprAtDepth(): AstNode {
        val outerCover = openCover()
        val tt = peekToken()
        if (tt == Token.YIELD) {
            return returnOrYield(tt, true).also { closeCover(it, outerCover) }
        }

        // Intentionally not calling lineNumber/columnNumber here: no token has been consumed
        // yet, so the position would be wrong.
        val startLine = ts.lineno
        val startColumn = ts.tokenColumn

        return assignExprTail(condExpr(), startLine, startColumn).also { closeCover(it, outerCover) }
    }

    /** Starts the expression with no [coverInitializer] of its own, and gives what [closeCover] needs. */
    private fun openCover(): Int {
        val outer = (coverInitializer + 1) * 2 + (if (patternPossible) 1 else 0)
        patternPossible = false
        coverInitializer = -1
        return outer
    }

    /** Ends the expression [pn]: a cover initializer in it stays open only when [pn] can still be a pattern. */
    private fun closeCover(pn: AstNode, outer: Int) {
        if (coverInitializer >= 0 && !(outer and 1 == 1 && pn is DestructuringForm)) {
            coverInitializer = -1
            reportError("msg.syntax")
        }
        if (outer >= 2) coverInitializer = outer / 2 - 1
    }

    /** The rest of [assignExpr] after the conditional expression, out of line as [exprTail] is. */
    private fun assignExprTail(left: AstNode, startLine: Int, startColumn: Int): AstNode {
        var pn = left
        var hasEOL = false
        var tt = peekTokenOrEOL()
        if (tt == Token.EOL) {
            hasEOL = true
            tt = peekToken()
        }
        if (Token.FIRST_ASSIGN <= tt && tt <= Token.LAST_ASSIGN) {
            consumeToken()

            // Pull out the JSDoc info and reset it before recursing.
            val jsdocNode = getAndResetJsDoc()

            // A literal in parentheses is no pattern, so `({}) = 1` assigns to nothing
            // (ECMAScript 2015, 12.14.1). Upstream took it as the pattern inside.
            if (pn is ParenthesizedExpression && removeParens(pn) is DestructuringForm) {
                reportError("msg.bad.assign.left")
            }
            markDestructuring(pn)
            if (tt == Token.ASSIGN && pn is DestructuringForm) coverInitializer = -1
            val opPos = ts.tokenBeg
            val target = removeParens(pn)
            // A call as the target fails when it runs, as on the web, except that the logical
            // operators, which are newer, never took one.
            if (isNotValidSimpleAssignmentTarget(pn) || target.getIntProp(Node.OPTIONAL_CHAINING, 0) != 0 ||
                target is TaggedTemplateLiteral ||
                target.type == Token.CALL &&
                (tt == Token.ASSIGN_LOGICAL_OR || tt == Token.ASSIGN_LOGICAL_AND || tt == Token.ASSIGN_NULLISH)
            ) {
                reportError("msg.syntax.invalid.assignment.lhs")
            }
            checkStrictTarget(target)
            if (target is ImportExpression) reportError("msg.bad.assign.left")

            pn = Assignment(tt, pn, assignExpr(), opPos)

            if (jsdocNode != null) {
                pn.jsDocNode = jsdocNode
            }
        } else if (tt == Token.SEMI) {
            // This may be dead code added on purpose, for JSDoc, as in
            // /** @type Number */ C.prototype.x;
            if (currentJsDocComment != null) {
                pn.jsDocNode = getAndResetJsDoc()
            }
        } else if (!hasEOL && tt == Token.ARROW) {
            consumeToken()
            coverInitializer = -1
            pn = arrowFunction(pn, startLine, startColumn, asyncArrowStart(pn))
        }
        return pn
    }

    private fun condExpr(): AstNode {
        val pn = nullishCoalescingExpr()
        return if (matchToken(Token.HOOK, true)) conditionalTail(pn) else pn
    }

    /** The `? :` of [condExpr] after its test, which has been matched; out of line as [exprTail] is. */
    private fun conditionalTail(pn: AstNode): AstNode {
        val qmarkPos = ts.tokenBeg
        var colonPos = -1
        // Always accept the 'in' operator in the middle clause of a ternary, where it is
        // unambiguous, even while parsing the init of a for statement.
        val wasInForInit = inForInit
        inForInit = false
        val ifTrue: AstNode
        try {
            ifTrue = assignExpr()
        } finally {
            inForInit = wasInForInit
        }
        if (mustMatchToken(Token.COLON, "msg.no.colon.cond", true)) colonPos = ts.tokenBeg
        val ifFalse = assignExpr()
        val beg = pn.position
        val len = getNodeEnd(ifFalse) - beg
        val ce = ConditionalExpression(beg, len)
        ce.setLineColumnNumber(pn.lineno, pn.column)
        ce.testExpression = pn
        ce.trueExpression = ifTrue
        ce.falseExpression = ifFalse
        ce.questionMarkPosition = qmarkPos - beg
        ce.colonPosition = colonPos - beg
        return ce
    }

    private fun nullishCoalescingExpr(): AstNode {
        var pn = orExpr()
        if (matchToken(Token.NULLISH_COALESCING, true)) {
            val opPos = ts.tokenBeg
            val rn = recursion.deeper { nullishCoalescingExpr() }

            // Cannot immediately contain, or be contained within, an && or || operation.
            if (pn.type == Token.OR ||
                pn.type == Token.AND ||
                rn.type == Token.OR ||
                rn.type == Token.AND
            ) {
                reportError("msg.nullish.bad.token")
            }

            pn = InfixExpression(Token.NULLISH_COALESCING, pn, rn, opPos)
        }
        return pn
    }

    private fun orExpr(): AstNode {
        var pn = andExpr()
        if (matchToken(Token.OR, true)) {
            val opPos = ts.tokenBeg
            pn = InfixExpression(Token.OR, pn, recursion.deeper { orExpr() }, opPos)
        }
        return pn
    }

    private fun andExpr(): AstNode {
        var pn = bitOrExpr()
        if (matchToken(Token.AND, true)) {
            val opPos = ts.tokenBeg
            pn = InfixExpression(Token.AND, pn, recursion.deeper { andExpr() }, opPos)
        }
        return pn
    }

    private fun bitOrExpr(): AstNode {
        var pn = bitXorExpr()
        while (matchToken(Token.BITOR, true)) {
            val opPos = ts.tokenBeg
            pn = InfixExpression(Token.BITOR, pn, bitXorExpr(), opPos)
        }
        return pn
    }

    private fun bitXorExpr(): AstNode {
        var pn = bitAndExpr()
        while (matchToken(Token.BITXOR, true)) {
            val opPos = ts.tokenBeg
            pn = InfixExpression(Token.BITXOR, pn, bitAndExpr(), opPos)
        }
        return pn
    }

    private fun bitAndExpr(): AstNode {
        var pn = eqExpr()
        while (matchToken(Token.BITAND, true)) {
            val opPos = ts.tokenBeg
            pn = InfixExpression(Token.BITAND, pn, eqExpr(), opPos)
        }
        return pn
    }

    private fun eqExpr(): AstNode {
        var pn = relExpr()
        while (true) {
            val tt = peekToken()
            val opPos = ts.tokenBeg
            when (tt) {
                Token.EQ, Token.NE, Token.SHEQ, Token.SHNE -> {
                    consumeToken()
                    var parseToken = tt
                    if (compilerEnv.languageVersion == Context.VERSION_1_2) {
                        // JavaScript 1.2 uses shallow equality for == and !=.
                        if (tt == Token.EQ) {
                            parseToken = Token.SHEQ
                        } else if (tt == Token.NE) {
                            parseToken = Token.SHNE
                        }
                    }
                    pn = InfixExpression(parseToken, pn, relExpr(), opPos)
                }
                else -> return pn
            }
        }
    }

    private fun relExpr(): AstNode {
        var pn = if (peekToken() == Token.PRIVATE_NAME) privateInExpr() else shiftExpr()
        while (true) {
            val tt = peekToken()
            val opPos = ts.tokenBeg
            when (tt) {
                Token.IN -> {
                    if (inForInit) return pn
                    consumeToken()
                    pn = InfixExpression(tt, pn, shiftExpr(), opPos)
                }
                Token.INSTANCEOF, Token.LE, Token.LT, Token.GE, Token.GT -> {
                    consumeToken()
                    pn = InfixExpression(tt, pn, shiftExpr(), opPos)
                }
                else -> return pn
            }
        }
    }

    /** RelationalExpression : PrivateIdentifier `in` ShiftExpression (ECMAScript 2022, 13.10). */
    private fun privateInExpr(): AstNode {
        consumeToken()
        val name = privateNameNode()
        if (inForInit || peekToken() != Token.IN) {
            reportError("msg.private.alone", name.identifier, name.position, name.length)
            return makeErrorNode()
        }
        usePrivateName(name)
        consumeToken()
        val opPos = ts.tokenBeg
        return InfixExpression(Token.IN, name, shiftExpr(), opPos)
    }

    private fun shiftExpr(): AstNode {
        var pn = addExpr()
        while (true) {
            val tt = peekToken()
            val opPos = ts.tokenBeg
            when (tt) {
                Token.LSH, Token.URSH, Token.RSH -> {
                    consumeToken()
                    pn = InfixExpression(tt, pn, addExpr(), opPos)
                }
                else -> return pn
            }
        }
    }

    private fun addExpr(): AstNode {
        var pn = mulExpr()
        while (true) {
            val tt = peekToken()
            val opPos = ts.tokenBeg
            if (tt == Token.ADD || tt == Token.SUB) {
                consumeToken()
                pn = InfixExpression(tt, pn, mulExpr(), opPos)
                continue
            }
            return pn
        }
    }

    private fun mulExpr(): AstNode {
        var pn = expExpr()
        while (true) {
            val tt = peekToken()
            val opPos = ts.tokenBeg
            when (tt) {
                Token.MUL, Token.DIV, Token.MOD -> {
                    consumeToken()
                    pn = InfixExpression(tt, pn, recursion.deeper { expExpr() }, opPos)
                }
                else -> return pn
            }
        }
    }

    private fun expExpr(): AstNode {
        var pn = unaryExpr()
        while (true) {
            val tt = peekToken()
            val opPos = ts.tokenBeg
            when (tt) {
                Token.EXP -> {
                    if (pn is UnaryExpression) {
                        reportError(
                            "msg.no.unary.expr.on.left.exp",
                            AstNode.operatorToString(pn.type),
                        )
                        return makeErrorNode()
                    }
                    if (pn is AwaitExpression) {
                        reportError("msg.no.unary.expr.on.left.exp", "await")
                        return makeErrorNode()
                    }
                    consumeToken()
                    pn = InfixExpression(tt, pn, recursion.deeper { expExpr() }, opPos)
                }
                else -> return pn
            }
        }
    }

    private fun unaryExpr(): AstNode = nested { unaryExprAtDepth() }

    private fun unaryExprAtDepth(): AstNode {
        var tt = peekToken()
        if (tt == Token.COMMENT) {
            consumeToken()
            tt = peekUntilNonComment(tt)
        }

        if (tt == Token.NAME && "await" == ts.string && awaitContext != AWAIT_NAME &&
            awaitContext != AWAIT_IN_STATIC_BLOCK
        ) {
            return awaitExpression()
        }

        // Every branch is a function of its own, so that the frame each level of nesting leaves
        // on the stack stays small: a debug native build gives every local of a function its own
        // stack slot, and the main thread of Windows has 1 MB (#139).
        return when (tt) {
            Token.VOID, Token.NOT, Token.BITNOT, Token.TYPEOF -> prefixUnaryExpr(tt)

            // Convert to the special POS token in the parse tree.
            Token.ADD -> prefixUnaryExpr(Token.POS)

            // Convert to the special NEG token in the parse tree.
            Token.SUB -> prefixUnaryExpr(Token.NEG)

            Token.INC, Token.DEC -> prefixUpdateExpr(tt)

            Token.DELPROP -> deleteExpr(tt)

            Token.ERROR -> {
                consumeToken()
                makeErrorNode()
            }

            Token.LT -> {
                // An XML stream in expression position.
                if (compilerEnv.xmlAvailable) {
                    consumeToken()
                    memberExprTail(true, xmlInitializer())
                } else {
                    // Otherwise fall through to the default handling of RELOP.
                    unaryExprTail()
                }
            }

            else -> unaryExprTail()
        }
    }

    /** A prefix operator of [unaryExpr] that makes a [UnaryExpression] of [type]. */
    private fun prefixUnaryExpr(type: Int): AstNode {
        consumeToken()
        val line = lineNumber()
        val column = columnNumber()
        val node = UnaryExpression(type, ts.tokenBeg, unaryExpr())
        node.setLineColumnNumber(line, column)
        return node
    }

    /** A prefix `++` or `--` of [unaryExpr]. */
    private fun prefixUpdateExpr(tt: Int): AstNode {
        consumeToken()
        val line = lineNumber()
        val column = columnNumber()
        val expr = UpdateExpression(tt, ts.tokenBeg, memberExpr(true))
        expr.setLineColumnNumber(line, column)
        checkBadIncDec(expr)
        return expr
    }

    /** A `delete` of [unaryExpr]. */
    private fun deleteExpr(tt: Int): AstNode {
        consumeToken()
        val line = lineNumber()
        val column = columnNumber()
        val opPos = ts.tokenBeg
        val operand = unaryExpr()
        var target = operand
        while (target is ParenthesizedExpression) target = target.expression!!
        if (target is ElementGet && isPrivateNameNode(target.element)) reportError("msg.private.delete")
        if (target is Name && inUseStrictDirective) reportError("msg.delete.name.strict", target.identifier)
        val node = UnaryExpression(tt, opPos, operand)
        node.setLineColumnNumber(line, column)
        return node
    }

    /**
     * `await` and its operand, a UnaryExpression, in an async function (ECMAScript 2017, 14.7). In
     * the function's parameters the expression is an early error.
     */
    private fun awaitExpression(): AstNode {
        consumeToken()
        val pos = ts.tokenBeg
        val line = lineNumber()
        val column = columnNumber()
        if (ts.escapedNames.contains(pos)) reportError("msg.keyword.escaped", "await")
        if (awaitContext == AWAIT_IN_PARAMS) reportError("msg.await.params")
        noteModuleAwait()
        val operand = unaryExpr()
        val node = AwaitExpression(pos, getNodeEnd(operand) - pos, operand)
        node.setLineColumnNumber(line, column)
        setRequiresActivation()
        return node
    }

    private fun noteModuleAwait() {
        if (currentScriptOrFn === moduleBody) module?.hasAwait = true
    }

    /** The default branch of [unaryExpr], split out so the XML case can fall through to it. */
    private fun unaryExprTail(): AstNode {
        val pn = memberExpr(true)
        // Do not look across a newline boundary for a postfix increment or decrement.
        val tt = peekTokenOrEOL()
        if (!(tt == Token.INC || tt == Token.DEC)) {
            return pn
        }
        consumeToken()
        val uexpr = UpdateExpression(tt, ts.tokenBeg, pn, true)
        uexpr.setLineColumnNumber(pn.lineno, pn.column)
        checkBadIncDec(uexpr)
        return uexpr
    }

    /**
     * KMP: E4X is out of scope, so an XML literal is reported as unavailable instead of parsed
     *. Upstream builds an `XmlLiteral` here.
     */
    private fun xmlInitializer(): AstNode {
        if (currentToken != Token.LT) codeBug()
        reportError("msg.XML.not.available")
        return makeErrorNode()
    }

    /** [asyncHead] says that the arguments may turn out to be the parameters of an async arrow function. */
    private fun argumentList(asyncHead: Boolean = false): MutableList<AstNode>? {
        argumentsTrailingComma = false
        if (matchToken(Token.RP, true)) return null

        val result = mutableListOf<AstNode>()
        var trailingComma = false
        val wasInForInit = inForInit
        inForInit = false
        try {
            do {
                if (peekToken() == Token.RP) {
                    // Handles f1(a,) without breaking f1(a,b
                    trailingComma = true
                    break
                }
                // An argument is an AssignmentExpression, so `f(yield 1)` needs no parentheses
                // since ECMAScript 2015 (12.3); JavaScript 1.7 wanted them.
                if (peekToken() == Token.YIELD && compilerEnv.languageVersion < Context.VERSION_ES6) {
                    reportError("msg.yield.parenthesized")
                }
                // ECMAScript 2015, 12.3.6 Argument Lists: an argument may be `...expression`, in
                // any position and any number, and its value is spread through its iterator.
                if (peekToken() == Token.DOTDOTDOT && compilerEnv.languageVersion >= Context.VERSION_ES6) {
                    consumeToken()
                    val spreadPos = ts.tokenBeg
                    val spreadLineno = lineNumber()
                    val spreadColumn = columnNumber()
                    val spread = Spread(spreadPos, ts.tokenEnd - spreadPos)
                    spread.setLineColumnNumber(spreadLineno, spreadColumn)
                    patternPossible = asyncHead
                    spread.expression = assignExpr()
                    result.add(spread)
                    continue
                }
                patternPossible = asyncHead
                val en = assignExpr()
                if (peekToken() == Token.FOR && compilerEnv.languageVersion < Context.VERSION_ES6) {
                    result.add(generatorExpression(en, 0, true))
                } else {
                    result.add(en)
                }
            } while (matchToken(Token.COMMA, true))
        } finally {
            inForInit = wasInForInit
        }

        mustMatchToken(Token.RP, "msg.no.paren.arg", true)
        argumentsTrailingComma = trailingComma
        return result
    }

    /**
     * Parses a new-expression, or a primary expression when the next token is not [Token.NEW].
     *
     * @param allowCallSyntax passed down to [memberExprTail]
     */
    private fun memberExpr(allowCallSyntax: Boolean): AstNode = nested { memberExprAtDepth(allowCallSyntax) }

    private fun memberExprAtDepth(allowCallSyntax: Boolean): AstNode {
        if (peekToken() == Token.NEW) return newExpr(allowCallSyntax)
        return memberExprTail(allowCallSyntax, primaryExpr())
    }

    /**
     * The `new` branch of [memberExpr], out of line so that the frame of every other member
     * expression stays small, as [exprTail] is.
     */
    private fun newExpr(allowCallSyntax: Boolean): AstNode {
        consumeToken()
        val pos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        if (peekToken() == Token.DOT) {
            // new.target (ECMAScript 2015, 12.3.8), which only a function gives a meaning.
            consumeToken()
            if (!(matchToken(Token.NAME, true) && "target" == ts.string && !ts.identifierEscaped)) {
                reportError("msg.new.target.name")
            }
            if (!newTargetAllowed) reportError("msg.new.target")
            val target = KeywordLiteral(pos, ts.tokenEnd - pos, Token.NEW_TARGET)
            target.setLineColumnNumber(lineno, column)
            return memberExprTail(allowCallSyntax, target)
        }
        val nx = NewExpression(pos)

        val target = memberExpr(false)
        if (target is ImportExpression && target.specifier != null) reportError("msg.syntax")
        var end = getNodeEnd(target)
        nx.target = target
        nx.setLineColumnNumber(lineno, column)

        if (matchToken(Token.LP, true)) {
            val lp = ts.tokenBeg
            val args = argumentList()
            if (args != null && args.size > ARGC_LIMIT) {
                reportError("msg.too.many.constructor.args")
            }
            val rp = ts.tokenBeg
            end = ts.tokenEnd
            if (args != null) nx.setArguments(args)
            nx.setParens(lp - pos, rp - pos)
        }

        // Experimental syntax: an object literal may follow a new expression, which means a
        // kind of anonymous class built with the JavaAdapter. The literal is passed as an
        // extra argument to the constructor.
        // Only the old language versions have it: later ones end the statement at a `{` on the
        // next line (ECMA-262, 12.10.1).
        if (compilerEnv.languageVersion < Context.VERSION_ES6 && matchToken(Token.LC, true)) {
            val initializer = objectLiteral()
            end = getNodeEnd(initializer)
            nx.initializer = initializer
        }
        nx.length = end - pos
        return memberExprTail(allowCallSyntax, nx)
    }

    /**
     * Parses any number of `(expr)`, `[expr]`, `.expr`, `?.expr`, `..expr`, `.(expr)` or
     * `?.(expr)` constructs trailing [pn].
     *
     * @return the outermost, lexically last expression, which has [pn] as a descendant
     */
    private fun memberExprTail(allowCallSyntax: Boolean, pn: AstNode): AstNode {
        var node = pn
        val pos = node.position
        var lineno: Int
        var column: Int
        var isOptionalChain = false
        tailLoop@ while (true) {
            lineno = lineNumber()
            column = columnNumber()
            val tt = peekToken()
            when (tt) {
                Token.DOT, Token.QUESTION_DOT, Token.DOTDOT -> {
                    // No chain may start in the callee of a `new` (ECMA-262, 13.3).
                    if (tt == Token.QUESTION_DOT && !allowCallSyntax) reportError("msg.syntax")
                    isOptionalChain = isOptionalChain or (tt == Token.QUESTION_DOT)
                    node = propertyAccess(tt, node, isOptionalChain)
                }

                Token.DOTQUERY -> {
                    // KMP: the E4X filtering predicate is out of scope.
                    consumeToken()
                    mustHaveXML()
                    reportError("msg.XML.not.available")
                    return makeErrorNode()
                }

                Token.LB -> {
                    consumeToken()
                    node = makeElemGet(node, ts.tokenBeg)
                }

                Token.LP -> {
                    if (!allowCallSyntax) {
                        break@tailLoop
                    }
                    node = makeFunctionCall(node, pos, false)
                }

                Token.COMMENT -> {
                    // Ignore all comments: the previous statement may not be terminated properly.
                    val savedFlaggedToken = currentFlaggedToken
                    peekUntilNonComment(tt)
                    currentFlaggedToken =
                        if ((currentFlaggedToken and TI_AFTER_EOL) != 0) {
                            currentFlaggedToken
                        } else {
                            savedFlaggedToken
                        }
                }

                Token.TEMPLATE_LITERAL -> {
                    if (isOptionalChain) reportError("msg.syntax")
                    consumeToken()
                    node = taggedTemplateLiteral(node)
                }

                else -> break@tailLoop
            }
        }
        if (isOptionalChain) node.putIntProp(Node.OPTIONAL_CHAINING, Node.OPTIONAL_CHAIN_ROOT)
        return node
    }

    private fun makeFunctionCall(pn: AstNode, pos: Int, isOptionalCall: Boolean): FunctionCall {
        consumeToken()
        checkCallRequiresActivation(pn)
        val f = FunctionCall(pos)
        f.target = pn
        f.lp = ts.tokenBeg - pos
        val args = argumentList(pn.getIntProp(Node.ASYNC_ARROW_PROP, -1) >= 0)
        if (args != null && args.size > ARGC_LIMIT) reportError("msg.too.many.function.args")
        f.setArguments(args)
        f.rp = ts.tokenBeg - pos
        if (argumentsTrailingComma && pn.getIntProp(Node.ASYNC_ARROW_PROP, -1) >= 0) {
            f.putIntProp(Node.ARGUMENTS_COMMA_PROP, 1)
        }
        f.length = ts.tokenEnd - pos
        if (isOptionalCall) {
            f.markIsOptionalCall()
        }
        return f
    }

    private fun taggedTemplateLiteral(pn: AstNode): AstNode {
        val templateLiteral = allowingIn { templateLiteral(true) }
        val tagged = TaggedTemplateLiteral()
        tagged.target = pn
        tagged.templateLiteral = templateLiteral
        tagged.setLineColumnNumber(pn.lineno, pn.column)
        return tagged
    }

    /**
     * Handles anything following a `.` or `..` operator.
     *
     * @param pn the left-hand side of the operator
     * @param isOptionalChain true inside an optional chain, i.e. a preceding property access used
     *     the `?.` operator
     */
    private fun propertyAccess(tt: Int, pn: AstNode, isOptionalChain: Boolean): AstNode {
        if (pn.type == Token.SUPER && isOptionalChain) {
            reportError("msg.optional.super")
            return makeErrorNode()
        }

        var memberTypeFlags = 0
        val lineno = lineNumber()
        val dotPos = ts.tokenBeg
        val column = columnNumber()
        consumeToken()

        if (tt == Token.DOTDOT) {
            mustHaveXML()
            memberTypeFlags = Node.DESCENDANTS_FLAG
        }

        val ref: AstNode // right side of the . or .. operator
        when (val token = nextToken()) {
            Token.THROW -> {
                // Needed for generator.throw().
                saveNameTokenData(ts.tokenBeg, "throw", lineNumber(), columnNumber())
                ref = propertyName(-1, memberTypeFlags)
            }

            Token.NAME -> {
                // Handles: name, ns::name, ns::*, ns::[expr]
                ref = propertyName(-1, memberTypeFlags)
            }

            Token.PRIVATE_NAME -> {
                // MemberExpression . PrivateIdentifier, an element access whose key is the private
                // name the enclosing class body binds (ECMAScript 2022, 13.3.1).
                if (pn.type == Token.SUPER) {
                    reportError("msg.private.super")
                    return makeErrorNode()
                }
                val name = privateNameNode()
                usePrivateName(name)
                val g = ElementGet(pn.position, ts.tokenEnd - pn.position)
                g.target = pn
                g.element = name
                g.setLineColumnNumber(lineno, column)
                if (tt == Token.QUESTION_DOT) g.type = Token.QUESTION_DOT
                return g
            }

            Token.MUL -> {
                if (compilerEnv.xmlAvailable && compilerEnv.languageVersion < Context.VERSION_ES6) {
                    // Handles: *, *::name, *::*, *::[expr]
                    saveNameTokenData(ts.tokenBeg, "*", lineNumber(), columnNumber())
                    ref = propertyName(-1, memberTypeFlags)
                } else {
                    reportError("msg.no.name.after.dot")
                    return makeErrorNode()
                }
            }

            Token.XMLATTR -> {
                if (compilerEnv.xmlAvailable && compilerEnv.languageVersion < Context.VERSION_ES6) {
                    // Handles: @attr, @ns::attr, @ns::*, @::attr, @::*, @*, @*::attr, @*::*
                    ref = attributeAccess()
                } else {
                    reportError("msg.no.name.after.dot")
                    return makeErrorNode()
                }
            }

            Token.RESERVED -> {
                saveNameTokenData(ts.tokenBeg, ts.string, lineNumber(), columnNumber())
                ref = propertyName(-1, memberTypeFlags)
            }

            Token.LB -> {
                if (tt == Token.QUESTION_DOT) {
                    // a ?.[ expr ]
                    consumeToken()
                    val g = makeElemGet(pn, ts.tokenBeg)
                    g.type = Token.QUESTION_DOT
                    return g
                } else {
                    reportError("msg.no.name.after.dot")
                    return makeErrorNode()
                }
            }

            Token.LP -> {
                if (tt == Token.QUESTION_DOT) {
                    // A function call such as f?.()
                    return makeFunctionCall(pn, pn.position, isOptionalChain)
                } else {
                    reportError("msg.no.name.after.dot")
                    return makeErrorNode()
                }
            }

            else -> {
                if (compilerEnv.reservedKeywordAsIdentifier) {
                    // Allow keywords as property names, e.g. ({if: 1})
                    val name = Token.keywordToName(token)
                    if (name != null) {
                        saveNameTokenData(ts.tokenBeg, name, lineNumber(), columnNumber())
                        ref = propertyName(-1, memberTypeFlags)
                    } else {
                        reportError("msg.no.name.after.dot")
                        return makeErrorNode()
                    }
                } else {
                    reportError("msg.no.name.after.dot")
                    return makeErrorNode()
                }
            }
        }

        // KMP: upstream builds an XmlMemberGet when ref is an XmlRef. E4X is out of scope, so
        // propertyName never returns one and a PropertyGet is always the right node.
        val result: InfixExpression = PropertyGet()
        if (tt == Token.QUESTION_DOT) {
            result.type = Token.QUESTION_DOT
        }
        val pos = pn.position
        result.position = pos
        result.length = getNodeEnd(ref) - pos
        result.operatorPosition = dotPos - pos
        result.setLineColumnNumber(lineno, column)
        result.left = pn // do this after setting the position
        result.right = ref
        return result
    }

    private fun makeElemGet(pn: AstNode, lb: Int): ElementGet {
        val pos = pn.position
        val expr = allowingIn { expr(false) }
        var end = getNodeEnd(expr)
        var rb = -1
        if (mustMatchToken(Token.RB, "msg.no.bracket.index", true)) {
            rb = ts.tokenBeg
            end = ts.tokenEnd
        }
        val g = ElementGet(pos, end - pos)
        g.target = pn
        g.element = expr
        g.setParens(lb, rb)
        return g
    }

    /**
     * KMP: E4X attribute expressions such as `@attr` and `@ns::*` are out of scope, so
     * this reports the syntax as unavailable instead of parsing it.
     */
    private fun attributeAccess(): AstNode {
        nextToken()
        reportError("msg.XML.not.available")
        return makeErrorNode()
    }

    /**
     * Checks whether `::` follows the name, in which case it becomes a qualified name.
     *
     * @param atPos a natural number when an '@' token was just read, else -1
     * @param memberTypeFlags flags tracking whether this is a '.' or '..' child
     * @return a [Name] for a plain name. KMP: upstream returns an XmlRef for a qualified name,
     *     an attribute access or a '..' child; E4X is out of scope, so those report an error and
     *     return an error node.
     */
    private fun propertyName(atPos: Int, memberTypeFlags: Int): AstNode {
        var name = createNameNode(true, currentToken)
        var ns: Name? = null

        if (matchToken(Token.COLONCOLON, true)) {
            ns = name

            when (val nt = nextToken()) {
                // Handles name::name
                Token.NAME -> name = createNameNode()

                Token.RESERVED -> {
                    saveNameTokenData(ts.tokenBeg, ts.string, lineNumber(), columnNumber())
                    name = createNameNode(false, -1)
                }

                Token.MUL -> {
                    saveNameTokenData(ts.tokenBeg, "*", lineNumber(), columnNumber())
                    name = createNameNode(false, -1)
                }

                // Handles name::[expr] or *::[expr]
                Token.LB -> return xmlElemRef()

                else -> {
                    if (compilerEnv.reservedKeywordAsIdentifier) {
                        // Allow keywords as property names, e.g. ({if: 1})
                        val realName = Token.keywordToName(nt)
                        saveNameTokenData(ts.tokenBeg, realName, lineNumber(), columnNumber())
                        name = createNameNode(false, -1)
                    } else {
                        reportError("msg.no.name.after.coloncolon")
                        return makeErrorNode()
                    }
                }
            }
        }

        if (ns == null && memberTypeFlags == 0 && atPos == -1) {
            return name
        }

        // KMP: an XmlPropRef would go here. E4X is out of scope.
        reportError("msg.XML.not.available")
        return makeErrorNode()
    }

    /**
     * KMP: the `[expr]` portion of an E4X element reference is out of scope.
     */
    private fun xmlElemRef(): AstNode {
        reportError("msg.XML.not.available")
        return makeErrorNode()
    }

    private fun destructuringAssignExpr(): AstNode = inPattern {
        patternPossible = true
        assignExpr()
    }

    private fun destructuringPrimaryExpr(): AstNode {
        val pattern = inPattern { primaryExpr() }
        // IRFactory declares the names of most patterns, too late for this.
        if (!undefinedMayBeShadowed) {
            val names = ArrayList<String>()
            boundNames(pattern, names)
            if ("undefined" in names) undefinedMayBeShadowed = true
        }
        return pattern
    }

    /** Parses what is a pattern for sure, so its shorthand defaults are in their place. */
    private inline fun inPattern(parse: () -> AstNode): AstNode {
        val saved = inDestructuringAssignment
        val savedCover = coverInitializer
        inDestructuringAssignment = true
        try {
            return parse()
        } finally {
            inDestructuringAssignment = saved
            coverInitializer = savedCover
        }
    }

    private fun primaryExpr(): AstNode {
        val ttFlagged = peekFlaggedToken()
        val tt = ttFlagged and CLEAR_TI_MASK

        // The tokens that start no nested expression are out of line, so that the frame every
        // level of parentheses leaves on the stack stays small: a debug native build gives every
        // local of a function its own stack slot, and the main thread of Windows has 1 MB (#139).
        when (tt) {
            Token.FUNCTION -> {
                consumeToken()
                return function(FunctionNode.FUNCTION_EXPRESSION)
            }

            Token.LB -> {
                consumeToken()
                return allowingIn { arrayLiteral() }
            }

            Token.LC -> {
                consumeToken()
                return allowingIn { objectLiteral() }
            }

            Token.LET -> {
                if (compilerEnv.languageVersion >= Context.VERSION_ES6) reportError("msg.reserved.id", "let")
                consumeToken()
                return let(false, ts.tokenBeg)
            }

            Token.LP -> {
                consumeToken()
                return parenExpr()
            }

            Token.XMLATTR -> {
                consumeToken()
                mustHaveXML()
                return attributeAccess()
            }

            Token.NAME -> {
                consumeToken()
                return name(ttFlagged, tt)
            }

            Token.NUMBER, Token.BIGINT -> {
                consumeToken()
                return createNumericLiteral(tt, false)
            }

            Token.STRING -> {
                consumeToken()
                return createStringLiteral()
            }

            Token.CLASS -> {
                consumeToken()
                return classDefinition(false)
            }

            Token.TEMPLATE_LITERAL -> {
                consumeToken()
                return allowingIn { templateLiteral(false) }
            }

            else -> return primaryToken(tt)
        }
    }

    /** A [primaryExpr] that starts no nested expression: a literal, a keyword or an error. */
    private fun primaryToken(tt: Int): AstNode {
        val pos: Int
        val end: Int

        when (tt) {
            Token.DIV, Token.ASSIGN_DIV -> {
                consumeToken()
                // Got / or /=, which in this context means a regexp.
                ts.readRegExp(tt)
                lastTokenEnd = ts.tokenEnd
                pos = ts.tokenBeg
                end = ts.tokenEnd
                val re = RegExpLiteral(pos, end - pos)
                re.value = ts.string
                re.flags = ts.readAndClearRegExpFlags()
                re.setLineColumnNumber(lineNumber(), columnNumber())
                return re
            }

            Token.NULL, Token.THIS, Token.FALSE, Token.TRUE -> {
                consumeToken()
                pos = ts.tokenBeg
                end = ts.tokenEnd
                val keywordLiteral = KeywordLiteral(pos, end - pos, tt)
                keywordLiteral.setLineColumnNumber(lineNumber(), columnNumber())
                return keywordLiteral
            }

            Token.SUPER -> {
                consumeToken()
                pos = ts.tokenBeg
                end = ts.tokenEnd
                val lineno = lineNumber()
                val column = columnNumber()
                // `super` is only ever the start of a call, a property access or an element access
                // (ECMAScript 2015, 12.3.5 and 12.3.7). The call belongs in a derived class
                // constructor, the accesses in a method, including the ones of a class.
                when (peekToken()) {
                    Token.LP -> if (!superCallAllowed) reportError("msg.super.call")
                    Token.DOT, Token.LB, Token.QUESTION_DOT -> {
                        if (!(((insideFunctionParams() || insideFunctionBody()) && insideMethod) || compilerEnv.allowSuper)) {
                            reportError("msg.super.shorthand.function")
                        }
                    }
                    else -> reportError("msg.super.alone")
                }
                val keywordLiteral = KeywordLiteral(pos, end - pos, tt)
                keywordLiteral.setLineColumnNumber(lineno, column)
                return keywordLiteral
            }

            Token.RESERVED -> {
                consumeToken()
                if (ts.string == "import" && !ts.identifierEscaped && compilerEnv.languageVersion >= Context.VERSION_ES6) return importExpression()
                reportError("msg.reserved.id", ts.string)
            }

            Token.ERROR -> {
                consumeToken()
                // The scanner or one of its subroutines already reported the error.
            }

            Token.EOF -> {
                consumeToken()
                reportError("msg.unexpected.eof")
            }

            else -> {
                consumeToken()
                reportError("msg.syntax")
            }
        }
        // Should only be reachable in IDE or error-recovery mode.
        consumeToken()
        return makeErrorNode()
    }

    /**
     * Runs [block] with the `in` operator back on. Only the bare expression of a `for` head loses
     * it: anything between brackets, braces or backquotes takes it again (ECMAScript 2015, 12.2:
     * ArrayLiteral, ObjectLiteral, ComputedPropertyName and TemplateLiteral are all `[+In]`).
     */
    private inline fun <T> allowingIn(block: () -> T): T {
        val wasInForInit = inForInit
        inForInit = false
        try {
            return block()
        } finally {
            inForInit = wasInForInit
        }
    }

    private fun parenExpr(): AstNode {
        val wasInForInit = inForInit
        inForInit = false
        try {
            val jsdocNode = getAndResetJsDoc()
            val lineno = lineNumber()
            val column = columnNumber()
            val begin = ts.tokenBeg
            val es6 = compilerEnv.languageVersion >= Context.VERSION_ES6
            val e = if (peekToken() == Token.RP) EmptyExpression(begin) else expr(true, allowRest = es6)
            return parenExprTail(e, begin, lineno, column, jsdocNode)
        } finally {
            inForInit = wasInForInit
        }
    }

    /**
     * The rest of [parenExpr] after the expression [e] in the parentheses, which still runs with
     * the `in` operator on. It is out of line as [exprTail] is.
     */
    private fun parenExprTail(e: AstNode, begin: Int, lineno: Int, column: Int, firstJsDoc: Comment?): AstNode {
        var jsdocNode = firstJsDoc
        if (peekToken() == Token.FOR && compilerEnv.languageVersion < Context.VERSION_ES6) {
            return generatorExpression(e, begin)
        }
        mustMatchToken(Token.RP, "msg.no.paren", true)
        // A rest element makes the list arrow parameters, so an arrow has to follow, on the
        // same line.
        if (endsInRest(e) && peekTokenOrEOL() != Token.ARROW) {
            reportError("msg.syntax")
            return makeErrorNode()
        }

        val length = ts.tokenEnd - begin

        val hasTrailingComma = e.getIntProp(Node.TRAILING_COMMA, 0) == 1
        if ((hasTrailingComma || coverInitializer >= 0 || e.type == Token.EMPTY) &&
            peekToken() != Token.ARROW
        ) {
            reportError("msg.syntax")
            return makeErrorNode()
        }

        val pn = ParenthesizedExpression(begin, length, e)
        pn.setLineColumnNumber(lineno, column)
        if (jsdocNode == null) {
            jsdocNode = getAndResetJsDoc()
        }
        if (jsdocNode != null) {
            pn.jsDocNode = jsdocNode
        }
        if (hasTrailingComma) {
            pn.putIntProp(Node.TRAILING_COMMA, 1)
        }
        return pn
    }

    private fun name(ttFlagged: Int, tt: Int): AstNode {
        val nameString = ts.string
        val namePos = ts.tokenBeg
        val nameLineno = lineNumber()
        val nameColumn = columnNumber()
        rejectEscapedReservedWord(namePos, nameString)
        val nameEscaped = ts.escapedNames.contains(namePos)
        if (0 != (ttFlagged and TI_CHECK_LABEL) && peekToken() == Token.COLON) {
            // Do not consume the colon: it is the unwind indicator that returns to
            // statementHelper.
            val label = Label(namePos, ts.tokenEnd - namePos)
            label.name = nameString
            label.setLineColumnNumber(lineNumber(), columnNumber())
            return label
        }
        // An unescaped `async` with no line break after it starts an async function expression,
        // the head of an async arrow function, or a call of something named async, which a `=>`
        // after it turns into an async arrow head (ECMAScript 2017, 12.3 and 14.7).
        var asyncArrowHead = false
        if ("async" == nameString && !nameEscaped && compilerEnv.languageVersion >= Context.VERSION_ES6) {
            when (peekTokenOrEOL()) {
                Token.FUNCTION -> {
                    consumeToken()
                    return function(FunctionNode.FUNCTION_EXPRESSION, false, isAsync = true, asyncStart = namePos)
                }
                // The head of `for await (async of x)` is a plain name.
                Token.NAME -> if (!(forAwaitHead && ts.string == "of" && !ts.identifierEscaped)) return asyncArrowParameter(namePos)
                Token.LP -> asyncArrowHead = true
            }
        }
        // Not a label. Peeking the next token to check for a colon has clobbered ts.tokenBeg and
        // ts.tokenEnd, so the name bounds go into instance vars that createNameNode reads.
        saveNameTokenData(namePos, nameString, nameLineno, nameColumn)

        // A class field initializer or static block has no arguments of its own to show
        // (ECMAScript 2022, 15.7.1, ContainsArguments).
        if (inClassInitializer && "arguments" == nameString) reportError("msg.class.init.arguments")

        val pn = if (compilerEnv.xmlAvailable) propertyName(-1, 0) else createNameNode(true, Token.NAME)
        if (asyncArrowHead) pn.putIntProp(Node.ASYNC_ARROW_PROP, namePos)
        return pn
    }

    /**
     * The `x` of `async x => ...`, the one parameter of an async arrow function, marked with the
     * position of its `async` for [assignExpr] to build the function from. No line break may come
     * before the `=>` (ECMAScript 2017, 14.7).
     */
    private fun asyncArrowParameter(asyncStart: Int): AstNode {
        consumeToken()
        val param = rejectEscapedReservedWord(createNameNode(true, Token.NAME))
        if (peekTokenOrEOL() != Token.ARROW) {
            reportError("msg.syntax")
            return makeErrorNode()
        }
        param.putIntProp(Node.ASYNC_ARROW_PROP, asyncStart)
        return param
    }

    /**
     * Where the `async` of an async arrow head begins, if [pn], just followed by `=>`, is one:
     * `async x` or a plain call `async(...)` with no line break after the `async`. Otherwise -1.
     */
    private fun asyncArrowStart(pn: AstNode): Int {
        if (pn is Name) return pn.getIntProp(Node.ASYNC_ARROW_PROP, -1)
        if (pn is FunctionCall && pn !is NewExpression && !pn.isOptionalCall) {
            val target = pn.target
            if (target is Name) return target.getIntProp(Node.ASYNC_ARROW_PROP, -1)
        }
        return -1
    }

    /** May return an [ArrayLiteral] or an [ArrayComprehension]. */
    private fun arrayLiteral(): AstNode {
        if (currentToken != Token.LB) codeBug()
        val pos = ts.tokenBeg
        var end = ts.tokenEnd
        val lineno = lineNumber()
        val column = columnNumber()
        val elements = mutableListOf<AstNode>()
        val pn = ArrayLiteral(pos)
        var afterLbOrComma = true
        var afterComma = -1
        var skipCount = 0
        while (true) {
            val tt = peekToken()
            if (tt == Token.COMMA) {
                consumeToken()
                afterComma = ts.tokenEnd
                if (!afterLbOrComma) {
                    afterLbOrComma = true
                } else {
                    elements.add(EmptyExpression(ts.tokenBeg, 1))
                    skipCount++
                }
            } else if (tt == Token.COMMENT) {
                consumeToken()
            } else if (tt == Token.RB) {
                consumeToken()
                // "for ([a,] in obj)" is legal but "for ([a] in obj)" is not, since that supplies
                // both key and value. The trick is that [a,] and [a] are equivalent in other array
                // literal contexts, so a special length is computed just for destructuring.
                end = ts.tokenEnd
                pn.destructuringLength = elements.size + (if (afterLbOrComma) 1 else 0)
                pn.skipCount = skipCount
                if (afterComma != -1) warnTrailingComma(pos, elements, afterComma)
                break
            } else if (tt == Token.FOR && !afterLbOrComma && elements.size == 1 &&
                compilerEnv.languageVersion < Context.VERSION_ES6
            ) {
                return arrayComprehension(elements[0], pos)
            } else if (tt == Token.EOF) {
                reportError("msg.no.bracket.arg")
                break
            } else {
                if (!afterLbOrComma) {
                    reportError("msg.no.bracket.arg")
                }
                val element: AstNode
                if (tt == Token.DOTDOTDOT &&
                    compilerEnv.languageVersion >= Context.VERSION_ES6
                ) {
                    consumeToken()
                    val spreadPos = ts.tokenBeg
                    val spreadLineno = lineNumber()
                    val spreadColumn = columnNumber()
                    patternPossible = true
                    val exprNode = assignExpr()
                    val spread = Spread(spreadPos, ts.tokenEnd - spreadPos)
                    spread.setLineColumnNumber(spreadLineno, spreadColumn)
                    spread.expression = exprNode
                    element = spread
                } else {
                    patternPossible = true
                    element = assignExpr()
                }
                elements.add(element)
                afterLbOrComma = false
                afterComma = -1
            }
        }
        for (e in elements) {
            pn.addElement(e)
        }
        pn.length = end - pos
        pn.setLineColumnNumber(lineno, column)
        return pn
    }

    /**
     * Parses a JavaScript 1.7 array comprehension.
     *
     * @param result the first expression after the opening left bracket
     * @param pos start of the LB token that begins the comprehension
     */
    private fun arrayComprehension(result: AstNode, pos: Int): AstNode {
        val loops = mutableListOf<ArrayComprehensionLoop>()
        while (peekToken() == Token.FOR) {
            loops.add(arrayComprehensionLoop())
        }
        var ifPos = -1
        var data: ConditionData? = null
        if (peekToken() == Token.IF) {
            consumeToken()
            ifPos = ts.tokenBeg - pos
            data = condition()
        }
        mustMatchToken(Token.RB, "msg.no.bracket.arg", true)
        val pn = ArrayComprehension(pos, ts.tokenEnd - pos)
        pn.result = result
        pn.setLoops(loops)
        if (data != null) {
            pn.ifPosition = ifPos
            pn.filter = data.condition
            pn.filterLp = data.lp - pos
            pn.filterRp = data.rp - pos
        }
        return pn
    }

    private fun arrayComprehensionLoop(): ArrayComprehensionLoop {
        if (nextToken() != Token.FOR) codeBug()
        val pos = ts.tokenBeg
        var eachPos = -1
        var lp = -1
        var rp = -1
        var inPos = -1
        var isForOf = false
        val pn = ArrayComprehensionLoop(pos)

        pushScope(pn)
        try {
            if (matchToken(Token.NAME, true)) {
                if ("each" == ts.string) {
                    eachPos = ts.tokenBeg - pos
                } else {
                    reportError("msg.no.paren.for")
                }
            }
            if (mustMatchToken(Token.LP, "msg.no.paren.for", true)) {
                lp = ts.tokenBeg - pos
            }

            var iter: AstNode? = null
            when (peekToken()) {
                Token.LB, Token.LC -> {
                    // Handle a destructuring assignment.
                    iter = destructuringPrimaryExpr()
                    markDestructuring(iter)
                }
                Token.NAME -> {
                    consumeToken()
                    iter = createNameNode()
                }
                else -> reportError("msg.bad.var")
            }

            // Define it as a let, so the variable scope stays inside the comprehension.
            if (iter!!.type == Token.NAME) {
                defineSymbol(Token.LET, ts.string, true)
            }

            when (nextToken()) {
                Token.IN -> inPos = ts.tokenBeg - pos
                Token.NAME -> {
                    if ("of" == ts.string) {
                        if (eachPos != -1) {
                            reportError("msg.invalid.for.each")
                        }
                        inPos = ts.tokenBeg - pos
                        isForOf = true
                    } else {
                        reportError("msg.in.after.for.name")
                    }
                }
                else -> reportError("msg.in.after.for.name")
            }
            val obj = expr(false)
            if (mustMatchToken(Token.RP, "msg.no.paren.for.ctrl", true)) rp = ts.tokenBeg - pos

            pn.length = ts.tokenEnd - pos
            pn.iterator = iter
            pn.iteratedObject = obj
            pn.inPosition = inPos
            pn.eachPosition = eachPos
            pn.isForEach = eachPos != -1
            pn.setParens(lp, rp)
            pn.isForOf = isForOf
            return pn
        } finally {
            popScope()
        }
    }

    private fun generatorExpression(result: AstNode, pos: Int): AstNode =
        generatorExpression(result, pos, false)

    private fun generatorExpression(
        result: AstNode,
        pos: Int,
        inFunctionParams: Boolean,
    ): AstNode {
        val loops = mutableListOf<GeneratorExpressionLoop>()
        while (peekToken() == Token.FOR) {
            loops.add(generatorExpressionLoop())
        }
        var ifPos = -1
        var data: ConditionData? = null
        if (peekToken() == Token.IF) {
            consumeToken()
            ifPos = ts.tokenBeg - pos
            data = condition()
        }
        if (!inFunctionParams) {
            mustMatchToken(Token.RP, "msg.no.paren.let", true)
        }
        val pn = GeneratorExpression(pos, ts.tokenEnd - pos)
        pn.result = result
        pn.setLoops(loops)
        if (data != null) {
            pn.ifPosition = ifPos
            pn.filter = data.condition
            pn.filterLp = data.lp - pos
            pn.filterRp = data.rp - pos
        }
        return pn
    }

    private fun generatorExpressionLoop(): GeneratorExpressionLoop {
        if (nextToken() != Token.FOR) codeBug()
        val pos = ts.tokenBeg
        var lp = -1
        var rp = -1
        var inPos = -1
        val pn = GeneratorExpressionLoop(pos)

        pushScope(pn)
        try {
            if (mustMatchToken(Token.LP, "msg.no.paren.for", true)) {
                lp = ts.tokenBeg - pos
            }

            var iter: AstNode? = null
            when (peekToken()) {
                Token.LB, Token.LC -> {
                    // Handle a destructuring assignment.
                    iter = destructuringPrimaryExpr()
                    markDestructuring(iter)
                }
                Token.NAME -> {
                    consumeToken()
                    iter = createNameNode()
                }
                else -> reportError("msg.bad.var")
            }

            // Define it as a let, so the variable scope stays inside the comprehension.
            if (iter!!.type == Token.NAME) {
                defineSymbol(Token.LET, ts.string, true)
            }

            if (mustMatchToken(Token.IN, "msg.in.after.for.name", true)) inPos = ts.tokenBeg - pos
            val obj = expr(false)
            if (mustMatchToken(Token.RP, "msg.no.paren.for.ctrl", true)) rp = ts.tokenBeg - pos

            pn.length = ts.tokenEnd - pos
            pn.iterator = iter
            pn.iteratedObject = obj
            pn.inPosition = inPos
            pn.setParens(lp, rp)
            return pn
        } finally {
            popScope()
        }
    }

    /**
     * A class declaration binds its name in the enclosing block the way `let` does (ECMAScript
     * 2015, 13.1.3 and 14.5.15), so it becomes `let Name = class Name { ... }`, and the class keeps
     * a binding of its own for its body.
     */
    private fun classDeclaration(needsName: Boolean = true): AstNode {
        val pos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        val cls = classDefinition(true, needsName)
        val name = cls.className ?: return cls
        defineSymbol(Token.LET, name.identifier)
        val decl = VariableDeclaration(pos, getNodeEnd(cls) - pos)
        decl.type = Token.LET
        decl.isStatement = true
        val init = VariableInitializer(pos, getNodeEnd(cls) - pos)
        val target = Name(name.position, name.identifier!!)
        target.setLineColumnNumber(name.lineno, name.column)
        init.target = target
        init.initializer = cls
        init.setLineColumnNumber(lineno, column)
        decl.addVariable(init)
        decl.setLineColumnNumber(lineno, column)
        return decl
    }

    /**
     * Parses a class after its `class` keyword (ECMAScript 2015, 14.5; ECMAScript 2022, 15.7). The
     * whole class is strict mode code. The constructor, each method, each field initializer and
     * each static block become functions of their own, and a class without a constructor gets one
     * made up for it, which the runtime knows to only pass its arguments on.
     */
    private fun classDefinition(isStatement: Boolean, needsName: Boolean = isStatement): ClassNode {
        if (currentToken != Token.CLASS) codeBug()
        val pos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        val pn = ClassNode(pos)
        pn.setLineColumnNumber(lineno, column)
        pn.isStatement = isStatement

        val savedStrictMode = inUseStrictDirective
        inUseStrictDirective = true
        try {
            if (matchToken(Token.NAME, true)) {
                val name = rejectEscapedReservedWord(createNameNode(true, Token.NAME))
                val id = name.identifier
                if ("eval" == id || "arguments" == id) reportError("msg.bad.id.strict", id)
                pn.className = name
            } else if (needsName) {
                reportError("msg.class.name")
            }
            if (matchToken(Token.EXTENDS, true)) {
                val outerCover = openCover()
                pn.superClass = memberExpr(true).also { closeCover(it, outerCover) }
            }
            mustMatchToken(Token.LC, "msg.no.brace.class", true)
            val derived = pn.superClass != null
            var ctor: FunctionNode? = null
            // The heritage sees the private names of the enclosing classes; the body sees these too.
            val privateScope = PrivateNameScope(privateNameScope)
            privateNameScope = privateScope

            bodyLoop@ while (true) {
                var tt = peekToken()
                if (tt == Token.COMMENT) {
                    consumeToken()
                    continue
                }
                when (tt) {
                    Token.RC, Token.EOF, Token.ERROR -> break@bodyLoop
                    Token.SEMI -> {
                        consumeToken()
                        continue@bodyLoop
                    }
                }
                getAndResetJsDoc()
                val elementStart = ts.tokenBeg
                var isStatic = false
                if (isClassModifier(tt, "static")) {
                    consumeToken()
                    tt = peekToken()
                    if (tt == Token.LC) {
                        consumeToken()
                        pn.elements.add(ClassElement(ClassElement.STATIC_BLOCK, true, null, classStaticBlock()))
                        continue@bodyLoop
                    }
                    if (isClassElementNameEnd(tt)) {
                        // The element is named static.
                        pushBackName("static", elementStart)
                    } else {
                        isStatic = true
                    }
                }
                val methodStart = pendingClassElementName?.position ?: ts.tokenBeg
                var kind = ClassElement.METHOD
                var isGenerator = false
                var isAsync = false
                tt = peekToken()
                if (pendingClassElementName == null && isClassModifier(tt, "async") &&
                    compilerEnv.languageVersion >= Context.VERSION_ES6
                ) {
                    val wordStart = ts.tokenBeg
                    consumeToken()
                    val next = peekFlaggedToken()
                    // `async` before a line break, or before what ends a name, names the element
                    // (ECMAScript 2017, 14.6: no LineTerminator after the `async` of a method).
                    if (isClassElementNameEnd(next and CLEAR_TI_MASK) || (next and TI_AFTER_EOL) != 0) {
                        pushBackName("async", wordStart)
                    } else {
                        isAsync = true
                    }
                    tt = peekToken()
                }
                if (pendingClassElementName != null) {
                    // The element is named by the word just read.
                } else if (tt == Token.MUL) {
                    consumeToken()
                    isGenerator = true
                } else if (!isAsync && (isClassModifier(tt, "get") || isClassModifier(tt, "set"))) {
                    val word = ts.string!!
                    val wordStart = ts.tokenBeg
                    consumeToken()
                    val next = peekFlaggedToken()
                    // `get` then a line break then `*a() {}` is a field named get: no accessor name
                    // starts with `*`, so a semicolon goes in at the line break.
                    if (isClassElementNameEnd(next and CLEAR_TI_MASK) ||
                        ((next and CLEAR_TI_MASK) == Token.MUL && (next and TI_AFTER_EOL) != 0)
                    ) {
                        pushBackName(word, wordStart)
                    } else {
                        kind = if (word == "get") ClassElement.GETTER else ClassElement.SETTER
                    }
                }
                val key = classElementName() ?: break@bodyLoop
                val keyName = staticClassElementName(key)
                val isPrivate = isPrivateNameNode(key)

                if (peekToken() == Token.LP) {
                    if (isPrivate) declarePrivateName(key as Name, kind, isStatic)
                    if (!isStatic && keyName == "constructor") {
                        if (kind != ClassElement.METHOD || isGenerator || isAsync) reportError("msg.class.special.ctor")
                        if (ctor != null) reportError("msg.class.dup.ctor")
                        val ctorKind = if (derived) FunctionNode.DERIVED_CLASS_CONSTRUCTOR else FunctionNode.BASE_CLASS_CONSTRUCTOR
                        ctor = function(FunctionNode.FUNCTION_EXPRESSION, true, methodStart, ctorKind)
                        continue@bodyLoop
                    }
                    if (isStatic && keyName == "prototype") reportError("msg.class.static.prototype")
                    val fn = function(FunctionNode.FUNCTION_EXPRESSION, true, methodStart, isGeneratorMethod = isGenerator, isAsync = isAsync)
                    when (kind) {
                        ClassElement.GETTER -> {
                            fn.setFunctionIsGetterMethod()
                            checkAccessorParams(fn, true)
                        }
                        ClassElement.SETTER -> {
                            fn.setFunctionIsSetterMethod()
                            checkAccessorParams(fn, false)
                        }
                        else -> {
                            fn.setFunctionIsNormalMethod()
                            if (isGenerator) fn.isES6Generator = true
                        }
                    }
                    fn.isShorthand = true
                    fn.isInStrictMode = true
                    pn.elements.add(ClassElement(kind, isStatic, key, fn))
                    continue@bodyLoop
                }

                // A field: neither an accessor nor a generator, and never named constructor, nor
                // prototype when static (ECMAScript 2022, 15.7.1).
                if (kind != ClassElement.METHOD || isGenerator || isAsync) reportError("msg.no.paren.parms")
                if (keyName == "constructor" || (isStatic && keyName == "prototype")) reportError("msg.class.field.name", keyName)
                if (isPrivate) declarePrivateName(key as Name, ClassElement.FIELD, isStatic)
                val initializer = if (matchToken(Token.ASSIGN, true)) classFieldInitializer() else null
                pn.elements.add(ClassElement(ClassElement.FIELD, isStatic, key, initializer))
                // A field ends at a semicolon, which a line break or the closing brace can stand in for.
                val ttFlagged = peekFlaggedToken()
                when (ttFlagged and CLEAR_TI_MASK) {
                    Token.SEMI -> consumeToken()
                    Token.RC -> {}
                    else -> if ((ttFlagged and TI_AFTER_EOL) == 0) reportError("msg.no.semi.class.field")
                }
            }

            mustMatchToken(Token.RC, "msg.no.brace.after.class", true)
            val end = ts.tokenEnd
            pn.length = end - pos
            leavePrivateNameScope(privateScope)
            pn.privateNames = privateScope.declared.keys.toList()

            val constructor = ctor ?: defaultClassConstructor(pos, derived)
            constructor.isInStrictMode = true
            constructor.isShorthand = false
            // A class constructor's source text is the whole class (ECMAScript 2022, 15.7.15).
            constructor.setRawSourceBounds(pos, end)
            pn.className?.let {
                val ctorName = Name(it.position, it.identifier!!)
                ctorName.setLineColumnNumber(it.lineno, it.column)
                constructor.functionName = ctorName
            }
            pn.constructor = constructor
            return pn
        } finally {
            inUseStrictDirective = savedStrictMode
        }
    }

    /**
     * The private names one class body declares, with what each is (getter, setter, anything
     * else, static), and the uses in it of names it may not declare itself, resolved when the
     * body ends, since a method can use a field declared after it.
     */
    private class PrivateNameScope(val parent: PrivateNameScope?) {
        val declared = LinkedHashMap<String, Int>()
        val unresolved = ArrayList<Name>()
    }

    private var privateNameScope: PrivateNameScope? = null

    private fun isPrivateNameNode(node: AstNode?): Boolean = node is Name && node.identifier?.startsWith('#') == true

    /**
     * Early errors of ECMAScript 2022, 15.7.1: no `#constructor`, and no name declared twice
     * unless as a getter and a setter that are both static or both not.
     */
    private fun declarePrivateName(key: Name, kind: Int, isStatic: Boolean) {
        val name = key.identifier!!
        if (name == "#constructor") {
            reportError("msg.class.private.constructor", key.position, key.length)
            return
        }
        val bits = when (kind) {
            ClassElement.GETTER -> 1
            ClassElement.SETTER -> 2
            else -> 4
        } or (if (isStatic) 8 else 0)
        val scope = privateNameScope!!
        val existing = scope.declared[name]
        if (existing == null) {
            scope.declared[name] = bits
            return
        }
        val accessorPair = (existing and 8) == (bits and 8) && ((existing or bits) and 7) == 3
        if (accessorPair) scope.declared[name] = existing or bits
        else reportError("msg.class.private.dup", name, key.position, key.length)
    }

    /** A use of a private name, which some enclosing class body has to declare. */
    private fun usePrivateName(node: Name) {
        val scope = privateNameScope
        if (scope != null) {
            scope.unresolved.add(node)
        } else if (compilerEnv.privateNames?.contains(node.identifier) != true) {
            reportError("msg.private.undeclared", node.identifier, node.position, node.length)
        }
    }

    private fun leavePrivateNameScope(scope: PrivateNameScope) {
        privateNameScope = scope.parent
        for (ref in scope.unresolved) {
            if (scope.declared.containsKey(ref.identifier)) continue
            val parent = scope.parent
            if (parent != null) {
                parent.unresolved.add(ref)
            } else if (compilerEnv.privateNames?.contains(ref.identifier) != true) {
                reportError("msg.private.undeclared", ref.identifier, ref.position, ref.length)
            }
        }
    }

    /** A private name token just read, as a [Name] whose identifier keeps its `#`. */
    private fun privateNameNode(): Name {
        val name = Name(ts.tokenBeg, ts.tokenEnd - ts.tokenBeg, ts.string!!)
        name.setLineColumnNumber(lineNumber(), columnNumber())
        return name
    }

    /** True when [tt] is the contextual word [word] at the start of a class element. */
    private fun isClassModifier(tt: Int, word: String): Boolean =
        (tt == Token.NAME || tt == Token.RESERVED) && word == ts.string && !ts.identifierEscaped

    /** True when [tt] ends a class element name, so a modifier word before it was the name. */
    private fun isClassElementNameEnd(tt: Int): Boolean =
        tt == Token.LP || tt == Token.ASSIGN || tt == Token.SEMI || tt == Token.RC

    /** Makes the modifier word just read the name of the class element, as in `static() {}` or `get = 1`. */
    private fun pushBackName(word: String, start: Int) {
        pendingClassElementName = Name(start, word).also { it.setLineColumnNumber(lineNumber(), columnNumber()) }
    }

    /** A name [pushBackName] left for [classElementName] to take. */
    private var pendingClassElementName: Name? = null

    /** The name of a class element: an identifier or reserved word, a string, a number or `[expr]`. */
    /**
     * Whether [tt] is the token of a word. Only such a token sets the scanner's string, which
     * otherwise still holds the word of an earlier token.
     */
    private fun isKeywordToken(tt: Int): Boolean = tt == Token.RESERVED || Token.keywordToName(tt) != null

    private fun classElementName(): AstNode? {
        pendingClassElementName?.let {
            pendingClassElementName = null
            return it
        }
        val tt = peekToken()
        when (tt) {
            Token.NAME -> {
                consumeToken()
                return createNameNode()
            }
            Token.PRIVATE_NAME -> {
                consumeToken()
                return privateNameNode()
            }
            Token.STRING -> {
                consumeToken()
                return createStringLiteral()
            }
            Token.NUMBER, Token.BIGINT -> {
                consumeToken()
                return createNumericLiteral(tt, true)
            }
            Token.LB -> {
                consumeToken()
                val pos = ts.tokenBeg
                val lineno = lineNumber()
                val column = columnNumber()
                val expr = allowingIn { assignExpr() }
                mustMatchToken(Token.RB, "msg.bad.prop", true)
                val key = ComputedPropertyKey(pos, ts.tokenEnd - pos)
                key.setLineColumnNumber(lineno, column)
                key.expression = expr
                return key
            }
            else -> {
                val word = ts.string
                if (word != null && isKeywordToken(tt)) {
                    // Any reserved word names a class element, e.g. `static if() {}`.
                    consumeToken()
                    return createNameNode(false, -1)
                }
                consumeToken()
                reportError("msg.bad.prop")
                return null
            }
        }
    }

    /** The property name a class element key spells out in the source, or null for a computed one. */
    private fun staticClassElementName(key: AstNode): String? = when (key) {
        is Name -> key.identifier
        is StringLiteral -> key.value
        else -> null
    }

    /**
     * A field initializer is a method of its own, called with the new object or the class as
     * `this`, whose body returns the initializer's value (ECMAScript 2022, 15.7.10).
     */
    private fun classFieldInitializer(): FunctionNode {
        val pos = ts.tokenEnd
        val fnNode = classInitializerFunction(pos)
        fnNode.isClassFieldInitializer = true
        val savedVars = PerFunctionVariables(fnNode)
        val saved = enterClassInitializer(false)
        ++nestingOfFunction
        try {
            val body = Block(pos)
            body.setLineColumnNumber(lineNumber(), columnNumber())
            val value = assignExpr()
            val ret = ReturnStatement(value.position, value.length, value)
            ret.setLineColumnNumber(value.lineno, value.column)
            body.addStatement(ret)
            body.length = getNodeEnd(value) - pos
            fnNode.body = body
            val end = getNodeEnd(value)
            fnNode.setRawSourceBounds(pos, end)
            fnNode.length = end - pos
        } finally {
            --nestingOfFunction
            leaveClassInitializer(saved)
            savedVars.restore()
        }
        fnNode.endLineno = lineNumber()
        return fnNode
    }

    /** A static block is a method of its own too, called once with the class as `this` (ECMAScript 2022, 15.7.11). */
    private fun classStaticBlock(): FunctionNode {
        val pos = ts.tokenBeg
        val fnNode = classInitializerFunction(pos)
        val savedVars = PerFunctionVariables(fnNode)
        val saved = enterClassInitializer(true)
        ++nestingOfFunction
        try {
            val body = Block(pos)
            body.setLineColumnNumber(lineNumber(), columnNumber())
            bodyLoop@ while (true) {
                val n: AstNode = when (peekToken()) {
                    Token.ERROR, Token.EOF, Token.RC -> break@bodyLoop
                    Token.COMMENT -> {
                        consumeToken()
                        lastScannedComment()
                    }
                    Token.FUNCTION -> {
                        consumeToken()
                        function(FunctionNode.FUNCTION_STATEMENT)
                    }
                    Token.NAME -> if (asyncFunctionFollows()) asyncFunction(FunctionNode.FUNCTION_STATEMENT) else statementListItem()
                    else -> statementListItem()
                }
                body.addStatement(n)
            }
            mustMatchToken(Token.RC, "msg.no.brace.after.body", true)
            val end = ts.tokenEnd
            body.length = end - pos
            fnNode.body = body
            fnNode.setRawSourceBounds(pos, end)
            fnNode.length = end - pos
        } finally {
            --nestingOfFunction
            leaveClassInitializer(saved)
            savedVars.restore()
        }
        fnNode.endLineno = lineNumber()
        return fnNode
    }

    private fun classInitializerFunction(pos: Int): FunctionNode {
        val fnNode = FunctionNode(pos)
        fnNode.functionType = FunctionNode.FUNCTION_EXPRESSION
        fnNode.isMethodDefinition = true
        fnNode.isShorthand = true
        fnNode.isInStrictMode = true
        fnNode.sourceName = sourceURI
        fnNode.setLineColumnNumber(lineNumber(), columnNumber())
        return fnNode
    }

    /** Sets up the parser for a class initializer, and returns what [leaveClassInitializer] puts back. */
    private fun enterClassInitializer(staticBlock: Boolean): Int {
        var saved = 0
        if (insideMethod) saved = saved or 1
        if (superCallAllowed) saved = saved or 2
        if (newTargetAllowed) saved = saved or 4
        if (inClassInitializer) saved = saved or 8
        if (inStaticBlock) saved = saved or 16
        saved = saved or (awaitContext shl 5)
        insideMethod = true
        superCallAllowed = false
        newTargetAllowed = true
        inClassInitializer = true
        inStaticBlock = staticBlock
        // A field initializer takes `await` as a name, as V8 does, and a static block reserves
        // it (ECMAScript 2022, 15.7.1).
        awaitContext = if (staticBlock) AWAIT_IN_STATIC_BLOCK else awaitOutsideAsync
        return saved
    }

    private fun leaveClassInitializer(saved: Int) {
        insideMethod = (saved and 1) != 0
        superCallAllowed = (saved and 2) != 0
        newTargetAllowed = (saved and 4) != 0
        inClassInitializer = (saved and 8) != 0
        inStaticBlock = (saved and 16) != 0
        awaitContext = saved shr 5
    }

    /**
     * The constructor a class without one gets (ECMAScript 2022, 15.7.14, step 14): an empty
     * body, which the runtime runs as `constructor(...args) { super(...args); }` for a derived
     * class without going through the array iterator.
     */
    private fun defaultClassConstructor(pos: Int, derived: Boolean): FunctionNode {
        val fnNode = FunctionNode(pos)
        fnNode.functionType = FunctionNode.FUNCTION_EXPRESSION
        fnNode.isMethodDefinition = true
        fnNode.classConstructorKind = if (derived) FunctionNode.DERIVED_CLASS_CONSTRUCTOR else FunctionNode.BASE_CLASS_CONSTRUCTOR
        fnNode.isDefaultClassConstructor = true
        fnNode.sourceName = sourceURI
        fnNode.setLineColumnNumber(lineNumber(), columnNumber())
        val body = Block(pos)
        body.setLineColumnNumber(lineNumber(), columnNumber())
        fnNode.body = body
        fnNode.endLineno = lineNumber()
        return fnNode
    }

    private fun objectLiteral(): ObjectLiteral {
        val pos = ts.tokenBeg
        val lineno = lineNumber()
        val column = columnNumber()
        var afterComma = -1
        val elems = mutableListOf<AbstractObjectProperty>()
        var getterNames: MutableSet<String>? = null
        var setterNames: MutableSet<String>? = null
        if (this.inUseStrictDirective) {
            getterNames = HashSet()
            setterNames = HashSet()
        }
        val objJsdocNode = getAndResetJsDoc()
        var commaAfterSpread = false
        var setsPrototype = false
        commaLoop@ while (true) {
            var propertyName: String? = null
            var entryKind = PROP_ENTRY
            var isAsyncMethod = false
            var tt = peekToken()
            val jsdocNode = getAndResetJsDoc()
            if (tt == Token.COMMENT) {
                consumeToken()
                tt = peekUntilNonComment(tt)
            }
            if (tt == Token.RC) {
                if (afterComma != -1) warnTrailingComma(pos, elems, afterComma)
                break@commaLoop
            }
            var pname = objliteralProperty()
            val firstName = pname
            if (firstName == null) {
                reportError("msg.bad.prop")
            } else if (firstName is Spread) {
                val spreadExpr = firstName.expression
                if (spreadExpr is Name || spreadExpr is StringLiteral) {
                    // For complicated reasons, parsing a name does not advance the token.
                    spreadExpr.setLineColumnNumber(lineNumber(), columnNumber())
                }

                elems.add(SpreadObjectProperty(firstName))
            } else {
                propertyName = ts.string
                val ppos = ts.tokenBeg
                consumeToken()
                if (firstName is Name || firstName is StringLiteral) {
                    // For complicated reasons, parsing a name does not advance the token.
                    firstName.setLineColumnNumber(lineNumber(), columnNumber())
                } else if (firstName is GeneratorMethodDefinition) {
                    // Same as above.
                    firstName.methodName!!.setLineColumnNumber(lineNumber(), columnNumber())
                }

                // This path handles both a destructuring object literal such as
                // var {get, b} = {get: 1, b: 2};
                // and a getter such as
                // var x = {get 1() { return 2; };
                // so a whitelist of tokens tells the first case apart. Because of keywords the
                // second case can run to many tokens.
                val peeked = peekToken()
                if (peeked != Token.COMMA && peeked != Token.COLON && peeked != Token.RC) {
                    if (peeked == Token.ASSIGN) {
                        // An object literal with a destructuring assignment and a default value.
                        if (coverInitializer < 0) coverInitializer = firstName.position
                        if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
                            elems.add(plainProperty(firstName, tt))
                            if (matchToken(Token.COMMA, true)) {
                                continue@commaLoop
                            } else {
                                break@commaLoop
                            }
                        } else {
                            reportError("msg.default.args")
                        }
                    } else if (peeked == Token.LP) {
                        entryKind = METHOD_ENTRY
                    } else if (firstName.type == Token.NAME && !ts.escapedNames.contains(firstName.position)) {
                        if ("get" == propertyName) {
                            entryKind = GET_ENTRY
                        } else if ("set" == propertyName) {
                            entryKind = SET_ENTRY
                        } else if ("async" == propertyName &&
                            compilerEnv.languageVersion >= Context.VERSION_ES6 &&
                            peekTokenOrEOL() != Token.EOL
                        ) {
                            // An async method, with no line break after its `async`
                            // (ECMAScript 2017, 14.6).
                            isAsyncMethod = true
                            entryKind = METHOD_ENTRY
                        }
                    }
                    if (entryKind == GET_ENTRY || entryKind == SET_ENTRY || isAsyncMethod) {
                        pname = objliteralProperty()
                        if (pname == null) {
                            reportError("msg.bad.prop")
                        }
                        consumeToken()
                    }
                    val methodName = pname
                    if (methodName == null) {
                        propertyName = null
                    } else {
                        propertyName = ts.string
                        // A shorthand method definition. Its source text starts at the `get`,
                        // `set`, `*` or `[` before its name, if there is one.
                        val sourceStart = if (firstName is GeneratorMethodDefinition || firstName is ComputedPropertyKey) firstName.position else ppos
                        val objectProp =
                            methodDefinition(
                                ppos,
                                methodName,
                                entryKind,
                                methodName is GeneratorMethodDefinition,
                                true,
                                sourceStart,
                                isAsyncMethod,
                            )
                        methodName.jsDocNode = jsdocNode
                        elems.add(objectProp)
                    }
                } else {
                    firstName.jsDocNode = jsdocNode
                    val property = plainProperty(firstName, tt)
                    elems.add(property)
                    if (property.setsPrototype) {
                        // Two of them are allowed in a pattern only (ECMA-262, B.3.1).
                        if (setsPrototype && coverInitializer < 0) coverInitializer = firstName.position
                        setsPrototype = true
                    }
                }
                if (pname is GeneratorMethodDefinition && entryKind != METHOD_ENTRY) {
                    reportError("msg.bad.prop")
                }
            }

            if (this.inUseStrictDirective &&
                propertyName != null &&
                pname !is ComputedPropertyKey &&
                compilerEnv.languageVersion < Context.VERSION_ES6
            ) {
                when (entryKind) {
                    PROP_ENTRY, METHOD_ENTRY -> {
                        if (getterNames!!.contains(propertyName) ||
                            setterNames!!.contains(propertyName)
                        ) {
                            addError("msg.dup.obj.lit.prop.strict", propertyName)
                        }
                        getterNames.add(propertyName)
                        setterNames!!.add(propertyName)
                    }
                    GET_ENTRY -> {
                        if (getterNames!!.contains(propertyName)) {
                            addError("msg.dup.obj.lit.prop.strict", propertyName)
                        }
                        getterNames.add(propertyName)
                    }
                    SET_ENTRY -> {
                        if (setterNames!!.contains(propertyName)) {
                            addError("msg.dup.obj.lit.prop.strict", propertyName)
                        }
                        setterNames.add(propertyName)
                    }
                }
            }

            // Eat any dangling jsdoc in the property.
            getAndResetJsDoc()

            if (matchToken(Token.COMMA, true)) {
                afterComma = ts.tokenEnd
                commaAfterSpread = elems.lastOrNull() is SpreadObjectProperty
            } else {
                break@commaLoop
            }
        }

        mustMatchToken(Token.RC, "msg.no.brace.prop", true)
        val pn = ObjectLiteral(pos, ts.tokenEnd - pos)
        pn.hasCommaAfterSpread = commaAfterSpread
        if (objJsdocNode != null) {
            pn.jsDocNode = objJsdocNode
        }
        pn.setElements(elems)
        pn.setLineColumnNumber(lineno, column)
        return pn
    }

    private fun objliteralProperty(): AstNode? {
        val pname: AstNode
        when (val tt = peekToken()) {
            Token.NAME -> pname = createNameNode()

            Token.STRING -> pname = createStringLiteral()

            Token.NUMBER, Token.BIGINT -> pname = createNumericLiteral(tt, true)

            Token.DOTDOTDOT -> {
                if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
                    val pos = ts.tokenBeg
                    nextToken()
                    val lineno = lineNumber()
                    val column = columnNumber()

                    val exprNode = assignExpr()
                    val spread = Spread(pos, ts.tokenEnd - pos)
                    spread.setLineColumnNumber(lineno, column)
                    spread.expression = exprNode
                    pname = spread
                } else {
                    reportError("msg.bad.prop")
                    return null
                }
            }

            Token.LB -> {
                if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
                    val pos = ts.tokenBeg
                    nextToken()
                    val lineno = lineNumber()
                    val column = columnNumber()
                    val expr = assignExpr()
                    if (peekToken() != Token.RB) {
                        reportError("msg.bad.prop")
                    }
                    nextToken()

                    val key = ComputedPropertyKey(pos, ts.tokenEnd - pos)
                    key.setLineColumnNumber(lineno, column)
                    key.expression = expr
                    pname = key
                } else {
                    reportError("msg.bad.prop")
                    return null
                }
            }

            Token.MUL -> {
                if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
                    val pos = ts.tokenBeg
                    nextToken()
                    val lineno = lineNumber()
                    val column = columnNumber()
                    val inner = if (peekToken() == Token.MUL) null else objliteralProperty()
                    if (inner == null) {
                        reportError("msg.bad.prop")
                        return null
                    }

                    val def = GeneratorMethodDefinition(pos, ts.tokenEnd - pos, inner)
                    def.setLineColumnNumber(lineno, column)
                    pname = def
                } else {
                    reportError("msg.bad.prop")
                    return null
                }
            }

            else -> {
                if (compilerEnv.reservedKeywordAsIdentifier &&
                    isKeywordToken(tt) &&
                    TokenStream.isKeyword(
                        ts.string!!,
                        compilerEnv.languageVersion,
                        inUseStrictDirective,
                    )
                ) {
                    // Convert the keyword to a property name, e.g. ({if: 1})
                    pname = createNameNode()
                } else {
                    return null
                }
            }
        }

        return pname
    }

    private fun plainProperty(property: AstNode, ptt: Int): ObjectProperty {
        // Support |var {x, y} = o| as destructuring shorthand for |var {x: x, y: y} = o|, as
        // SpiderMonkey does since JS 1.8.
        val tt = peekToken()
        if ((tt == Token.COMMA || tt == Token.RC) &&
            ptt == Token.NAME &&
            compilerEnv.languageVersion >= Context.VERSION_1_8
        ) {
            if (!inDestructuringAssignment &&
                compilerEnv.languageVersion < Context.VERSION_ES6
            ) {
                reportError("msg.bad.object.init")
            }
            rejectEscapedReservedWord(property.position, property.string)
            val nn = Name(property.position, property.string!!)
            val pn = ObjectProperty()
            pn.setKeyAndValue(property, nn)
            return pn
        } else if (tt == Token.ASSIGN) {
            // Destructuring with defaults in an object literal: treat defaults as values.
            if (ptt != Token.NAME) reportError("msg.bad.prop")
            rejectEscapedReservedWord(property.position, property.string)
            val pn = ObjectProperty()
            consumeToken() // consume the '='
            val defaultValue = Assignment(property, assignExpr())
            defaultValue.type = Token.ASSIGN
            pn.setKeyAndValue(property, defaultValue)
            return pn
        }
        mustMatchToken(Token.COLON, "msg.no.colon.prop", true)
        val pn = ObjectProperty()
        patternPossible = true
        pn.setKeyAndValue(property, assignExpr())
        pn.setsPrototype = compilerEnv.languageVersion >= Context.VERSION_ES6 && property !is ComputedPropertyKey &&
            getPropKey(property) == "__proto__"
        return pn
    }

    private fun methodDefinition(
        pos: Int,
        propName: AstNode,
        entryKind: Int,
        isGenerator: Boolean,
        isShorthand: Boolean,
        sourceStart: Int,
        isAsync: Boolean = false,
    ): ObjectProperty {
        val fn = function(FunctionNode.FUNCTION_EXPRESSION, true, sourceStart, isGeneratorMethod = isGenerator, isAsync = isAsync)
        // The function name was already parsed, so fn should be anonymous.
        val name = fn.functionName
        if (name != null && name.length() != 0) {
            reportError("msg.bad.prop")
        }
        val pn = ObjectProperty(pos)
        when (entryKind) {
            GET_ENTRY -> {
                pn.setIsGetterMethod()
                fn.setFunctionIsGetterMethod()
                checkAccessorParams(fn, true)
            }
            SET_ENTRY -> {
                pn.setIsSetterMethod()
                fn.setFunctionIsSetterMethod()
                checkAccessorParams(fn, false)
            }
            METHOD_ENTRY -> {
                pn.setIsNormalMethod()
                fn.setFunctionIsNormalMethod()
                if (isGenerator) {
                    fn.isES6Generator = true
                }
                if (isShorthand) {
                    fn.isShorthand = true
                }
            }
        }
        val end = getNodeEnd(fn)
        pn.setKeyAndValue(propName, fn)
        pn.length = end - pos
        return pn
    }

    /**
     * A getter takes no parameter and a setter exactly one, which is no rest parameter
     * (ECMAScript 2015, 14.3.1). Upstream took any parameter list.
     */
    private fun checkAccessorParams(fn: FunctionNode, isGetter: Boolean) {
        if (isGetter) {
            if (fn.params.isNotEmpty()) reportError("msg.getter.params")
        } else if (fn.params.size != 1 || fn.hasRestParameter) {
            reportError("msg.setter.params")
        }
    }

    private fun createNameNode(): Name = createNameNode(false, Token.NAME)

    /**
     * Turns away a reserved word spelled with an escape, like `\u0069f`, where an identifier
     * belongs (ECMAScript 2015, 11.6.2). It scans as a name so that it can still name a property.
     */
    private fun rejectEscapedReservedWord(pos: Int, word: String?) {
        // A token after a directive may have been scanned before strict mode took effect.
        if ((word == "yield" || word == "let") && inUseStrictDirective && compilerEnv.languageVersion >= Context.VERSION_ES6) {
            reportError("msg.reserved.id", word)
        }
        if (inUseStrictDirective && compilerEnv.languageVersion >= Context.VERSION_ES6 && word in STRICT_RESERVED_WORDS) {
            reportError("msg.reserved.id", word!!)
        }
        if (ts.escapedReservedWords.contains(pos) ||
            ("yield" == word && ts.escapedNames.contains(pos) &&
                (currentScriptOrFn as? FunctionNode)?.isES6Generator == true)
        ) {
            reportError("msg.keyword.escaped", word ?: "")
        }
        // No identifier may be spelled `await` where it is the operator or reserved.
        if ("await" == word) {
            if (awaitContext != AWAIT_NAME) {
                reportError(if (ts.escapedNames.contains(pos)) "msg.keyword.escaped" else "msg.reserved.id", word)
            }
            lastAwaitNamePos = pos
        }
    }

    /**
     * Whether the name just peeked is the `async` of an async function declaration or expression:
     * not spelled with an escape, with `function` after it on the same line (ECMAScript 2017,
     * 14.7). Anywhere else `async` is a name.
     */
    private fun asyncFunctionFollows(): Boolean =
        compilerEnv.languageVersion >= Context.VERSION_ES6 &&
            "async" == ts.string && !ts.identifierEscaped && ts.functionFollowsOnSameLine(ts.tokenBeg + "async".length)

    private fun letDeclarationFollows(forHeader: Boolean = false): Boolean =
        compilerEnv.languageVersion >= Context.VERSION_ES6 && ts.string == "let" && !ts.identifierEscaped &&
            ts.lexicalBindingFollows(ts.tokenBeg + "let".length, forHeader || inStatementListItem)

    /** [rejectEscapedReservedWord] for a name node not yet placed in the tree, so still absolute. */
    private fun rejectEscapedReservedWord(name: Name): Name {
        rejectEscapedReservedWord(name.position, name.identifier)
        return name
    }

    /**
     * Creates a [Name] node from the token info of the last scanned name. Sometimes a name node
     * has to be synthesized, or the name token info was lost while peeking. When [token] is not
     * [Token.NAME] the saved instance vars are used instead.
     */
    private fun createNameNode(checkActivation: Boolean, token: Int): Name {
        var beg = ts.tokenBeg
        var s = ts.string
        var lineno = lineNumber()
        var column = columnNumber()
        if ("" != prevNameTokenString) {
            beg = prevNameTokenStart
            s = prevNameTokenString
            lineno = prevNameTokenLineno
            column = prevNameTokenColumn
            prevNameTokenStart = 0
            prevNameTokenString = ""
            prevNameTokenLineno = 0
            prevNameTokenColumn = 0
        }
        if (s == null) {
            if (compilerEnv.ideMode) {
                s = ""
            } else {
                codeBug()
            }
        }
        val name = Name(beg, s!!)
        name.setLineColumnNumber(lineno, column)
        if (checkActivation) {
            checkActivationName(s, token)
        }
        return name
    }

    /** Where the last string with an octal escape begins, which a "use strict" after it in the prologue forbids. */
    private var octalEscapePosition = -1

    private fun createStringLiteral(): StringLiteral {
        val pos = ts.tokenBeg
        val end = ts.tokenEnd
        val s = StringLiteral(pos, end - pos)
        s.setLineColumnNumber(lineNumber(), columnNumber())
        s.value = ts.string
        s.quoteCharacter = ts.quoteChar
        if (ts.stringHasOctalEscape && compilerEnv.languageVersion >= Context.VERSION_ES6) {
            if (inUseStrictDirective) reportError("msg.no.octal.escape.strict")
            octalEscapePosition = pos
        }
        return s
    }

    private fun templateLiteral(isTaggedLiteral: Boolean): AstNode {
        if (currentToken != Token.TEMPLATE_LITERAL) codeBug()
        val pos = ts.tokenBeg
        var end = ts.tokenEnd
        val lineno = lineNumber()
        val column = columnNumber()
        val elements = mutableListOf<AstNode>()
        val pn = TemplateLiteral(pos)

        var posChars = ts.tokenBeg + 1
        var tt = ts.readTemplateLiteral(isTaggedLiteral)
        while (tt == Token.TEMPLATE_LITERAL_SUBST) {
            elements.add(createTemplateLiteralCharacters(posChars))
            elements.add(expr(false))
            mustMatchToken(Token.RC, "msg.syntax", true)
            posChars = ts.tokenBeg + 1
            tt = ts.readTemplateLiteral(isTaggedLiteral)
        }
        if (tt == Token.ERROR) {
            return makeErrorNode()
        }
        elements.add(createTemplateLiteralCharacters(posChars))
        end = ts.tokenEnd
        lastTokenEnd = end
        pn.setElements(elements)
        pn.length = end - pos
        pn.setLineColumnNumber(lineno, column)

        return pn
    }

    private fun createTemplateLiteralCharacters(pos: Int): TemplateCharacters {
        val chars = TemplateCharacters(pos, ts.tokenEnd - pos - 1)
        chars.value = ts.string
        chars.rawValue = ts.rawString
        return chars
    }

    private fun createNumericLiteral(tt: Int, isProperty: Boolean): AstNode {
        var s = ts.string!!
        if (this.inUseStrictDirective && ts.isNumericOldOctal) {
            if (compilerEnv.languageVersion >= Context.VERSION_ES6 || !isProperty) {
                if (tt == Token.BIGINT) {
                    reportError("msg.no.old.octal.bigint")
                } else {
                    reportError("msg.no.old.octal.strict")
                }
            }
        }
        if (compilerEnv.languageVersion >= Context.VERSION_ES6 || !isProperty) {
            if (ts.isNumericBinary) {
                s = "0b$s"
            } else if (ts.isNumericOldOctal) {
                s = "0$s"
            } else if (ts.isNumericOctal) {
                s = "0o$s"
            } else if (ts.isNumericHex) {
                s = "0x$s"
            }
        }

        val result: AstNode =
            if (tt == Token.BIGINT) {
                BigIntLiteral(ts.tokenBeg, s + "n", ts.bigInt)
            } else {
                NumberLiteral(ts.tokenBeg, s, ts.number)
            }
        result.setLineColumnNumber(lineNumber(), columnNumber())
        return result
    }

    internal fun checkActivationName(name: String, token: Int) {
        if ("arguments" == name && currentScriptOrFn is FunctionNode) {
            // A usage of "arguments" means it has to be initialized. This check comes before the
            // insideFunctionBody one, because the usage may sit in a function's default arguments.
            (currentScriptOrFn as FunctionNode).requiresArgumentObject = true
        }

        if (!insideFunctionBody()) {
            return
        }
        var activation = false
        if ("arguments" == name &&
            // An arrow function does not generate arguments, so it needs no activation.
            (currentScriptOrFn as FunctionNode).functionType != FunctionNode.ARROW_FUNCTION
        ) {
            activation = true
        } else if (compilerEnv.activationNames?.contains(name) == true) {
            activation = true
        } else if ("length" == name) {
            if (token == Token.GETPROP &&
                compilerEnv.languageVersion == Context.VERSION_1_2
            ) {
                // Use of "length" in 1.2 requires an activation object.
                activation = true
            }
        }
        if (activation) {
            setRequiresActivation()
        }
    }

    internal fun setRequiresActivation() {
        if (insideFunctionBody()) {
            (currentScriptOrFn as FunctionNode).requiresActivation = true
        }
    }

    private fun checkCallRequiresActivation(pn: AstNode) {
        if ((pn.type == Token.NAME && "eval" == (pn as Name).identifier) ||
            (pn.type == Token.GETPROP && "eval" == (pn as PropertyGet).property?.identifier)
        ) {
            undefinedMayBeShadowed = true
            setRequiresActivation()
            setRequiresArgumentObject()
        }
    }

    internal fun setIsGenerator() {
        if (insideFunctionBody()) {
            (currentScriptOrFn as FunctionNode).isGenerator = true
        }
    }

    private fun setRequiresArgumentObject() {
        if (insideFunctionBody()) {
            (currentScriptOrFn as FunctionNode).requiresArgumentObject = true
        }
    }

    /** Strict code assigns to neither `eval` nor `arguments`, in a pattern either (ECMA-262, 13.15.1). */
    private fun checkStrictTarget(target: AstNode) {
        if (!inUseStrictDirective) return
        if (target is Name) {
            val name = target.identifier
            if (name == "eval" || name == "arguments") reportError("msg.bad.id.strict", name)
        } else if (target is DestructuringForm) {
            val names = ArrayList<String>()
            boundNames(target, names)
            for (name in names) if (name == "eval" || name == "arguments") reportError("msg.bad.id.strict", name)
        }
    }

    private fun checkBadIncDec(expr: UpdateExpression) {
        val op = removeParens(expr.operand!!)
        val tt = op.type
        checkStrictTarget(op)
        if (op.getIntProp(Node.OPTIONAL_CHAINING, 0) != 0 ||
            !(tt == Token.NAME ||
                tt == Token.GETPROP ||
                tt == Token.GETELEM ||
                tt == Token.GET_REF ||
                tt == Token.CALL)
        ) {
            reportError(if (expr.type == Token.INC) "msg.bad.incr" else "msg.bad.decr")
        }
    }

    private fun makeErrorNode(): ErrorNode {
        val pn = ErrorNode(ts.tokenBeg, ts.tokenEnd - ts.tokenBeg)
        pn.setLineColumnNumber(lineNumber(), columnNumber())
        return pn
    }

    private fun saveNameTokenData(pos: Int, name: String?, lineno: Int, column: Int) {
        prevNameTokenStart = pos
        prevNameTokenString = name ?: ""
        prevNameTokenLineno = lineno
        prevNameTokenColumn = column
    }

    /**
     * The file offset of the start of the source line containing [pos]. A negative offset becomes
     * 0 and an offset past the end of the buffer uses the last source position. Returns -1 when
     * the environment is not in IDE mode, since only IDE mode keeps the source characters.
     */
    private fun lineBeginningFor(pos: Int): Int {
        val buf = sourceChars ?: return -1
        if (pos <= 0) {
            return 0
        }
        var p = pos
        if (p >= buf.size) {
            p = buf.size - 1
        }
        while (--p >= 0) {
            if (ScriptRuntime.isJSLineTerminator(buf[p].code)) {
                return p + 1 // the position after the newline
            }
        }
        return 0
    }

    private fun warnMissingSemi(pos: Int, end: Int) {
        // Could become a CompilerEnvirons setting with Never, Always and Permissive, where
        // Permissive would not warn for one-line functions like function (s) {return x+2}.
        if (compilerEnv.strictMode) {
            val linep = IntArray(2)
            val line = ts.getLine(end, linep)
            // This originally called lineBeginningFor, so IDE mode is special-cased here to
            // preserve its different line-offset handling.
            val beg = if (compilerEnv.ideMode) maxOf(pos, end - linep[1]) else pos
            if (line != null) {
                addStrictWarning("msg.missing.semi", "", beg, end - beg, linep[0], line, linep[1])
            } else {
                // No line information available, so report the warning at the current line.
                addStrictWarning("msg.missing.semi", "", beg, end - beg)
            }
        }
    }

    private fun warnTrailingComma(pos: Int, elems: List<*>, commaPos: Int) {
        if (compilerEnv.warnTrailingComma) {
            // Back up from the comma to the beginning of the line or the literal.
            var p = pos
            if (elems.isNotEmpty()) {
                p = (elems[0] as AstNode).position
            }
            p = maxOf(p, lineBeginningFor(commaPos))
            addWarning("msg.extra.trailing.comma", p, commaPos - p)
        }
    }

    /** Keeps the already-large [function] method from growing further. */
    internal inner class PerFunctionVariables(fnNode: FunctionNode) {
        private val savedCurrentScriptOrFn: ScriptNode?
        private val savedCurrentScope: Scope?
        private val savedEndFlags: Int
        private val savedInForInit: Boolean
        private val savedInFunctionParameters: Boolean
        private val savedLabelSet: MutableMap<String, LabeledStatement>?
        private val savedLoopSet: MutableList<Loop>?
        private val savedLoopAndSwitchSet: MutableList<Jump>?
        private val savedCoverInitializer: Int
        private val savedCurrentLabel: LabeledStatement?

        init {
            // A function in the head of a labelled loop has its own statements and loops.
            savedCurrentLabel = this@Parser.currentLabel
            this@Parser.currentLabel = null

            savedCurrentScriptOrFn = this@Parser.currentScriptOrFn
            this@Parser.currentScriptOrFn = fnNode

            savedCurrentScope = this@Parser.currentScope
            this@Parser.currentScope = fnNode

            savedLabelSet = this@Parser.labelSet
            this@Parser.labelSet = null

            savedLoopSet = this@Parser.loopSet
            this@Parser.loopSet = null

            savedLoopAndSwitchSet = this@Parser.loopAndSwitchSet
            this@Parser.loopAndSwitchSet = null

            savedEndFlags = this@Parser.endFlags
            this@Parser.endFlags = 0

            savedInForInit = this@Parser.inForInit
            this@Parser.inForInit = false

            savedInFunctionParameters = this@Parser.inFunctionParameters
            this@Parser.inFunctionParameters = false

            savedCoverInitializer = this@Parser.coverInitializer
            this@Parser.coverInitializer = -1
        }

        fun restore() {
            this@Parser.currentScriptOrFn = savedCurrentScriptOrFn
            this@Parser.currentScope = savedCurrentScope
            this@Parser.labelSet = savedLabelSet
            this@Parser.currentLabel = savedCurrentLabel
            this@Parser.loopSet = savedLoopSet
            this@Parser.loopAndSwitchSet = savedLoopAndSwitchSet
            this@Parser.endFlags = savedEndFlags
            this@Parser.inForInit = savedInForInit
            this@Parser.inFunctionParameters = savedInFunctionParameters
            this@Parser.coverInitializer = savedCoverInitializer
        }
    }

    internal fun createPerFunctionVariables(fnNode: FunctionNode): PerFunctionVariables =
        PerFunctionVariables(fnNode)

    /**
     * Rewrites a destructuring assignment, whose left side parsed as an array or object literal,
     * into a series of assignments to the variables in [left] from property accesses on [right].
     *
     * @param type declaration type: [Token.VAR], [Token.LET] or -1
     * @param left array or object literal holding NAME nodes for the variables to assign
     * @param right the expression to assign from
     */
    internal fun createDestructuringAssignment(
        type: Int,
        left: Node,
        right: Node,
        defaultValue: AstNode?,
        transformer: Transformer?,
        isFunctionParameter: Boolean,
    ): Node {
        val tempName = currentScriptOrFn!!.getNextTempName()
        val result =
            destructuringAssignmentHelper(
                type,
                left,
                right,
                tempName,
                defaultValue,
                transformer,
                isFunctionParameter,
            )
        val comma = result.lastChild!!
        comma.addChildToBack(createName(tempName))
        return result
    }

    internal fun createDestructuringAssignment(
        type: Int,
        left: Node,
        right: Node,
        defaultValue: AstNode?,
        transformer: Transformer?,
    ): Node = createDestructuringAssignment(type, left, right, defaultValue, transformer, true)

    internal fun createDestructuringAssignment(
        type: Int,
        left: Node,
        right: Node,
        transformer: Transformer?,
    ): Node = createDestructuringAssignment(type, left, right, null, transformer, false)

    internal fun createDestructuringAssignment(
        type: Int,
        left: Node,
        right: Node,
        defaultValue: AstNode?,
    ): Node = createDestructuringAssignment(type, left, right, defaultValue, null, true)

    internal fun destructuringAssignmentHelper(
        variableType: Int,
        left: Node,
        right: Node,
        tempName: String,
        defaultValue: AstNode?,
        transformer: Transformer?,
        isFunctionParameter: Boolean,
    ): Node {
        val result = createScopeNode(Token.LETEXPR, left.lineno, left.column)
        result.addChildToFront(Node(Token.LET, createName(Token.NAME, tempName, right)))
        try {
            pushScope(result)
            defineSymbol(Token.LET, tempName, true)
        } finally {
            popScope()
        }
        val comma = Node(Token.COMMA)
        result.addChildToBack(comma)
        val destructuringNames = mutableListOf<String>()
        var empty = true
        if (left is ArrayLiteral) {
            empty =
                destructuringArray(
                    left,
                    variableType,
                    tempName,
                    comma,
                    destructuringNames,
                    defaultValue,
                    transformer,
                    isFunctionParameter,
                )
        } else if (left is ObjectLiteral) {
            empty =
                destructuringObject(
                    left,
                    variableType,
                    tempName,
                    comma,
                    destructuringNames,
                    defaultValue,
                    transformer,
                    isFunctionParameter,
                )
        } else if (left.type == Token.GETPROP || left.type == Token.GETELEM) {
            when (variableType) {
                Token.CONST, Token.LET, Token.VAR -> reportError("msg.bad.assign.left")
            }
            comma.addChildToBack(simpleAssignment(left, createName(tempName), transformer))
        } else {
            reportError("msg.bad.assign.left")
        }
        if (empty) {
            // Avoid a COMMA node with no children; add a zero instead.
            comma.addChildToBack(createNumber(0.0))
        }

        result.putProp(Node.DESTRUCTURING_NAMES, destructuringNames)
        return result
    }

    /** A temporary the lowering of a pattern keeps a value in, declared so strict code can use it. */
    internal fun newDestructuringTemp(): String {
        val name = currentScriptOrFn!!.getNextTempName()
        defineSymbol(Token.LET, name, true)
        return name
    }

    /** One step of a pattern for the interpreter to run (Icode.DESTRUCTURE_OPEN and so on). */
    internal fun destructureStep(step: Int, vararg operands: Node): Node {
        val node = Node(Icode.Icode_DESTRUCTURE)
        for (operand in operands) node.addChildToBack(operand)
        node.putIntProp(Node.DESTRUCTURE_PROP, step)
        return node
    }

    /**
     * Lowers an array pattern. From ECMAScript 2015 on it goes through the value's iterator
     * (12.14.5.2, 13.3.3.5): each element takes the next value, a rest element takes the rest in
     * a new array, and the iterator is closed at the end unless it ran out (#81, #83, #96).
     * Older language versions read the elements by index.
     */
    private fun destructuringArray(
        array: ArrayLiteral,
        variableType: Int,
        tempName: String,
        parent: Node,
        destructuringNames: MutableList<String>,
        defaultValue: AstNode?,
        transformer: Transformer?,
        isFunctionParameter: Boolean,
    ): Boolean {
        val setOp = if (variableType == Token.CONST) Token.SETCONST else Token.SETNAME
        if (defaultValue != null) setupDefaultValues(tempName, parent, defaultValue, setOp, transformer)
        if (compilerEnv.languageVersion < Context.VERSION_ES6) {
            return destructuringArrayByIndex(array, variableType, tempName, parent, destructuringNames, transformer, isFunctionParameter) && defaultValue == null
        }

        val iteratorName = newDestructuringTemp()
        parent.addChildToBack(
            Node(Token.SETNAME, createName(Token.BINDNAME, iteratorName, null), destructureStep(Icode.DESTRUCTURE_OPEN, createName(tempName))),
        )
        val elements = array.elements
        for ((index, element) in elements.withIndex()) {
            if (element.type == Token.EMPTY) {
                parent.addChildToBack(destructureStep(Icode.DESTRUCTURE_SKIP, createName(iteratorName)))
                continue
            }
            if (element is Spread) {
                // [a, ...rest]: last, with no trailing comma and no initializer.
                if (index != elements.size - 1 || array.destructuringLength > elements.size) reportError("msg.rest.not.last")
                val target = patternTarget(element.expression!!, variableType)
                if (target.type == Token.ASSIGN) reportError("msg.bad.assign.left")
                assignPatternTarget(
                    variableType, parent, destructuringNames, target,
                    destructureStep(Icode.DESTRUCTURE_REST, createName(iteratorName)), setOp, transformer, isFunctionParameter,
                )
                continue
            }
            val n = patternTarget(element, variableType)
            if (n.type == Token.ASSIGN) {
                // The default tests the value and may stand in for it, so the value is read once into a temporary.
                val step = destructureStep(Icode.DESTRUCTURE_STEP, createName(iteratorName))
                processDestructuringDefaults(variableType, parent, destructuringNames, n as Assignment, step, setOp, transformer, isFunctionParameter)
            } else {
                assignPatternTarget(
                    variableType, parent, destructuringNames, n,
                    destructureStep(Icode.DESTRUCTURE_STEP, createName(iteratorName)), setOp, transformer, isFunctionParameter,
                )
            }
        }
        parent.addChildToBack(destructureStep(Icode.DESTRUCTURE_CLOSE, createName(iteratorName)))
        return false
    }

    /** The lowering of an array pattern before ECMAScript 2015: each element reads its index. */
    private fun destructuringArrayByIndex(
        array: ArrayLiteral,
        variableType: Int,
        tempName: String,
        parent: Node,
        destructuringNames: MutableList<String>,
        transformer: Transformer?,
        isFunctionParameter: Boolean,
    ): Boolean {
        var empty = true
        val setOp = if (variableType == Token.CONST) Token.SETCONST else Token.SETNAME
        for ((index, element) in array.elements.withIndex()) {
            val n = patternTarget(element, variableType)
            if (n.type == Token.EMPTY) continue
            val rightElem = Node(Token.GETELEM, createName(tempName), createNumber(index.toDouble()))
            if (n.type == Token.ASSIGN) {
                processDestructuringDefaults(variableType, parent, destructuringNames, n as Assignment, rightElem, setOp, transformer, isFunctionParameter)
            } else {
                assignPatternTarget(variableType, parent, destructuringNames, n, rightElem, setOp, transformer, isFunctionParameter)
            }
            empty = false
        }
        return empty
    }

    /** Assigns [value] to one target of a pattern: a name, a nested pattern, or in an assignment a property. */
    private fun assignPatternTarget(
        variableType: Int,
        parent: Node,
        destructuringNames: MutableList<String>,
        target: Node,
        value: Node,
        setOp: Int,
        transformer: Transformer?,
        isFunctionParameter: Boolean,
    ) {
        if (target.type == Token.NAME) {
            val name = target.string!!
            val store = Node(setOp, createName(Token.BINDNAME, name, null), value)
            // A let the pattern declares is initialized here, past its dead zone (#137).
            if (variableType == Token.LET && compilerEnv.hasLexicalDeadZones) store.putIntProp(Node.LEXICAL_BINDING_PROP, Node.LEXICAL_INIT)
            parent.addChildToBack(store)
            if (variableType != -1) {
                defineSymbol(variableType, name, true)
                destructuringNames.add(name)
            }
        } else if (variableType == -1 && (target.type == Token.GETPROP || target.type == Token.GETELEM)) {
            // The property reference is evaluated before the value is read (ECMAScript 2015,
            // 12.14.5.5), so a yield in it runs before the iterator steps.
            parent.addChildToBack(simpleAssignment(target, value, transformer))
        } else {
            parent.addChildToBack(
                destructuringAssignmentHelper(
                    variableType,
                    target,
                    value,
                    currentScriptOrFn!!.getNextTempName(),
                    null,
                    transformer,
                    isFunctionParameter,
                ),
            )
        }
    }

    /**
     * Gives an anonymous function or class the name of what it is assigned to, unless it has one
     * (NamedEvaluation, ECMAScript 2015, 12.14.4 and 13.3.3.6). The name is only the function's
     * name property: unlike a named function expression's, it binds nothing inside the function.
     */
    internal fun inferNameIfMissing(left: Any?, right: Node?, prefix: String?) {
        if (left is Name && left.identifier == ModuleSyntax.DEFAULT_BINDING) return inferNameIfMissing(Name(left.position, "default"), right, prefix)
        if (compilerEnv.languageVersion < Context.VERSION_ES6) {
            return
        }

        if (left is Name && right != null && right.type == Token.CLASS) {
            // An anonymous class takes the name too, as its constructor's (ECMAScript 2015, 14.5.16).
            if (right.getIntProp(Node.CLASS_FLAGS_PROP, 0) and Node.CLASS_HAS_BINDING != 0) return
            val ctor = currentScriptOrFn!!.getFunctionNode(right.getExistingIntProp(Node.FUNCTION_PROP))
            if (ctor.functionName == null) ctor.functionName = if (prefix != null) left.withPrefix(prefix) else Name(left.position, left.identifier!!)
            return
        }
        if (left is Name && right != null && right.type == Token.FUNCTION) {
            val fnIndex = right.getExistingIntProp(Node.FUNCTION_PROP)
            val functionNode = currentScriptOrFn!!.getFunctionNode(fnIndex)
            if (functionNode.type != 0 && functionNode.functionName == null) {
                functionNode.functionName =
                    if (prefix != null) left.withPrefix(prefix) else left
            }
        }
    }

    /**
     * An element or property with a default, [n]. [value] reads what the source has, which the
     * test does once, into a temporary, so that the reference the element assigns to is
     * evaluated before (ECMA-262, 13.15.5.5 and 13.15.5.6).
     */
    private fun processDestructuringDefaults(
        variableType: Int,
        parent: Node,
        destructuringNames: MutableList<String>,
        n: Assignment,
        value: Node,
        setOp: Int,
        transformer: Transformer?,
        isFunctionParameter: Boolean,
    ) {
        val left: Node = patternTarget(n.left!!, variableType)
        // A parenthesized name is no IdentifierRef, so its default stays anonymous.
        val parenthesized = n.left is ParenthesizedExpression
        if (left.type != Token.NAME && left !is ArrayLiteral && left !is ObjectLiteral &&
            !(variableType == -1 && (left.type == Token.GETPROP || left.type == Token.GETELEM))
        ) {
            // In an assignment a property can take a default too, such as [o.x = 1] = []
            // (ECMAScript 2015, 12.14.5); upstream took names and patterns only.
            reportError("msg.bad.assign.left")
            return
        }
        // (temp = value) === undefined ? default : temp
        val valueTempName = newDestructuringTemp()
        val read = Node(Token.SETNAME, createName(Token.BINDNAME, valueTempName, null), value)
        val named = isAnonymousFunctionDefinition(n.right)
        val right = transformer?.transform(n.right!!) ?: n.right!!
        val nameNode = if (left.type == Token.NAME && !parenthesized) Name((left as? AstNode)?.position ?: 0, left.string!!) else null
        // A default for a plain name names an anonymous function or class after it
        // (ECMAScript 2015, 13.3.3.6); a deferred default is named when IRFactory transforms it.
        if (transformer != null && nameNode != null && named) inferNameIfMissing(nameNode, right, null)
        val withDefault =
            Node(
                Token.HOOK,
                Node(Token.SHEQ, KeywordLiteral().apply { type = Token.UNDEFINED }, read),
                right,
                createName(valueTempName),
            )
        // Store it so it can be transformed later.
        if (transformer == null) {
            if (nameNode != null) currentScriptOrFn!!.putDestructuringRvalues(withDefault, right, nameNode)
            else currentScriptOrFn!!.putDestructuringRvalues(withDefault, right)
        }
        assignPatternTarget(variableType, parent, destructuringNames, left, withDefault, setOp, transformer, isFunctionParameter)
    }

    private fun setupDefaultValues(
        tempName: String,
        parent: Node,
        defaultValue: AstNode?,
        setOp: Int,
        transformer: Transformer?,
    ) {
        if (defaultValue != null) {
            // A default value can stand in for tempName when that is undefined, i.e.
            // $1 = ($1 == undefined) ? defaultValue : $1
            val defaultRvalue: Node = transformer?.transform(defaultValue) ?: defaultValue

            val undefined = KeywordLiteral().apply { type = Token.UNDEFINED }

            val condDefault =
                Node(
                    Token.HOOK,
                    Node(Token.SHEQ, createName(tempName), undefined),
                    defaultRvalue,
                    createName(tempName),
                )

            if (transformer == null) {
                currentScriptOrFn!!.putDestructuringRvalues(condDefault, defaultRvalue)
            }

            val setDefault =
                Node(setOp, createName(Token.BINDNAME, tempName, null), condDefault)
            parent.addChildToBack(setDefault)
        }
    }

    /**
     * Lowers an object pattern. From ECMAScript 2015 on a value that is null or undefined throws
     * first, even for an empty pattern (13.3.3.5); a computed key is evaluated once, in order; and
     * a rest property copies the own enumerable properties that no key named (ECMAScript 2018,
     * 13.3.3.6) (#81, #96).
     */
    internal fun destructuringObject(
        node: ObjectLiteral,
        variableType: Int,
        tempName: String,
        parent: Node,
        destructuringNames: MutableList<String>,
        defaultValue: AstNode?, // default value used in function parameter declarations
        transformer: Transformer?,
        isFunctionParameter: Boolean,
    ): Boolean {
        var empty = true
        val setOp = if (variableType == Token.CONST) Token.SETCONST else Token.SETNAME
        if (defaultValue != null) {
            setupDefaultValues(tempName, parent, defaultValue, setOp, transformer)
            empty = false
        }
        if (compilerEnv.languageVersion >= Context.VERSION_ES6) {
            parent.addChildToBack(destructureStep(Icode.DESTRUCTURE_COERCIBLE, createName(tempName)))
            empty = false
        }
        // The keys named so far, for a rest property to leave out: a string, or the temporary holding a computed key.
        val namedKeys = mutableListOf<Pair<String, Boolean>>()

        val elements = node.elements
        for ((index, abstractProp) in elements.withIndex()) {
            if (abstractProp is SpreadObjectProperty) {
                // {a, ...rest}: last, and the target is a name, or in an assignment a property.
                if (index != elements.size - 1 || node.hasCommaAfterSpread) reportError("msg.rest.not.last")
                val target = patternTarget(abstractProp.spreadNode.expression!!, variableType)
                if (target !is Name && !(variableType == -1 && (target.type == Token.GETPROP || target.type == Token.GETELEM))) {
                    reportError("msg.bad.assign.left")
                }
                val copy = destructureStep(Icode.DESTRUCTURE_COPY_REST, createName(tempName))
                for ((key, isTemp) in namedKeys) copy.addChildToBack(if (isTemp) createName(key) else Node.newString(key))
                assignPatternTarget(variableType, parent, destructuringNames, target, copy, setOp, transformer, isFunctionParameter)
                empty = false
                continue
            }
            val prop = abstractProp as? ObjectProperty
            if (prop == null || prop.isMethod || prop.key is GeneratorMethodDefinition) {
                // A method, getter or setter is no part of a pattern.
                reportError("msg.bad.assign.left")
                continue
            }

            // This is also called from IRFactory, where the parser it made never scanned
            // anything, so the token stream was never started. Upstream tests `ts != null` and
            // leaves the position at zero in that case.
            val lineno: Int
            val column: Int
            if (this::ts.isInitialized) {
                lineno = lineNumber()
                column = columnNumber()
            } else {
                lineno = 0
                column = 0
            }
            val id = prop.key

            val rightElem: Node
            if (id is Name) {
                rightElem = Node(
                    Token.GETPROP,
                    createName(tempName),
                    Node.newString(id.identifier!!),
                )
                namedKeys.add(id.identifier!! to false)
            } else if (id is StringLiteral) {
                // An element access, so that a key like "0" finds an index property; upstream's
                // named access missed it.
                rightElem = Node(
                    Token.GETELEM,
                    createName(tempName),
                    Node.newString(id.value!!),
                )
                namedKeys.add(id.value!! to false)
            } else if (id is NumberLiteral || id is BigIntLiteral) {
                // The key is the number's string form, so `{ 1.5: a }` reads "1.5" and `{ 1n: a }`
                // reads "1"; upstream cut the number to an int and had no case for a BigInt.
                val key = if (id is NumberLiteral) ScriptRuntime.numberToString(id.number, 10) else ScriptRuntime.toString((id as BigIntLiteral).bigInt)
                rightElem = Node(
                    Token.GETELEM,
                    createName(tempName),
                    Node.newString(key),
                )
                namedKeys.add(key to false)
            } else if (id is ComputedPropertyKey) {
                // { [k]: v }: the key is evaluated and converted once, before the value is read.
                val keyTempName = newDestructuringTemp()
                val keyExpr = id.expression!!
                val key = transformer?.transform(keyExpr) ?: keyExpr
                val toKey = destructureStep(Icode.DESTRUCTURE_KEY, key)
                if (transformer == null) currentScriptOrFn!!.putDestructuringRvalues(toKey, key)
                parent.addChildToBack(Node(Token.SETNAME, createName(Token.BINDNAME, keyTempName, null), toKey))
                rightElem = Node(Token.GETELEM, createName(tempName), createName(keyTempName))
                namedKeys.add(keyTempName to true)
            } else {
                throw codeBug()
            }

            rightElem.setLineColumnNumber(lineno, column)

            val value = patternTarget(prop.value!!, variableType)
            if (value.type == Token.ASSIGN) {
                // The default tests the value and may stand in for it, so a getter runs once.
                processDestructuringDefaults(variableType, parent, destructuringNames, value as Assignment, rightElem, setOp, transformer, isFunctionParameter)
            } else {
                assignPatternTarget(variableType, parent, destructuringNames, value, rightElem, setOp, transformer, isFunctionParameter)
            }
            empty = false
        }
        return empty
    }

    internal fun createName(name: String): Node {
        checkActivationName(name, Token.NAME)
        return Node.newString(Token.NAME, name)
    }

    internal fun createName(type: Int, name: String, child: Node?): Node {
        val result = createName(name)
        result.type = type
        if (child != null) result.addChildToBack(child)
        return result
    }

    internal fun createNumber(number: Double): Node = Node.newNumber(number)

    /** Creates a node that can hold lexically scoped variable definitions, i.e. let declarations. */
    internal fun createScopeNode(token: Int, lineno: Int, column: Int): Scope {
        val scope = Scope()
        scope.type = token
        scope.setLineColumnNumber(lineno, column)
        return scope
    }

    // A quick tour of some interpreter bytecodes.
    //
    // GETPROP - normal foo.bar property access; the right side is a name
    // GETELEM - normal foo[bar] element access; the right side is an expression
    // SETPROP - assignment when the left side is a GETPROP
    // SETELEM - assignment when the left side is a GETELEM
    // DELPROP - delete foo.bar or foo[bar]
    //
    // GET_REF, SET_REF, DEL_REF - get, set or delete on a right-hand side expression, possibly
    // with no explicit left-hand side, that does not use the normal ScriptableObject accessors and
    // supplies its own instead. Such an object implements Ref; SpecialRef (for __proto__ and
    // friends) is the only implementation left here. The runtime notices these bytecodes and
    // delegates get, set and delete to the object.
    //
    // BINDNAME - used in assignments. The left side is evaluated first to get the object holding
    // the property, so it stays the same object regardless of side effects in the right side.
    internal fun simpleAssignment(left: Node, right: Node): Node =
        simpleAssignment(left, right, null)

    internal fun simpleAssignment(left: Node, right: Node, transformer: Transformer?): Node {
        val nodeType = left.type
        when (nodeType) {
            Token.NAME -> {
                val name = (left as Name).identifier
                if (inUseStrictDirective && ("eval" == name || "arguments" == name)) {
                    reportError("msg.bad.id.strict", name)
                }
                left.type = Token.BINDNAME
                return Node(Token.SETNAME, left, right)
            }

            Token.GETPROP, Token.GETELEM -> {
                val obj: Node
                val id: Node
                // A PropertyGet or ElementGet means this is the parse pass. Those classes could
                // instead override getFirstChild and getLastChild, but that is just as ugly as
                // this casting.
                if (left is PropertyGet) {
                    val target = left.target!!
                    obj = transformer?.transform(target) ?: target
                    id = left.property!!
                } else if (left is ElementGet) {
                    val target = left.target!!
                    val elem = left.element!!
                    obj = transformer?.transform(target) ?: target
                    id = transformer?.transform(elem) ?: elem
                } else {
                    // This branch runs during the IRFactory transform pass.
                    obj = left.firstChild!!
                    id = left.lastChild!!
                }
                val type: Int
                if (nodeType == Token.GETPROP) {
                    type = Token.SETPROP
                    // See https://bugzilla.mozilla.org/show_bug.cgi?id=492036. The AST generates
                    // NAME tokens for GETPROP ids where the old parser generated STRING nodes.
                    // Without this the codegen fails on code like "var obj={p:3};[obj.p]=[9];".
                    id.type = Token.STRING
                } else {
                    type = Token.SETELEM
                }
                val store = Node(type, obj, id, right)
                if (obj.type == Token.SUPER || left.getIntProp(Node.SUPER_PROPERTY_ACCESS, 0) == 1) store.putIntProp(Node.SUPER_PROPERTY_ACCESS, 1)
                return store
            }

            Token.GET_REF -> {
                val ref = left.firstChild!!
                checkMutableReference(ref)
                return Node(Token.SET_REF, ref, right)
            }
        }

        throw codeBug()
    }

    internal fun checkMutableReference(n: Node) {
        val memberTypeFlags = n.getIntProp(Node.MEMBER_TYPE_PROP, 0)
        if ((memberTypeFlags and Node.DESCENDANTS_FLAG) != 0) {
            reportError("msg.bad.assign.left")
        }
    }

    /**
     * The target an element of a pattern assigns to. In an assignment a name or property in
     * parentheses is that name or property, as in `[(a)] = [1]`, but a pattern in parentheses is
     * no pattern, and a declaration takes no parentheses at all (ECMAScript 2015, 12.14.5.1 and
     * 13.3.3). Upstream rejected every parenthesized element.
     */
    private fun patternTarget(element: AstNode, variableType: Int): AstNode {
        if (element is ImportExpression || element.getIntProp(Node.OPTIONAL_CHAINING, 0) != 0) reportError("msg.bad.assign.left")
        if (element !is ParenthesizedExpression) return element
        val inner = removeParens(element)
        if (variableType != -1 || !(inner is Name || inner.type == Token.GETPROP || inner.type == Token.GETELEM)) {
            reportError("msg.bad.assign.left")
        }
        return inner
    }

    /** Removes any [ParenthesizedExpression] wrappers. */
    internal fun removeParens(node: AstNode): AstNode {
        var n = node
        while (n is ParenthesizedExpression) {
            n = n.expression!!
        }
        return n
    }

    /** Adds the names [target] binds to [out], in source order (ECMAScript 2015, 13.3.3.1, BoundNames). */
    private fun boundNames(target: AstNode?, out: MutableList<String>) {
        when (target) {
            is Name -> target.identifier?.let { out.add(it) }
            is ParenthesizedExpression -> boundNames(target.expression, out)
            is Assignment -> boundNames(target.left, out)
            is Spread -> boundNames(target.expression, out)
            is ArrayLiteral -> for (element in target.elements) boundNames(element, out)
            is ObjectLiteral -> for (property in target.elements) {
                when (property) {
                    is ObjectProperty -> boundNames(property.value, out)
                    is SpreadObjectProperty -> boundNames(property.spreadNode.expression, out)
                }
            }
        }
    }

    /** Adds the names an arrow parameter [pattern] binds to [paramNames], none of them twice. */
    private fun arrowPatternNames(pattern: AstNode, paramNames: MutableSet<String>) {
        val names = ArrayList<String>()
        boundNames(pattern, names)
        for (name in names) if (!paramNames.add(name)) addError("msg.dup.param.strict", name)
    }

    /**
     * A "use strict" in a function body makes the function's own name and its parameters strict
     * code too, so they follow the strict rules after the fact: no `eval` or `arguments`, no
     * reserved word of strict code and no parameter twice (ECMAScript 2015, 12.1.1 and 14.1.2).
     * Upstream checked them only when the code around was strict already.
     */
    private fun checkNamesOfStrictFunction(fnNode: FunctionNode) {
        if (inUseStrictDirective) return
        val names = ArrayList<String>()
        if (!fnNode.isMethodDefinition) fnNode.functionName?.identifier?.let { names.add(it) }
        val paramNames = ArrayList<String>()
        for (param in fnNode.params) boundNames(param, paramNames)
        names.addAll(paramNames)
        for (name in names) {
            when (name) {
                "eval", "arguments" -> reportError("msg.bad.id.strict", name)
                "implements", "interface", "let", "package", "private", "protected", "public", "static", "yield" ->
                    reportError("msg.reserved.id", name)
            }
        }
        firstDuplicate(paramNames)?.let { addError("msg.dup.param.strict", it) }
    }

    /** The first name [names] holds twice, or null. */
    private fun firstDuplicate(names: List<String>): String? {
        val seen = HashSet<String>()
        return names.firstOrNull { !seen.add(it) }
    }

    internal fun markDestructuring(node: AstNode?) {
        if (node is DestructuringForm) {
            node.isDestructuring = true
        } else if (node is ParenthesizedExpression) {
            markDestructuring(node.expression)
        }
    }

    // Throws a failed assertion with some helpful debugging info.
    private fun codeBug(): RuntimeException =
        throw Kit.codeBug(
            // IRFactory uses a parser that never scanned anything.
            if (this::ts.isInitialized) {
                "ts.cursor=" + ts.cursor + ", ts.tokenBeg=" + ts.tokenBeg + ", currentToken=" + currentToken
            } else {
                "currentToken=$currentToken"
            },
        )

    public fun inUseStrictDirective(): Boolean = inUseStrictDirective

    public fun reportErrorsIfExists(baseLineno: Int) {
        if (this.syntaxErrorCount != 0) {
            val msg = lookupMessage("msg.got.syntax.errors", this.syntaxErrorCount.toString())
            if (!compilerEnv.ideMode) {
                throw errorReporter.runtimeError(msg, sourceURI, baseLineno, null, 0)
            }
        }
    }

    /** Where the parser is right now, for an error message that wants to point at it. */
    public interface CurrentPositionReporter {
        public val position: Int
        public val length: Int
        public val lineno: Int
        public val line: String?
        public val offset: Int
    }

    public companion object {
        private const val AWAIT_NAME = 0
        private const val AWAIT_OPERATOR = 1
        private const val AWAIT_IN_PARAMS = 2
        private const val AWAIT_IN_STATIC_BLOCK = 3

        /** Maximum number of allowed function or constructor arguments, following SpiderMonkey. */
        public const val ARGC_LIMIT: Int = 1 shl 16

        /** The deepest the recursive descent goes before the source is reported as too deeply nested (#139). */
        internal const val MAX_PARSE_DEPTH: Int = 1000

        /** How many levels of [MAX_PARSE_DEPTH] go by between two checks of the native stack. */
        private const val STACK_CHECK_INTERVAL: Int = 16

        // TokenInformation flags: currentFlaggedToken stores them together with the token type.
        internal const val CLEAR_TI_MASK = 0xFFFF // mask that clears the token information bits
        internal const val TI_AFTER_EOL = 1 shl 16 // first token of the source line
        internal const val TI_CHECK_LABEL = 1 shl 17 // check for a label

        private const val PROP_ENTRY = 1
        private val STRICT_RESERVED_WORDS = setOf("implements", "interface", "package", "private", "protected", "public", "static")

        private const val GET_ENTRY = 2
        private const val SET_ENTRY = 4
        private const val METHOD_ENTRY = 8

        /**
         * Computes the absolute end offset of [n]. Use with caution: it assumes the position is
         * absolute, which only holds before the node is added to its parent.
         */
        private fun getNodeEnd(n: AstNode): Int = n.position + n.length

        /** End of the node. Assumes the node does NOT have a parent yet. */
        private fun nodeEnd(node: AstNode): Int = node.position + node.length

        private fun getDirective(n: AstNode): String? {
            if (n is ExpressionStatement) {
                val e = n.expression
                if (e is StringLiteral) {
                    // The directive has no escape and no line continuation in it (ECMA-262, 11.2.1),
                    // so its source is as long as its text and two quotes. Another string still
                    // belongs to the prologue.
                    val text = e.value
                    return if (text == "use strict" && e.length != text.length + 2) "" else text
                }
            }
            return null
        }

        /**
         * The runtime key for an object-literal property name: an Int when the name is an array
         * index, the String otherwise, and null when the key is computed and only known later.
         */
        internal fun getPropKey(id: Node?): Any? = when (id) {
            is Name -> ScriptRuntime.getIndexObject(id.identifier!!)
            is StringLiteral -> ScriptRuntime.getIndexObject(id.value!!)
            is NumberLiteral -> ScriptRuntime.getIndexObject(id.number)
            // A BigInt names the property its decimal digits spell, as `1n` names "1"
            // (ECMAScript 2020, 12.2.6.5). Upstream passed it on as a computed key with no
            // expression and crashed in the code generator.
            is BigIntLiteral -> ScriptRuntime.getIndexObject(ScriptRuntime.toString(id.bigInt))
            is GeneratorMethodDefinition -> getPropKey(id.methodName)
            else -> null // filled in later
        }

        /** True when every bit in [mask] is set in [after] but not in [before]. */
        private fun nowAllSet(before: Int, after: Int, mask: Int): Boolean =
            ((before and mask) != mask) && ((after and mask) == mask)

        /**
         * The function or class constructor when [expr] is an anonymous function definition
         * (ECMAScript 2015, 14.1.10): a nameless function, arrow function or class, alone or in
         * parentheses. It is asked before the transformation, which can fold `(0, function () {})`
         * down to the function.
         */
        internal fun anonymousFunctionDefinition(expr: Node?): FunctionNode? {
            var e = expr
            while (e is ParenthesizedExpression) e = e.expression
            return when (e) {
                is FunctionNode -> if (e.functionType == FunctionNode.ARROW_FUNCTION || e.functionName == null) e else null
                is ClassNode -> if (e.className == null) e.constructor else null
                else -> null
            }
        }

        internal fun isAnonymousFunctionDefinition(expr: Node?): Boolean = anonymousFunctionDefinition(expr) != null

        private fun isNotValidSimpleAssignmentTarget(pn: AstNode): Boolean {
            if (pn.type == Token.GETPROP) {
                return isNotValidSimpleAssignmentTarget((pn as PropertyGet).left!!)
            }
            return pn.type == Token.QUESTION_DOT
        }
    }
}
