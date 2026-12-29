# Changelog

The notes of each release are also on the [releases page](https://github.com/yuroyami/KiteJS/releases).

## Unreleased

- New targets for every multiplatform library and both engines: tvOS (`tvosArm64`, `tvosSimulatorArm64`) and watchOS
  (`watchosArm64`, `watchosDeviceArm64`, `watchosSimulatorArm64`).

## 0.9.1 - 2026-12-26

- `instructionBudget` and `interruptWhen` now also count the work of these functions on Rhino:
  `Symbol.prototype.toString`, `String.raw`, `RegExp.escape`, `Date.parse`, `new Date` with a string,
  `Object.getOwnPropertyDescriptors`, `uneval`, `toSource`, `BigInt.prototype.toLocaleString`, `BigInt.asIntN`,
  `BigInt.asUintN`, the HTML functions of a string such as `anchor`, the set methods such as `isSubsetOf`, and
  `forEach` of a `Map` or a `Set`. They also count a long property name or BigInt that goes into an error message. In
  0.9.0, a script could use them on large data and run far past its limit.
- `Object.freeze`, `Object.seal`, `Object.isFrozen` and `Object.isSealed` on Rhino cost more budget on an object with many
  keys.
- `String.raw` on Rhino refuses a result that is too long before it takes the memory.

## 0.9.0 - 2026-12-25

- The five multiplatform libraries use the Kotlin Archive format (KAR): one file holds the common code and all
  native, JS and Wasm platforms. A multiplatform project needs Kotlin 2.5.0 or newer with Gradle, or the Kotlin
  Toolchain 0.15.0 or newer. The artifacts of single native, JS and Wasm platforms, such as
  `kitejs-rhino-iosarm64`, are gone, so depend on `kitejs-rhino`. The artifacts that end in `-jvm` and
  `-android` stay, and so does `kitejs-quickjs-android-natives`.
- `instructionBudget` and `interruptWhen` count the work inside the built-in functions too: strings, arrays, typed arrays, BigInts, JSON, regular expressions, sorting and the source text a script compiles. A script that uses these on large data reaches its budget sooner than before.
- A stop by the budget or the hook always ends the call.
- A search for a string takes linear time on both engines.
- `toKotlin`, `toMap`, `toList` and the arguments of a typed host function are converted as one call with one budget. An object met twice gives the same Kotlin instance. A value that nests deeper than 1,000 levels is a `JsEngineError`.
- Rhino: `Map`, `Set` and objects use a seeded hash for their keys.
- Very deep recursion through built-in functions and very long expressions end in an error a program can catch, on iOS, macOS, Linux and Wasm as well.
- QuickJS: `memoryLimit` covers the table of handles, and objects passed to a host function are freed while the script still runs.
- `asyncKiteJs`: a stop by a limit in a Promise reaction is dropped when the scope has no `CoroutineExceptionHandler`. With a handler, it goes there as before.
- Rhino: every class of the engine carries an opt-in marker, so an application that uses one by
  accident gets a compile error instead of a break at the next release. `@RhinoInternals` (an error
  without opt-in) marks the engine itself, which any release may change. `@RhinoHostApi` (a warning)
  marks what a host object is written against: `Scriptable`, `ScriptableObject`, `SymbolScriptable`,
  `Callable`, `Constructable`, `Delegator`, `Symbol` and `Context`. Opt in with
  `@OptIn(RhinoInternals::class)` or `@OptIn(RhinoHostApi::class)`. The API that opens and configures
  an engine needs neither. The leftover object `rhino.config.RhinoConfig`, whose name clashed with the
  configuration's, is no longer public (#218).
- Rhino: `Math.pow` and `**` give the closest double for nearly every argument, `10 ** -5` included. They
  follow ARM's optimized routines, as musl does, in place of fdlibm (#363).
- Rhino: `Math.round` keeps numbers above 2**63 (#361), and `Math.hypot` neither overflows nor vanishes
  for large and small arguments, and gives V8's digits (#362).
- Rhino: `return(value)` on a generator that has not started or has ended answers the value (#229).
- Rhino: `Object.fromEntries` stores a key such as `"7"` where `obj[7]` finds it (#315).
- Rhino: `JSON.stringify` writes its text to one buffer, so the time no longer grows with the depth of the value. An indent made with `+` counts (#321, #352).
- Rhino: a string longer than 2^29 - 24 code units is a `RangeError`, as in V8 (#347).
- Rhino: `split` and `replace` pass a String object on unchanged, and a primitive argument of `split`, `replace`, `match`, `search` and their relatives has no `Symbol` method looked up (#350, #373).
- Rhino: fixes in `String`: `String.raw` returns a real string, `split('', limit)` takes an unsigned limit, `indexOf('', -1)` is 0, `fromCodePoint` converts an argument once, and `trimLeft` and `trimRight` are the `trimStart` and `trimEnd` functions (#345, #346, #348, #349, #351).
- Rhino: fixes in `Date`: a UTC date prints `GMT+0000`, the loose parser reads `GMT+0020` and `GMT+00:15` and refuses years out of range, arguments are converted once, a setter leaves an invalid date alone, `setYear` drops the fraction first, and `new Date(-0.5)` holds `0` (#354, #355, #356, #357, #358, #359, #360, #369).
- Rhino: `(-0.5).toString(2)` keeps its sign and `(0.0625).toPrecision(5)` has all its digits (#364, #365).
- Rhino: a BigInt shift or power takes any right side: small answers are computed, and one past 2^30 bits is a `RangeError` (#319).
- Rhino: a BigInt with many digits is read and printed in halves, and a radix that is a power of two in linear time (#320).
- Rhino: `toString(radix)` no longer takes the radix modulo 2^32, `toJSON` gets the BigInt itself as `this`, and `JSON.parse` and `parseFloat` use the exact number parser of the engine (#366, #374, #378).
- `JsValue.asDouble` reads only ASCII digits after `0x`, `0o` and `0b`, as scripts do (#368).
- `Number.prototype.toLocaleString` and `Intl.NumberFormat` print a currency in scientific, engineering and
  compact notation with ICU's digits, and follow CLDR 48 (#370).
- Rhino: every built-in that makes a string throws a RangeError before the string passes the length limit. That now covers `replace` with a regular expression, the text of arrays and typed arrays, `escape`, `encodeURIComponent`, case mapping, `normalize`, the HTML methods and errors.
- Rhino: a BigInt over 2^30 bits is a RangeError in every operator, and a SyntaxError as a literal or in `BigInt(text)`. A power of a multiple of two no longer multiplies the zeros.
- Rhino: `slice`, `substring`, `substr`, `charAt` and `toWellFormed` call an own `toString` of a String object, `parseFloat('1e5.5')` is 100000, `012n` is a SyntaxError, and a proxy gets the primitive that a method was called on.
- Numbers with more than 15 digits are read faster on the JVM and in JavaScript, and so are the integers in `JSON.parse`.
- `Intl.NumberFormat`: a negative amount with the accounting sign and a compact suffix prints `-$1.2K`, as ICU does, and the directed rounding modes choose the exponent of a negative number correctly.
- Rhino reads more of the grammar as the specification has it: a `let` or class in a block may shadow an outer `const`, a function with a trailing comma in its parameters may stand in parentheses, a block may follow `new X()` on the next line, a comment that spans lines ends a statement, and `await` may name a function expression in a static block. `\u{}`, `\u{100000041}`, `\xZZ`, `class { ? }` and a method in a pattern are syntax errors (#224, #226, #227, #236, #237, #247, #248, #260).
- A `yield*` that a generator reaches after `throw()` or `return()` runs its inner iterator. Such a call used to hand an internal object to the script (#228).
- On Rhino a function's `length` stops at a destructured parameter with a default, `'use\x20strict'` is no directive, and `toString` of a function gives the exact text after an emoji (#235, #242, #249).
- Rhino compiles an array with holes after any number of other literals, and many destructured parameters in linear time (#253, #254).
- Rhino: `{ a = 1 }` is a pattern wherever the grammar has one, arrow function parameters and nested patterns included, and an error everywhere else (#225).
- Rhino: strict code rejects `delete x`, every assignment to `eval` and `arguments`, and octal escapes in strings (#244).
- Rhino: `const` in a statement position, a `continue` to a label that is on no loop, `3in x`, `08_1`, `new a?.b()` and more programs the grammar forbids are syntax errors (#245).
- Rhino: `undefined` is an ordinary name, so it can be a parameter, a shorthand property or the target of `+=` (#246).
- Rhino: expression closures, array comprehensions, generator expressions, `for each`, conditional `catch` and the E4X operators are syntax errors at `LanguageVersion.ES6` and later. The older language versions keep them (#250).
- Rhino: a pattern evaluates the object and key it assigns to before it reads the value, also when the element has a default (#257).
- Rhino: only a function or class written directly as a value takes its name from the variable or property, not one behind a comma, a condition or a variable (#259, #401).
- Rhino: `new Function` builds the source text of the specification, so parameters may end in a line comment, and it checks the parameters and the body apart from each other (#314, #399).
- Rhino: a function whose `name` is set to null answers null (#393).
- Rhino: a regular expression that can start with a back reference, such as `/(?=(\w+))\1:/`, no longer misses matches, long `\q{}` strings and 1,000 nested groups fit the host's stack, and the `Symbol.match` family writes `lastIndex` through a proxy.
Rhino: a generator whose `finally` block returns or leaves a loop ends properly after `return()`, `yield*` follows the iterator protocol to the letter, and a generator method has a `prototype` (#230, #231, #240).
Rhino: `a.b ||= c`, `&&=` and `??=` do not write when they keep the old value, `o[key] += 1` converts an object key once, and `super.x++`, `super.x += 1` read and write the receiver (#232, #233).
Rhino: the initializer of `for (let ...)` runs in the scope of its variables (#234).
Rhino: only a plain `__proto__: value` in an object literal sets the prototype, two of them are a SyntaxError, and the last of an accessor and a value with the same name wins (#238, #239).
Rhino: a script that ends in an `if`, loop, `switch` or `try` without a value answers undefined, not the value of an earlier statement (#243).
Rhino: `RegExp.prototype[Symbol.replace]` reads `flags` before `exec`.
- Rhino: `x = null` inside a function named `x` assigns to the variable, `0 - x` keeps the sign of zero, and a `catch` pattern has a scope of its own (#251, #252, #258).
- Rhino: a line above 65,535 is reported correctly in errors and stack traces (#255).
- Rhino: a generator whose body the budget stopped is finished, and no longer fails with an internal assertion (#256).
- Rhino: an assignment through a primitive calls the setter or proxy of its prototype with the primitive, in strict code as well (#263).
- Rhino: a function stored in an object literal never changes its name (#264).
- Rhino: spread, `Array.from`, `new Set`, `new Map` and their relatives close an iterator only when they stop early (#265).
- Rhino: an asm.js module runs compiled whichever way it is called, from Kotlin included (#388).
- Rhino: `super.x = v` runs `[[Set]]` on the parent, so a proxy or typed array there takes the write (#389).
- Rhino: the `arguments` object keeps a write to an object that inherits from it apart, takes only `0`, `1` and so on for an index, and does not list a deleted argument (#390, #391, #392).
- Rhino: creating a function allocates about a quarter less (#394).
- Rhino: a method of the Date, RegExp and Error prototypes can be deleted, redefined and replaced by an accessor like any property (#395, #396, #397).
- Rhino: two error messages are sentences again (#398), and `Function.prototype.toString` rejects what is no function without calling it (#400).
- Rhino: `Map.prototype.get` gives back a stored `null` (#266), and `Promise.allSettled` reports `rejected` without a leading space (#267).
- Rhino: the Map, Set, WeakMap and WeakSet constructors open the iterable once, call the `set` or `add` of a subclass, read an entry's `0` and `1` with [[Get]], and do not look at the global of their name (#268, #269, #294).
- Rhino: a loop over a Map or Set that deletes the last entry goes on to what is added afterwards (#270).
- Rhino: a missing or wrong argument to `Array.join` and its relatives, `Error.captureStackTrace`, `apply` and `padStart` is an error the script can catch (#271).
- Rhino: Array methods read holes from the prototype, ask a proxy what it has, make a subclass once with the right length, and flatten without a copy per level (#272, #273, #274, #275, #276).
- Rhino: `Array.prototype.toString` calls `join`, and a cyclic array joins as in V8 (#277).
- Rhino: `join`, `sort` and `apply` take no memory for a length an object only claims, and count towards the instruction budget (#278).
- Rhino: the Set methods accept any set-like object and work on what they read before calling it (#279, #280).
- Rhino: `Object.prototype.toString` prints `[object Object]` for a Map, a Promise or a proxy without a tag (#281), and `String(proxy)` of a function works (#284).
- Rhino: the Promise combinators check `resolve` before they open the iterable, and keep the first error (#295).
- Rhino: names, attributes and `prototype` properties of the built-in functions match the standard (#296, #297, #298), and `[].indexOf` ignores its start index (#299).
- Rhino: `Error.prototype` is an ordinary object, `Error.prototype.toString` takes any object, `cause` is read from any object, and `fileName` and `lineNumber` are no longer enumerable (#282, #288, #289, #290).
- Rhino: `bind` reads the target's `length` and `name` once, when it is called (#283).
- Rhino: `__defineGetter__`, `__defineSetter__` and the lookup methods work with symbols, proxies and frozen objects, `Object.hasOwn` takes a primitive, and `isPrototypeOf` checks its argument first (#285, #286, #287).
- Rhino: an object used as a property key may convert to a symbol, `Symbol.keyFor` refuses a wrapper, and `decodeURI` keeps U+FFFE and U+FFFF (#291, #292, #293).
- Rhino: `DataView`, `ArrayBuffer` and `SharedArrayBuffer` look at the buffer after the prototype of `new.target` is read (#300).
- Rhino: `continue label` works in a loop whose head holds a function with statements, and `f(...args)++` is a `ReferenceError`.
- Rhino: `Object.defineProperty` refuses to turn a permanent getter into a value, a getter that becomes a value is read-only, and the groups of `Object.groupBy` can be reassigned (#316, #317, #318).
- Rhino: `slice`, `set` and `copyWithin` of a typed array copy bytes, so a NaN keeps its payload (#301).
- Rhino: the globals `Call`, `With`, `Script`, `CallSite`, `JavaException` and `isXMLName` are gone (#307).
- Rhino: a shorter `length`, `push` and its relatives, `WeakMap`, `WeakSet`, `FinalizationRegistry`, `new Uint8Array(array)`, array spread and `Object.keys` of a typed array take time in line with the work (#308, #309, #310, #311, #312, #313).
- Reading `x.y++` on a primitive, a `catch` whose block declares names, a destructuring target that is `super.x`, a directive after a function, patterns declared in a `switch` case, `delete` of a block binding, a call as an assignment target, writes to the characters of a String object in strict code, names of functions under a computed `__proto__`, the `this` of a proxy call and of a getter reached through `super`, and the completion value of statements before a jump now follow ECMA-262. The source text of an arrow function ends where its body ends.
- The parser refuses `function**g(){}`, a name or `*` after `get`, `(a += 1) => 1`, `x = {} => 1`, `finally` without a block, a parenthesized pattern in the head of a `for`, and a statement in strict code that begins with a reserved word. It accepts `for await (async of x)` and a call with a trailing comma inside parentheses.
- `indexOf`, `lastIndexOf` and `includes` no longer fail with a host exception when the start index shrinks the array, and copies and refills of long arrays keep their fast storage.
- Iterator results are made with own properties, each built-in `next` accepts only its own kind of iterator, `Error` and the typed arrays read the new prototype before they convert their arguments, and the instruction budget and the interrupt hook reach every array method and iterator that walks a claimed length.
- The global `global` is no longer enumerable.
- `Map` and `WeakMap` have `getOrInsert` and `getOrInsertComputed`.
- `Uint8Array` has `fromBase64`, `fromHex`, `setFromBase64`, `setFromHex`, `toBase64` and `toHex`.
- `Symbol.dispose`, `Symbol.asyncDispose`, `DisposableStack`, `AsyncDisposableStack`, `SuppressedError` and the dispose methods of iterators are there. The `using` declaration is not.
- The globals `queueMicrotask`, `atob` and `btoa` are there.
- `Math.sumPrecise`, `JSON.rawJSON` and `JSON.isRawJSON` are there, and a reviver of `JSON.parse` gets a third argument with the `source` of the value.
- Rhino: ES modules. `KiteJs.evaluateModule` runs a source with `import`, `export` and top-level `await`, and answers its
  namespace object. `KiteJsConfig.moduleLoader` gives the engine the modules it imports. `import()` works in scripts too, and
  `import.meta.url` is the name of the module (#261).
- Rhino: a `var` and a `let` or `const` pattern of one block, switch or loop head may not bind the same name, and strict code may
  not bind `eval` or `arguments` with a pattern.
- `sealBuiltins` on Rhino also refuses `Object.defineProperty`, `Reflect.defineProperty` and a new prototype, and seals the methods themselves. Only assignments and deletes were refused.
- A regular expression with hundreds of nested groups no longer ends the process on Windows, where the main thread has 1 MB of stack.
- `super.x` in strict code sees a `this` that is `null`, `undefined` or a primitive as it is, for getters, setters and proxies.
- `Math.sumPrecise` gives `Infinity` for every sum past the largest number, and a value on `Object.prototype` no longer breaks `Map` and `Set`.
- Strict code refuses `eval` and `arguments` as names in every parameter and `catch` pattern, and `({* *d(){}})` is a syntax error.
- QuickJS: the engine is QuickJS-ng 0.19.0, commit 1be9d97, up from 0.17.0. It fixes the leaks through `Error.stackTraceLimit` and `Error.prepareStackTrace`, `Function.prototype.toString` of a revoked proxy, Date setters with a non-finite argument, template literals that called `String.prototype.concat`, `Iterator.prototype.drop`, and the `length` of a function whose rest parameter is a pattern (#170 to #176).
- QuickJS: a local time around a daylight saving change is the right instant, and offsets before standard time have their seconds (#183, #376).
- QuickJS: `{...'abc'}` copies the characters (#169), a negative BigInt compares by value with a negative fraction (#367), `'a'.link()` takes `undefined` as text (#379), and labels that jump to each other compile (#222).
- QuickJS: element reads and property writes go straight to C, and `values()`, `toList()` and `toKotlin()` fetch arrays in blocks, which is several times faster (#211). Every engine after the first loads its prelude from bytecode, so it opens in a third of the time (#210).
- QuickJS: a file name that is empty, or has a parenthesis or a line break, keeps its errors, frames and positions (#177).
- QuickJS: what a script puts on `Object.prototype`, `Promise.prototype` or an error's `name` no longer breaks a host binding or changes the type of the exception the host gets. On both engines `newPromise` and `onSettled` work whatever a script made of `Promise` (#185).
- QuickJS: on arm64 Android, handles of different objects are no longer equal, and `toKotlin` converts nested objects (#193).
- QuickJS: a rejection that the `onUnhandledRejection` hook causes waits for the next call, as on Rhino (#201).
- A `JsThrow` from an `onSettled` callback comes out as the `JsError` it carries, on both engines (#202).
- QuickJS: a string that cannot be copied for lack of memory ends the call before the host function runs, and the C glue reports every failure (#212, #223).
- Modules on Rhino: a module that fails beside one that waits no longer ends the engine with a `NullPointerException`, `import()` of a module that has finished waiting settles, `evaluateModule` called from a host function throws what the module threw, a module the host stopped fails later imports, a long chain of imports is a `RangeError`, the loader can import what is being loaded, each module counts toward the instruction budget, `import()` in generated code resolves against the file that made it, and `function f() {} var { f } = {}` is a `SyntaxError`.
- `sealBuiltins` on Rhino seals every object the built-ins lead to: `%TypedArray%`, `%GeneratorFunction%`, `Array.prototype[Symbol.unscopables]` and the functions behind accessors were still open.
- `super.x()` on Rhino reads `x` with the `this` of the method, a primitive as it is.
- A string past the length limit of QuickJS is a `RangeError` a script can catch, as it is on Rhino, and `flat`, `slice`, `sort`, `concat` and `drop` over a claimed length stop at the budget.
- On QuickJS a host function can take the name of a `var`, and a stack frame of a waiting async function has the name of the function.
- `ModuleLoader.resolve` ignores the query and the fragment of a URL.
- QuickJS: ES modules. `KiteJs.evaluateModule`, `KiteJsConfig.moduleLoader`, `import()` and `import.meta.url` work as they do on Rhino (#261).
- QuickJS: a script that ran out of `memoryLimit` while it was being compiled could crash the process. It stops with a `JsEngineError`.
- QuickJS: a budget or an interrupt hook that ends a script inside an iterator helper no longer hangs on JavaScript and Wasm.
- QuickJS: file names that differ only in a line break keep their own names in a stack, and a script that changes `Error.stackTraceLimit` or `Error.prepareStackTrace` no longer takes the position out of a `JsSyntaxError`.
- Rhino: a chain of more than 1000 modules, each importing the next, is a `RangeError` on every platform, where it could end the process.
- A typed host function converts by the exact Kotlin type. A nullable parameter is null for `null`, `undefined` and a missing argument, `Short`, `Byte`, `Char`, `Set`, the primitive arrays and the elements of `List<Int>` or `Map<String, Long>` are converted, and a type with no conversion is refused when the function is bound (#181).
- Breaking: an `Int` parameter and `convertTo<Int>()` take an exact integer in the range, as `Long` does, and throw a `RangeError` for `4294967297`, `2.9` or `NaN`. `asInt()` still wraps (#217).
- Breaking: a script can catch a wrong argument of a typed host function, and what a callback of its own throws inside a host function. Every `JsError` that leaves a host function is a script exception now (#182).
- `bind` lets a script write a typed `var`, where only a property declared as `Any?` was writable (#180).
- A number as the key of a `Map` becomes the property name that JavaScript gives it, so `1.0` is `1`. Two keys that become the same name are refused, and so is a symbol, which was the text `Symbol(x)` (#205).
- `KiteJsConfig.convert` teaches one engine a Kotlin type, and `Converters.register` answers an `AutoCloseable` that takes the rule back (#206).
- On QuickJS, a host function can run a module that imports the running one, and so can a module loader. Both ended the process.
- Breaking: on Rhino only source that does not parse is a `JsSyntaxError`. A write to a sealed built-in is silent in sloppy code and a `TypeError` in strict code, too deep a nesting in `eval` is a `RangeError`, and an early error in a regular expression literal is a `JsSyntaxError` with its place on both engines (#178).
- `safeBuiltins` on Rhino takes something away: code from strings, and the globals `global` and `uneval` (#179).
- `js.version` names the KiteJS release, such as `KiteJS 0.9.0 (QuickJS-ng 0.19.0)` (#184).
- On Rhino a `throw` runs no `toString` or `message` of the thrown value, which could replace the value that `catch` sees and made each throw slow (#194).
- Breaking: `JsError.name` is `Error` on Rhino when a script throws a value that is no error, as on QuickJS (#195).
- On Rhino `method` hands a primitive `this` to the host as it is, and no longer in a wrapper object (#196).
- Breaking: a binding on a frozen object, or over a constant, throws a `TypeError` on Rhino. It changed the object and lost the value (#197).
- Breaking: a host constructor needs `new` on Rhino. On QuickJS it prints as native code (#198).
- `Date.now()` drops the fraction of the host's `clock` and gives `NaN` for a time that no `Date` can hold. A clock that throws ends the script at once on QuickJS (#200).
- On QuickJS, a module that only imports one with a top-level `await` can be imported again. The second import ran nothing.
- On QuickJS, a source nested too deep is always a `RangeError`. At some stack limits the parser answered a `SyntaxError`.
- On Rhino, an error of the engine that a host function throws on is the same object in the script's `catch`, with what the host did to it. A `ConsolePrinter` can throw into the script.
- The instruction budget and the interrupt hook stop a built-in that reads an endless iterator or an endless `exec` on Rhino, and `String.raw` and `Array.from` with a huge length on QuickJS.
- On QuickJS, a module that was stopped after a top-level `await` fails when it is imported again, and `evaluateModule` no longer gets slower with every call. A syntax error in source that a host function compiles has its place whatever the script did to `Error.stackTraceLimit`.
- On QuickJS, `Iterator.prototype.drop` and a stopped `Array.fromAsync` no longer leak.
- On Rhino, `delete super.x()` runs the call and answers `true`.
- `AsyncKiteJs.close()` stops the script that runs, also one in a reaction to a promise that the host settled. Cancelling the scope of `suspendFunction` or `deferredToPromise` stops the reactions its promise started (#186).
- Breaking: a failing `suspendFunction` or `deferredToPromise` rejects with an `Error`, or with the value of a `JsThrow` or `JsError`. It was a string (#187).
- Breaking: a closed `AsyncKiteJs` throws `JsEngineError`, as `KiteJs` does. It was an `IllegalStateException`, which ended a Swift app (#188).
- `kitejs-coroutines` depends on the stable kotlinx.coroutines 1.11.0, and a release with a pre-release dependency fails (#203).
- `AsyncKiteJs.closeAndJoin()` waits until the engine is released. `close()` works from a host function on JavaScript and Wasm, and throws when the dispatcher of the engine was closed first (#204).
- The jars carry the full licence texts of the code that is not under the MPL, in `META-INF/NOTICE` and, for `kitejs-rhino`, `META-INF/LICENSE-APACHE-2.0`. The POM of `kitejs-api` names the MIT licence too (#215).
- Breaking: `toKotlin()` gives a `Date` as an `Instant`, a `Map` as a `Map`, a `Set` as a `List` and the object of a primitive as that primitive, and leaves an error, a regular expression, a promise and the like as the `JsObject`. All of them were an empty map. An `Instant` from Kotlin becomes a `Date`, and `convertTo` and typed host functions take `Instant`, and a `Map` or a `Set` for the Kotlin collections (#199).
- A `JsSymbol` works as a key of a `JsObject` and in `property`, `getter`, `accessor`, `function` and `method`. `KiteJs.symbols` has the well-known ones. `JsObject.iterator()` and `JsValue.asSequence()` go through an iterable. Breaking: `JsObject.delete` answers whether the property is gone (#207).
- `JsStackFrame.columnNumber`, which QuickJS fills in. Breaking: `JsStackFrame` is no data class, and only an engine makes one, a `JsError` or a `JsSyntaxError` (#208).
- Java can use the API without default arguments or `Unit`: `KiteJs.open(engine)`, `evaluate(source)`, `compile(source)`, and the binding functions as `HostBinding`. Breaking for the JVM binary: that class was `HostBindingKt` (#209).
- `console` has `group`, `groupCollapsed`, `groupEnd`, `dir`, `table` and `clear`. It prints a `Map`, a `Set`, a regular expression, a BigInt, an object that contains itself and a getter that throws, where it printed `{}` or `[object Object]`, or threw (#216).
- The desktop jar of `kitejs-quickjs` has a JNI library for Alpine Linux and other musl systems on x64 and arm64, and for Windows on arm64 (#213).
- Each Apple framework of `tools/apple_frameworks.py` carries an engine, the API and the coroutine support: `KiteJSQuickJS`, `KiteJSRhino`, and `KiteJS` with both engines. Swift sees the names of the documentation, and an app links one framework (#214).
- The interrupt hook and a budget of time stop a regular expression whose matches are each short, and a typed array made from an object with a large length. After a stop, the modules that waited for the same module do not run, and the error names the module that ran.
- `Reflect.set`, `Reflect.deleteProperty` and `Reflect.setPrototypeOf` answer false for a sealed built-in of Rhino, and `sealBuiltins` on QuickJS reaches the properties under a symbol. An error keeps its message on Rhino when a script froze `Error.prototype`.
- An `AsyncKiteJs` on `Dispatchers.Unconfined` can be closed. On JavaScript and Wasm, `close()` releases the engine in a later turn, so open the next Rhino engine after `closeAndJoin()`.
- `memoryLimit` on QuickJS stops a compile that runs out of memory in a block. It could read outside its memory and end the process.
- Columns of QuickJS count UTF-16 units, as a source map does, and are right in the first line of a source, where they were one too low.
- A `toJSON` that answers its own object prints in `console.log`, an error or a proxy that throws when it is read prints too, and an iterator helper stays a `JsObject` in `toKotlin()` on Rhino.
- QuickJS on JavaScript and Wasm has `Atomics`, as on every other target.
- QuickJS on JavaScript and Wasm works on when its memory grows past 2 GB. Every engine of the process failed from then on.
- Swift can import the Apple frameworks: `JsValue.true` and `JsValue.false` gave a header that does not compile, and are `trueValue` and `falseValue` in Swift.
- `console.log` goes 50 levels into an object, not 100, which ran out of the 1 MB stack of a Windows thread.
- QuickJS: a compile that runs out of memory anywhere in the compiler answers with the memory stop. It could write past its bytecode or read a missing label and crash the process.
- QuickJS: a regular expression counts against `instructionBudget` and `interruptWhen` as other code does. One match made the engine look at them 39 times less often from then on.
- QuickJS: when a script is stopped, every module that waits, one with an `await` of its own included, ends as stopped. Such a module could still run or stay pending for ever.
- QuickJS: a stack frame gives column 1, not 2, to the first token of a source.
- QuickJS: `console.log` prints `[Array]` or `[Object]` for what no longer fits on the stack, where it threw a RangeError.
- An accessor that the host defines under a symbol without a description has the name `get `, and `convertTo<Map<...>>()` refuses an error, a promise, a regular expression and other built-in objects.
- The tests also run on the runtime of Android itself (x86_64, x86 and arm64-v8a), on Linux arm64 and on an Intel Mac (#220), and the test262 cases that compare the engines run on QuickJS alone too, on the JVM and on Wasm (#221). The module tests of test262 run on Rhino only.
- Rhino: compiled asm.js gives the answers of ordinary JavaScript for a variable that holds an unsigned number, for `!` and `*` on uncoerced arithmetic, for a `?:` with a signed and an unsigned side, and for a `case` label past 32 bits (#380, #381, #382, #383).
- Rhino: a compiled asm.js `switch` finds its case in the same time wherever the case stands (#384).
- Rhino: a call of a function with a default, destructured or rest parameter costs as much as the same code written in the body, where it took 3 to 8 times as long (#385).
- QuickJS: a compile that runs out of memory in strict code, in a class with private methods, in a module or in a regular expression no longer crashes the process or answers a SyntaxError.
- QuickJS: a regular expression with the `v` flag accepts `-`, `/` and doubled punctuation outside a class, as in `/a-b/v`.
- Rhino: a short script in a new process runs about twice as fast on the JVM. The method that runs the instructions was too large for the first compiler of HotSpot, so the JVM interpreted it. Loops and calls that run for longer take about 30 % less time (#386).
- Rhino: `f.arguments` answers the arguments of a running function that does not name `arguments` itself, where it could throw a TypeError.
- Rhino: a variable of the script called `$0`, `$1` and so on is no longer mixed up with one of the compiler's, in a function or a statement with destructuring.
- Rhino: a compiled asm.js module gives the answers of ordinary JavaScript for a `switch` on a comparison, for a comparison or `!` that a foreign function gets, for sums of quotients and heap words that are not coerced, and for a constant index past the end of the heap. Such a module runs as ordinary JavaScript.
- `Date.prototype.toLocaleString`, `toLocaleDateString` and `toLocaleTimeString` print what `Intl.DateTimeFormat("en-US", options)` prints, with every option, on both engines. Without options that is `9/9/2001, 1:46:40 AM`, where Rhino had `9/9/01, 1:46 AM` and QuickJS `09/09/2001, 01:46:40 AM` (#353).
- QuickJS: a `-` next to a class escape is a character and starts no range, so `/[\w--a]/` does not match `/`.
- The differential tests of Rhino compare with upstream 1.9.3 (#387).
- `kitejs-api`, `kitejs-quickjs` and `kitejs-rhino` depend on kotlinx-datetime 0.9.0, up from 0.8.0. On JS and
  Wasm, add `@js-joda/timezone` 3.2.1 instead of 2.23.0.
- Build. KiteJS now builds with Kotlin 2.5.0 (up from 2.4.21) and the Kotlin Toolchain 0.15.0.
  What changes for consumers:
  - The klibs for iOS, macOS, Linux, Windows, JS and Wasm now have ABI version 2.5.0, so a project
    that uses them needs Kotlin 2.5.0 or newer. The JVM and Android artifacts still work with
    Kotlin 2.4.
- Rhino: a new regular expression engine. It has the whole syntax of ES2025: `u` with `i`, the flags `d` and `v`, inline modifiers, one name in two alternatives, and `RegExp.escape` (#326, #339). It fixes empty lookarounds (#322), quantified groups that start with a lookaround (#323), classes with `\S`, `\W` or `\D` (#324), lookbehind with alternatives (#325), case folding in classes (#328), surrogate pairs under `u` (#329, #330, #331), broken patterns that compiled (#333), the escapes of Annex B (#334), and numbers of 65,535 and more (#335). A match no longer copies every group at each backtracking point (#375).
- Rhino: `lastIndex` is read and written as the specification says in `exec`, `replace`, `match` and `search` (#327, #336, #337). `RegExp.source` compiles to the same pattern (#332), and `RegExp(re)` and `compile` follow the specification (#338).
- Rhino: `RegExp.multiline` exists only before ES6, `RegExp.input` is the last text, and the legacy statics are accessors that are not enumerable (#342).
- Rhino: every Unicode table is generated from the files of Unicode 17.0.0, so `\p{...}` has every property, script and script extension, and identifiers take the new letters (#340, #371). CI runs all generators and fails on a difference (#372).
- Rhino: a strict write to a read-only property that a built-in object defines itself is a `TypeError`.
- The test262 parity suite runs the cases for `\p{...}` and the `s` flag, and keeps the list of failing cases in `kitejs-rhino/test262/parity/failing.tsv` (#341).
- Rhino: `super.method(...args)` calls the method with the caller's `this` (#343). A call or a `new` with a spread argument takes a frame of the interpreter, so recursion through it goes as deep as any other (#344), and `eval(...args)` is a direct eval.
- Rhino: a rest parameter gets the arguments of `apply` and of a bound function in every kind of function.

## 0.8.0 - 2026-11-10

The artifacts on Maven Central were built from commit `9397f57`, three commits after the tag `v0.8.0`. The
commits between them change the Kotlin Toolchain and kotlinx-io 0.9.1 to 0.9.3.

- Build. KiteJS now builds with the Kotlin Toolchain (`./kotlin`) instead of Gradle, with Kotlin
  2.4.21 (up from 2.4.20) and Android compileSdk 37.2 (up from 36). The group and the klib names
  do not change. What changes for consumers:
  - Android: the QuickJS JNI libraries moved out of the `kitejs-quickjs` AAR into a new artifact,
    `io.github.yuroyami:kitejs-quickjs-android-natives`, which `kitejs-quickjs` depends on for
    Android. The Android Gradle plugin packages them into the app as before, aligned for 16 KB
    pages. The R8 keep rules for the JNI classes moved into that jar as well.
  - JavaScript and Wasm: the libraries no longer declare the npm package `@js-joda/timezone`. Add
    it to your build, or a named time zone throws in `Date`
    ([Dates and time zones](docs/dates-and-time-zones.md)).
  - The Wasm artifacts are `<artifact>-wasmjs` instead of `<artifact>-wasm-js`. Gradle finds them
    through the module metadata, so only a direct dependency on the old ID breaks.
  - The root POM of each library depends on its `-jvm` artifact, so a plain Maven project can use
    the root artifact.
  - The AAR keeps its classes in `libs/<artifact>-jvm.jar` instead of `classes.jar`. It has no
    `aar-metadata.properties`, and its manifest sets `targetSdkVersion` to the compileSdk.
  - The javadoc jars are empty, and the root artifact has none. The API reference is on the
    documentation site.
  - The sources jars of kitejs-quickjs for JavaScript and Wasm no longer contain the generated
    `QuickJsWasm.kt`, the engine's WebAssembly module in base64.
  - The Kotlin/Native platforms have no `-metadata.jar` of their own. The klibs of shared code are in
    the root metadata jar.
  - The POM has no `inceptionYear`.
  - `./kotlin build` links no Apple frameworks (`tools/apple_frameworks.py` does) and no JavaScript
    distribution of each library. Neither was published.
- Rhino: deeply nested source ends with the engine's error "Too deep recursion while parsing" on
  every target, as upstream reports it, instead of the host's stack overflow. The parser counts its
  own depth, because native code cannot catch a stack overflow (#139). On Windows it also asks the
  stack probe, so the error comes before the 1 MB main thread runs out.
- Rhino: the parser and the compiler passes after it take less native stack for each level of
  nesting. 200 nested blocks overflowed the 1 MB main thread of a Windows program in a debug build
  (#139). In a linuxX64 debug build a level of blocks went from 6.9 KB to 592 bytes in the node
  transformer and from 3.3 KB to 416 bytes in the code generator, and a level of parentheses from
  10.6 KB to 6.5 KB in the parser, so the depth test now passes there with 768 KB of stack.
- Rhino: `toLowerCase`, `toUpperCase` and their locale variants use the engine's own case tables
  from the Unicode Character Database 16.0, SpecialCasing included, with the final sigma rule, so
  every target gives one answer. They came from the platform, which disagreed on the final sigma
  and, on the JVM, had no Garay letters (#136).
- Rhino: `String.prototype.normalize` gives the four Unicode normalization forms from the engine's
  own Unicode 16.0 tables, and passes the whole NormalizationTest.txt conformance file. It used to
  return its input unchanged. `localeCompare` puts both strings in NFC first, so canonically
  equivalent strings compare equal (#135).
- Rhino: a `let`, `const` or class binding in a function or a block has its temporal dead zone,
  so reading, assigning or `typeof` before its declaration throws a `ReferenceError`, as in a
  browser, where it used to read `undefined`. Each entry to a block, a loop pass or a switch
  starts it again. A script's top-level bindings, which live on the global object, still have
  none (#137).
- QuickJS: a `FinalizationRegistry` holds its unregister token weakly, as ECMA-262 asks. It held the
  token strongly, so the common `registry.register(o, value, o)` kept every `o` alive and its
  callback never ran.
- QuickJS: the handles of wrappers that the collector took are freed in time that grows with their
  number. They waited in a list copied on each one added, so 200,000 found in one collection held
  the engine's next call for 30 seconds, and a chapter that made DOM nodes on a timer slowed down
  as it ran (yuroyami/KitePDF#885).
- Both engines: `Array.prototype.join`, `reverse`, `fill` and `copyWithin` on an object that
  claims a length of `2**53 - 1` now reach the instruction budget and the interrupt hook while
  they loop. QuickJS asks the hook from these loops, and Rhino counts each step, so one such call
  no longer holds its thread past every deadline.
