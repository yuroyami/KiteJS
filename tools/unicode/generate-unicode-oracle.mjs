/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

// Writes kitejs-rhino/test/.../UnicodeOracle.kt: what V8 and ICU answer for every property, script and
// case mapping, as one hash each, for UnicodeDataTest. The engine's own tables come from the UCD files,
// so the two have different sources.
//
//     node tools/unicode/generate-unicode-oracle.mjs [root of the repository]
//
// The Node release must know the Unicode version that tools/unicode/ucd.py pins.
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const root = process.argv[2] ?? '.'
const version = /VERSION = "(\d+)\.(\d+)\.(\d+)"/.exec(readFileSync(join(root, 'tools/unicode/ucd.py'), 'utf8'))
if (process.versions.unicode !== `${version[1]}.${version[2]}`) {
  throw new Error(`Node ${process.version} has Unicode ${process.versions.unicode}, and ucd.py pins ${version[0]}`)
}

const tables = readFileSync(join(root, 'kitejs-rhino/src/io/github/yuroyami/kitejs/rhino/UnicodeTables.kt'), 'utf8')
const literal = (name) => {
  const start = tables.indexOf(`const val ${name}: String =`)
  return [...tables.slice(start, tables.indexOf('\n\n', start)).matchAll(/"([^"]*)"/g)].map((m) => m[1]).join('')
}
const scripts = literal('SCRIPT_NAMES').split(',').map((s) => s.split('.')[0])
const binaryStart = tables.indexOf('val BINARY')
const binary = [...tables.slice(binaryStart, tables.indexOf('\n    )', binaryStart)).matchAll(/^ {8}"([^"]+)" to [A-Z0-9_]+,$/gm)].map((m) => m[1].split('.'))
const categories = ('C Cc Cf Cn Co Cs L LC Ll Lm Lo Lt Lu M Mc Me Mn N Nd Nl No P Pc Pd Pe Pf Pi Po Ps ' +
  'S Sc Sk Sm So Z Zl Zp Zs').split(' ')

// Every code point in order. The surrogates are left out, for two of them in a row can be one character.
let all = ''
for (let c = 0; c <= 0x10ffff; c++) if (c < 0xd800 || c > 0xdfff) all += String.fromCodePoint(c)

const mix = (hash, number) => (Math.imul(hash, 31) + number) | 0

/** The start and the end of each range of the set, the surrogates one range apart from the rest. */
function hashSet(property) {
  const ranges = []
  const one = new RegExp(`^\\p{${property}}$`, 'u')
  for (let c = 0xd800; c <= 0xdfff; c++) {
    if (!one.test(String.fromCharCode(c))) continue
    if (ranges.length && ranges.at(-1)[1] === c - 1) ranges.at(-1)[1] = c
    else ranges.push([c, c])
  }
  for (const [run] of all.matchAll(new RegExp(`\\p{${property}}+`, 'gu'))) {
    let start = run.codePointAt(0)
    const end = run.codePointAt(run.length - (run.codePointAt(run.length - 2) > 0xffff ? 2 : 1))
    // A run can go over the surrogates, which the text leaves out.
    if (start < 0xd800 && end > 0xdfff) {
      ranges.push([start, 0xd7ff])
      start = 0xe000
    }
    ranges.push([start, end])
  }
  ranges.sort((a, b) => a[0] - b[0])
  const joined = []
  for (const [a, b] of ranges) {
    if (joined.length && joined.at(-1)[1] === a - 1) joined.at(-1)[1] = b
    else joined.push([a, b])
  }
  return joined.reduce((hash, [a, b]) => mix(mix(hash, a), b), 0)
}

const rows = []
for (const name of ['Any', 'ASCII', 'Assigned', ...categories]) rows.push([name, hashSet(name)])
for (const [name] of binary) rows.push([name, hashSet(name)])
for (const name of scripts) {
  if (name === 'Katakana_Or_Hiragana') continue // V8 refuses it: no character has it
  rows.push([`sc=${name}`, hashSet(`sc=${name}`)])
  rows.push([`scx=${name}`, hashSet(`scx=${name}`)])
}

const mapping = (map) => {
  let hash = 0
  for (const c of all) {
    const to = map(c)
    if (to === c) continue
    hash = mix(hash, c.codePointAt(0))
    for (const d of to) hash = mix(hash, d.codePointAt(0))
  }
  return hash
}
rows.push(['toLowerCase', mapping((c) => c.toLowerCase())])
rows.push(['toUpperCase', mapping((c) => c.toUpperCase())])
for (const form of ['NFC', 'NFD', 'NFKC', 'NFKD']) rows.push([form, mapping((c) => c.normalize(form))])

// The characters that match each character under the i flag.
const cased = [...all].filter((c) => c.toLowerCase() !== c || c.toUpperCase() !== c || /\p{Changes_When_Casefolded}/u.test(c))
for (const flags of ['i', 'iu']) {
  const candidates = cased.filter((c) => flags === 'iu' || c.length === 1)
  const text = candidates.join('')
  let hash = 0
  for (const c of candidates) {
    const same = [...text.matchAll(new RegExp(c, 'g' + flags))].map((m) => m[0].codePointAt(0))
    if (same.length === 1) continue
    hash = mix(hash, c.codePointAt(0))
    for (const d of same) hash = mix(hash, d)
  }
  rows.push([`match ${flags}`, hash])
}

const lines = rows.map(([name, hash]) => `        "${name}" to ${hash},`).join('\n')
writeFileSync(join(root, 'kitejs-rhino/test/io/github/yuroyami/kitejs/rhino/UnicodeOracle.kt'), `/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

// GENERATED FILE. Do not edit by hand.
// Written by tools/unicode/generate-unicode-oracle.mjs with Unicode ${process.versions.unicode}.

/** A hash of each set and mapping, as V8 and ICU have it. [UnicodeDataTest] describes the hash. */
internal object UnicodeOracle {
    val HASHES: Map<String, Int> = mapOf(
${lines}
    )
}
`)
