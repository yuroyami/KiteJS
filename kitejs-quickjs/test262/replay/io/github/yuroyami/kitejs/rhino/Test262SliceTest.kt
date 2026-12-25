/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

// The package of kitejs-rhino's replay, whose readers and front matter this one shares.
package io.github.yuroyami.kitejs.rhino

import io.github.yuroyami.kitejs.quickjs.QuickJs
import io.github.yuroyami.kitejs.quickjs.QuickJsExecution
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest

/** Reads one validated artifact file. */
internal expect fun readTest262Bundle(name: String): String

/** Records the case about to run, where the target can write a file. */
internal expect fun markTest262Case(name: String)

/**
 * Replays the corpus on QuickJS. A case has to pass, or to end as `test262/failing.tsv` says. The
 * outcomes that Rhino recorded in the corpus play no part.
 */
class Test262SliceTest {

    /** They compare the last digits of a function that the C library computes, and the one of WebAssembly misses them. */
    private val inexact = setOf("staging/sm/Math/exp-exact.js", "staging/sm/Math/log2-approx.js")

    private fun decode(text: String): String = Base64.decode(text).decodeToString()

    @Test
    fun everyCasePassesOrIsAKnownFailure(): TestResult = runTest(timeout = 3.hours) {
        QuickJs.load()
        assertEquals(TEST262_MANIFEST, readTest262Bundle("manifest.json"), "Replay manifest changed after validation")
        val harness = readTest262Bundle("harness.tsv").lineSequence().filter { it.isNotEmpty() }.associate { line ->
            line.substringBefore('\t') to decode(line.substringAfter('\t'))
        }
        val known = TEST262_FAILING.lineSequence().filter { it.isNotEmpty() && !it.startsWith("#") }.associate { line ->
            line.substringBeforeLast('\t') to line.substringAfterLast('\t')
        }
        val differences = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var passed = 0
        var strictCases = 0
        for (shard in TEST262_SHARDS) {
            for (line in readTest262Bundle(shard).lineSequence().filter { it.isNotEmpty() }) {
                val parts = line.split('\t')
                assertEquals(4, parts.size, "Malformed replay record in $shard")
                val (path, mode, _, encodedSource) = parts
                assertTrue(seen.add("$path\t$mode"), "Duplicate replay case: $path [$mode]")
                val source = decode(encodedSource)
                val meta = Test262FrontMatter.parse(source)
                markTest262Case("$path [$mode]")
                val actual = QuickJsExecution.run(path, source, meta, strict = mode == "strict",
                    harness = meta.harnessFiles().map { harness[it] ?: error("Missing harness: $it") })
                if (mode == "strict") strictCases++
                // tools/test262.py replay --update makes the list from these lines.
                if (actual == QuickJsExecution.PASS) passed++ else println("TEST262_FAILING=$path\t$mode\t$actual")
                val expected = known["$path\t$mode"] ?: QuickJsExecution.PASS
                if (actual != expected && !(path in inexact && actual.startsWith("threw "))) differences.add("$path [$mode]: expected $expected; actual $actual")
            }
        }
        // A filtered corpus holds only some of the cases in the list.
        val stale = if ("\"filter\": \"\"" in TEST262_MANIFEST) known.keys - seen else emptySet()
        println("TEST262_RESULT={" +
            "\"engine\":\"quickjs\",\"engineCommit\":\"$TEST262_ENGINECOMMIT\"" +
            ",\"engineSources\":\"$TEST262_ENGINESOURCES\",\"corpusCommit\":\"$TEST262_CORPUSCOMMIT\"" +
            ",\"oracleVersion\":\"$TEST262_ORACLEVERSION\"" +
            ",\"executed\":${seen.size},\"strict\":$strictCases,\"sloppy\":${seen.size - strictCases}" +
            ",\"passed\":$passed,\"nonPassing\":${seen.size - passed},\"mismatches\":${differences.size}}")
        assertEquals(TEST262_CASE_COUNT, seen.size, "Replay did not execute the exact selected denominator")
        assertEquals(emptyList(), differences.take(30), "${differences.size} cases differ from test262/failing.tsv")
        assertEquals(emptyList(), stale.take(30), "${stale.size} lines of test262/failing.tsv name a case that the corpus lacks")
    }
}
