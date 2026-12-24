/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The interpreter reuses these numbers as bytecodes, so every value has to equal upstream's. The
 * icodes count down from 0 and the bytecode tokens count up, and the two ranges must not meet.
 */
class IcodeParityTest {

    private fun upstreamIcodeConstants(): Map<String, Int> {
        val cls = Class.forName("org.mozilla.javascript.Icode")
        return cls.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
            .associate { field ->
                field.isAccessible = true
                field.name to field.getInt(null)
            }
    }

    private fun portedIcodeConstants(): Map<String, Int> {
        // A Kotlin `const val` in a companion object becomes a static field on the class itself.
        val cls = Class.forName("io.github.yuroyami.kitejs.rhino.Icode")
        return cls.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
            .associate { field ->
                field.isAccessible = true
                field.name to field.getInt(null)
            }
    }

    @Test
    fun everyIcodeValueMatchesUpstream() {
        val expected = upstreamIcodeConstants()
        val actual = portedIcodeConstants()
        assertTrue(expected.size >= 89, "expected the upstream icode table, got ${expected.size}")

        val failures = mutableListOf<String>()
        // MIN_ICODE marks where the range ends rather than naming an operation, and the port's
        // range reaches further down for the icodes it adds. theIcodeRangeIsWhereUpstreamPutsIt
        // and theOnlyExtraIcodesAreThePortsOwn check that part.
        for ((name, value) in expected.filterKeys { it != "MIN_ICODE" }) {
            val ported = actual[name]
            if (ported == null) {
                failures.add("$name is missing from the port")
            } else if (ported != value) {
                failures.add("$name: upstream $value, ported $ported")
            }
        }
        assertEquals(emptyList(), failures, "icode values differ from upstream")
    }

    @Test
    fun theIcodeRangeIsWhereUpstreamPutsIt() {
        val expected = upstreamIcodeConstants()
        assertEquals(0, Icode.Icode_DELNAME)
        // The port adds icodes of its own for syntax upstream does not compile, so its range
        // reaches further down. Each one sits below every upstream code, so no upstream value
        // moves (the previous test pins that).
        assertTrue(
            Icode.MIN_ICODE <= expected["MIN_ICODE"]!!,
            "the port's range must cover upstream's: ${Icode.MIN_ICODE} against ${expected["MIN_ICODE"]}",
        )
        // The icodes must stay clear of the bytecode tokens, which run upward from FIRST_BYTECODE.
        assertTrue(Icode.MIN_ICODE < 0)
        assertTrue(Icode.MIN_ICODE >= Byte.MIN_VALUE, "every instruction must fit in a signed byte")
        assertTrue(Token.FIRST_BYTECODE_TOKEN > 0)
    }

    /** What the port adds below upstream's range, and why each one is there. */
    @Test
    fun theOnlyExtraIcodesAreThePortsOwn() {
        val upstream = upstreamIcodeConstants()
        val extras = portedIcodeConstants()
            .filterKeys { it.startsWith("Icode_") && it !in upstream }
            .toSortedMap()
        assertEquals(
            // Spread in an argument list: the number of arguments is a runtime matter, so the
            // call takes them as one array. Upstream's parser rejects that syntax.
            // A const a for head declares, bound afresh on every pass, by name and by frame slot
            //. Upstream's parser rejects that syntax too.
            // A class definition, `new.target` and the `super` call of a derived constructor
            //, which upstream has no syntax for. The `await` of an async function, and the
            // generator return whose value was stored before its finally blocks ran.
            // Testing a call reference's callee without losing its receiver (#132).
            // Lexical block initialization, source-position Annex B copies, saved switch
            // discriminants and per-iteration let environments.
            // The steps of a destructuring pattern, and closing a for-of loop's iterator on a
            // jump out of it (#81, #83, #96). The stores of a lexical binding's dead zone (#137).
            // The prototype in an object literal and the increment of a super property (#238, #233).
            // The line numbers above 65,535 (#255). The value a finally block keeps (#243). Modules (#261).
            listOf(
                "Icode_ANNEX_B_COPY", "Icode_AWAIT", "Icode_AWAIT_SETTLED", "Icode_CALL_SPREAD", "Icode_CLASS_BEGIN", "Icode_CLASS_CTOR", "Icode_CLASS_ELEMENT",
                "Icode_CLASS_END", "Icode_CLASS_PRIVATE_NAMES", "Icode_CREATE_ITERATION_SCOPE", "Icode_DESTRUCTURE", "Icode_DYNAMIC_IMPORT", "Icode_ENTER_FUNCTION_BODY", "Icode_ENUM_CLOSE",
                "Icode_GENERATOR_RETURN_RESULT", "Icode_INITCONST", "Icode_INITCONSTVAR",
                "Icode_INITIALIZE_PARAMETER", "Icode_INIT_BLOCK_FUNCTION", "Icode_INIT_LEXICAL", "Icode_INIT_LEXICAL_VAR", "Icode_LINE4", "Icode_LITERAL_PROTO", "Icode_LOCAL_STORE", "Icode_NEW_SPREAD", "Icode_NEW_TARGET", "Icode_OPTIONAL_CALL_LOOKUP", "Icode_PARAMETER_VALUE", "Icode_RESET_LEXICAL", "Icode_RESET_LEXICAL_VAR", "Icode_RESULT_RESTORE", "Icode_RESULT_SAVE", "Icode_SUPER_CALL", "Icode_SUPER_CALL_SPREAD",
                "Icode_SUPER_CTOR", "Icode_SUPER_ELEM_AND_THIS", "Icode_SUPER_ELEM_INC_DEC", "Icode_SUPER_PROP_AND_THIS", "Icode_SUPER_PROP_INC_DEC",
            ),
            extras.keys.toList(),
        )
        val lowestUpstream = upstream.values.min()
        assertTrue(extras.values.all { it < lowestUpstream }, "an added icode must sit below upstream's range")
    }

    @Test
    fun validityChecksMatchUpstream() {
        for (code in (Icode.MIN_ICODE - 5)..(Token.LAST_BYTECODE_TOKEN + 5)) {
            assertEquals(
                code >= Icode.MIN_ICODE && code <= 0 ||
                    code >= Token.FIRST_BYTECODE_TOKEN && code <= Token.LAST_BYTECODE_TOKEN,
                Icode.validBytecode(code),
                "validBytecode($code)",
            )
        }
    }

    @Test
    fun everyIcodeHasAName() {
        // bytecodeName returns the number unless printICode is on, so this checks the mapping
        // exists rather than its text: reaching the "icode without name" branch would throw.
        for (code in Icode.MIN_ICODE..0) {
            assertEquals(code.toString(), Icode.bytecodeName(code))
        }
        for (code in Token.FIRST_BYTECODE_TOKEN..Token.LAST_BYTECODE_TOKEN) {
            assertEquals(code.toString(), Icode.bytecodeName(code))
        }
    }
}
