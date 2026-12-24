/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/** Decodes [UnicodeTables]. Each part is decoded when it is first asked for, and kept. */
internal object UnicodeData {

    private val categoryStarts: IntArray by lazy { rising(UnicodeTables.CATEGORY_STARTS) }
    private val categoryValues: IntArray by lazy { numbers(UnicodeTables.CATEGORY_VALUES) }

    /** The names of each script: the long one, the short one, and others. */
    private val scriptNames: Map<String, Int> by lazy {
        val map = HashMap<String, Int>()
        UnicodeTables.SCRIPT_NAMES.split(',').forEachIndexed { index, names -> for (name in names.split('.')) map[name] = index }
        map
    }

    private val binary: Map<String, Lazy<CodePointSet>> by lazy {
        val map = HashMap<String, Lazy<CodePointSet>>()
        for ((names, table) in UnicodeTables.BINARY) {
            val set = lazy { CodePointSet(rising(table)) }
            for (name in names.split('.')) map[name] = set
        }
        map
    }

    private val strings: Map<String, Lazy<List<IntArray>>> by lazy {
        val map = HashMap<String, Lazy<List<IntArray>>>()
        for ((name, table) in UnicodeTables.STRINGS) {
            map[name] = lazy { table.split(',').map { text -> numbers(text, '.') } }
        }
        map["RGI_Emoji"] = lazy { UnicodeTables.STRINGS.flatMap { (name, _) -> map.getValue(name).value } }
        map
    }

    val idStart: CodePointSet by lazy { binary.getValue("ID_Start").value }
    val idContinue: CodePointSet by lazy { binary.getValue("ID_Continue").value }

    /** The number of the general category of [codePoint], which [Characters] names. */
    fun category(codePoint: Int): Int {
        var lo = 0
        var hi = categoryStarts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (categoryStarts[mid] <= codePoint) lo = mid else hi = mid - 1
        }
        return categoryValues[lo]
    }

    /** The code points whose category is one of those whose bit is set in [mask]. */
    fun withCategoryIn(mask: Int): CodePointSet {
        val out = CodePointSet.Builder(64)
        for (i in categoryStarts.indices) {
            if (mask ushr categoryValues[i] and 1 == 0) continue
            out.add(categoryStarts[i], if (i + 1 < categoryStarts.size) categoryStarts[i + 1] - 1 else CodePointSet.MAX)
        }
        return out.build()
    }

    /** The set of a binary property that ECMA-262 lists, by its long or short name. */
    fun binaryProperty(name: String): CodePointSet? = binary[name]?.value

    /** The strings of a property of strings that ECMA-262 lists. */
    fun stringProperty(name: String): List<IntArray>? = strings[name]?.value

    /** The code points of a script, or with [extensions] those whose Script_Extensions hold it. */
    fun script(name: String, extensions: Boolean): CodePointSet? {
        val number = scriptNames[name] ?: return null
        val starts = rising(UnicodeTables.SCRIPT_STARTS)
        val values = numbers(UnicodeTables.SCRIPT_VALUES)
        val own = CodePointSet.Builder(32)
        for (i in starts.indices) {
            if (values[i] == number) own.add(starts[i], if (i + 1 < starts.size) starts[i + 1] - 1 else CodePointSet.MAX)
        }
        if (!extensions) return own.build()
        val ranges = rising(UnicodeTables.EXTENSION_RANGES)
        val listed = CodePointSet.Builder(64)
        val holding = CodePointSet.Builder(16)
        UnicodeTables.EXTENSION_VALUES.split(',').forEachIndexed { i, scripts ->
            listed.add(ranges[2 * i], ranges[2 * i + 1])
            if (number in numbers(scripts, '.')) holding.add(ranges[2 * i], ranges[2 * i + 1])
        }
        return own.build() subtract listed.build() union holding.build()
    }

    /** The code points that the simple case folding changes, in order, and what each folds to. */
    fun foldingKeys(): IntArray = rising(UnicodeTables.FOLDING_KEYS)

    fun foldingValues(): IntArray = numbers(UnicodeTables.FOLDING_VALUES)

    private fun rising(text: String): IntArray {
        val out = numbers(text)
        for (i in 1 until out.size) out[i] += out[i - 1]
        return out
    }

    /** The base 36 numbers of [text], which [separator] separates. */
    private fun numbers(text: String, separator: Char = ','): IntArray {
        if (text.isEmpty()) return IntArray(0)
        val out = IntArray(text.count { it == separator } + 1)
        var at = 0
        for (c in text) {
            if (c == separator) at++ else out[at] = out[at] * 36 + (if (c <= '9') c - '0' else c - 'a' + 10)
        }
        return out
    }
}
