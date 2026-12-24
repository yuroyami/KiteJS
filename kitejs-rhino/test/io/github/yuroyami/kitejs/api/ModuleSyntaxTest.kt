/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.Rhino
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** What the parser takes in a module and in a script, `out` being an export of each accepted module. */
class ModuleSyntaxTest {

    private fun check(vararg cases: Pair<String, String>) {
        for ((source, expected) in cases) {
            val answer = KiteJs(Rhino) { moduleLoader = ModuleLoader { if (it == "a") "export let x = 1, y = 2; export default 3" else null } }.use { js ->
                try {
                    js.evaluateModule(source).let { ns -> ns["out"].toString() }
                } catch (e: JsSyntaxError) {
                    "SyntaxError"
                } catch (e: JsError) {
                    e.name
                }
            }
            assertEquals(expected, answer, source)
        }
    }

    @Test
    fun declarations() = check(
        "import d, { x as z, default as e } from 'a'; export const out = [d, z, e].join()" to "3,1,3",
        "import d, * as ns from 'a' ; export const out = d + ns.x" to "4",
        "import {} from 'a'; import {x,} from 'a'; export let out = x" to "1",
        "import from from 'a'; export let out = from" to "3",
        "export { x as out } from 'a'" to "1",
        "export { default as out } from 'a'" to "3",
        "import { x } from 'a'; export { x as out }" to "1",
        "export var { out } = { out: 5 }, b" to "5",
        "var { v } = { v: 5 }; export { v as out }" to "5",
        "export const [out = 7] = []" to "7",
        "export default class { static n = 1 } export const out = 1" to "1",
        "export default (class {}); export const out = 1" to "1",
        "export default function () { return 4 } import f from '<module>'; export const out = f.name" to "default",
        "export default async () => 1\nexport const out = 1" to "1",
        "export { out }; function out() {} out = 6" to "6",
        "import 'a'\nexport const out = 1" to "1",
        "import/**/{x}/**/from/**/'a';export{x as out}" to "1",
    )

    @Test
    fun refusedDeclarations() = check(
        "import { x } from 'a'; let x" to "SyntaxError",
        "import { x } from 'a'; var x" to "SyntaxError",
        "import { x } from 'a'; var { x } = {}" to "SyntaxError",
        "import { x } from 'a'; let { x } = {}" to "SyntaxError",
        "import { x } from 'a'; function x() {}" to "SyntaxError",
        "import { x, y as x } from 'a'" to "SyntaxError",
        "import { eval } from 'a'" to "SyntaxError",
        "import { default } from 'a'" to "SyntaxError",
        "import { 'x' } from 'a'" to "SyntaxError",
        "import * from 'a'" to "SyntaxError",
        "import { x } 'a'" to "SyntaxError",
        "import d, from 'a'" to "SyntaxError",
        "import d, e from 'a'" to "SyntaxError",
        "{ import 'a' }" to "SyntaxError",
        "function f() { export let q }" to "SyntaxError",
        "export let q; export { q }" to "SyntaxError",
        "export default 1; export default 2" to "SyntaxError",
        "export { 'q' }" to "SyntaxError",
        "export { if }" to "SyntaxError",
        "export 1" to "SyntaxError",
        "export function () {}" to "SyntaxError",
        "function f() {} function f() {}" to "SyntaxError",
        "function f() {} var f" to "SyntaxError",
        "function f() {} var { f } = {}" to "SyntaxError",
        "var { f } = {}; function f() {}" to "SyntaxError",
        "let [f] = []; function f() {}" to "SyntaxError",
        "import x from 'a' with { type: 'json' }" to "SyntaxError",
        "return" to "SyntaxError",
        "var await" to "SyntaxError",
        "function f() { await }" to "SyntaxError",
        "<!-- comment" to "SyntaxError",
        "export let out = 1\n--> comment" to "SyntaxError",
        "new.target" to "SyntaxError",
        "import.meta = 1" to "SyntaxError",
        "[import.meta] = [1]" to "SyntaxError",
        "new import('a')" to "SyntaxError",
        "import()" to "SyntaxError",
        "import('a', 'b', 'c')" to "SyntaxError",
    )

    @Test
    fun topLevelAwait() = check(
        "export const out = await 1 + await 2" to "3",
        "let s = ''; for await (const c of ['a', Promise.resolve('b')]) s += c; export { s as out }" to "ab",
        "export let out; try { await Promise.reject('no') } catch (e) { out = e }" to "no",
        "export let out = 0; for (const i of [1, 2]) { out += await i }" to "3",
        "const f = async () => await 1; export const out = await f()" to "1",
        "export const out = (await import('a')).default" to "3",
    )

    @Test
    fun importCallsInAScript() = assertAnswers(
        "import.meta" to "throws SyntaxError",
        "import 'a'" to "throws SyntaxError",
        "import { x } from 'a'" to "throws SyntaxError",
        "export default 1" to "throws SyntaxError",
        "import x from 'a'" to "throws SyntaxError",
        "typeof import('a').catch(() => {})" to "object",
        "import('a').then === Promise.prototype.then" to "true",
        "Object.prototype.toString.call(import({ toString() { throw 1 } }))" to "[object Promise]",
    )

    @Test
    fun aStoppedModuleSettlesLaterImports() {
        var text = "for (;;) {}"
        KiteJs(Rhino) { instructionBudget = 100_000; moduleLoader = ModuleLoader { text } }.use { js ->
            assertFailsWith<JsEngineError> { js.evaluateModule("import 'loop'") }
            js.evaluate("var r; import('loop').catch(e => { r = e.message })")
            js.runMicrotasks()
            assertTrue("stopped" in js.evaluate("r").asString())
            text = "await null; for (;;) {}"
            assertFailsWith<JsEngineError> { js.evaluate("import('slow')") }
            js.evaluate("r = ''; import('slow').catch(e => { r = e.message })")
            js.runMicrotasks()
            assertTrue("stopped" in js.evaluate("r").asString())
        }
    }

    @Test
    fun aLoaderWithoutEndIsStopped() {
        var made = 0
        KiteJs(Rhino) { instructionBudget = 100_000; moduleLoader = ModuleLoader { "import 'm${made++}'" } }.use { js ->
            assertFailsWith<JsEngineError> { js.evaluateModule("import 'm'") }
        }
    }
}
