/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api.dtoa

/**
 * The double nearest to [text], a decimal number that [DecimalParser] has checked, or NaN on a platform
 * whose parser does not always give the nearest one.
 */
internal expect fun platformDecimal(text: String): Double
