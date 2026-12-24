/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api.dtoa

/** Old Android releases have a parser of their own, so the engine's is used. */
internal actual fun platformDecimal(text: String): Double = Double.NaN
