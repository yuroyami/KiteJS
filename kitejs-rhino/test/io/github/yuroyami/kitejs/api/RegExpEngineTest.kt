/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** The regular expression engine. The expected answers are those of Node 26, except where a test says so. */
class RegExpEngineTest {

    @Test
    fun replaceReadsFlagsBeforeExec() = assertAnswers(
        """var log = [], r = /a/g, exec = r.exec;
           Object.defineProperty(r, 'flags', { get() { log.push('flags'); return 'g' } });
           Object.defineProperty(r, 'exec', { get() { log.push('exec'); return exec } });
           'aa'.replace(r, 'b') + log.join()""" to "bbflags,exec,exec,exec",
    )

    /** #322 */
    @Test
    fun anEmptyLookaroundBodyMatches() = assertAnswers(
        """/(?!)/.test('a')""" to """false""",
        """/a(?!)/.test('a')""" to """false""",
        """/(?<!)/.test('a')""" to """false""",
        """/(?=)/.test('a')""" to """true""",
        """/(?<=)/.test('a')""" to """true""",
        """/(?=|a)/.test('a')""" to """true""",
        """/\d(?!b??)/.exec('1ba')""" to """null""",
        """JSON.stringify(/(?=\s??)/.exec('a'))""" to """[""]""",
        """/c|(?!)|1/i.exec('x ')""" to """null""",
    )

    /** #323 */
    @Test
    fun aGroupThatStartsWithALookaroundCanRepeat() = assertAnswers(
        """new RegExp('(?:(?!b).)*', 'u').exec('aab')""" to """aa""",
        """new RegExp('(?:(?=a)a)+', 'u').exec('aab')""" to """aa""",
        """new RegExp('(?:(?<=a)b|c)+').exec('abc')""" to """bc""",
        """new RegExp('(?:(?<=a))?b').test('ab')""" to """true""",
        """new RegExp('(?<=a)*')""" to """throws SyntaxError""",
        """new RegExp('(?=a)*', 'u')""" to """throws SyntaxError""",
        """/(?=a)*/.test('b')""" to """true""",
    )

    /** #324 */
    @Test
    fun aNegatedEscapeInAClassHasTheAstralCharacters() = assertAnswers(
        """/[\s\S]/u.exec('\u{1F600}')[0].length""" to """2""",
        """/^[\s\S]*$/u.test('\u{1F600}')""" to """true""",
        """/^[\S]+$/u.test('\u{1F600}')""" to """true""",
        """/[\W]/u.test('\u{1F600}')""" to """true""",
        """/[\D]/u.test('\u{1F600}')""" to """true""",
        """/[^\S]/u.test('\u{1F600}')""" to """false""",
        """/[^\W]/u.test('\u{1F600}')""" to """false""",
    )

    /** #325 */
    @Test
    fun aLookbehindReadsEachAlternativeBackward() = assertAnswers(
        """/(?<=ab|cd)x/.test('abx')""" to """true""",
        """/(?<=a|c\d)x/.test('c1x')""" to """true""",
        """/(?<=[^b]b|cd)x/.test('abx')""" to """true""",
        """/(?<=x\d|c\d|e\d)x/.test('c1x')""" to """true""",
        """/(?<=(\d+)(\d+))$/.exec('1053').slice(1)""" to """1,053""",
        """/(?<=\1(a))b/.exec('aab')""" to """b,a""",
    )

    /** #326 */
    @Test
    fun uAndITogetherFoldTheCase() = assertAnswers(
        """/\u212a/iu.test('k')""" to """true""",
        """/\u017f/iu.test('s')""" to """true""",
        """/\u017f/i.test('s')""" to """false""",
        """/\u{10400}/iu.test('\u{10428}')""" to """true""",
        """/[^x]/iu.test('X')""" to """false""",
        """/\w/iu.test('\u017f')""" to """true""",
        """/\W/iu.test('\u017f')""" to """false""",
        """/\W/iu.test('S')""" to """false""",
        """/\u00df/iu.test('\u1e9e')""" to """true""",
        """/(\u00e9)\1/iu.test('\u00e9\u00c9')""" to """true""",
    )

    /** #327 */
    @Test
    fun replaceFollowsTheLastIndexRules() = assertAnswers(
        """var r = /a/; r.lastIndex = 5; 'xax'.replace(r, 'b') + r.lastIndex""" to """xbx5""",
        """var r = /c/; r.lastIndex = 2; 'b'.replace(r, '') + r.lastIndex""" to """b2""",
        """var r = /b/gy; r.lastIndex = 3; 'b'.replace(r, 'x') + r.lastIndex""" to """x0""",
        """var r = /(?:)/gy; r.lastIndex = 2; 'abc'.replace(r, '-')""" to """-a-b-c-""",
        """var r = /a/y; r.lastIndex = 2 ** 32; 'a'.replace(r, 'b') + r.lastIndex""" to """a0""",
        """var r = /a/y; r.lastIndex = 1; 'aaa'.replace(r, 'b') + r.lastIndex""" to """aba2""",
        """Object.defineProperty(RegExp.prototype, 'unicode', { get() { RegExp.prototype.exec = () => null } }); /a/g[Symbol.replace]('abba', 'c')""" to """abba""",
    )

    /** #328 */
    @Test
    fun aClassFoldsLikeACharacter() = assertAnswers(
        """/[\u03b8]/i.test('\u03d1')""" to """true""",
        """/[\u03bc]/i.test('\u00b5')""" to """true""",
        """/[\u03c2]/i.test('\u03c3')""" to """true""",
        """/[^\u03c3]/i.test('\u03c2')""" to """false""",
        """/\u1ff3/i.test('\u1ffc')""" to """false""",
        """/[a-z]/i.test('K')""" to """true""",
        """/[a-z]/i.test('\u212a')""" to """false""",
    )

    /** #329, #330, #331 */
    @Test
    fun uReadsWholeCharacters() = assertAnswers(
        """/[\u{1F600}]|a/u.test('\u{1F600}')""" to """true""",
        """/a|[\u{1F600}-\u{1F64F}]/u.test('\u{1F600}')""" to """true""",
        """/(?<=\u{1F600})$/u.test('\u{1F600}')""" to """true""",
        """/(?<=^.)$/u.test('\u{1F600}')""" to """true""",
        """/(\udf06)/u.exec('\ud834\udf06')""" to """null""",
        """var r = /./gu; r.lastIndex = 1; var m = r.exec('\ud834\udf06'); m.index + ':' + m[0].length""" to """0:2""",
        """new RegExp('a\ud834', 'u').test('a\ud834\udf06')""" to """false""",
        """/foo(.+)bar\1/u.exec('foo\uD834bar\uD834\uDC00')""" to """null""",
        """/^.{2}$/u.test('\u{1F600}\u{1F600}')""" to """true""",
    )

    /** #332 */
    @Test
    fun sourceCompilesToTheSamePattern() = assertAnswers(
        """new RegExp('\\\\/').source""" to """\\\/""",
        """new RegExp('\\\n').source""" to """\n""",
        """new RegExp('\n').source""" to """\n""",
        """new RegExp(new RegExp('\\\n').source).test('\n')""" to """true""",
        """new RegExp('[/]/').source""" to """[/]\/""",
        """new RegExp('\\/').source""" to """\/""",
        """String(new RegExp(''))""" to """/(?:)/""",
        """new RegExp('\u2028').source""" to """\u2028""",
    )

    /** #333 */
    @Test
    fun aBrokenPatternIsASyntaxError() = assertAnswers(
        """new RegExp('[a')""" to """throws SyntaxError""",
        """new RegExp('[^')""" to """throws SyntaxError""",
        """new RegExp('{1}')""" to """throws SyntaxError""",
        """new RegExp('a|{1}')""" to """throws SyntaxError""",
        """new RegExp('[a-')""" to """throws SyntaxError""",
        """new RegExp('(')""" to """throws SyntaxError""",
        """new RegExp(')')""" to """throws SyntaxError""",
        """new RegExp('a**')""" to """throws SyntaxError""",
        """new RegExp('a{2,1}')""" to """throws SyntaxError""",
        """new RegExp('[z-a]')""" to """throws SyntaxError""",
        """new RegExp('(?<a>.)(?<a>.)')""" to """throws SyntaxError""",
        """new RegExp('(?<a')""" to """throws SyntaxError""",
        """new RegExp('}', 'u')""" to """throws SyntaxError""",
        """new RegExp(']', 'u')""" to """throws SyntaxError""",
        """new RegExp('a{', 'u')""" to """throws SyntaxError""",
        """new RegExp('\\-', 'u')""" to """throws SyntaxError""",
        """new RegExp('a{').test('a{')""" to """true""",
        """new RegExp('a{,5}').test('a{,5}')""" to """true""",
    )

    /** #334 */
    @Test
    fun annexBGivesInvalidEscapesAMeaning() = assertAnswers(
        """new RegExp('\\p').test('p')""" to """true""",
        """/\pL/.test('pL')""" to """true""",
        """/\p{Lu}/.test('A')""" to """false""",
        """new RegExp('\\x1').test('x1')""" to """true""",
        """new RegExp('\\u12').test('u12')""" to """true""",
        """/[\c1]/.test('\x11')""" to """true""",
        """/[\c_]/.test('\x1f')""" to """true""",
        """/\0001/.test('\x001')""" to """true""",
        """/\0000101/.test('\x000101')""" to """true""",
        """/[\d-a-z]/.test('b')""" to """false""",
        """/\c/.test('\\c')""" to """true""",
        """/\8/.test('8')""" to """true""",
        """/\k<a>/.test('k<a>')""" to """true""",
    )

    /** #335 */
    @Test
    fun aNumberInAPatternHasNoLimit() = assertAnswers(
        """/^.{1,100000}$/.test('ab')""" to """true""",
        """/a{65535}/.test('a')""" to """false""",
        """/^a{0,99999999999}$/.test('aa')""" to """true""",
        """typeof new RegExp('\\99999999')""" to """object""",
        """/a{70000}/.test('a'.repeat(70000))""" to """true""",
    )

    /** #336 */
    @Test
    fun execReadsLastIndexWithToLength() = assertAnswers(
        """var r = /a/g; r.lastIndex = -1; r.exec('ba').index""" to """1""",
        """var r = /a/y; r.lastIndex = -1; r.test('ab')""" to """true""",
        """var n = 0, r = /a/; r.lastIndex = { valueOf() { n++; return 5 } }; r.exec('a'); n""" to """1""",
        """var r = /a/; Object.defineProperty(r, 'lastIndex', { value: 1, writable: false }); r[Symbol.search]('a')""" to """throws TypeError""",
        """var r = /a/g; r.lastIndex = 7; r.exec('a') + ':' + r.lastIndex""" to """null:0""",
        """RegExp.prototype[Symbol.search].call({ get lastIndex() {}, exec() { return null } }, 'a')""" to """throws TypeError""",
    )

    /** #337 */
    @Test
    fun symbolMatchTakesAnyObject() = assertAnswers(
        """RegExp.prototype[Symbol.match].call({ flags: 'g', global: true, exec() { return null } }, '')""" to """null""",
        """var o = { flags: 'g', exec() { return null } }; RegExp.prototype[Symbol.match].call(o, ''); o.lastIndex""" to """0""",
    )

    /** #338 */
    @Test
    fun regExpWithoutNewAsksForTheConstructor() = assertAnswers(
        """var o = /a/; o[Symbol.match] = false; RegExp(o) === o""" to """false""",
        """var o = /a/; o.constructor = Object; RegExp(o) === o""" to """false""",
        """var o = /a/; RegExp(o) === o""" to """true""",
        """var o = /a/; RegExp(o, 'g') === o""" to """false""",
        """/a/.compile(/b/, 'g')""" to """throws TypeError""",
        """/a/.compile(/b/g)""" to """/b/g""",
        """RegExp({ [Symbol.match]: true, source: 'x', flags: 'y', constructor: 1 })""" to """/x/y""",
    )

    /** #339 */
    @Test
    fun escapeQuotesAString() = assertAnswers(
        """RegExp.escape('a.b')""" to """\x61\.b""",
        """RegExp.escape('1+1')""" to """\x31\+1""",
        """RegExp.escape(' -\n\u2028\ud800')""" to """\x20\x2d\n\u2028\ud800""",
        """RegExp.escape('_/')""" to """_\/""",
        """RegExp.escape(1)""" to """throws TypeError""",
        """RegExp.escape.length""" to """1""",
    )

    /** #339 */
    @Test
    fun modifiersChangeTheFlagsOfAGroup() = assertAnswers(
        """/(?i:a)b/.test('Ab')""" to """true""",
        """/(?i:a)b/.test('AB')""" to """false""",
        """/(?-i:a)b/i.test('aB')""" to """true""",
        """/(?-i:a)b/i.test('AB')""" to """false""",
        """/(?s:.)./.test('\n\n')""" to """false""",
        """/(?m:^)b/.test('a\nb')""" to """true""",
        """new RegExp('(?-:a)')""" to """throws SyntaxError""",
        """new RegExp('(?ii:a)')""" to """throws SyntaxError""",
        """new RegExp('(?i-i:a)')""" to """throws SyntaxError""",
        """new RegExp('(?g:a)')""" to """throws SyntaxError""",
    )

    /** #339 */
    @Test
    fun dRecordsThePositions() = assertAnswers(
        """JSON.stringify(/a(b)?(c)/d.exec('xac').indices)""" to """[[1,3],null,[2,3]]""",
        """JSON.stringify(/(?<x>a)|(?<y>b)/d.exec('b').indices.groups)""" to """{"y":[0,1]}""",
        """'y' in /(?<x>a)|(?<y>b)/d.exec('a').indices.groups""" to """true""",
        """/a/d.exec('a').indices.groups""" to """undefined""",
        """/a/.exec('a').indices""" to """undefined""",
        """/a/d.hasIndices + /a/d.flags""" to """trued""",
    )

    /** #339 */
    @Test
    fun vHasSetOperationsAndStrings() = assertAnswers(
        """/^[\p{L}--[a-z]]$/v.test('a')""" to """false""",
        """/^[\p{L}--[a-z]]$/v.test('A')""" to """true""",
        """/^[\w&&\d]$/v.test('a')""" to """false""",
        """/^[\w&&\d]$/v.test('1')""" to """true""",
        """/^[\q{abc|d}]$/v.test('abc')""" to """true""",
        """/^\p{RGI_Emoji}$/v.test('\u{1F468}\u200D\u{1F469}\u200D\u{1F467}')""" to """true""",
        """/^[^\d]$/v.test('\u{1F600}')""" to """true""",
        """/a/v.unicodeSets + /a/v.flags""" to """truev""",
        """new RegExp('a', 'uv')""" to """throws SyntaxError""",
        """new RegExp('[(]', 'v')""" to """throws SyntaxError""",
        """new RegExp('[^\\p{RGI_Emoji}]', 'v')""" to """throws SyntaxError""",
        """new RegExp('[a--b&&c]', 'v')""" to """throws SyntaxError""",
        """/[\q{KM|k}]/vi.exec('km')[0]""" to """km""",
    )

    @Test
    fun aNameCanBeInTwoAlternatives() = assertAnswers(
        """/(?<y>a)|(?<y>b)/.exec('b').groups.y""" to """b""",
        """/(?:(?<y>a)|(?<y>b))\k<y>/.test('bb')""" to """true""",
        """Object.getPrototypeOf(/(?<y>a)/.exec('a').groups)""" to """null""",
    )

    /** #340. UnicodeDataTest checks every character. */
    @Test
    fun propertiesHaveTheCharactersOfUnicode() = assertAnswers(
        """/^\p{C}$/u.test('\0')""" to """true""",
        """/^\p{C}$/u.test('\u05d0')""" to """false""",
        """/^\p{Hex_Digit}$/u.test('\u0660')""" to """false""",
        """/^\p{White_Space}$/u.test('\x85')""" to """true""",
        """/^\p{White_Space}$/u.test('\x1c')""" to """false""",
        """/^\p{digit}$/u.test('\u00bd')""" to """false""",
        """/^\p{Emoji}$/u.test('\u{1F600}')""" to """true""",
        """/^\p{Script_Extensions=Greek}$/u.test('\u0342')""" to """true""",
        """/^\p{LC}$/u.test('a')""" to """true""",
        """/^\p{Script=Coptic}$/u.test('\u03e2')""" to """true""",
        """new RegExp('\\p{Nope}', 'u')""" to """throws SyntaxError""",
    )

    /** #342 */
    @Test
    fun theStaticsAreAccessorsOfTheLastMatch() = assertAnswers(
        """RegExp.multiline = true; /^b/.test('a\nb')""" to """false""",
        """/(a)(b)/.exec('xaby'); RegExp.input + RegExp.${'$'}_""" to """xabyxaby""",
        """/(a)(b)/.exec('xaby'); RegExp.$1 + RegExp.$2 + RegExp['${'$'}`'] + RegExp["$'"]""" to """abxy""",
        """var d = Object.getOwnPropertyDescriptor(RegExp, '$1'); [typeof d.get, d.set, d.enumerable, d.configurable].join()""" to """function,,false,true""",
        """class R extends RegExp {} R.$1""" to """throws TypeError""",
        """Object.keys(RegExp).length""" to """0""",
    )

    @Test
    fun aLiteralTakesEveryFlag() = assertAnswers(
        """/a/dgimsuy.flags""" to """dgimsuy""",
        """eval('/a/gg')""" to """throws SyntaxError""",
        """eval('/a/x')""" to """throws SyntaxError""",
        """eval('/a/g1')""" to """throws SyntaxError""",
        """eval('/a/uv')""" to """throws SyntaxError""",
        """eval('/a/\\u0067')""" to """throws SyntaxError""",
    )

    @Test
    fun aFrozenRegExpCannotMove() = assertAnswers(
        """'use strict'; var r = Object.freeze(/a/g); r.test('a')""" to """throws TypeError""",
    )

    /** #375: a choice costs what changed since the last one, not one slot for each group. */
    @Test
    fun manyGroupsNeedLittleMemory() = assertAnswers(
        """new RegExp('(a)?'.repeat(20000)).exec('a'.repeat(20000)).length""" to "20001",
        """
        var p = '^(?:' + Array.from({ length: 100 }, (_, i) => '(' + String.fromCharCode(97 + i % 25) + ')').join('|') + '|z)*$';
        new RegExp(p).test('z'.repeat(200000))
        """ to "true",
    )

    @Test
    fun aBackReferenceCanStartAMatch() = assertAnswers(
        """/(?=(\w+))\1:/.exec('abc:').join()""" to "abc:,abc",
        """/(?=(a))\1b/.exec('ab').join()""" to "ab,a",
        """/(?:(?=(x*))\1)y/.exec('xxy').join()""" to "xxy,xx",
        """/(?=(?<n>a|b))\k<n>c/.exec('abc').join()""" to "bc,b",
        """'ab ab'.replace(/(?=(a))\1b/g, 'x')""" to "x x",
    )

    @Test
    fun theStringsOfAClassCanBeLong() = assertAnswers(
        """new RegExp('^[\\q{' + 'a'.repeat(20000) + '}]$', 'v').test('a'.repeat(20000))""" to "true",
        """new RegExp('[\\q{' + Array.from({ length: 200 }, (_, i) => 'a'.repeat(i)).join('|') + '}]', 'v').exec('a'.repeat(150))[0].length""" to "150",
        """/[\q{abc|ab|b|}x]/v.exec('abd')[0]""" to "ab",
        """/^[\q{abc|}]$/v.test('')""" to "true",
        """/^[\q{abc|}x]$/v.test('x')""" to "true",
        """/(?<=^[\q{abc|bc|}x])d/v.exec('abcd').index""" to "3",
        """/^(?:[\q{KS|k}])+$/iv.test('ksK\u212a')""" to "true",
        """/[\q{abc|abd|ax|bcd}--\q{abd}]+/v.exec('zabcaxbcdabd')[0]""" to "abcaxbcd",
    )

    @Test
    fun groupsNestDeeply() = assertAnswers(
        """new RegExp('('.repeat(990) + 'a' + ')'.repeat(990)).exec('a').length""" to "991",
        """try { new RegExp('('.repeat(5000) + 'a' + ')'.repeat(5000)) } catch (e) { e.name }""" to "SyntaxError",
        """/(?i:a(?-i:b)c)d/.test('AbCd') + ',' + /(?i:a(?-i:b)c)d/.test('ABCd') + ',' + /(?i:a)b/.test('AB')""" to "true,false,false",
        """try { new RegExp('(a'.repeat(990) + ')'.repeat(990)).exec('a'.repeat(990)).length === 991 } catch (e) { e.name === 'SyntaxError' }""" to "true",
        """try { new RegExp('(?:(?:a|b'.repeat(490) + ')+)?'.repeat(490)).test('') } catch (e) { e.name === 'SyntaxError' }""" to "true",
        """/((a)|(b)(?:c|(d)))+/.exec('abdbc').map(String).join()""" to "abdbc,bc,undefined,b,undefined",
        """eval('/(a/')""" to "throws SyntaxError",
        """eval('/(?<=a)*/')""" to "throws SyntaxError",
        """eval('/(?:a|b/')""" to "throws SyntaxError",
        """/(?=a)*b/.exec('ab')[0]""" to "b",
        """/(?<n>a)|(?<n>b)/.exec('b').groups.n""" to "b",
        """eval('/(?<n>a)(?<n>b)/')""" to "throws SyntaxError",
    )

    @Test
    fun aProxyReceivesTheWritesOfLastIndex() = assertAnswers(
        """
        var p = new Proxy({ flags: 'g', lastIndex: 4, exec() { return null } }, { set() { return false } });
        RegExp.prototype[Symbol.match].call(p, '')
        """ to "throws TypeError",
        """
        var h = { get(o, k) { var v = Reflect.get(o, k, o); return typeof v === 'function' ? v.bind(o) : v } };
        var t = /b/g; t.lastIndex = 3;
        RegExp.prototype[Symbol.replace].call(new Proxy(t, h), 'abcb', 'x')
        """ to "axcx",
        """
        var h = { get(o, k) { var v = Reflect.get(o, k, o); return typeof v === 'function' ? v.bind(o) : v } };
        var t = /b/g; t.lastIndex = 3;
        RegExp.prototype[Symbol.search].call(new Proxy(t, h), 'abcb') + ',' + t.lastIndex
        """ to "1,3",
    )
}
