/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.rhino.regexp.RegExpCase
import io.github.yuroyami.kitejs.rhino.regexp.UnicodeProperties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Unicode data of the engine against that of V8 and ICU, for every code point.
 *
 * A hash starts at 0 and takes each number as `hash * 31 + number`. For a set the numbers are the start
 * and the end of each range. For a mapping they are each character that changes and what it changes to.
 */
class UnicodeDataTest {

    @Test
    fun everyPropertyHasTheCharactersThatV8Has() {
        val wrong = ArrayList<String>()
        for ((name, expected) in UnicodeOracle.HASHES) {
            if (name in MAPPINGS) continue
            val set = UnicodeProperties.find(name, allowStrings = false)?.set
            var hash = 0
            if (set != null) for (i in 0 until set.rangeCount) hash = (hash * 31 + set.rangeStart(i)) * 31 + set.rangeEnd(i)
            if (set == null || hash != expected) wrong.add(name)
        }
        assertEquals(emptyList(), wrong)
        assertTrue(UnicodeOracle.HASHES.size > 400)
    }

    @Test
    fun theCaseMappingsAreThoseOfV8() {
        assertEquals(UnicodeOracle.HASHES["toLowerCase"], hashMapping(CaseMapping::toLowerCase))
        assertEquals(UnicodeOracle.HASHES["toUpperCase"], hashMapping(CaseMapping::toUpperCase))
    }

    @Test
    fun theNormalFormsAreThoseOfV8() {
        for (form in Normalizer.Form.entries) {
            assertEquals(UnicodeOracle.HASHES[form.name], hashMapping { Normalizer.normalize(it, form) }, form.name)
        }
    }

    @Test
    fun theSameCharactersMatchUnderTheIFlag() {
        assertEquals(UnicodeOracle.HASHES["match i"], hashCase(RegExpCase.upper, 0xFFFF))
        assertEquals(UnicodeOracle.HASHES["match iu"], hashCase(RegExpCase.folding, CodePointSet.MAX))
    }

    @Test
    fun namesAreExact() {
        for (name in listOf(
            "", "lu", "LATIN", "sc", "sc=", "sc=latin", "Script", "gc", "gc=Latin", "Alphabetic=Y", "Block=ASCII", "Any=Any",
            "sc=Latin=Latin", "Expands_On_NFC", "Other_Alphabetic", "InBasicLatin", "RGI_Emoji",
        )) {
            assertNull(UnicodeProperties.find(name, allowStrings = false), name)
        }
        assertTrue(UnicodeProperties.find("RGI_Emoji", allowStrings = true)!!.strings!!.isNotEmpty())
        // The aliases of a script name the same set, Qaac and Coptic among them.
        assertEquals(UnicodeProperties.find("sc=Coptic", false)!!.set.rangeCount, UnicodeProperties.find("sc=Qaac", false)!!.set.rangeCount)
    }

    private fun hashMapping(map: (String) -> String): Int {
        var hash = 0
        for (c in 0..CodePointSet.MAX) {
            if (c in 0xD800..0xDFFF) continue
            val text = Characters.codePointToString(c)
            val to = map(text)
            if (to == text) continue
            hash = hash * 31 + c
            var i = 0
            while (i < to.length) {
                val d = Characters.codePointAt(to, i)
                hash = hash * 31 + d
                i += Characters.charCount(d)
            }
        }
        return hash
    }

    private fun hashCase(case: RegExpCase, max: Int): Int {
        var hash = 0
        for (c in 0..max) {
            val same = case.close(c)
            if (same.rangeCount == 1 && same.rangeStart(0) == same.rangeEnd(0)) continue
            hash = hash * 31 + c
            for (i in 0 until same.rangeCount) for (d in same.rangeStart(i)..same.rangeEnd(i)) hash = hash * 31 + d
        }
        return hash
    }

    private companion object {
        val MAPPINGS = setOf("toLowerCase", "toUpperCase", "NFC", "NFD", "NFKC", "NFKD", "match i", "match iu")
    }
}
