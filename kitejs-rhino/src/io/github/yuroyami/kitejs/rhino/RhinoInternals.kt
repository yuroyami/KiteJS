/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/**
 * Marks the engine itself: the lexer, the parser, the bytecode, the interpreter and the built-ins.
 * They are public because a port keeps upstream's structure, not as an API. Any release may change
 * or remove them without a word in the changelog.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "This is part of the Rhino engine's implementation. Any release may change or remove it.",
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.TYPEALIAS,
)
public annotation class RhinoInternals

/**
 * Marks the few types of the engine that a host object on Rhino is written against, such as
 * [Scriptable] and [ScriptableObject]. A release may change them, and its changelog then says so.
 * Code that only embeds the engine needs none of them.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.WARNING,
    message = "This is for host objects written against the Rhino engine. A release may change it, and the changelog says so.",
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.TYPEALIAS,
)
public annotation class RhinoHostApi
