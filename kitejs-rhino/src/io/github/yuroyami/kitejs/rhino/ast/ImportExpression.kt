/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino.ast

import io.github.yuroyami.kitejs.rhino.RhinoInternals
import io.github.yuroyami.kitejs.rhino.Token

/**
 * `import(specifier, options)`, or `import.meta` when there is no [specifier] (ECMAScript 2020,
 * 13.3.10 and 13.3.12). Upstream has no modules.
 */
@RhinoInternals
public class ImportExpression : AstNode {

    public constructor(pos: Int, len: Int, specifier: AstNode?, options: AstNode?) : super(pos, len) {
        typeField = Token.IMPORT
        this.specifier = specifier
        this.options = options
        specifier?.parent = this
        options?.parent = this
    }

    public val specifier: AstNode?

    /** The second argument, whose `with` holds the import attributes. */
    public val options: AstNode?

    override fun toSource(depth: Int): String {
        val source = specifier ?: return makeIndent(depth) + "import.meta"
        return makeIndent(depth) + "import(" + source.toSource(0) + (options?.let { ", " + it.toSource(0) } ?: "") + ")"
    }

    override fun visit(visitor: NodeVisitor) {
        if (visitor.visit(this)) {
            specifier?.visit(visitor)
            options?.visit(visitor)
        }
    }
}
