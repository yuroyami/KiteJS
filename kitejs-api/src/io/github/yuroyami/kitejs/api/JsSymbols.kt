/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

/**
 * The well-known symbols of one engine, from [KiteJs.symbols]. They are the engine's own, even when
 * a script has replaced `Symbol`.
 */
public class JsSymbols internal constructor(private val js: KiteJs) {

    private val known = HashMap<String, JsSymbol>()

    private fun of(name: String): JsSymbol = known.getOrPut(name) { js.wellKnownSymbol(name) }

    /** `Symbol.iterator`, the method that a `for...of` loop calls. */
    public val iterator: JsSymbol get() = of("iterator")

    /** `Symbol.asyncIterator`, the method that a `for await` loop calls. */
    public val asyncIterator: JsSymbol get() = of("asyncIterator")

    /** `Symbol.toPrimitive`, the method that turns an object into a number or a string. */
    public val toPrimitive: JsSymbol get() = of("toPrimitive")

    /** `Symbol.toStringTag`, the name in `[object Name]`. */
    public val toStringTag: JsSymbol get() = of("toStringTag")

    /** `Symbol.hasInstance`, the method that `instanceof` calls. */
    public val hasInstance: JsSymbol get() = of("hasInstance")

    /** `Symbol.species`, the constructor that methods of the built-ins make new objects with. */
    public val species: JsSymbol get() = of("species")

    /** `Symbol.isConcatSpreadable`, which `Array.prototype.concat` reads. */
    public val isConcatSpreadable: JsSymbol get() = of("isConcatSpreadable")

    /** `Symbol.unscopables`, which a `with` statement reads. */
    public val unscopables: JsSymbol get() = of("unscopables")

    /** `Symbol.match`, which `String.prototype.match` calls. */
    public val match: JsSymbol get() = of("match")

    /** `Symbol.matchAll`, which `String.prototype.matchAll` calls. */
    public val matchAll: JsSymbol get() = of("matchAll")

    /** `Symbol.replace`, which `String.prototype.replace` calls. */
    public val replace: JsSymbol get() = of("replace")

    /** `Symbol.search`, which `String.prototype.search` calls. */
    public val search: JsSymbol get() = of("search")

    /** `Symbol.dispose`, the method that a `using` declaration calls. */
    public val dispose: JsSymbol get() = of("dispose")

    /** `Symbol.asyncDispose`, the method that an `await using` declaration calls. */
    public val asyncDispose: JsSymbol get() = of("asyncDispose")

    /** `Symbol.split`, which `String.prototype.split` calls. */
    public val split: JsSymbol get() = of("split")
}
