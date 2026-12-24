/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import io.github.yuroyami.kitejs.rhino.LanguageVersion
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

    @Test
    fun aShorthandDefaultMayStandInAPattern() = assertAnswers(
        "(({ a = 1 }) => a)({})" to "1",
        "[{}].map(({ a = 1 }) => a).join()" to "1",
        "((x, { a = 1 }) => x + a)(2, {})" to "3",
        "typeof (async ({ a = 1 }) => a)({}).then" to "function",
        "typeof (async (x, [{ a = 1 }], ...{ b = 2 }) => a)" to "function",
        "(([{ a = 1 }]) => a)([{}])" to "1",
        "(({ a: { b = 1 } }) => b)({ a: {} })" to "1",
        "(({ a = 1 } = {}) => a)()" to "1",
        "var a; for ({ a = 1 } of [{}]) ; a" to "1",
        "var a; for ({ a = 1 } in { x: 1 }) ; a" to "1",
        "var a, b; [{ a = 1 }, b = 2] = [{}]; a + b" to "3",
        "var a; [...{ a = 1 }] = []; a" to "1",
        "var a, b; ({ a = 1, b: { b = 2 } } = { b: {} }); a + b" to "3",
        "(function ({ a = function ({ b }) { return b }, c: { d = 1 } }) { return d })({ c: {} })" to "1",
        "var a, r = { m() { for ({ a = 1 } of [{}]); return a } }.m(); r" to "1",
        "var { a = 1 } = {}; a" to "1",
        "try { throw {} } catch ({ a = 1 }) { a }" to "1",
        "({ a = 1 })" to "throws SyntaxError",
        "({ a = 1 }).a" to "throws SyntaxError",
        "[{ a = 1 }]" to "throws SyntaxError",
        "[{ a = 1 }].b = 1" to "throws SyntaxError",
        "({ a = 1 }) = 1" to "throws SyntaxError",
        "(({ a = 1 })) => 1" to "throws SyntaxError",
        "f({ a = 1 })" to "throws SyntaxError",
        "async({ a = 1 })" to "throws SyntaxError",
        "({ a = 1 } += 1)" to "throws SyntaxError",
        "var { a = { b = 1 } } = {}" to "throws SyntaxError",
        "({ a: { b = 1 }.c })" to "throws SyntaxError",
        "for ({ a = 1 }; false;);" to "throws SyntaxError",
        "({ a = 1, m() { for ({ c = 1 } of []); } })" to "throws SyntaxError",
        "class C extends { a = 1 } {}" to "throws SyntaxError",
        "[{ a = 1 }, ({ b = 1 } = {})]" to "throws SyntaxError",
        "`\${{ a = 1 }}`" to "throws SyntaxError",
        "-{ a = 1 }" to "throws SyntaxError",
        "({ while = 1 } = {})" to "throws SyntaxError",
        "({ 'a' = 1 } = {})" to "throws SyntaxError",
    )

    @Test
    fun strictCodeKeepsItsEarlyErrors() = assertAnswers(
        "'use strict'; var x; delete x" to "throws SyntaxError",
        "'use strict'; var x; delete (x)" to "throws SyntaxError",
        "'use strict'; arguments += 1" to "throws SyntaxError",
        "'use strict'; eval++" to "throws SyntaxError",
        "'use strict'; ++arguments" to "throws SyntaxError",
        "'use strict'; (eval) = 1" to "throws SyntaxError",
        "'use strict'; [arguments] = [1]" to "throws SyntaxError",
        "'use strict'; ({ eval } = {})" to "throws SyntaxError",
        "'use strict'; ({ a: eval } = {})" to "throws SyntaxError",
        "'use strict'; ({ eval = 1 } = {})" to "throws SyntaxError",
        "'use strict'; [...eval] = []" to "throws SyntaxError",
        "'use strict'; for (eval of []);" to "throws SyntaxError",
        "'use strict'; for (arguments in {});" to "throws SyntaxError",
        "'use strict'; for ([eval] of []);" to "throws SyntaxError",
        "'use strict'; '\\01'" to "throws SyntaxError",
        "'use strict'; '\\8'" to "throws SyntaxError",
        "'use strict'; '\\08'" to "throws SyntaxError",
        "'use strict'; '\\1'" to "throws SyntaxError",
        "'use strict'; ({ '\\01': 1 })" to "throws SyntaxError",
        "function f() { '\\01'; 'use strict' }" to "throws SyntaxError",
        "'\\8'; 'use strict'" to "throws SyntaxError",
        "'use strict'; '\\0'.length" to "1",
        "'\\1018'" to "A8",
        "'\\8'" to "8",
        "var x = '\\101'; (function () { 'use strict'; return x })()" to "A",
        "'use strict'; var o = { x: 1 }; delete o.x" to "true",
        "'use strict'; var o = { eval: 1 }; o.eval += 1" to "2",
        "var x = 1; delete x" to "false",
        "arguments = 1; eval = 2; eval" to "2",
    )

    @Test
    fun programsTheGrammarForbidsAreErrors() = assertAnswers(
        "if (0) const x = 1" to "throws SyntaxError",
        "while (0) const x = 1" to "throws SyntaxError",
        "do const x = 1; while (0)" to "throws SyntaxError",
        "for (;0;) const x = 1" to "throws SyntaxError",
        "with ({}) const x = 1" to "throws SyntaxError",
        "l: const x = 1" to "throws SyntaxError",
        "for (var a b; false;);" to "throws SyntaxError",
        "for (var i = 0 foo; i < 1; i++);" to "throws SyntaxError",
        "l: { for (;;) { continue l } }" to "throws SyntaxError",
        "l: if (1) { do { continue l } while (0) }" to "throws SyntaxError",
        "l: switch (1) { case 1: for (;;) continue l }" to "throws SyntaxError",
        "function f() {} f() &&= 1" to "throws SyntaxError",
        "function f() {} f() ??= 1" to "throws SyntaxError",
        "var x; x`a` = 1" to "throws SyntaxError",
        "var x; x`a`++" to "throws SyntaxError",
        "for (var x of [], []);" to "throws SyntaxError",
        "3in []" to "throws SyntaxError",
        "3 in []; 3x" to "throws SyntaxError",
        "0b12" to "throws SyntaxError",
        "1_" to "throws SyntaxError",
        "07_1" to "throws SyntaxError",
        "08_1" to "throws SyntaxError",
        "01n" to "throws SyntaxError",
        "08n" to "throws SyntaxError",
        "function* g() { (x = yield) => {} }" to "throws SyntaxError",
        "function* g() { (x = yield 1, y) => {} }" to "throws SyntaxError",
        "var a; new a?.b()" to "throws SyntaxError",
        "var a; a?.b`x`" to "throws SyntaxError",
        "var { ...a, } = {}" to "throws SyntaxError",
        "({ ...a, } = {})" to "throws SyntaxError",
        "(({ ...a, }) => a)" to "throws SyntaxError",
        "var \u2E2F" to "throws SyntaxError",
        "1\u180E+ 1" to "throws SyntaxError",
        "var a; [a?.b] = []" to "throws SyntaxError",
        "var a; [a?.b.c] = []" to "throws SyntaxError",
        "var n = 0; l: for (;;) { do { if (++n < 3) continue l } while (0); break } n" to "3",
        "var n = 0; l: m: for (;;) { for (;;) { if (++n < 3) continue l; break m } } n" to "3",
        "l: { for (;;) { break l } } 1" to "1",
        "var x; for (x of [1, 2]); x" to "2",
        "var x; for (x in {}, { a: 1 }); x" to "a",
        "typeof {...{}, }" to "object",
        "1..toString()" to "1",
        "08.5" to "8.5",
        "var a = { f: function () { this.x = 1 } }; new a.f().x === 1" to "true",
        "var o = { x: 5 }, a = o; new Array(2)?.length" to "2",
    )

    @Test
    fun undefinedIsAnOrdinaryName() = assertAnswers(
        "undefined += 1; undefined" to "undefined",
        "undefined ||= 1; undefined" to "undefined",
        "undefined++; undefined" to "undefined",
        "undefined = 1; undefined" to "undefined",
        "'undefined' in { undefined }" to "true",
        "({ undefined }).undefined" to "undefined",
        "(undefined => undefined)(1)" to "1",
        "((undefined, a) => undefined + a)(1, 2)" to "3",
        "typeof (async undefined => 1)" to "function",
        "[undefined] = [1]; undefined" to "undefined",
        "({ a: undefined } = { a: 1 }); undefined" to "undefined",
        "(function () { var [undefined] = [4]; return undefined })()" to "4",
        "undefined: for (;;) break undefined; 1" to "1",
        "(function (undefined) { return eval('undefined') })(4)" to "4",
        "(function (undefined) { return (() => undefined)() })(4)" to "4",
        "with ({ undefined: 5 }) undefined" to "5",
        "(function () { eval('var undefined = 6'); return undefined })()" to "6",
        "try { throw 7 } catch (undefined) { undefined }" to "7",
        "(function () { 'use strict'; try { undefined = 1 } catch (e) { return e.name } })()" to "TypeError",
        "delete undefined" to "false",
        "typeof undefined" to "undefined",
        "var o = { undefined: 1 }; o.undefined" to "1",
        "for (undefined in { a: 1 }); undefined" to "undefined",
        "(function () { class undefined {} return typeof undefined })()" to "function",
    )

    @Test
    fun theOldExtensionsAreErrorsInEs6() = assertAnswers(
        "function f(x) x * 2" to "throws SyntaxError",
        "({ get a() 1 })" to "throws SyntaxError",
        "[i * 2 for each (i in [1, 2, 3])]" to "throws SyntaxError",
        "[i for (i in [])]" to "throws SyntaxError",
        "(x for (x in { a: 1 }))" to "throws SyntaxError",
        "f(x for (x in {}))" to "throws SyntaxError",
        "for each (var v in { a: 1 }) v" to "throws SyntaxError",
        "try { throw 5 } catch (e if e > 3) { e }" to "throws SyntaxError",
        "({ '*': 5 }).*" to "throws SyntaxError",
        "({}).@a" to "throws SyntaxError",
    )

    @Test
    fun theOldExtensionsStayInTheOldVersions() = assertAnswers(
        "function f(x) x * 2; f(4)" to "8",
        "[i * 2 for each (i in [1, 2, 3])].join()" to "2,4,6",
        "var r = 0; for each (var v in { a: 1, b: 2 }) r += v; r" to "3",
        "var r; try { throw 5 } catch (e if e > 3) { r = e } r" to "5",
        "function g(undefined) { return undefined } g(3)" to "3",
        configure = { languageVersion = LanguageVersion.ES5 },
    )

    @Test
    fun aPatternEvaluatesItsTargetFirst() = assertAnswers(
        """var L = [], o = { get a() { L.push('get') } }
           function t() { L.push('target'); return {} }
           function k() { L.push('key'); return 'a' }
           function tk() { L.push('tkey'); return 'z' }
           function d() { L.push('def'); return 1 }
           ;({ [k()]: t()[tk()] = d() } = o)
           L.join()""" to "key,target,tkey,get,def",
        """var L = [], it = { [Symbol.iterator]() { return { next() { L.push('next'); return { done: false } }, return() { L.push('return'); return {} } } } }
           function t() { L.push('target'); return {} }
           ;[t().x = L.push('def'), t().y] = it
           L.join()""" to "target,next,def,target,next,return",
        "var o = {}; ({ a: o.x = 1, b: o['y'] = 2 } = { b: 5 }); o.x + o.y" to "6",
    )

    @Test
    fun onlyAFunctionWrittenAsTheValueTakesTheName() = assertAnswers(
        "({ b: (0, function () {}) }).b.name" to "",
        "var a = 1 && function () {}; a.name" to "",
        "var b = 1 && (() => 1); b.name" to "",
        "var c = true ? function () {} : 0; c.name" to "",
        "let d = (true ? class {} : 0); d.name" to "",
        "var [e = (true ? function () {} : 0)] = []; e.name" to "",
        "var x; x = (true ? function () {} : 0); x.name" to "",
        "(function (a = (0, function () {})) { return a.name })()" to "",
        "({ ['b']: (0, function () {}) }).b.name" to "",
        "var f = (0, function () {}); ({ g: f }).g.name" to "",
        "var f = (function () {}); f.name" to "f",
        "({ ['b']: function () {} }).b.name" to "b",
        "({ ['b']: () => 1 }).b.name" to "b",
        "({ ['b']: class {} }).b.name" to "b",
        "({ ['b']() {} }).b.name" to "b",
        "({ b: class {} }).b.name" to "b",
        "var s = Symbol('s'); ({ [s]: function () {} })[s].name" to "[s]",
        "Object.getOwnPropertyDescriptor({ get ['b']() {} }, 'b').get.name" to "get b",
        "({ __proto__() {} }).__proto__.name" to "__proto__",
        "(function (a = function () {}, { b = () => 1 } = {}) { return a.name + b.name })()" to "ab",
        "({ b: function () {} }).b.name" to "b",
    )

    @Test
    fun aDynamicFunctionParsesItsPartsApart() = assertAnswers(
        "new Function('a // the value', 'return a')(1)" to "1",
        "new Function('a', 'return a // done')(1)" to "1",
        "new Function('a', 'b', '\\nreturn a + b')(1, 2)" to "3",
        "String(new Function('a', 'b', 'return a'))" to "function anonymous(a,b\n) {\nreturn a\n}",
        "String(new Function)" to "function anonymous(\n) {\n\n}",
        "String((function* () {}).constructor('a', ''))" to "function* anonymous(a\n) {\n\n}",
        "String((async function () {}).constructor('a // b', ''))" to "async function anonymous(a // b\n) {\n\n}",
        "String((async function* () {}).constructor())" to "async function* anonymous(\n) {\n\n}",
        "Function('-->')()" to "undefined",
        "Function('\\n-->', '')()" to "undefined",
        "Function('a = 1, { b } = { b: 2 }', 'return a + b')()" to "3",
        "Function('/*', '*/){ return 7')()" to "throws SyntaxError",
        "Function('a){}/*', '*/')" to "throws SyntaxError",
        "Function('a = `', '`) { return a')" to "throws SyntaxError",
        "Function('}, function () {')" to "throws SyntaxError",
        "Function('} function x() {')" to "throws SyntaxError",
        "Function('}/*', '*/{')" to "throws SyntaxError",
        "Function('-->', '')" to "throws SyntaxError",
    )

    @Test
    fun aNameCanBeNull() = assertAnswers(
        "class A { static name = null } A.name" to "null",
        "function f() {} Object.defineProperty(f, 'name', { value: null }); f.name" to "null",
        "function f() {} Object.defineProperty(f, 'name', { value: undefined }); f.name" to "undefined",
        "class A { static name() {} } typeof A.name" to "function",
        "function f() {} delete f.name; f.name" to "",
        "(() => {}).name" to "",
    )
}
