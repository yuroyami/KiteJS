/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class KiteJsVersionTest {

    @Test
    fun theVersionIsTheOneTheModulesArePublishedUnder() {
        val template = File("../library.module-template.yaml").readText().substringAfter("publishing:")
        val version = Regex("(?m)^ +version: *(\\S+)").find(template)!!.groupValues[1]
        assertEquals(version, KITEJS_VERSION, "KiteJsVersion.kt and library.module-template.yaml disagree")
    }
}
