/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/** Anything that can be called from JavaScript. */
@RhinoHostApi
public interface Callable {

    public fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any?
}
