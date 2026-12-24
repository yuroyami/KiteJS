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
            if (hasValue(statement)) replaced = true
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

    /**
     * The value of a `finally` block counts only when a `break` or `continue` leaves it, so
     * nothing else in there may store one.
     */
    private fun finallyStatements(list: List<AstNode>) {
        val jump = list.indexOfFirst { it is BreakStatement || it is ContinueStatement }
        if (jump >= 0) {
            val before = list.subList(0, jump)
            statements(before, true)
            if (before.none { hasValue(it) }) resets.add(list[jump])
            return
        }
        for (node in list) {
            when (node) {
                is ExpressionStatement -> node.type = Token.EXPR_VOID
                is LabeledStatement -> node.statement?.let { finallyStatements(listOf(it)) }
                is IfStatement -> finallyStatements(listOfNotNull(node.thenPart, node.elsePart))
                is Loop -> node.body?.let { finallyStatements(listOf(it)) }
                is SwitchStatement -> for (case in node.cases) finallyStatements(case.statements ?: emptyList())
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
        is Block, is Scope -> children(node).any { hasValue(it) }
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
