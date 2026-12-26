/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino.contract

import io.github.yuroyami.kitejs.rhino.Rhino
import io.github.yuroyami.kitejs.rhino.RhinoConfig
import io.github.yuroyami.kitejs.testkit.ConfigContract
import io.github.yuroyami.kitejs.testkit.ErrorsContract
import io.github.yuroyami.kitejs.testkit.HandlesContract
import io.github.yuroyami.kitejs.testkit.HostBindingContract
import io.github.yuroyami.kitejs.testkit.LanguageContract
import io.github.yuroyami.kitejs.testkit.LimitsContract
import io.github.yuroyami.kitejs.testkit.LocaleDatesContract
import io.github.yuroyami.kitejs.testkit.LocaleNumbersContract
import io.github.yuroyami.kitejs.testkit.ModulesContract
import io.github.yuroyami.kitejs.testkit.PromisesContract
import io.github.yuroyami.kitejs.testkit.ValuesContract
import kotlin.test.Test
import kotlinx.coroutines.test.TestResult

/* The contract every engine keeps, from kitejs-testkit, run against Rhino. */

class RhinoValuesTest : ValuesContract<RhinoConfig>(Rhino)

class RhinoHandlesTest : HandlesContract<RhinoConfig>(Rhino)

class RhinoHostBindingTest : HostBindingContract<RhinoConfig>(Rhino)

class RhinoErrorsTest : ErrorsContract<RhinoConfig>(Rhino)

class RhinoModulesTest : ModulesContract<RhinoConfig>(Rhino)

class RhinoPromisesTest : PromisesContract<RhinoConfig>(Rhino)

class RhinoConfigTest : ConfigContract<RhinoConfig>(Rhino)

class RhinoLocaleDatesTest : LocaleDatesContract<RhinoConfig>(Rhino)
class RhinoLocaleNumbersTest : LocaleNumbersContract<RhinoConfig>(Rhino)

class RhinoLanguageTest : LanguageContract<RhinoConfig>(Rhino)

class RhinoLimitsTest : LimitsContract<RhinoConfig>(Rhino) {

    /** QuickJS reads only the start of a date, shortens a name in a message, and has no `toSource`. */
    @Test
    fun the_budget_counts_the_text_that_only_rhino_reads_in_full(): TestResult = assertCounted(
        "var s = 'x'.repeat(200000), o = {}, g = {}; o[s] = s;" +
            "for (var i = 0; i < 100; i++) Object.defineProperty(g, 'k' + i, { get: () => 1, enumerable: true });",
        "Date.parse(s)", "new Date(s)", "new String(s).toSource()", "uneval(s)", "o.toSource()", "g.toSource()", "new Error(s).toSource()",
        "try { null[s] } catch (e) {}", "try { undefined[s] = 1 } catch (e) {}",
    )

    @Test
    fun the_budget_counts_the_keys_of_an_integrity_check(): TestResult = assertCounted(
        "var a = new Array(3000).fill(7), z = Object.freeze(new Array(3000).fill(7));", "Object.isFrozen(z)", "Object.seal(a)",
    )

    @Test
    fun the_budget_counts_a_big_integer_in_an_error_message(): TestResult = assertCounted(
        "var m = 3n ** 20000n;",
        "try { [].toSorted(m) } catch (e) {}", "try { null[m] } catch (e) {}", "uneval(m)",
    )
}
