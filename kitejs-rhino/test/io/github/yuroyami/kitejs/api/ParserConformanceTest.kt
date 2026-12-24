/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** Syntax that the Rhino front end read wrongly. Each answer is the one V8 gives. */
class ParserConformanceTest {

    @Test
    fun aLetInAnInnerBlockShadowsAConst() = assertAnswers(
        "const x = 1; { let x = 2 } x" to "1",
        "const x = 1; let r; { let x = 2; r = x } r + x" to "3",
        "const x = 1; if (true) { let x = 2 } x" to "1",
        "const x = 1; let r = 0; for (let x of [5]) r = x; r + x" to "6",
        "const x = 1; let r = 0; for (let x = 0; x < 3; x++) r++; r + x" to "4",
        "const x = 1; let r; try { throw 2 } catch (e) { let x = e; r = x } r + x" to "3",
        "const x = 1; { class x {} } x" to "1",
        "const x = 1; let r; switch (1) { case 1: let x = 2; r = x } r + x" to "3",
        "let r; { const x = 1; { let x = 2; r = x } r += x } r" to "3",
        "const x = 1; let r; { let { x } = { x: 2 }; r = x } r + x" to "3",
        "(function () { const x = 1; { let x = 2; x++ } return x })()" to "1",
        "const x = 1; let x = 2" to "throws SyntaxError",
        "{ const x = 1; let x = 2 }" to "throws SyntaxError",
        "const x = 1; { var x = 2 }" to "throws SyntaxError",
        "{ const x = 1; { var x = 2 } }" to "throws SyntaxError",
        "const x = 1; class x {}" to "throws SyntaxError",
    )

    @Test
    fun aFunctionWithATrailingCommaMayStandInParentheses() = assertAnswers(
        "(function (a, b,) { return a + b })(1, 2)" to "3",
        "((a,) => a)(1)" to "1",
        "typeof (async function (a,) {})" to "function",
        "typeof (async (a,) => {})" to "function",
        "typeof (function* (a,) {})" to "function",
        "((a, b,) => a + b)(1, 2)" to "3",
        "(function (a,) {},)" to "throws SyntaxError",
        "(1,)" to "throws SyntaxError",
    )

    @Test
    fun aBlockAfterNewIsABlock() = assertAnswers(
        "var d = new Object()\n{ let y = 1 }\ntypeof d" to "object",
        "class C extends new Function() {} typeof C" to "function",
        "class C extends new class { constructor() { return Object } }() {} typeof C" to "function",
        "new Object() { a: 1 }" to "throws SyntaxError",
        "new Object { a: 1 }" to "throws SyntaxError",
    )

    @Test
    fun aDelegationMayFollowAThrowOrAReturn() = assertAnswers(
        """function* g() { try { yield 1 } catch (e) { yield* [5, 6]; return e } }
           var i = g(); i.next(); JSON.stringify([i.throw(0), i.next(), i.next(), i.next()])""" to
            """[{"value":5,"done":false},{"value":6,"done":false},{"value":0,"done":true},{"done":true}]""",
        """var log = []
           function* cleanup() { log.push('cleanup'); yield 7 }
           function* h() { try { yield 1 } finally { yield* cleanup() } }
           for (var x of h()) { log.push(x); break }
           log.join()""" to "1,cleanup",
        """function* h() { try { yield 1 } finally { yield* [2, 3] } }
           var i = h(); i.next(); JSON.stringify([i.return(9), i.next(), i.next(), i.next()])""" to
            """[{"value":2,"done":false},{"value":3,"done":false},{"value":9,"done":true},{"done":true}]""",
        """function* h() { try { yield 1 } finally { yield* [] } }
           var i = h(); i.next(); JSON.stringify([i.return(9), i.next()])""" to
            """[{"value":9,"done":true},{"done":true}]""",
        """function* h() { try { yield 1 } catch (e) { try { yield* null } catch (f) { yield f instanceof TypeError } } }
           var i = h(); i.next(); JSON.stringify([i.throw(0), i.next()])""" to """[{"value":true,"done":false},{"done":true}]""",
        """function* h() { try { yield 1 } catch (e) { yield* (function* () { throw 'inner' })() } }
           var i = h(); i.next(); var r; try { i.throw(0) } catch (e) { r = e } r + JSON.stringify(i.next())""" to
            """inner{"done":true}""",
        "function* g() { var r = yield* (function* () { yield 1; return 2 })(); yield r } Array.from(g()).join()" to "1,2",
    )

    @Test
    fun theLengthStopsAtAPatternWithADefault() = assertAnswers(
        "(function ({ a } = {}) {}).length" to "0",
        "(({ a } = {}) => a).length" to "0",
        "(async ([a] = []) => a).length" to "0",
        "(function (a, { b } = {}, c) {}).length" to "1",
        "(function (a, { b }, c = 1, [d] = []) {}).length" to "2",
        "(function (a, [d] = [], c = 1) {}).length" to "1",
        "(function ({ a }, b) {}).length" to "2",
        "(function ({ a }, ...b) {}).length" to "1",
        "(function ({ a } = {}, ...b) {}).length" to "0",
    )

    @Test
    fun aCommentWithALineBreakEndsAStatement() = assertAnswers(
        "var a = 1 /* first\n second */ var b = 2; a + b" to "3",
        "function f() { return /*\n*/ 1 } f()" to "undefined",
        "function f() { return /* */ 1 } f()" to "1",
        "var a = 1 /* \u2028 */ var b = 2; a + b" to "3",
        "var a = 1 /* */ var b = 2" to "throws SyntaxError",
        "/*\n*/--> a comment\n5" to "5",
        "/* */ --> a comment\n5" to "5",
        "/* */ /* */ --> a comment\n5" to "5",
        "1 /* */ --> a comment" to "throws SyntaxError",
        "var x = 3; x /*\n*/ --> 0\nx" to "3",
        "var x = 3; x /*\n*/ ++\nx" to "4",
    )

    @Test
    fun malformedEscapesAreErrors() = assertAnswers(
        "'\\u{}'" to "throws SyntaxError",
        "`\\u{}`" to "throws SyntaxError",
        "var a\\u{} = 1" to "throws SyntaxError",
        "'\\u{100000041}'" to "throws SyntaxError",
        "`\\u{100000041}`" to "throws SyntaxError",
        "var \\u{100000041} = 1" to "throws SyntaxError",
        "'\\u{110000}'" to "throws SyntaxError",
        "'\\u{10FFFF}'.length" to "2",
        "'\\u{0000000000000041}'" to "A",
        "`\\u{0000000000000041}`" to "A",
        "var \\u{0000000000000041} = 7; A" to "7",
        "'\\xZZ'" to "throws SyntaxError",
        "'\\x4'" to "throws SyntaxError",
        "'\\x41'" to "A",
        "(s => s.raw[0] + s[0])`\\u{}`" to "\\u{}undefined",
        "(s => s[0])`\\u{100000041}`" to "undefined",
    )

    @Test
    fun theStrictDirectiveHasNoEscapes() = assertAnswers(
        "(function () { 'use\\x20strict'; return this === undefined })()" to "false",
        "(function () { 'use str\\\nict'; return this === undefined })()" to "false",
        "(function () { 'use strict'; return this === undefined })()" to "true",
        "(function () { \"use strict\"; return this === undefined })()" to "true",
        "(function () { 'use\\x20strict'; 'use strict'; return this === undefined })()" to "true",
    )

    @Test
    fun invalidSourceIsASyntaxErrorAndNoAssertion() = assertAnswers(
        "function f({ *m() {} }) {}" to "throws SyntaxError",
        "function f({ m() {} }) {}" to "throws SyntaxError",
        "function f({ get m() {} }) {}" to "throws SyntaxError",
        "({ *m() {} } = {})" to "throws SyntaxError",
        "({ async m() {} } = {})" to "throws SyntaxError",
        "var { *m() {} } = {}" to "throws SyntaxError",
        "for ({ *m() {} } of []);" to "throws SyntaxError",
        "var a; --a?.b(1)" to "throws SyntaxError",
        "var a; a?.b(1)++" to "throws SyntaxError",
        "var a; a?.b++" to "throws SyntaxError",
        "var a; a?.b.c++" to "throws SyntaxError",
        "var a; a?.b.c = 1" to "throws SyntaxError",
        "var a; a?.b(1).c += 1" to "throws SyntaxError",
        "try { eval('var a; a?.b(1)++') } catch (e) { e.name }" to "SyntaxError",
    )

    @Test
    fun aPunctuatorNamesNoClassElement() = assertAnswers(
        "class C { ? }" to "throws SyntaxError",
        "class C { => ; }" to "throws SyntaxError",
        "class C { + }" to "throws SyntaxError",
        "class C { class; if = 1; static new() { return 2 } } Object.keys(new C).join() + C.new()" to "class,if2",
        "class C { undefined = 1; let = 2; yield = 3; enum = 4 } Object.keys(new C).join()" to "undefined,let,yield,enum",
        "var o = { if: 1, ?: 2 }" to "throws SyntaxError",
    )

    @Test
    fun theSourceTextIsExactAfterAnEmoji() = assertAnswers(
        "// \uD83D\uDE00 comment\nfunction f() { return 1 }\nf.toString()" to "function f() { return 1 }",
        "/* \uD83D\uDE00 */ function f() { return 1 }\nf.toString()" to "function f() { return 1 }",
        "var \uD835\uDCB3 = 1; function g() { return \uD835\uDCB3 }\ng.toString()" to "function g() { return \uD835\uDCB3 }",
        "var r = /\uD83D\uDE00/; function g() { return 1 }\ng.toString()" to "function g() { return 1 }",
        "var r = '\uD83D\uDE00', t = `\uD83D\uDE00`; class g { }\ng.toString()" to "class g { }",
        "var f = \uD835\uDCB3 => \uD835\uDCB3; f.toString()" to "\uD835\uDCB3 => \uD835\uDCB3",
        "\r\n// \uD83D\uDE00\r\nfunction g() { return 1 }\r\ng.toString()" to "function g() { return 1 }",
    )

    @Test
    fun aFunctionExpressionInAStaticBlockMayBeNamedAwait() = assertAnswers(
        "var r; class C { static { r = typeof function await() {} } } r" to "function",
        "var r; class C { static { r = typeof function* await() {} } } r" to "function",
        "class C { static { function await() {} } }" to "throws SyntaxError",
        "class C { static { (async function await() {}) } }" to "throws SyntaxError",
        "typeof async function () { (function await() {}) }" to "function",
    )

    @Test
    fun anArrayWithHolesMayFollowManyLiterals() = assertAnswers(
        "eval('[' + '{a:1},'.repeat(300) + '[1,,2]]').length" to "301",
        "eval('[' + ','.repeat(300) + '...[7,8]]').length" to "302",
        "var a = eval('[' + ','.repeat(300) + '...[7,8],,9]'); [a.length, a[300], a[301], 302 in a, a[303]].join()" to "304,7,8,false,9",
        "eval('[' + '[,1],'.repeat(300) + ']')[299].length" to "2",
    )

    @Test
    fun manyPatternsInAParameterListCompile() = assertAnswers(
        "var p = []; for (var i = 0; i < 2000; i++) p.push('{a' + i + '}'); eval('(function(' + p + '){})').length" to "2000",
    )
}
