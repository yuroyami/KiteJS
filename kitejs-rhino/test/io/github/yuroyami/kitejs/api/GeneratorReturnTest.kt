/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** What `return` on a generator answers. */
class GeneratorReturnTest {

    /** A generator that has not started, or has ended, answers the value it is given (#229). */
    @Test
    fun return_answers_its_value_when_the_body_does_not_run() = assertAnswers(
        "function* g() { yield 1 } var i = g(); JSON.stringify([i.return(7), i.return(8), i.return(), i.next()])" to
            """[{"value":7,"done":true},{"value":8,"done":true},{"done":true},{"done":true}]""",
        "function* g() { yield 1 } var i = g(); i.next(); i.next(); JSON.stringify(i.return('x'))" to """{"value":"x","done":true}""",
    )
}
