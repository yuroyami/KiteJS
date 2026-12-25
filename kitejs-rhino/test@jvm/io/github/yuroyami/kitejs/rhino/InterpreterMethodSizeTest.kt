/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import java.io.DataInputStream
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The methods that run the instructions of a script have to stay small enough for the JVM.
 *
 * The first compiler of HotSpot gives up on a method that needs too many registers. It did so for
 * a method of 5,100 bytes here, and the JVM interpreted this interpreter until the second
 * compiler was done, which made a short script twice as slow (#386). Above 8,000 bytes no compiler
 * takes a method at all, and an embedder would have to set `-XX:-DontCompileHugeMethods`.
 */
class InterpreterMethodSizeTest {

    /** The largest method of upstream's interpreter has 2,724 bytes. */
    private val limit = 4000

    @Test
    fun noMethodOfTheInterpreterIsTooLargeForTheFirstCompiler() {
        val sizes = methodSizesOf("io/github/yuroyami/kitejs/rhino/Interpreter\$Companion.class")
        assertTrue("execute" in sizes, "Interpreter\$Companion has no execute method")
        val large = sizes.filterValues { it >= limit }
        assertTrue(large.isEmpty(), "$large: move the body of an instruction into a method of its own, or to another group.")
    }

    /** Every method of a class file, by name, with the length of its code. */
    private fun methodSizesOf(resource: String): Map<String, Int> {
        val bytes = javaClass.classLoader.getResourceAsStream(resource)?.readBytes()
            ?: error("$resource is not on the test classpath")
        val input = DataInputStream(bytes.inputStream())
        require(input.readInt() == -0x35014542) { "$resource is not a class file" }
        input.readUnsignedShort() // minor version
        input.readUnsignedShort() // major version

        val constants = arrayOfNulls<String>(input.readUnsignedShort())
        var index = 1
        while (index < constants.size) {
            when (val tag = input.readUnsignedByte()) {
                1 -> constants[index] = input.readUTF()
                7, 8, 16, 19, 20 -> input.skipBytes(2)
                15 -> input.skipBytes(3)
                3, 4, 9, 10, 11, 12, 17, 18 -> input.skipBytes(4)
                5, 6 -> {
                    input.skipBytes(8)
                    index++ // a long or a double takes two entries
                }
                else -> error("unknown constant pool tag $tag")
            }
            index++
        }

        input.skipBytes(6) // access flags, this class, super class
        input.skipBytes(2 * input.readUnsignedShort()) // interfaces
        repeat(input.readUnsignedShort()) { skipMember(input) } // fields

        val sizes = HashMap<String, Int>()
        repeat(input.readUnsignedShort()) {
            input.skipBytes(2) // access flags
            val name = constants[input.readUnsignedShort()]!!
            input.skipBytes(2) // descriptor
            repeat(input.readUnsignedShort()) {
                val attribute = constants[input.readUnsignedShort()]!!
                val length = input.readInt()
                if (attribute == "Code") {
                    input.skipBytes(4) // max stack, max locals
                    sizes[name] = input.readInt()
                    input.skipBytes(length - 8)
                } else {
                    input.skipBytes(length)
                }
            }
        }
        return sizes
    }

    private fun skipMember(input: DataInputStream) {
        input.skipBytes(6)
        repeat(input.readUnsignedShort()) {
            input.skipBytes(2)
            input.skipBytes(input.readInt())
        }
    }
}
