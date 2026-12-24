/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** The functions of `Object`. */
class ObjectFunctionsTest {

    /** A key that looks like an array index is the same property as the index (#315). */
    @Test
    fun from_entries_makes_properties_that_can_be_read_back() = assertAnswers(
        """var o = Object.fromEntries([['0', 'a'], ['7', 'b'], ['-1', 'c'], ['01', 'd'], ['4294967295', 'e'], ['7', 'f']]);
           [o[0], o[7], o['7'], o[-1], o['-1'], o['01'], o[4294967295], '7' in o, Object.keys(o)].join()""" to
            "a,f,f,c,c,d,e,true,0,7,-1,01,4294967295",
        "var o = Object.fromEntries(Object.entries({ 7: 'seven', a: 1 })); o[7] = 'new'; JSON.stringify(o)" to """{"7":"new","a":1}""",
        "var o = Object.fromEntries([['7', 1], ['a', 2]]); delete o[7]; JSON.stringify(Object.assign({}, o))" to """{"a":2}""",
        "var s = Symbol(); Object.fromEntries([[{ [Symbol.toPrimitive]: () => s }, 5]])[s]" to "5",
    )
}
