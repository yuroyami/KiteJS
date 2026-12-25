# Differences from a browser

KiteJS is a JavaScript engine, not a browser and not Node. This page lists what a script cannot
do here, and what to write instead. Everything below was checked against the engine, not
remembered.

This page is about Rhino. QuickJS is a different engine with its own, much shorter list: it runs
the newer syntax and built-ins below, and the gaps it shares with Rhino
are the ones that come from not being a browser, such as having no DOM and no `fetch`. See
[Choosing an engine](engines.md).

## Syntax the parser rejects

These are syntax errors. A script using any of them will not even parse.

| Not supported | Write instead |
|---|---|
| `import` and `export` in a script | Run the source with `evaluateModule`, see [Modules](evaluating.md#modules) |
| `import ... with { type: 'json' }` | Import a module that exports the value |
| `return` outside a function | Wrap the script in a function and call it |

Spread and rest work in an array literal, an object literal, an argument list and a
destructuring pattern.

```js
[...set]                  // fine
({ ...defaults })         // fine
Math.max(...numbers)      // fine
var [first, ...rest] = xs // fine
var { id, ...fields } = o // fine
```

An array pattern goes through the iterator of its value, as in a browser, so `var [a] = new Set([1])`
gives `1`. When a pattern or a `for-of` loop stops before the iterator runs out, it calls the
iterator's `return` method, so the `finally` blocks of a generator run.

Async generators, `for await` and `Array.fromAsync` work as in a browser. A `for await` loop
that stops early awaits what the iterator's `return` method answers before it goes on.

Spreading or destructuring a value with no iterator, such as `[...5]`, `f(...null)` or
`var [a] = {}`, throws a `TypeError`, as it does in a browser.

## Globals that are not there

Reading them gives `undefined`, so `typeof x === 'undefined'` is a safe check.

| Missing | Why, and what to do |
|---|---|
| `setTimeout`, `setInterval` | There is no event loop. Bind a scheduler from Kotlin if you need one |
| `fetch`, `XMLHttpRequest` | No network. Bind a function that does the request |
| `document`, `window`, `navigator` | No DOM. Bind whatever object your host needs to expose |
| `Intl` | Needs a full locale database. `toLocaleString` formats numbers and dates for en-US; format other locales in Kotlin |
| `Temporal`, `Date.prototype.toTemporalInstant` | Use `Date`, or bind a function that computes with kotlinx-datetime. A polyfill needs `Intl.DateTimeFormat` for named time zones |
| `performance` | It gives a script a fine clock, so a host decides. QuickJS has it. Bind `{ now() }`, or use `Date.now()` |
| `structuredClone` | Use `JSON.parse(JSON.stringify(x))`, or bind your own |

`globalThis` is there and works, and so are `queueMicrotask`, `atob` and `btoa`. What a callback of
`queueMicrotask` throws reaches the host as an unhandled rejection does. `atob` and `btoa` throw an
`Error` named `InvalidCharacterError` for text they cannot convert, as there is no `DOMException`.

## Things that work but answer differently

These are the ones that will surprise you, because the code runs and the answer is wrong for
your purpose rather than obviously broken.

### Text comparison ignores locale

`localeCompare` compares by UTF-16 code unit, not by any collation order. It puts both strings in
NFC first, so canonically equivalent strings compare equal, as the specification asks.

```js
'a'.localeCompare('B')             //  1 here, -1 in a browser
'\u00E9'.localeCompare('e\u0301')  //  0 here and in a browser
```

Sort user-visible text in Kotlin, where you have the platform's collator.

### `Math.pow` can differ from Chrome in the last digit

`Math` gives the same digits on every target, and they are the digits V8 gives, with one
exception: `Math.pow`, and the `**` operator, follow ARM's optimized routines, which are within 0.54
units in the last place of the exact answer. V8 computes powers its own way, and the two disagree in
the last digit for some arguments. The answer here is the closest double for all but three of the 632
powers of ten, and for small integer powers.

```js
3 ** 34   // 16677181699666568 here, 16677181699666570 in Chrome. The exact value ends in 569
```

### Numbers format for en-US only

`toLocaleString` on a number or a BigInt prints what `Intl.NumberFormat("en-US", options)` prints
in a browser, whatever locale it is given: `(2046430).toLocaleString("de-DE")` is `2,046,430`.
Every option of `Intl.NumberFormat` applies, in English: digits and rounding, grouping, sign
display, `percent`, `currency` (symbols, codes and names), `unit`, and scientific, engineering
and compact notation. `numberingSystem` is checked and then ignored, so digits are always 0 to 9.
There is no `Intl` object itself; this holds on both engines.

```js
(1234.5).toLocaleString("en-US", { style: "currency", currency: "EUR" })   // "€1,234.50"
(0.256).toLocaleString(undefined, { style: "percent" })                    // "26%"
(1234).toLocaleString("ja-JP", { notation: "compact" })                    // "1.2K", not "1234"
```

### `Atomics.wait` always throws

`SharedArrayBuffer` and `Atomics` are there, but a script runs on one thread and cannot block.
`Atomics.wait` checks its arguments and then throws a `TypeError`, as it does on a browser's
main thread. On Rhino, use `Atomics.waitAsync` instead. QuickJS has no `waitAsync`. Its
`SharedArrayBuffer` cannot grow either: `maxByteLength` is a TypeError there.

There is no event loop, so a `waitAsync` timeout does not use the wall clock. When every
microtask has run, the waiter with the earliest deadline resolves to `"timed-out"`.

```js
const i32 = new Int32Array(new SharedArrayBuffer(16))
Atomics.wait(i32, 0, 0, 10)                       // TypeError
await Atomics.waitAsync(i32, 0, 0, 10).value      // "timed-out", with no 10 ms delay
```

### Dates format for en-US only

`toLocaleString`, `toLocaleDateString` and `toLocaleTimeString` print what
`Intl.DateTimeFormat("en-US", options)` prints in a browser, whatever locale they are given. The
`calendar` and `numberingSystem` options are checked and have no effect: the calendar is the
Gregorian one. A few sets of fields that en-US has no pattern for, such as an era and a month with
no year, can print their fields in another order than a browser. With `hourCycle: "h11"` or `"h24"` the
hours always count as the option asks for, from 0 to 11 or from 1 to 24, where a browser prints 12 or
00 in some of these formats. The generic names of a zone, such as "Eastern Time", are those of July
2026 for every date.
`Date.prototype.toString` prints the zone's id rather than its abbreviation. See [Dates and time zones](dates-and-time-zones.md).

### A script's own `let`, `const` or class is readable before its declaration

A `let`, `const` or class inside a function or a block has its temporal dead zone: reading or
assigning it before its declaration has run throws a `ReferenceError`, as in a browser, from a
closure and through `typeof` too. Two kinds of binding still have none:

- one declared at the top level of a script, which is a property of the global object here and
  holds `undefined` until its declaration runs;
- the names a `for (let x of ...)` or `for (let x in ...)` head declares, while its own
  expression runs: `for (let x of [x])` reads an outer `x` rather than throwing.

```js
try { a } catch (e) { e.name }   // undefined here, 'ReferenceError' in a browser
let a = 1
```

Code that runs in a browser runs the same here.

### Block, parameter and eval scopes

Functions declared inside blocks have lexical bindings initialized when the block is entered.
Strict block functions stay in their block. In sloppy code, an eligible ordinary declaration
also updates an outer variable when execution reaches the declaration. Closures in a
`for (let ...)` body retain that iteration's binding.

Parameter defaults initialize from left to right, can read the function's unmapped `arguments`
object, and cannot read a later parameter before it is initialized. Closures created in defaults
keep the parameter environment and do not see the body's `var` or function declarations. Arrow
functions inherit `arguments` from their enclosing scope.

Each `eval` has its own lexical scope. Its `let`, `const` and class declarations stay there;
strict eval also keeps its `var` and function declarations there. Sloppy direct eval can add
variables to the calling function, subject to lexical declaration conflicts. `eval?.(...)` is
indirect and runs in the eval function's global scope.

Engine errors use the intrinsics of the realm whose code raises them. A function handed from
one global to another can therefore throw an error that belongs to the first global's
`TypeError`, including when a Promise carries it to the second global.

`Reflect` accepts host objects implemented through Rhino's `Scriptable` interface. Host
implementations determine which property definitions and integrity operations they support;
see [Rhino host objects](rhino-host-objects.md) for the embedding contract.

In ES6 and later, `yield` is an identifier in sloppy code outside generators, as in a browser.
It is reserved in strict code and acts as an operator only in a generator body. Explicitly
selecting the pre-ES6 language version preserves Rhino's implicit generators.

`let` is also an ordinary identifier in modern sloppy code wherever it does not begin a lexical
declaration. Line breaks, comments and escaped names follow the browser grammar. Strict code
reserves it; explicit pre-ES6 modes retain Rhino's older `let (...)` expressions and blocks.

## Things that work here and not in a browser

### `fileName` and `lineNumber` on an error (Rhino)

An error that the engine raises has the own properties `fileName` and `lineNumber`, as in Firefox, and
`new Error(message, fileName, lineNumber)` sets both. They are not enumerable, so they show up neither
in `JSON.stringify` nor in a copy. When the second argument is an object, its `cause` is read instead.

In ES6 and later, sloppy ordinary functions retain Rhino's legacy `arity` and `arguments`
properties. Their `caller` property is always null; the engine does not expose the activation
chain. Other modern function kinds inherit the standard throwing `caller` and `arguments`
accessors from their realm's `Function.prototype`. Explicit pre-ES6 modes retain the older
property layout.

The engine keeps some behaviour a browser dropped, because a script written for it may rely on
that:

- `with` statements, in non-strict code.
- `arguments.callee`, in non-strict code.
- The legacy `RegExp.$1` through `RegExp.$9` statics, with `input`, `lastMatch`, `lastParen`,
  `leftContext` and `rightContext`. They are accessors that answer for `RegExp` itself, not for a class
  that extends it.
- `__proto__` as a plain property, which browsers also still allow.

The syntax only old JavaScript versions had is an error at `LanguageVersion.ES6` and later, as in a
browser: expression closures (`function f(x) x * 2`), array comprehensions, generator expressions,
`for each`, `catch (e if ...)` and the E4X operators. `LanguageVersion.ES5` still takes all but the
last.

## Everything else

The rest of ES5.1 and most of ES2015 and later is there and tested: `let`, `const` (also in a
`for` head, as in `for (const x of xs)`, with a fresh binding on every pass), classes (with
`extends`, `super`, `new.target`, public and private fields, private methods and accessors,
`#x in obj`, static fields and static blocks), arrow functions, template literals and tagged templates, destructuring in declarations, assignments and parameters
(with rest elements and rest properties), default and rest parameters, computed keys, getters and setters in object literals, generators
and `yield*`, `Symbol` and every well-known symbol, `Map`, `Set`, `WeakMap`, `WeakSet`,
`Promise`, `Proxy`, `Reflect`, `BigInt`, typed arrays and `DataView`, optional chaining, nullish
coalescing and the logical assignment operators, numeric separators, `**`, and the full regular
expression syntax of ES2025, with every flag: named groups, also in two alternatives, lookbehind,
`\p{...}` with the characters of Unicode 17, set operations under `v`, match positions under `d`,
inline modifiers such as `(?i:...)`, and `RegExp.escape`.

Recent library methods are there too, among them `Array.prototype.at`, `flat`, `findLast`,
`Object.hasOwn`, `Object.groupBy`, `String.prototype.at` and `replaceAll`. Of ECMAScript 2026 there
are `Map.prototype.getOrInsert`, the base64 and hex methods of `Uint8Array`, `Math.sumPrecise`,
`JSON.rawJSON`, `DisposableStack`, `AsyncDisposableStack`, `SuppressedError` and `Symbol.dispose`.
The `using` declaration itself does not parse, so compile it away first.

The iterator helpers of ECMAScript 2025 are there. Every built-in iterator and every generator
has `map`, `filter`, `take`, `drop`, `flatMap`, `reduce`, `toArray`, `forEach`, `some`, `every`
and `find`, and `Iterator.from` wraps any iterator. So `map.keys().filter(f).toArray()` works.
The global `Iterator` is the ES2025 abstract constructor. Rhino's legacy `Iterator` and
`StopIteration` remain only when a host selects a language version before ES6.

## Globals and leftovers of Rhino

`global` (another name for `globalThis`), `InternalError` and `uneval` are the only globals that
ECMAScript does not define, and none of them is enumerable. Upstream's
`Call`, `With`, `Script`, `CallSite`, `JavaException` and `isXMLName` are absent. Upstream also puts
a static copy of many methods on their constructor, such as `Array.push` and `String.trim`, and
`toSource` on the prototypes. Those stay.

## Source serialization

Rhino's `uneval` and `Object.prototype.toSource` extensions can reconstruct enumerable object
properties, including methods and getter/setter pairs. Serialization reads accessor descriptors
without running their getters, and writes resolved property names rather than reevaluating computed
name expressions. Ordinary function and arrow values retain their expression syntax.

This writes source, not a snapshot of captured lexical environments, object identity, prototypes,
or every property attribute. Native functions have no JavaScript body to serialize. Use a data
format such as JSON when a stable data interchange contract is required.
