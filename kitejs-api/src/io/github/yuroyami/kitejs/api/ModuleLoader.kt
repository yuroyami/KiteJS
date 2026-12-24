/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

/**
 * Where the text of an imported module comes from. Set one as [KiteJsConfig.moduleLoader].
 *
 * ```
 * val sources = mapOf("greet.js" to "export const greet = (name) => `hi ${name}`")
 * KiteJs(Rhino) { moduleLoader = ModuleLoader { name -> sources[name] } }.use { js ->
 *     js.evaluateModule("import { greet } from './greet.js'; globalThis.out = greet('you')")
 * }
 * ```
 *
 * An engine asks for each module once and keeps it by its name, so every import of one name gets
 * the same module.
 */
public fun interface ModuleLoader {

    /**
     * The source of the module [name], or null when there is none, which makes the import fail with a
     * `ReferenceError`. It runs on the engine's thread, while the engine waits. As in a host
     * function, a [JsThrow] or a [JsError] fails the import with its value, and any other exception stops the script.
     */
    public fun load(name: String): String?

    /**
     * The name of the module that [specifier] means in the module or script [referrer], for [load]
     * and for the engine to keep it by. A specifier that starts with `./` or `../` is a path from the
     * folder of [referrer], and any other one is the name as it is.
     */
    public fun resolve(specifier: String, referrer: String): String {
        if (!specifier.startsWith("./") && !specifier.startsWith("../")) return specifier
        // The scheme and the host of a URL, or the first slash of an absolute path, stay in place.
        val scheme = referrer.indexOf("://")
        val root = when {
            scheme >= 0 -> referrer.indexOfAny(charArrayOf('/', '?', '#'), scheme + 3).let { if (it < 0) referrer.length else it }
            else -> 0
        }
        val path = ArrayList<String>()
        val file = if (scheme >= 0) referrer.substring(root).substringBefore('?').substringBefore('#') else referrer.substring(root)
        for (segment in file.substringBeforeLast('/', "").split('/') + specifier.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> {}
                segment != ".." -> path.add(segment)
                path.isNotEmpty() && path.last() != ".." -> path.removeAt(path.lastIndex)
                root == 0 && !referrer.startsWith("/") -> path.add(segment)
            }
        }
        val start = if (scheme >= 0 || referrer.startsWith("/")) "/" else ""
        return referrer.substring(0, root) + start + path.joinToString("/")
    }
}
