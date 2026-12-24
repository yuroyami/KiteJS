/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/** What the import and export declarations of a module say (ECMAScript 2015, 16.2.1.6, ParseModule). */
internal class ModuleSyntax {

    /** An import of [name] from the module [request], or of its namespace object when [name] is null. */
    class Binding(val request: String, val name: String?)

    /** The specifiers the module asks for, each once, in the order of the source. */
    val requests = LinkedHashSet<String>()

    /** The local names the imports declare. */
    val imports = LinkedHashMap<String, Binding>()

    /** Exported name to the local name behind it. */
    val localExports = LinkedHashMap<String, String>()

    /** Exported name to the import it passes on. */
    val indirectExports = LinkedHashMap<String, Binding>()

    /** The modules of `export * from`. */
    val starExports = LinkedHashSet<String>()

    /** Whether the module awaits outside every function in it. */
    var hasAwait = false

    fun exports(name: String): Boolean = name in localExports || name in indirectExports

    companion object {
        /** The local name of a default export that has no name of its own. No script can write it. */
        const val DEFAULT_BINDING: String = "*default*"

        /** The name `import.meta` reads. No script can write it as an identifier. */
        const val META_BINDING: String = "import.meta"
    }
}
