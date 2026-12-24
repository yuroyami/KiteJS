/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.rhino.ast.AstNode
import io.github.yuroyami.kitejs.rhino.ast.Block
import io.github.yuroyami.kitejs.rhino.ast.BreakStatement
import io.github.yuroyami.kitejs.rhino.ast.ContinueStatement
import io.github.yuroyami.kitejs.rhino.ast.ExpressionStatement
import io.github.yuroyami.kitejs.rhino.ast.FunctionNode
import io.github.yuroyami.kitejs.rhino.ast.IfStatement
import io.github.yuroyami.kitejs.rhino.ast.LabeledStatement
import io.github.yuroyami.kitejs.rhino.ast.Loop
import io.github.yuroyami.kitejs.rhino.ast.Scope
import io.github.yuroyami.kitejs.rhino.ast.ScriptNode
import io.github.yuroyami.kitejs.rhino.ast.SwitchStatement
import io.github.yuroyami.kitejs.rhino.ast.TryStatement
import io.github.yuroyami.kitejs.rhino.ast.WithStatement

/**
 * Finds where a script has to forget the value of its last expression statement. An `if`, a loop,
 * a `switch`, a `try` or a `with` whose body gives no value has the value undefined, not the one
 * of the statement before it (ECMA-262, UpdateEmpty in 14.6.2, 14.7.1.2, 14.12.4 and 14.15.3).
 *
 * Only a statement whose value can become the value of the script gets a reset, so the others,
 * which are most of them, cost nothing.
 */
internal class CompletionValues private constructor() {

    private val resets = HashSet<AstNode>()

    /** [needed] says whether the value of the last statement that has one can be the script's. */
    private fun statements(list: List<AstNode>, needed: Boolean) {
        var replaced = false
        for (statement in list.asReversed()) {
            statement(statement, needed && (!replaced || canJump(statement)))
            // What comes before a jump is the value the jump leaves with.
            if (hasValue(statement)) replaced = true else if (canJump(statement)) replaced = false
        }
    }

    private fun statement(node: AstNode?, needed: Boolean) {
        if (!needed) return
        when (node) {
            null, is FunctionNode -> {}
            is LabeledStatement -> statement(node.statement, true)
            is IfStatement -> {
                resets.add(node)
                statement(node.thenPart, true)
                statement(node.elsePart, true)
            }
            is Loop -> {
                resets.add(node)
                statement(node.body, true)
            }
            is SwitchStatement -> {
                resets.add(node)
                statements(node.cases.flatMap { it.statements ?: emptyList() }, true)
            }
            is WithStatement -> {
                resets.add(node)
                statement(node.statement, true)
            }
            is TryStatement -> {
                resets.add(node)
                statement(node.tryBlock, true)
                for (clause in node.catchClauses) {
                    val body = clause.body ?: continue
                    resets.add(body)
                    statement(body, true)
                }
                node.finallyBlock?.let { finallyStatements(listOf(it)) }
            }
            is Block, is Scope -> statements(children(node), true)
        }
    }

    /** The loops, switches and labels of a `finally` block that a jump inside it can name. */
    private val inFinally = HashSet<Any?>()

    /** Whether [node] is a `break` or `continue` that leaves the `finally` block around it. */
    private fun leavesFinally(node: AstNode): Boolean = when (node) {
        is BreakStatement -> node.breakTarget !in inFinally
        is ContinueStatement -> node.targetLoop !in inFinally
        else -> false
    }

    /**
     * The value of a `finally` block counts only when a `break` or `continue` leaves it, so
     * nothing else in there may store one. The list of a [switch] can be entered at every case.
     */
    private fun finallyStatements(statements: List<AstNode>, switch: SwitchStatement? = null) {
        val jump = statements.indexOfLast { leavesFinally(it) }
        if (jump >= 0) {
            val before = statements.subList(0, jump)
            statements(before, true)
            if (before.none { hasValue(it) }) resets.add(statements[jump])
            // A case entered right at its jump leaves with no value of its own.
            var fallsInto = false
            for (case in switch?.cases ?: emptyList()) {
                val own = case.statements ?: emptyList()
                if (!fallsInto) own.firstOrNull()?.takeIf { it in before || it === statements[jump] }?.let { resets.add(it) }
                fallsInto = own.isNotEmpty() && own.none { leavesFinally(it) }
            }
        }
        val list = statements.subList(jump + 1, statements.size)
        for (node in list) {
            when (node) {
                is ExpressionStatement -> node.type = Token.EXPR_VOID
                is LabeledStatement -> {
                    inFinally.addAll(node.labels)
                    node.statement?.let { finallyStatements(listOf(it)) }
                }
                is IfStatement -> finallyStatements(listOfNotNull(node.thenPart, node.elsePart))
                is Loop -> {
                    inFinally.add(node)
                    node.body?.let { finallyStatements(listOf(it)) }
                }
                is SwitchStatement -> {
                    inFinally.add(node)
                    finallyStatements(node.cases.flatMap { it.statements ?: emptyList() }, node)
                }
                is WithStatement -> node.statement?.let { finallyStatements(listOf(it)) }
                is TryStatement -> {
                    finallyStatements(listOfNotNull(node.tryBlock))
                    for (clause in node.catchClauses) finallyStatements(listOfNotNull(clause.body))
                    finallyStatements(listOfNotNull(node.finallyBlock))
                }
                is FunctionNode -> {}
                is Block, is Scope -> finallyStatements(children(node))
            }
        }
    }

    /** Whether [node] always gives a value when it ends normally, undefined included. */
    private fun hasValue(node: AstNode): Boolean = when (node) {
        is ExpressionStatement -> node.type == Token.EXPR_RESULT
        is LabeledStatement -> node.statement?.let { hasValue(it) } == true
        is IfStatement, is Loop, is SwitchStatement, is WithStatement, is TryStatement -> true
        is FunctionNode -> false
        is Block, is Scope -> {
            // One question for each child, or nested blocks would take time without end.
            var value = false
            for (child in children(node)) {
                value = hasValue(child)
                if (value || canJump(child)) break
            }
            value
        }
        else -> false
    }

    private fun canJump(node: AstNode): Boolean {
        var found = false
        node.visit { n ->
            if (n is BreakStatement || n is ContinueStatement) found = true
            !found && n !is FunctionNode
        }
        return found
    }

    private fun children(node: Node): List<AstNode> = node.mapNotNull { it as? AstNode }

    companion object {
        fun of(script: ScriptNode): Set<AstNode> {
            if (script is FunctionNode) return emptySet()
            val values = CompletionValues()
            values.statements(values.children(script), true)
            return values.resets
        }
    }
}
