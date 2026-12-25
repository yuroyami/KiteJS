/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/** A native-stack space check where available; null leaves the configured depth guard in use. */
internal expect fun nativeStackProbe(): (() -> Boolean)?

/** Whether a call of the probe takes microseconds, so that a call into a function cannot ask every time. */
internal expect val isStackProbeSlow: Boolean
