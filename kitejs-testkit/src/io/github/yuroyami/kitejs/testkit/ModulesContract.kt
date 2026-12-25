/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.testkit

import io.github.yuroyami.kitejs.api.JsEngine
import io.github.yuroyami.kitejs.api.JsEngineError
import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.JsException
import io.github.yuroyami.kitejs.api.JsObject
import io.github.yuroyami.kitejs.api.JsSyntaxError
import io.github.yuroyami.kitejs.api.JsThrow
import io.github.yuroyami.kitejs.api.JsValue
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.KiteJsConfig
import io.github.yuroyami.kitejs.api.ModuleLoader
import io.github.yuroyami.kitejs.api.function
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestResult

/** ES modules: `evaluateModule`, the module loader, `import()` and what a failure looks like. */
public abstract class ModulesContract<C : KiteJsConfig>(engine: JsEngine<C>) : EngineContract<C>(engine) {

    private fun withModules(vararg sources: Pair<String, String>, body: (KiteJs) -> Unit): TestResult {
        val byName = mapOf(*sources)
        return withEngine({ moduleLoader = ModuleLoader { byName[it] } }, body)
    }

    private fun JsObject.text(name: String): String = this[name].asString()

    @Test
    public fun theAnswerIsTheNamespace(): TestResult = withEngine { js ->
        val ns = js.evaluateModule("export const a = 'x'; export function f() { return a + 'y' } export default 'z'; let b = 1; export { b as 'c d' }")
        assertEquals("x", ns.text("a"))
        assertEquals("z", ns.text("default"))
        assertEquals(1, ns["c d"].asInt())
        js.global["ns"] = ns
        assertEquals("a,c d,default,f|xy|[object Module]", js.evaluate("Object.keys(ns).join() + '|' + ns.f() + '|' + Object.prototype.toString.call(ns)").asString())
    }

    @Test
    public fun importsGoThroughTheLoader(): TestResult {
        val asked = ArrayList<String>()
        val sources = mapOf(
            "lib/a.js" to "import { b } from './sub/b.js'; import top, * as all from '../top.js'; export const a = b + top + all.named;",
            "lib/sub/b.js" to "export { c as b } from '../c.js'",
            "lib/c.js" to "export let c = 'c'",
            "top.js" to "export default 'T'; export const named = 'N'",
        )
        return withEngine({ moduleLoader = ModuleLoader { asked += it; sources[it] } }) { js ->
            val ns = js.evaluateModule("export * from 'lib/a.js'; export { default as t } from './top.js'")
            assertEquals("cTN", ns.text("a"))
            assertEquals("T", ns.text("t"))
            assertEquals(setOf("lib/a.js", "lib/sub/b.js", "lib/c.js", "top.js"), asked.toSet())
            assertEquals(4, asked.size)
            // A module runs and loads once.
            js.evaluateModule("import 'lib/a.js'", "again.js")
            assertEquals(4, asked.size)
        }
    }

    @Test
    public fun bindingsAreLiveAndReadOnly(): TestResult = withModules(
        "count.js" to "export let n = 0; export const up = () => ++n",
    ) { js ->
        val ns = js.evaluateModule(
            "import { n, up } from 'count.js'; import * as c from 'count.js'; const before = n; up(); up();" +
                "let kind = ''; try { n = 5 } catch (e) { kind = e.name } export const out = [before, n, c.n, kind].join()",
        )
        assertEquals("0,2,2,TypeError", ns.text("out"))
    }

    @Test
    public fun cyclesRun(): TestResult = withModules(
        "even.js" to "import { odd } from 'odd.js'; export function even(n) { return n == 0 || odd(n - 1) }",
        "odd.js" to "import { even } from 'even.js'; export function odd(n) { return n != 0 && even(n - 1) }",
    ) { js ->
        assertTrue(js.evaluateModule("import { even } from 'even.js'; export const out = even(10)")["out"].asBoolean())
    }

    @Test
    public fun topLevelAwait(): TestResult = withModules(
        "slow.js" to "await null; export const v = await Promise.resolve('late'); order.push('slow')",
        "quick.js" to "order.push('quick')",
    ) { js ->
        js.evaluate("var order = []")
        val ns = js.evaluateModule("import { v } from 'slow.js'; import 'quick.js'; order.push('main'); export const out = v + order")
        assertEquals("latequick,slow,main", ns.text("out"))
    }

    @Test
    public fun dynamicImport(): TestResult = withModules(
        "a.js" to "export const x = 1; export default 2; log.push('run')",
        "folder/entry.js" to "export const m = await import('./next.js')",
        "folder/next.js" to "export const y = 'next'",
    ) { js ->
        js.evaluate("var log = []; import('a.js').then(ns => log.push(ns.x + ns.default)); import('./a.js').then(ns => log.push(ns.x)); log.push('sync')")
        assertEquals("sync,run,3,1", js.evaluate("log.join()").asString())
        assertEquals("next", js.evaluateModule("import { m } from 'folder/entry.js'; export const out = m.y").text("out"))
        js.evaluate("log = []; import('missing').catch(e => log.push(e instanceof ReferenceError))")
        assertEquals("true", js.evaluate("log.join()").asString())
    }

    @Test
    public fun aModuleThatFailsBesideASlowOne(): TestResult = withModules(
        "slow" to "await null; export let v = 1",
        "bad" to "throw new RangeError('t')",
    ) { js ->
        assertEquals("RangeError", assertFailsWith<JsError> { js.evaluateModule("import 'slow'; import 'bad'") }.name)
        js.runMicrotasks()
    }

    @Test
    public fun aFinishedSlowModuleCanBeImportedAgain(): TestResult = withModules("slow" to "await null; export let v = 1") { js ->
        js.evaluateModule("import 'slow'; globalThis.r = 0")
        js.evaluate("import('slow').then(n => { globalThis.r = n.v })")
        js.runMicrotasks()
        assertEquals(1, js.evaluate("r").asInt())
    }

    @Test
    public fun aModuleRunFromAHostFunctionStillThrows(): TestResult = withEngine { js ->
        js.global.function("run") { args ->
            try {
                js.evaluateModule(args[0].asString())["a"]
            } catch (e: JsError) {
                e.name
            }
        }
        assertEquals("RangeError", js.evaluate("run('throw new RangeError(1)')").asString())
        assertEquals(3, js.evaluate("run('export let a = 3')").asInt())
    }

    @Test
    public fun generatedCodeImportsRelativeToItsFile(): TestResult = withEngine({
        moduleLoader = ModuleLoader { "globalThis.r += '$it;'" }
    }) { js ->
        js.evaluate("var r = ''; (0, eval)(\"import('./x')\"); eval(\"import('./y')\"); new Function(\"import('./z')\")()", "d/b.js")
        js.runMicrotasks()
        assertEquals("d/x;d/y;d/z;", js.evaluate("r").asString())
    }

    @Test
    public fun theLoaderCanImportWhatIsBeingLoaded(): TestResult {
        lateinit var engine: KiteJs
        var asked = 0
        return withEngine({
            moduleLoader = ModuleLoader {
                if (it == "a" && asked++ == 0) engine.evaluate("import('main').catch(() => 0)")
                "export let v = '$it'"
            }
        }) { js ->
            engine = js
            assertEquals("ab", js.evaluateModule("import { v as a } from 'a'; import { v as b } from 'b'; export let r = a + b", "main").text("r"))
        }
    }

    @Test
    public fun aRunningModuleCanBeImportedFromAHostFunction(): TestResult = withModules(
        "a" to "run(\"import { v } from 'a'\"); export var v = 1",
        "slow" to "await null; run(\"import 'slow'\"); export let v = 2",
    ) { js ->
        js.global.function("run") { args -> js.evaluateModule(args[0].asString()); null }
        assertEquals(1, js.evaluateModule("export { v } from 'a'")["v"].asInt())
        assertEquals(2, js.evaluateModule("export { v } from 'slow'")["v"].asInt())
    }

    @Test
    public fun theLoaderCanImportWhatIsBeingLoadedTwice(): TestResult {
        lateinit var engine: KiteJs
        val sources = mapOf("a" to "import 'b'; import 'c'; export let v = 1", "b" to "", "c" to "")
        val asked = HashMap<String, Int>()
        return withEngine({
            moduleLoader = ModuleLoader { name ->
                if (name != "a" && asked.put(name, 1) == null) engine.evaluateModule("import 'a'")
                sources[name]
            }
        }) { js ->
            engine = js
            assertEquals(1, js.evaluateModule("export { v } from 'a'")["v"].asInt())
        }
    }

    @Test
    public fun aModuleStoppedAfterAnAwaitStaysFailed(): TestResult = test {
        open {
            instructionBudget = 100_000
            moduleLoader = ModuleLoader { if (it == "slow") "await 0; for (;;);" else "import 'slow'" }
        }.use { js ->
            assertFailsWith<JsEngineError> { js.evaluateModule("import 'slow'") }
            for (name in listOf("slow", "over")) {
                val e = assertFailsWith<JsError>(name) { js.evaluateModule("import '$name'") }
                assertEquals("The module 'slow' was stopped", e.errorMessage, name)
            }
            assertEquals(2, js.evaluate("1 + 1").asInt())
        }
    }

    @Test
    public fun aStopNamesTheModuleThatRanAndEndsItsSiblings(): TestResult = test {
        var siblingRan = false
        val sources = mapOf(
            "tla" to "await 0; export let k = 3",
            "loop" to "import { k } from 'tla'; for (;;);",
            "sibling" to "import { k } from 'tla'; ran(); export let s = k",
        )
        open {
            instructionBudget = 100_000
            moduleLoader = ModuleLoader { sources[it] }
        }.use { js ->
            js.global.function("ran") { siblingRan = true; null }
            assertFailsWith<JsEngineError> { js.evaluateModule("import 'loop'; import 'sibling'") }
            assertFalse(siblingRan, "the sibling ran after the stop")
            for (name in listOf("loop", "sibling")) {
                val e = assertFailsWith<JsError>(name) { js.evaluateModule("import '$name'") }
                assertEquals("The module 'loop' was stopped", e.errorMessage, name)
            }
            assertEquals(3, js.evaluateModule("export { k } from 'tla'")["k"].asInt())
        }
    }

    @Test
    public fun aStopEndsTheModulesThatWaitWithAnAwaitOfTheirOwn(): TestResult = test {
        val ran = mutableListOf<String>()
        for (loop in listOf("for (;;);", "for (;;); await 0")) {
            ran.clear()
            val sources = mapOf(
                "tla" to "await 0; export let k = 3",
                "started" to "import { k } from 'tla'; await 0; ran('started'); export let a = 1",
                "loop" to "import { k } from 'tla'; $loop",
                "sibling" to "import { k } from 'tla'; ran('sibling')",
            )
            open {
                instructionBudget = 100_000
                moduleLoader = ModuleLoader { sources[it] }
            }.use { js ->
                js.global.function("ran") { args -> ran += args[0].asString(); null }
                assertFailsWith<JsEngineError> { js.evaluateModule("import 'started'; import 'loop'; import 'sibling'") }
                for (name in listOf("started", "loop", "sibling")) {
                    val e = assertFailsWith<JsError>(name) { js.evaluateModule("import '$name'") }
                    assertEquals("The module 'loop' was stopped", e.errorMessage, "$loop $name")
                }
                assertEquals(emptyList(), ran, loop)
            }
        }
    }

    @Test
    public fun whatWaitedForASlowModuleCanBeImportedAgain(): TestResult = withModules(
        "c" to "await 0; export const c = 1",
        "b" to "import 'c'; export const b = 1",
    ) { js ->
        repeat(2) { assertEquals(1, js.evaluateModule("import { b } from 'b'; export const r = b")["r"].asInt()) }
    }

    @Test
    public fun aCycleThroughABarrelFileRuns(): TestResult = withModules(
        "index" to "export * from 'b'; export * from 'a'",
        "b" to "import { x } from 'index'; import * as all from 'index'; export const f = () => x + all.x",
        "a" to "export const x = 5",
    ) { js ->
        assertEquals(10, js.evaluateModule("import { f } from 'index'; export const r = f()")["r"].asInt())
    }

    @Test
    public fun aModuleTheLoaderAlreadyRanIsNotRunAgain(): TestResult {
        lateinit var engine: KiteJs
        val sources = mapOf("b" to "export { v } from 'd'", "d" to "globalThis.runs = (globalThis.runs || 0) + 1; export let v = 2")
        var hasNested = false
        return withEngine({
            moduleLoader = ModuleLoader { name ->
                if (name == "d" && !hasNested) {
                    hasNested = true
                    engine.evaluateModule("import 'b'")
                }
                sources[name]
            }
        }) { js ->
            engine = js
            assertEquals(2, js.evaluateModule("import * as b from 'b'; export const r = b.v")["r"].asInt())
            assertEquals(1, js.global["runs"].asInt())
        }
    }

    @Test
    public fun importMetaHasTheName(): TestResult = withEngine { js ->
        assertEquals("folder/x.js", js.evaluateModule("export const u = import.meta.url", "folder/x.js").text("u"))
    }

    @Test
    public fun aModuleIsStrictAndHasItsOwnScope(): TestResult = withEngine { js ->
        val ns = js.evaluateModule("var hidden = 1; function f() { return this } export const out = [typeof this, typeof f(), typeof globalThis.hidden].join()")
        assertEquals("undefined,undefined,undefined", ns.text("out"))
        assertEquals("undefined", js.evaluate("typeof hidden").asString())
        assertFailsWith<JsSyntaxError> { js.evaluateModule("with ({}) {}") }
        assertFailsWith<JsSyntaxError> { js.evaluate("export const a = 1") }
        assertFailsWith<JsSyntaxError> { js.evaluate("import 'a.js'") }
    }

    @Test
    public fun failuresReachTheCaller(): TestResult = withModules(
        "throws.js" to "throw new RangeError('inside')",
        "bad.js" to "export const = 1",
        "empty.js" to "",
    ) { js ->
        assertEquals("RangeError", assertFailsWith<JsError> { js.evaluateModule("import 'throws.js'") }.name)
        // What a module threw stays its answer.
        assertEquals("inside", assertFailsWith<JsError> { js.evaluateModule("import 'throws.js'") }.errorMessage)
        assertEquals("RangeError", assertFailsWith<JsError> { js.evaluateModule("await null; throw new RangeError('x')") }.name)
        assertEquals("ReferenceError", assertFailsWith<JsError> { js.evaluateModule("import 'missing.js'") }.name)
        assertFailsWith<JsException> { js.evaluateModule("import 'bad.js'") }
        assertFailsWith<JsException> { js.evaluateModule("import { nothing } from 'empty.js'") }
        assertFailsWith<JsSyntaxError> { js.evaluateModule("export { missing }") }
        // What asks for JSON must not run as code.
        assertFailsWith<JsSyntaxError> { js.evaluateModule("import x from 'empty.js' with { type: 'json' }") }
    }

    @Test
    public fun aChainPastTheStackIsARangeError(): TestResult = withEngine({
        moduleLoader = ModuleLoader { name -> name.toInt().let { if (it == 0) "export const x = 1" else "export * from '${it - 1}'" } }
    }) { js ->
        assertEquals(1, js.evaluateModule("import { x } from '100'; export const y = x")["y"].asInt())
        // An engine whose stack holds the whole chain can run it. None can end in anything else.
        val error = runCatching { js.evaluateModule("import '6000'") }.exceptionOrNull()
        if (error != null) assertEquals("RangeError", (error as? JsError)?.name, "$error")
        assertEquals(2, js.evaluate("1 + 1").asInt())
    }

    @Test
    public fun namesThatDifferInALineBreakAreTwoModules(): TestResult = withModules(
        "a\n.js" to "export const x = 1",
        "a\r.js" to "export const x = 2",
        "a\uFFFD.js" to "export const x = 3",
    ) { js ->
        val main = js.evaluateModule("import { x as a } from 'a\\n.js'; import { x as b } from 'a\\r.js'; import { x as c } from 'a\\uFFFD.js'; export const all = a + '' + b + c")
        assertEquals("123", main["all"].asString())
    }

    @Test
    public fun theLoaderCanThrow(): TestResult = withEngine({
        moduleLoader = ModuleLoader { if (it == "js") throw JsThrow(JsValue.wrap("refused")) else throw IllegalStateException("broken") }
    }) { js ->
        assertEquals("caught refused", js.evaluateModule("export let out; try { await import('js') } catch (e) { out = 'caught ' + (e.message ?? e) }").text("out"))
        assertFailsWith<JsError> { js.evaluateModule("import 'js'", "b.js") }
        assertFailsWith<JsEngineError> { js.evaluateModule("import 'kotlin'", "c.js") }
        assertFailsWith<JsEngineError> { js.evaluate("import('kotlin').catch(() => {})") }
        assertEquals(2, js.evaluate("1 + 1").asInt())
    }

    @Test
    public fun withoutALoaderEveryImportFails(): TestResult = withEngine { js ->
        assertEquals("ReferenceError", assertFailsWith<JsError> { js.evaluateModule("import 'a.js'") }.name)
        assertEquals("ReferenceError", js.evaluateModule("export let out; try { await import('a') } catch (e) { out = e.name }").text("out"))
    }

    @Test
    public fun aFailureAfterTheCallGoesToTheHook(): TestResult = test {
        val reasons = ArrayList<JsValue>()
        open { onUnhandledRejection = { reasons += it } }.use { js ->
            js.evaluate("var fail; var wait = new Promise((_, r) => { fail = r })")
            js.evaluateModule("export const early = 1; await wait")
            js.evaluate("fail('later')")
            assertEquals(listOf("later"), reasons.map { it.asString() })
            // One that the call itself reports does not go to the hook too.
            assertFailsWith<JsError> { js.evaluateModule("throw 1", "other.js") }
            assertEquals(1, reasons.size)
        }
    }

    @Test
    public fun specifiersResolveAgainstTheReferrer() {
        val loader = ModuleLoader { null }
        fun check(expected: String, specifier: String, referrer: String) = assertEquals(expected, loader.resolve(specifier, referrer))
        check("b.js", "b.js", "x/a.js")
        check("x/b.js", "./b.js", "x/a.js")
        check("b.js", "../b.js", "x/a.js")
        check("../b.js", "../../b.js", "x/a.js")
        check("b.js", "./b.js", "<module>")
        check("/b.js", "../../b.js", "/x/a.js")
        check("https://h/b/c.js", "../b/./c.js", "https://h/x/a.js")
        check("https://h/c.js", "../../../c.js", "https://h/x/a.js")
        check("https://h/c.js", "./c.js", "https://h")
        check("https://h/x/b.js", "./b.js", "https://h/x/a.js?u=/q/r#/s")
    }
}
