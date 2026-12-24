/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.ast

import io.github.yuroyami.kitejs.rhino.RhinoInternals
import io.github.yuroyami.kitejs.rhino.Token

/**
 * An object literal, which doubles as an object destructuring target. Node type is
 * [Token.OBJECTLIT].
 */
@RhinoInternals
public class ObjectLiteral(pos: Int = -1, len: Int = 1) : AstNode(pos, len), DestructuringForm {

    private var elementList: MutableList<AbstractObjectProperty>? = null

    /** Whether a comma follows a `...x` at the end, which a pattern does not take. */
    internal var hasCommaAfterSpread: Boolean = false

    override var isDestructuring: Boolean = false

    init {
        typeField = Token.OBJECTLIT
    }

    /** The properties, or an empty list if none were added. */
    public val elements: List<AbstractObjectProperty> get() = elementList ?: NO_ELEMS

    public fun setElements(elements: List<AbstractObjectProperty>?) {
        if (elements == null) {
            this.elementList = null
        } else {
            this.elementList?.clear()
            for (o in elements) addElement(o)
        }
    }

    public fun addElement(element: AbstractObjectProperty) {
        val list = elementList
            ?: mutableListOf<AbstractObjectProperty>().also { elementList = it }
        list.add(element)
        element.parent = this
    }

    override fun toSource(depth: Int): String {
        val sb = StringBuilder()
        sb.append(makeIndent(depth))
        sb.append("{")
        elementList?.let { elements ->
            sb.append("\n")
            for ((i, element) in elements.withIndex()) {
                sb.append(element.toSource(depth))
                if (sb[sb.length - 1] == '\n') {
                    sb.deleteAt(sb.length - 1)
                }
                if (i < elements.size - 1) {
                    sb.append(",")
                }
                sb.append("\n")
            }
        }
        sb.append("}")
        return sb.toString()
    }

    override fun visit(visitor: NodeVisitor) {
        if (visitor.visit(this)) {
            for (prop in elements) {
                prop.visit(visitor)
            }
        }
    }

    public companion object {
        private val NO_ELEMS: List<AbstractObjectProperty> = emptyList()
    }
}
