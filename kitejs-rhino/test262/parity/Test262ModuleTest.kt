/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.JsException
import io.github.yuroyami.kitejs.api.JsSyntaxError
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.api.ModuleLoader
import io.github.yuroyami.kitejs.api.function
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The module tests of test262, which [Test262ParityTest] skips because upstream has no modules to
 * compare with. Every file has to pass, except the ones that need something the port does not have.
 */
class Test262ModuleTest {

    private val corpusRoot = File(System.getProperty("test262.root", "../reference/test262"))

    /** Import attributes and what builds on them, and proposals the port does not implement. */
    private val unsupported = setOf(
        "import-attributes", "json-modules", "import-text", "import-defer", "import-bytes", "source-phase-imports",
        "source-phase-imports-module-source", "explicit-resource-management", "ShadowRealm", "Temporal", "decorators",
    )

    private fun metaList(meta: String, key: String): List<String> {
        val inline = Regex("(?m)^$key: \\[([^\\]]*)]").find(meta)
        if (inline != null) return inline.groupValues[1].split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val block = Regex("(?m)^$key:\\s*\\n((\\s+- .*\\n?)+)").find(meta) ?: return emptyList()
        return block.groupValues[1].lines().map { it.trim().removePrefix("- ") }.filter { it.isNotEmpty() }
    }

    @Test
    fun everyModuleTestPasses() {
        val tests = File(corpusRoot, "test")
        check(tests.isDirectory) { "test262 is missing. Run: bash tools/fetch-test262.sh" }
        val filter = System.getProperty("test262.filter", "")
        val failures = ArrayList<String>()
        var ran = 0
        for (file in tests.walkTopDown().filter { it.extension == "js" && "_FIXTURE" !in it.name }.sortedBy { it.path }) {
            val name = file.relativeTo(tests).invariantSeparatorsPath
            if (!name.startsWith(filter)) continue
            val text = file.readText()
            val meta = text.substringAfter("/*---", "").substringBefore("---*/").replace("\r\n", "\n")
            val flags = metaList(meta, "flags")
            val isModule = "module" in flags
            if (!isModule && "/dynamic-import/" !in name) continue
            if (metaList(meta, "features").any { it in unsupported }) continue
            ran++
            val negative = if ("negative:" in meta) Regex("type: (\\w+)").find(meta.substringAfter("negative:"))!!.groupValues[1] else null
            val printed = StringBuilder()
            val outcome = try {
                run(file, text, meta, isModule, "onlyStrict" in flags, printed)
                if ("async" !in flags || "Test262:AsyncTestComplete" in printed) "passed" else "printed $printed"
            } catch (e: JsSyntaxError) {
                "SyntaxError: ${e.message}"
            } catch (e: JsError) {
                // The engine is closed by now, so what the value says of itself is gone.
                e.message.orEmpty()
            } catch (e: JsException) {
                "stopped: $e"
            }
            if (if (negative == null) outcome != "passed" else !outcome.startsWith(negative)) failures += "$name: $outcome"
        }
        println("test262 modules: ran $ran files, ${failures.size} failed.")
        assertEquals(emptyList(), failures)
    }

    private fun run(file: File, text: String, meta: String, isModule: Boolean, strict: Boolean, printed: StringBuilder) {
        val loader = object : ModuleLoader {
            override fun load(name: String): String? = File(name).takeIf { it.isFile }?.readText()
            override fun resolve(specifier: String, referrer: String): String =
                // One staging test imports its neighbour without the "./".
                if ("/" in specifier) super.resolve(specifier, referrer) else File(file.parentFile, specifier).path
        }
        KiteJs(Rhino) {
            instructionBudget = 20_000_000
            moduleLoader = loader
        }.use { js ->
            js.global.function("print") { args -> printed.append(args.first()).append('\n'); null }
            js.evaluate("var \$262 = { evalScript(source) { return (0, eval)(source) }, global: globalThis }")
            for (include in listOf("assert.js", "sta.js", "doneprintHandle.js") + metaList(meta, "includes")) {
                js.evaluate(File(corpusRoot, "harness/$include").readText(), include)
            }
            // The harness names no error of its own class.
            js.evaluate("Test262Error.prototype.name = 'Test262Error'")
            if (isModule) js.evaluateModule(text, file.path)
            else js.evaluate((if (strict) "'use strict';\n" else "") + text, file.path)
        }
    }
}
