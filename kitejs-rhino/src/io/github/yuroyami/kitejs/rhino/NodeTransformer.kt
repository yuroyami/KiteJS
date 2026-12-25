/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.rhino.ast.FunctionNode
import io.github.yuroyami.kitejs.rhino.ast.Jump
import io.github.yuroyami.kitejs.rhino.ast.Name
import io.github.yuroyami.kitejs.rhino.ast.Scope
import io.github.yuroyami.kitejs.rhino.ast.ScriptNode

/**
 * Rewrites the IR into the lower-level form the code generator wants.
 *
 * This is the pass that resolves names to variable slots where it can, turns break and continue
 * into plain gotos with the right unwinding, threads finally blocks onto every return, and either
 * flattens block scopes into variable slots or turns them into `with` objects, depending on
 * whether the enclosing function needs an activation.
 */
@RhinoInternals
public open class NodeTransformer {

    private var loops: ArrayDeque<Node> = ArrayDeque()
    private var loopEnds: ArrayDeque<Node> = ArrayDeque()
    private var hasFinally = false

    /** Whether lexical bindings have a temporal dead zone: from ES6 on (#137). */
    private var deadZones = false

    /** For a for-of loop, a node that closes its iterator on a jump out of it (#83); null for anything else. */
    private fun forOfClose(loop: Node): Node? {
        if (loop.type != Token.LOOP) return null
        // A for-of loop starts with the ENUM_INIT_VALUES_IN_ORDER that opens its iterator.
        var child = loop.firstChild
        while (child != null && child.type != Token.ENUM_INIT_VALUES_IN_ORDER) child = child.next
        val block = child?.getProp(Node.LOCAL_BLOCK_PROP) ?: return null
        return Node(Icode.Icode_ENUM_CLOSE).also { it.putProp(Node.LOCAL_BLOCK_PROP, block) }
    }

    public fun transform(tree: ScriptNode, env: CompilerEnvirons) {
        transform(tree, false, env)
    }

    public fun transform(tree: ScriptNode, inStrictMode: Boolean, env: CompilerEnvirons) {
        var useStrictMode = inStrictMode
        // Strict mode inside a function is only supported from the ES6 language level up.
        // Below that it would break plenty of existing scripts.
        if (env.languageVersion >= Context.VERSION_ES6 && tree.isInStrictMode) {
            useStrictMode = true
        }
        deadZones = env.hasLexicalDeadZones
        transformCompilationUnit(tree, useStrictMode)
        for (i in 0 until tree.functionCount) {
            recursion.deeper { transform(tree.getFunctionNode(i), useStrictMode, env) }
        }
    }

    private fun transformCompilationUnit(tree: ScriptNode, inStrictMode: Boolean) {
        loops = ArrayDeque()
        loopEnds = ArrayDeque()

        // Saves the up-checks when no finally block is used.
        hasFinally = false

        if (deadZones) insertDeadZones(tree)

        // Flatten everything only when block scopes are not becoming scope objects.
        val createScopeObjects =
            tree.type != Token.FUNCTION || (tree as FunctionNode).requiresActivation
        tree.flattenSymbolTable(!createScopeObjects)

        if (Token.printTrees) println(tree.toStringTree(tree))
        transformCompilationUnitR(tree, tree, tree, createScopeObjects, inStrictMode)
        (tree as? FunctionNode)?.generatorParamInitBlock?.let {
            transformCompilationUnitR(tree, it, tree, createScopeObjects, inStrictMode)
        }
    }

    private val recursion = RecursionGuard()

    private fun transformCompilationUnitR(
        tree: ScriptNode,
        parent: Node,
        scope: Scope,
        createScopeObjects: Boolean,
        inStrictMode: Boolean,
    ) {
        var node: Node? = null
        while (true) {
            var previous: Node? = null
            if (node == null) {
                node = parent.firstChild
            } else {
                previous = node
                node = node.next
            }
            val current = node ?: break
            val n = transformNode(tree, parent, previous, current, scope, createScopeObjects, inStrictMode)
            node = n
            if (skipChildren) {
                // Skip the recursive call below, to avoid an infinite loop.
                skipChildren = false
                continue
            }
            if (n.firstChild == null) continue
            recursion.deeper {
                transformCompilationUnitR(tree, n, if (n is Scope) n else scope, createScopeObjects, inStrictMode)
            }
        }
    }

    /** Set by [transformNode] when the node it returns must not be walked into. */
    private var skipChildren = false

    /**
     * Transforms one node of [transformCompilationUnitR]'s walk and returns the node that took its
     * place in [parent], which the walk goes on from. This is the body of upstream's loop, moved
     * out so the recursive frame holds only what the recursion needs: a debug native build gives
     * every local of every branch its own stack slot, and the loop's frame was 6.9 KB a level,
     * so 200 nested blocks overflowed the 1 MB main thread of Windows (#139).
     */
    private fun transformNode(
        tree: ScriptNode,
        parent: Node,
        initialPrevious: Node?,
        current: Node,
        scope: Scope,
        createScopeObjects: Boolean,
        inStrictMode: Boolean,
    ): Node {
        var previous = initialPrevious
        var node: Node = current
        var type = current.type
        if (createScopeObjects &&
            (type == Token.BLOCK || type == Token.LOOP || type == Token.ARRAYCOMP) &&
            current is Scope
        ) {
            val symbolTable = current.symbolTable
            if (symbolTable != null) {
                // Turn it into a let statement, so a "with" gets created to hold the scoped
                // let variables.
                val let = Node(if (type == Token.ARRAYCOMP) Token.LETEXPR else Token.LET)
                val innerLet = Node(Token.LET)
                let.addChildToBack(innerLet)
                for (name in symbolTable.keys) {
                    innerLet.addChildToBack(Node.newString(Token.NAME, name))
                }
                current.symbolTable = null // so this does not run again
                node = replaceCurrent(parent, previous, current, let)
                type = node.type
                let.addChildToBack(current)
            }
        }

        var n = node

        when (type) {
            Token.LABEL, Token.SWITCH, Token.LOOP -> {
                loops.addFirst(n)
                loopEnds.addFirst((n as Jump).target!!)
                // A return out of a for-of loop closes its iterator, as a finally block runs.
                if (forOfClose(n) != null) hasFinally = true
            }

            Token.WITH -> {
                loops.addFirst(n)
                val leave = n.next
                if (leave == null || leave.type != Token.LEAVEWITH) {
                    Kit.codeBug()
                }
                loopEnds.addFirst(leave!!)
            }

            Token.TRY -> {
                val finallyTarget = (n as Jump).finallyTarget
                if (finallyTarget != null) {
                    hasFinally = true
                    loops.addFirst(n)
                    loopEnds.addFirst(finallyTarget)
                }
            }

            Token.TARGET, Token.LEAVEWITH -> {
                if (loopEnds.isNotEmpty() && loopEnds.first() === n) {
                    loopEnds.removeFirst()
                    loops.removeFirst()
                }
            }

            Token.YIELD, Token.YIELD_STAR, Token.AWAIT -> (tree as FunctionNode).addResumptionPoint(n)

            Token.RETURN -> {
                val isGenerator =
                    tree.type == Token.FUNCTION && (tree as FunctionNode).isGenerator
                if (isGenerator) {
                    n.putIntProp(Node.GENERATOR_END_PROP, 1)
                }
                /*
                 * Without try/finally the LEAVEWITH nodes here would be unnecessary. But a
                 * series of JSR FINALLY nodes has to run before each RETURN, and every finally
                 * block needs the right scope, which can mean some LEAVEWITH nodes.
                 */
                if (hasFinally) {
                    var unwindBlock: Node? = null
                    // Walk from the top of the stack, most recently pushed first.
                    for (loopNode in loops) {
                        val elemtype = loopNode.type
                        val close = forOfClose(loopNode)
                        if (elemtype == Token.TRY || elemtype == Token.WITH || close != null) {
                            val unwind: Node
                            if (close != null) {
                                unwind = close
                            } else if (elemtype == Token.TRY) {
                                val jsrnode = Jump(Token.JSR)
                                jsrnode.target = (loopNode as Jump).finallyTarget
                                unwind = jsrnode
                            } else {
                                unwind = Node(Token.LEAVEWITH)
                            }
                            if (unwindBlock == null) {
                                unwindBlock = Node(Token.BLOCK)
                                unwind.setLineColumnNumber(n.lineno, n.column)
                            }
                            unwindBlock.addChildToBack(unwind)
                        }
                    }
                    if (unwindBlock != null) {
                        var returnNode = n
                        val returnExpr = returnNode.firstChild
                        node = replaceCurrent(parent, previous, n, unwindBlock)
                        if (returnExpr == null) {
                            unwindBlock.addChildToBack(returnNode)
                        } else {
                            // The value is computed before the finally blocks run and the
                            // scopes close, a generator's too. Upstream left a generator's
                            // return expression after them, so it saw the finally blocks'
                            // effects and no block-scoped name.
                            val store = Node(Token.EXPR_RESULT, returnExpr)
                            unwindBlock.addChildToFront(store)
                            returnNode = Node(Token.RETURN_RESULT)
                            if (isGenerator) returnNode.putIntProp(Node.GENERATOR_END_PROP, 1)
                            unwindBlock.addChildToBack(returnNode)
                            // Transform the return expression.
                            transformCompilationUnitR(
                                tree,
                                store,
                                scope,
                                createScopeObjects,
                                inStrictMode,
                            )
                        }
                        // The walk must not go into the unwind block.
                        skipChildren = true
                        return node
                    }
                }
            }

            Token.BREAK, Token.CONTINUE -> {
                val jump = n as Jump
                val jumpStatement = jump.jumpStatement
                if (jumpStatement == null) Kit.codeBug()

                if (loops.isEmpty()) {
                    // The parser and IR factory guarantee that break and continue always carry
                    // a jump statement, so it should have been found.
                    throw Kit.codeBug()
                }
                // Walk from the top of the stack, most recently pushed first.
                for (loopNode in loops) {
                    if (loopNode === jumpStatement) {
                        // A break leaves the loop it names; a continue stays in it.
                        if (type == Token.BREAK) forOfClose(loopNode)?.let { previous = addBeforeCurrent(parent, previous, n, it) }
                        break
                    }

                    val elemtype = loopNode.type
                    val close = forOfClose(loopNode)
                    if (close != null) {
                        previous = addBeforeCurrent(parent, previous, n, close)
                    } else if (elemtype == Token.WITH) {
                        val leave = Node(Token.LEAVEWITH)
                        previous = addBeforeCurrent(parent, previous, n, leave)
                    } else if (elemtype == Token.TRY) {
                        val jsrFinally = Jump(Token.JSR)
                        jsrFinally.target = (loopNode as Jump).finallyTarget
                        previous = addBeforeCurrent(parent, previous, n, jsrFinally)
                    }
                }

                if (type == Token.BREAK) {
                    jump.target = jumpStatement!!.target
                } else {
                    jump.target = jumpStatement!!.continueTarget
                }
                jump.type = Token.GOTO
            }

            Token.CALL -> visitCall(n, tree)

            Token.NEW -> visitNew(n, tree)

            Token.LETEXPR, Token.LET, Token.CONST, Token.VAR -> {
                var handled = false
                if (type == Token.LETEXPR || type == Token.LET) {
                    val child = n.firstChild!!
                    if (child.type == Token.LET) {
                        // A let statement or expression, rather than a let declaration.
                        val createWith =
                            tree.type != Token.FUNCTION ||
                                (tree as FunctionNode).requiresActivation
                        node = visitLet(createWith, parent, previous, n)
                        n = node
                        handled = true
                    }
                    // Otherwise fall through and process it as a let declaration.
                }
                if (!handled) {
                    val result = Node(Token.BLOCK)
                    var cursor = n.firstChild
                    while (cursor != null) {
                        // Move the cursor on before createAssignment can change n.next.
                        var v = cursor
                        cursor = cursor.next
                        if (v.type == Token.NAME) {
                            // A let without an initializer that can run again is reset to undefined.
                            // With dead zones every one is, as its declaration ends its dead
                            // zone, except in a for-in or for-of head, whose body binds it.
                            if (!v.hasChildren()) {
                                if (n.getIntProp(Node.LEXICAL_BINDING_PROP, 0) == Node.LEXICAL_HEAD) continue
                                if (!(deadZones && type == Token.LET) && n.getIntProp(Node.RESET_LET_PROP, 0) == 0) continue
                            }
                            val init = v.firstChild?.also { v.removeChild(it) } ?: Node(Token.UNDEFINED)
                            v.type = Token.BINDNAME
                            v = Node(
                                if (type == Token.CONST) Token.SETCONST else Token.SETNAME,
                                v,
                                init,
                            )
                            if (type == Token.LET && deadZones) v.putIntProp(Node.LEXICAL_BINDING_PROP, Node.LEXICAL_INIT)
                            // A const a for head declares is bound afresh each time.
                            if (type == Token.CONST && n.getIntProp(Node.FRESH_CONST_PROP, 0) == 1) {
                                v.putIntProp(Node.FRESH_CONST_PROP, 1)
                            }
                        } else {
                            // May be a destructuring assignment already turned into a LETEXPR.
                            if (v.type != Token.LETEXPR) throw Kit.codeBug()
                        }
                        val pop = Node(Token.EXPR_VOID, v)
                        pop.setLineColumnNumber(n.lineno, n.column)
                        result.addChildToBack(pop)
                    }
                    node = replaceCurrent(parent, previous, n, result)
                    n = node
                }
            }

            Token.TYPEOFNAME -> {
                val defining = scope.getDefiningScope(n.string!!)
                if (defining != null) {
                    n.scope = defining
                }
            }

            Token.TYPEOF, Token.IFNE -> {
                /*
                 * Suppress the undefined-property warning for o.p in these shapes:
                 * typeof o.p, if (o.p), if (!o.p), if (o.p == undefined), if (undefined == o.p)
                 */
                var child = n.firstChild!!
                if (type == Token.IFNE) {
                    while (child.type == Token.NOT) {
                        child = child.firstChild!!
                    }
                    if (child.type == Token.EQ || child.type == Token.NE) {
                        val first = child.firstChild!!
                        val last = child.lastChild!!
                        if (first.type == Token.UNDEFINED) {
                            child = last
                        } else if (last.type == Token.UNDEFINED) {
                            child = first
                        }
                    }
                }
                if (child.type == Token.GETPROP) {
                    child.type = Token.GETPROPNOWARN
                }
            }

            Token.SETNAME, Token.NAME, Token.SETCONST, Token.DELPROP -> {
                if (type == Token.SETNAME && inStrictMode) {
                    n.type = Token.STRICT_SETNAME
                    if (n.firstChild!!.type == Token.BINDNAME) {
                        val name = n.firstChild!!
                        if (name is Name && "eval" == name.identifier) {
                            // Assigning to eval is not allowed in strict mode.
                            Context.reportError("syntax error")
                        }
                    }
                }

                // Turn the name into a variable slot for faster access when possible.
                if (!createScopeObjects) {
                    val nameSource: Node?
                    if (type == Token.NAME) {
                        nameSource = n
                    } else {
                        val first = n.firstChild!!
                        if (first.type != Token.BINDNAME) {
                            if (type == Token.DELPROP) {
                                nameSource = null
                            } else {
                                throw Kit.codeBug()
                            }
                        } else {
                            nameSource = first
                        }
                    }
                    if (nameSource != null && nameSource.scope == null) {
                        val name = nameSource.string!!
                        val defining = scope.getDefiningScope(name)
                        if (defining != null) {
                            nameSource.scope = defining
                            when (type) {
                                Token.NAME -> n.type = Token.GETVAR
                                Token.SETNAME -> {
                                    n.type = Token.SETVAR
                                    nameSource.type = Token.STRING
                                }
                                Token.SETCONST -> {
                                    n.type = Token.SETCONSTVAR
                                    nameSource.type = Token.STRING
                                }
                                Token.DELPROP -> {
                                    // A local variable is permanent by definition.
                                    node = replaceCurrent(
                                        parent,
                                        previous,
                                        n,
                                        Node(Token.FALSE),
                                    )
                                    n = node
                                }
                                else -> throw Kit.codeBug()
                            }
                        }
                    }
                }
            }

            Token.OBJECTLIT -> {
                val propertyIds = n.getProp(Node.OBJECT_IDS_PROP) as Array<*>?
                propertyIds?.forEach { propertyId ->
                    if (propertyId is Node) {
                        transformCompilationUnitR(
                            tree,
                            propertyId,
                            if (n is Scope) n else scope,
                            createScopeObjects,
                            inStrictMode,
                        )
                    }
                }
            }
        }
        return n
    }

    /**
     * Starts the temporal dead zone of every `let`, `const` and class binding when its scope is
     * entered (ECMAScript 2015, 13.3.1; #137): the first statements of each block, loop and
     * function body store [UniqueTag.UNINITIALIZED] in its bindings, and the declaration's own
     * initialization replaces it. Doing it on every entry, not once per frame, gives a block in a
     * loop or a switch case a fresh dead zone each time. A script's own lexical bindings are left
     * out: they are properties of the global object here, where the marker would show.
     */
    private fun insertDeadZones(tree: ScriptNode) {
        fun names(scope: Scope): List<String> {
            val table = scope.symbolTable ?: return emptyList()
            // A function declared in a block is a let symbol too, but it is bound on entry.
            val functions = scope.functionNamesWithin
            return table.values.filter { s ->
                (s.declType == Token.LET || s.declType == Token.CONST) && !isTemporary(s.name!!) &&
                    (functions == null || s.name !in functions)
            }.map { it.name!! }
        }
        fun resets(names: List<String>): List<Node> = names.map { name ->
            val store = Node(Token.SETNAME, Node.newString(Token.BINDNAME, name), Node(Token.UNDEFINED))
            store.putIntProp(Node.LEXICAL_BINDING_PROP, Node.LEXICAL_RESET)
            Node(Token.EXPR_VOID, store)
        }
        fun prependResets(scope: Scope) {
            val list = names(scope)
            // Prepended in reverse, so they run in declaration order.
            for (r in resets(list).asReversed()) scope.addChildToFront(r)
        }
        // The resets are out of line, so that the frame every level of nesting leaves on the
        // stack stays small, as [transformNode] is.
        fun visit(node: Node) {
            var child = node.firstChild
            while (child != null) {
                val next = child.next
                if (child !is FunctionNode) {
                    if (child is Scope && (child.type == Token.BLOCK || child.type == Token.LOOP)) prependResets(child)
                    recursion.deeper { visit(child) }
                }
                child = next
            }
        }
        if (tree is FunctionNode) {
            val list = resets(names(tree))
            if (list.isNotEmpty()) {
                // After the parameters are bound, where the body's own scope begins.
                val bodyStart = tree.lastChild?.let { findBodyStart(it) }
                if (bodyStart != null) {
                    var after = bodyStart.second
                    for (r in list) {
                        bodyStart.first.addChildAfter(r, after)
                        after = r
                    }
                } else {
                    // The code of a function is its last child, the body.
                    val body = tree.lastChild ?: tree
                    for (r in list.asReversed()) body.addChildToFront(r)
                }
            }
        }
        visit(tree)
    }

    /** The marker where a function body starts after its parameters, and the node holding it. */
    private fun findBodyStart(node: Node): Pair<Node, Node>? {
        var child = node.firstChild
        while (child != null) {
            if (child.getIntProp(Node.FUNCTION_BODY_START_PROP, 0) != 0) return node to child
            if (child !is FunctionNode && child !is Scope) findBodyStart(child)?.let { return it }
            child = child.next
        }
        return null
    }

    /** A name the compiler made up for a temporary, by [ScriptNode.getNextTempName]. */
    private fun isTemporary(name: String): Boolean = name.startsWith('\u0000')

    protected open fun visitNew(node: Node, tree: ScriptNode) {}

    protected open fun visitCall(node: Node, tree: ScriptNode) {}

    protected open fun visitLet(
        createWith: Boolean,
        parent: Node,
        previous: Node?,
        scopeNode: Node,
    ): Node {
        val vars = scopeNode.firstChild!!
        var body = vars.next!!
        scopeNode.removeChild(vars)
        scopeNode.removeChild(body)
        val isExpression = scopeNode.type == Token.LETEXPR
        var result: Node
        val newVars: Node
        if (createWith) {
            result = Node(if (isExpression) Token.WITHEXPR else Token.BLOCK)
            result = replaceCurrent(parent, previous, scopeNode, result)
            val list = mutableListOf<Any?>()
            val objectLiteral = Node(Token.OBJECTLIT)
            var v = vars.firstChild
            while (v != null) {
                var currentVar = v
                if (currentVar.type == Token.LETEXPR) {
                    // Destructuring in a let expression, as in let ([x, y] = [3, 4]) {}
                    val destructuringNames = currentVar.getProp(Node.DESTRUCTURING_NAMES) as List<*>?
                    val c = currentVar.firstChild!!
                    if (c.type != Token.LET) throw Kit.codeBug()
                    // Put the initialization code at the front of the body.
                    body = if (isExpression) {
                        Node(Token.COMMA, c.next!!, body)
                    } else {
                        Node(Token.BLOCK, Node(Token.EXPR_VOID, c.next!!), body)
                    }
                    // Update the list and the object literal for the variables the destructuring
                    // assignment defines.
                    if (destructuringNames != null) {
                        list.addAll(destructuringNames)
                        for (i in destructuringNames.indices) {
                            objectLiteral.addChildToBack(Node(Token.VOID, Node.newNumber(0.0)))
                        }
                    }
                    currentVar = c.firstChild!! // should be a NAME, checked below
                }
                if (currentVar.type != Token.NAME) throw Kit.codeBug()
                list.add(ScriptRuntime.getIndexObject(currentVar.string!!))
                val init = currentVar.firstChild ?: Node(Token.VOID, Node.newNumber(0.0))
                objectLiteral.addChildToBack(init)
                v = v.next
            }
            // The temporaries an array pattern keeps its iterator in live here too, though no
            // declaration names them.
            (scopeNode as? Scope)?.symbolTable?.keys?.forEach { name ->
                if (name !in list) {
                    list.add(name)
                    objectLiteral.addChildToBack(Node(Token.VOID, Node.newNumber(0.0)))
                }
            }
            objectLiteral.putProp(Node.OBJECT_IDS_PROP, list.toTypedArray())
            newVars = Node(Token.ENTERWITH, objectLiteral)
            newVars.putIntProp(Node.LEXICAL_SCOPE_PROP, 1)
            result.addChildToBack(newVars)
            result.addChildToBack(Node(Token.WITH, body))
            result.addChildToBack(Node(Token.LEAVEWITH))
        } else {
            result = Node(if (isExpression) Token.COMMA else Token.BLOCK)
            result = replaceCurrent(parent, previous, scopeNode, result)
            newVars = Node(Token.COMMA)
            var v = vars.firstChild
            while (v != null) {
                var currentVar = v
                if (currentVar.type == Token.LETEXPR) {
                    // Destructuring in a let expression, as in let ([x, y] = [3, 4]) {}
                    val c = currentVar.firstChild!!
                    if (c.type != Token.LET) throw Kit.codeBug()
                    // Put the initialization code at the front of the body.
                    body = if (isExpression) {
                        Node(Token.COMMA, c.next!!, body)
                    } else {
                        Node(Token.BLOCK, Node(Token.EXPR_VOID, c.next!!), body)
                    }
                    // The LETEXPR goes away, so move its symbols.
                    Scope.joinScopes(currentVar as Scope, scopeNode as Scope)
                    currentVar = c.firstChild!! // should be a NAME, checked below
                }
                if (currentVar.type != Token.NAME) throw Kit.codeBug()
                val stringNode = Node.newString(currentVar.string!!)
                stringNode.scope = scopeNode as Scope
                val init = currentVar.firstChild ?: Node(Token.VOID, Node.newNumber(0.0))
                newVars.addChildToBack(Node(Token.SETVAR, stringNode, init))
                v = v.next
            }
            if (isExpression) {
                result.addChildToBack(newVars)
                scopeNode.type = Token.COMMA
                result.addChildToBack(scopeNode)
                scopeNode.addChildToBack(body)
                if (body is Scope) {
                    val scopeParent = body.parentScope
                    body.parentScope = scopeNode as Scope
                    scopeNode.parentScope = scopeParent
                }
            } else {
                result.addChildToBack(Node(Token.EXPR_VOID, newVars))
                scopeNode.type = Token.BLOCK
                result.addChildToBack(scopeNode)
                scopeNode.addChildrenToBack(body)
                if (body is Scope) {
                    val scopeParent = body.parentScope
                    body.parentScope = scopeNode as Scope
                    scopeNode.parentScope = scopeParent
                }
            }
        }
        return result
    }

    public companion object {
        private fun addBeforeCurrent(
            parent: Node,
            previous: Node?,
            current: Node,
            toAdd: Node,
        ): Node {
            if (previous == null) {
                if (current !== parent.firstChild) Kit.codeBug()
                parent.addChildToFront(toAdd)
            } else {
                if (current !== previous.next) Kit.codeBug()
                parent.addChildAfter(toAdd, previous)
            }
            return toAdd
        }

        private fun replaceCurrent(
            parent: Node,
            previous: Node?,
            current: Node,
            replacement: Node,
        ): Node {
            if (previous == null) {
                if (current !== parent.firstChild) Kit.codeBug()
                parent.replaceChild(current, replacement)
            } else if (previous.next === current) {
                // The check is needed because the tree may have been mutated.
                parent.replaceChildAfter(previous, replacement)
            } else {
                parent.replaceChild(current, replacement)
            }
            return replacement
        }
    }
}
