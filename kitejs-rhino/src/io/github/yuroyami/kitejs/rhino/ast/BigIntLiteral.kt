/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.ast

import io.github.yuroyami.kitejs.rhino.RhinoInternals
import io.github.yuroyami.kitejs.api.KBigInt
import io.github.yuroyami.kitejs.rhino.Token

/**
 * A BigInt literal such as `123n`. Node type is [Token.BIGINT].
 *
 * KMP: [bigInt] holds a [KBigInt], the digits-and-radix stand-in for BigInteger. Its
 * `toString` matches upstream only for decimal literals until Phase 5 lands real arithmetic.
 */
@RhinoInternals
public class BigIntLiteral : AstNode {

    /** The node's string value: the original source token. */
    public var value: String? = null
        set(value) {
            assertNotNull(value)
            field = value
        }

    private var bigIntValue: KBigInt? = null

    init {
        typeField = Token.BIGINT
    }

    public constructor() : super()

    public constructor(pos: Int) : super(pos)

    public constructor(pos: Int, len: Int) : super(pos, len)

    public constructor(pos: Int, value: String) : super(pos) {
        this.value = value
        length = value.length
    }

    public constructor(pos: Int, value: String, bigInt: KBigInt?) : this(pos, value) {
        this.bigInt = bigInt
    }

    override var bigInt: KBigInt?
        get() = bigIntValue
        set(value) {
            bigIntValue = value
        }

    override fun toSource(depth: Int): String =
        makeIndent(depth) + (bigIntValue?.let { it.toString() + "n" } ?: "<null>")

    override fun visit(visitor: NodeVisitor) {
        visitor.visit(this)
    }
}
