/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.github.yuroyami.kitejs.api.dtoa

private fun numberOf(text: String): Double = js("Number(text)")

/** Every engine that follows ECMA-262 rounds the text of a number correctly up to 20 digits, and V8, SpiderMonkey and JavaScriptCore always. */
internal actual fun platformDecimal(text: String): Double = numberOf(text)
