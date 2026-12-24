/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.mozilla.javascript.ScriptRuntime as UpstreamScriptRuntime

/**
 * The ported message table is hand-copied from upstream's properties file. This
 * checks every key we carry against the upstream bundle, with and without arguments, so a typo
 * or a mangled line continuation cannot slip through.
 */
class MessageParityTest {

    /**
     * Keys upstream's code uses but its properties file never defines, and keys for errors
     * only the port raises, such as a refused definition, the class syntax and the early
     * errors upstream never checks, or async functions. Asking upstream for one of them raises a missing-resource
     * error rather than returning text, so there is nothing to compare against and the port writes
     * its own wording, after V8's where V8 has one.
     */
    private val addedByThePort = setOf(
        "msg.atob", "msg.btoa", "msg.bad.encoded.text", "msg.bad.option", "msg.stack.disposed", "msg.not.disposable",
        "msg.sum.not.number", "msg.json.raw", "msg.no.code.from.strings",
        // Modules.
        "msg.import.attribute", "msg.import.meta", "msg.import.top", "msg.export.name", "msg.export.dup", "msg.export.undeclared",
        "msg.module.load", "msg.module.no.export", "msg.module.ambiguous", "msg.module.stopped",
        "msg.missing.argument", "msg.typed.array.abstract.ctor", "msg.func.decl.not.in.block", "msg.define.refused",
        // Classes, private names, new.target and super.
        "msg.class.dup.ctor", "msg.class.extends", "msg.class.extends.proto", "msg.class.field.name",
        "msg.class.init.arguments", "msg.class.name", "msg.class.not.in.block", "msg.class.not.new",
        "msg.class.private.constructor", "msg.class.private.dup", "msg.class.special.ctor",
        "msg.class.static.prototype", "msg.derived.ctor.return", "msg.new.target", "msg.new.target.name",
        "msg.no.brace.after.class", "msg.no.brace.class", "msg.no.semi.class.field", "msg.private.alone",
        "msg.private.delete", "msg.private.host", "msg.private.in", "msg.private.method.write",
        "msg.private.no.getter", "msg.private.no.setter", "msg.private.read", "msg.private.super",
        "msg.private.twice", "msg.private.undeclared", "msg.private.write", "msg.super.alone",
        "msg.super.call", "msg.super.not.ctor", "msg.super.twice", "msg.this.before.super",
        "msg.uninitialized.binding",
        // Early errors of plain functions that upstream lets through.
        "msg.getter.params", "msg.setter.params", "msg.keyword.escaped", "msg.rest.default",
        "msg.use.strict.non.simple", "msg.no.function.name",
        // Const declarations need an initializer, except in for-in and for-of heads.
        "msg.const.no.init",
        // Async functions.
        "msg.async.decl.not.in.block", "msg.async.yield", "msg.await.params",
        // Rest elements and the iterator protocol of patterns (#81, #96).
        "msg.rest.not.last", "msg.iterator.result.not.object", "msg.destruct.not.coercible",
        "msg.for.await.of", "msg.iterator.no.throw", "msg.iterator.abstract", "msg.iterator.limit",
        "msg.empty.iterator.reduce", "msg.weakref.target", "msg.finalization.callback", "msg.finalization.target",
        "msg.finalization.same", "msg.finalization.token", "msg.arraybuf.not.resizable", "msg.arraybuf.max.length",
        "msg.sharedarraybuf.not.growable", "msg.sharedarraybuf.shrink", "msg.atomics.bad.array",
        "msg.atomics.not.waitable", "msg.atomics.not.shared", "msg.atomics.index", "msg.atomics.cannot.block",
        "msg.atomics.pause.arg",
        "msg.const.decl.not.in.block", "msg.delete.name.strict", "msg.no.octal.escape.strict",
        "msg.arg.not.string", "msg.re.too.complex", "msg.re.too.deep",
        "msg.delete.super",
    )

    /** Upstream drops an apostrophe here, because the formatter takes a single one as a quote (#398). */
    private val corrected = setOf("msg.cant.convert.to.bigint.isnt.integer", "msg.species.invalid.ctor")

    @Test
    fun theCorrectedMessagesAreStillWrongUpstream() {
        for (key in corrected) assertTrue(UpstreamScriptRuntime.getMessageById(key, "1") != ScriptRuntime.getMessageById(key, "1"), key)
    }

    private fun portedKeys(): List<String> {
        val field = Messages::class.java.getDeclaredField("en")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return (field.get(Messages) as Map<String, String>).keys.filterNot { it in addedByThePort || it in corrected }.sorted()
    }

    @Test
    fun theAddedKeysAreStillMissingUpstream() {
        // If upstream ever defines these, the port should take their wording instead.
        for (key in addedByThePort) {
            val upstream = try { UpstreamScriptRuntime.getMessageById(key) } catch (e: Exception) { null }
            assertEquals(null, upstream, "upstream now defines $key, so the port should use its text")
        }
    }

    @Test
    fun everyPortedKeyMatchesUpstream() {
        val keys = portedKeys()
        assertTrue(keys.size > 100, "expected the parser keys to be present, got ${keys.size}")
        for (key in keys) {
            assertEquals(
                UpstreamScriptRuntime.getMessageById(key),
                ScriptRuntime.getMessageById(key),
                "message $key",
            )
        }
    }

    @Test
    fun argumentSubstitutionMatchesUpstream() {
        val keys = portedKeys()
        for (key in keys) {
            // Feed one and two arguments so any {0} or {1} slot gets exercised.
            assertEquals(
                UpstreamScriptRuntime.getMessageById(key, "ARG0"),
                ScriptRuntime.getMessageById(key, "ARG0"),
                "message $key with one argument",
            )
            assertEquals(
                UpstreamScriptRuntime.getMessageById(key, "ARG0", "ARG1"),
                ScriptRuntime.getMessageById(key, "ARG0", "ARG1"),
                "message $key with two arguments",
            )
        }
    }
}
