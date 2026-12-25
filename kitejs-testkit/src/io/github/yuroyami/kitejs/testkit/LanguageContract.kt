/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.testkit

import io.github.yuroyami.kitejs.api.JsEngine
import io.github.yuroyami.kitejs.api.JsError
import io.github.yuroyami.kitejs.api.KiteJsConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.test.TestResult
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetIn

/** Points of the language that one engine or the other once had wrong. The answers are those of V8. */
public abstract class LanguageContract<C : KiteJsConfig>(engine: JsEngine<C>) : EngineContract<C>(engine) {

    /** Runs each script in an engine of its own and compares the string of what it answers. */
    private fun answers(vararg cases: Pair<String, String>, configure: C.() -> Unit = {}): TestResult = test {
        val wrong = cases.mapNotNull { (script, expected) ->
            val answer = open(configure).use { js ->
                try {
                    js.global["answer"] = js.evaluate(script)
                    js.evaluate("String(answer)").asString()
                } catch (e: JsError) {
                    "throws ${e.name}"
                }
            }
            if (answer == expected) null else "$script\n    expected: $expected\n    answered: $answer"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    public fun atomicsWorkOnOneThread(): TestResult = withEngine { js ->
        js.evaluate("var words = new Int32Array(new SharedArrayBuffer(16)), longs = new BigInt64Array(2)")
        assertEquals("0,5,5,7", js.evaluate("[Atomics.add(words, 0, 5), Atomics.load(words, 0), Atomics.compareExchange(words, 0, 5, 7), words[0]].join()").asString())
        assertEquals("3,3,0", js.evaluate("[Atomics.store(longs, 1, 3n), Atomics.exchange(longs, 1, 4n), Atomics.notify(words, 0)].join()").asString())
        assertEquals("TypeError", js.evaluate("try { Atomics.wait(words, 0, 7, 1) } catch (e) { e.name }").asString())
    }

    @Test
    public fun spreadTakesTheCharactersOfAString(): TestResult = answers(
        "JSON.stringify({...'abc'})" to """{"0":"a","1":"b","2":"c"}""",
        "var {a, ...rest} = 'xy'; JSON.stringify(rest)" to """{"0":"x","1":"y"}""",
        "JSON.stringify({...1, ...true, ...null, ...undefined, ...Symbol()})" to "{}",
        "String.prototype.mine = 1; JSON.stringify({...'a'})" to """{"0":"a"}""",
    )

    @Test
    public fun aRevokedProxyOfAFunctionIsStillAFunction(): TestResult = answers(
        "var p = Proxy.revocable(function () {}, {}); p.revoke(); /\\[native code\\]/.test(Function.prototype.toString.call(p.proxy))" to "true",
        "Function.prototype.toString.call(new Proxy({}, {}))" to "throws TypeError",
    )

    @Test
    public fun aNonFiniteArgumentMakesTheDateInvalid(): TestResult = answers(
        """
        [['setHours', [NaN]], ['setFullYear', [NaN]], ['setMonth', [Infinity]], ['setSeconds', [1, NaN]], ['setDate', []]]
            .map(([m, a]) => { var d = new Date(0); d[m](...a); return d.getTime() }).join()
        """ to "NaN,NaN,NaN,NaN,NaN",
    )

    @Test
    public fun aTemplateLiteralCallsNothingOfTheScript(): TestResult = answers(
        "String.prototype.concat = () => 'HACKED'; var y = 1; `x\${y}y`" to "x1y",
        """
        var log = [];
        var a = { toString() { log.push('a'); return 'A' } }, b = () => { log.push('b'); return 'B' };
        `${'$'}{a}${'$'}{b()}`; log.join()
        """ to "a,b",
        "`\${Symbol()}`" to "throws TypeError",
    )

    @Test
    public fun dropReadsNoValueOfWhatItSkips(): TestResult = answers(
        """
        var n = 0;
        var it = { __proto__: Iterator.prototype, next() { return { done: false, get value() { n++; return 1 } } } };
        it.drop(3).next(); n
        """ to "1",
    )

    @Test
    public fun aRestPatternDoesNotCountTowardsTheLength(): TestResult = answers(
        "(function (a, ...[b, c]) {}).length" to "1",
        "((...{length}) => {}).length" to "0",
    )

    @Test
    public fun aLabelCycleRuns(): TestResult = answers(
        "function f(n) { for (;;) { if (n-- == 0) return 'done'; l: break l; l: break l; l: break l } } f(3)" to "done",
        "var f = new Function('for(;;){ l: break l; l: break l; l: break l; }'); typeof f" to "function",
        "function f() { a: for (;;) { b: { break b } c: { break c } break a } return 1 } f()" to "1",
    )

    @Test
    public fun aBigIntComparesWithANumberByValue(): TestResult = answers(
        "[-1n < -0.5, -5n < -1.5, -1n < -3000000000, -3n < -1e300, 1n < 0.5, 5n > 1.5, -1n > -Infinity].join()" to
            "true,true,false,false,false,true,true",
        "[-1n, -2.5, -3n, 0.5].sort((a, b) => a < b ? -1 : a > b ? 1 : 0).map(String).join()" to "-3,-2.5,-1,0.5",
    )

    @Test
    public fun theHtmlMethodsTakeUndefinedAndNullAsText(): TestResult = answers(
        "'a'.link()" to "<a href=\"undefined\">a</a>",
        "'a'.fontcolor(null)" to "<font color=\"null\">a</font>",
        "'a'.anchor('x\"y')" to "<a name=\"x&quot;y\">a</a>",
        "String.prototype.link.call(null, 'x')" to "throws TypeError",
    )

    @Test
    public fun aLocalTimeThatOccursOnceIsThatInstant(): TestResult = test {
        // The hours that do not exist, which move past the gap, are the only ones to come back changed.
        for ((zone, skipped) in listOf(
            "Europe/Amsterdam" to "2/31 2", "America/New_York" to "2/10 2", "America/Los_Angeles" to "2/10 2",
            "Australia/Sydney" to "9/6 2", "Asia/Kabul" to "",
        )) open { timeZone = TimeZone.of(zone) }.use { js ->
            val changed = js.evaluate(
                """
                var out = [];
                for (let m of [2, 3, 9, 10]) for (let d = 1; d <= 31; d++) for (let h = 0; h < 24; h++)
                    if (new Date(2024, m, d, h, 30).getHours() !== h) out.push(m + '/' + d + ' ' + h);
                out.join()
                """,
            )
            assertEquals(skipped, changed.asString(), zone)
        }
    }

    @Test
    public fun aRepeatedLocalTimeIsTheEarlierOne(): TestResult = answers(
        "new Date(2024, 10, 3, 1, 30).toISOString()" to "2024-11-03T05:30:00.000Z",
        "new Date(2024, 2, 10, 2, 30).toISOString()" to "2024-03-10T07:30:00.000Z",
        "new Date(2024, 2, 10, 5, 30).toISOString()" to "2024-03-10T09:30:00.000Z",
        configure = { timeZone = TimeZone.of("America/New_York") },
    )

    @Test
    public fun anOffsetBeforeStandardTimeHasSeconds(): TestResult = answers(
        // The registry of Windows has no local mean time, so there the first standard offset goes on.
        *if (Instant.fromEpochMilliseconds(-5_000_000_000_000).offsetIn(TimeZone.of("America/New_York")).totalSeconds == -17_762) {
            arrayOf(
                "new Date(1800, 0, 1).toISOString()" to "1800-01-01T04:56:02.000Z",
                "new Date(-5e12).getSeconds()" to "38",
                "new Date(-5e12).getTimezoneOffset() > 296 && new Date(-5e12).getTimezoneOffset() < 297" to "true",
            )
        } else {
            arrayOf("new Date(1800, 0, 1).toISOString()" to "1800-01-01T05:00:00.000Z")
        },
        "new Date(8.64e15).getTime() + ',' + new Date(275760, 8, 14).getTime()" to "8640000000000000,NaN",
        configure = { timeZone = TimeZone.of("America/New_York") },
    )
}
