/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino.regexp

import io.github.yuroyami.kitejs.rhino.Characters
import io.github.yuroyami.kitejs.rhino.CodePointSet
import io.github.yuroyami.kitejs.rhino.UnicodeData

/**
 * The names of `\p{...}` and `\P{...}` (ECMAScript 2025, 22.2.1.9 and tables 66 to 68). A name is
 * matched exactly, so `\p{lu}` is an error. The data comes from the generated tables, so every target agrees.
 */
internal object UnicodeProperties {

    /** What a property stands for: code points, and for a property of strings also strings of several. */
    class Property(val set: CodePointSet, val strings: List<IntArray>? = null)

    /**
     * The property that the text between the braces names, or null when ECMA-262 has no such property.
     * [allowStrings] is the `v` flag, which alone knows the properties of strings.
     */
    fun find(text: String, allowStrings: Boolean): Property? {
        val equals = text.indexOf('=')
        if (equals >= 0) {
            val value = text.substring(equals + 1)
            val set = when (text.substring(0, equals)) {
                "General_Category", "gc" -> category(value)
                "Script", "sc" -> UnicodeData.script(value, extensions = false)
                "Script_Extensions", "scx" -> UnicodeData.script(value, extensions = true)
                else -> null
            }
            return set?.let { Property(it) }
        }
        if (allowStrings) {
            UnicodeData.stringProperty(text)?.let { strings ->
                val single = CodePointSet.Builder()
                for (s in strings) if (s.size == 1) single.add(s[0])
                return Property(single.build(), strings.filter { it.size > 1 })
            }
        }
        val set = when (text) {
            "Any" -> CodePointSet.ALL
            "ASCII" -> CodePointSet.of(0, 0x7F)
            "Assigned" -> UnicodeData.withCategoryIn(mask(Characters.UNASSIGNED).inv())
            else -> category(text) ?: UnicodeData.binaryProperty(text)
        }
        return set?.let { Property(it) }
    }

    private fun category(name: String): CodePointSet? = CATEGORIES[name]?.let { UnicodeData.withCategoryIn(it) }

    private fun mask(vararg categories: Int): Int = categories.fold(0) { bits, category -> bits or (1 shl category) }

    /** General category values, from PropertyValueAliases.txt, as sets of the categories in [Characters]. */
    private val CATEGORIES: Map<String, Int> by lazy {
        val map = HashMap<String, Int>()
        fun put(value: Int, vararg names: String): Int {
            for (name in names) map[name] = value
            return value
        }
        val lower = put(mask(Characters.LOWERCASE_LETTER), "Lowercase_Letter", "Ll")
        val title = put(mask(Characters.TITLECASE_LETTER), "Titlecase_Letter", "Lt")
        val upper = put(mask(Characters.UPPERCASE_LETTER), "Uppercase_Letter", "Lu")
        val cased = put(lower or title or upper, "Cased_Letter", "LC")
        val modifier = put(mask(Characters.MODIFIER_LETTER), "Modifier_Letter", "Lm")
        val otherLetter = put(mask(Characters.OTHER_LETTER), "Other_Letter", "Lo")
        put(cased or modifier or otherLetter, "Letter", "L")

        val spacing = put(mask(Characters.COMBINING_SPACING_MARK), "Spacing_Mark", "Mc")
        val enclosing = put(mask(Characters.ENCLOSING_MARK), "Enclosing_Mark", "Me")
        val nonspacing = put(mask(Characters.NON_SPACING_MARK), "Nonspacing_Mark", "Mn")
        put(spacing or enclosing or nonspacing, "Mark", "M", "Combining_Mark")

        val decimal = put(mask(Characters.DECIMAL_DIGIT_NUMBER), "Decimal_Number", "Nd", "digit")
        val letterNumber = put(mask(Characters.LETTER_NUMBER), "Letter_Number", "Nl")
        val otherNumber = put(mask(Characters.OTHER_NUMBER), "Other_Number", "No")
        put(decimal or letterNumber or otherNumber, "Number", "N")

        val connector = put(mask(Characters.CONNECTOR_PUNCTUATION), "Connector_Punctuation", "Pc")
        val dash = put(mask(Characters.DASH_PUNCTUATION), "Dash_Punctuation", "Pd")
        val close = put(mask(Characters.END_PUNCTUATION), "Close_Punctuation", "Pe")
        val final = put(mask(Characters.FINAL_QUOTE_PUNCTUATION), "Final_Punctuation", "Pf")
        val initial = put(mask(Characters.INITIAL_QUOTE_PUNCTUATION), "Initial_Punctuation", "Pi")
        val otherPunctuation = put(mask(Characters.OTHER_PUNCTUATION), "Other_Punctuation", "Po")
        val open = put(mask(Characters.START_PUNCTUATION), "Open_Punctuation", "Ps")
        put(connector or dash or close or final or initial or otherPunctuation or open, "Punctuation", "P", "punct")

        val currency = put(mask(Characters.CURRENCY_SYMBOL), "Currency_Symbol", "Sc")
        val modifierSymbol = put(mask(Characters.MODIFIER_SYMBOL), "Modifier_Symbol", "Sk")
        val math = put(mask(Characters.MATH_SYMBOL), "Math_Symbol", "Sm")
        val otherSymbol = put(mask(Characters.OTHER_SYMBOL), "Other_Symbol", "So")
        put(currency or modifierSymbol or math or otherSymbol, "Symbol", "S")

        val line = put(mask(Characters.LINE_SEPARATOR), "Line_Separator", "Zl")
        val paragraph = put(mask(Characters.PARAGRAPH_SEPARATOR), "Paragraph_Separator", "Zp")
        val space = put(mask(Characters.SPACE_SEPARATOR), "Space_Separator", "Zs")
        put(line or paragraph or space, "Separator", "Z")

        val control = put(mask(Characters.CONTROL), "Control", "Cc", "cntrl")
        val format = put(mask(Characters.FORMAT), "Format", "Cf")
        val unassigned = put(mask(Characters.UNASSIGNED), "Unassigned", "Cn")
        val privateUse = put(mask(Characters.PRIVATE_USE), "Private_Use", "Co")
        val surrogate = put(mask(Characters.SURROGATE), "Surrogate", "Cs")
        put(control or format or unassigned or privateUse or surrogate, "Other", "C")
        map
    }
}
