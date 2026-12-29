# Getting started

## Add the dependency

KiteJS is on Maven Central, one artifact per engine. Add the one you want, or both:

```kotlin
// build.gradle.kts
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("io.github.yuroyami:kitejs-rhino:0.9.1")    // KiteJs(Rhino)
            implementation("io.github.yuroyami:kitejs-quickjs:0.9.1")  // KiteJs(QuickJs)
        }
    }
}
```

[Choosing an engine](engines.md) says which one fits what. The examples in these pages use Rhino,
and run unchanged on QuickJS unless they use one of Rhino's own settings.

With the Kotlin Toolchain, the same dependencies go in `module.yaml`:

```yaml
dependencies:
  - io.github.yuroyami:kitejs-rhino:0.9.1
  - io.github.yuroyami:kitejs-quickjs:0.9.1
```

A multiplatform project needs Kotlin 2.5.0 or newer with Gradle, or the Kotlin Toolchain 0.15.0 or
newer. Older versions cannot read the Kotlin Archive format (KAR) of these libraries. A plain JVM or
Android project with an older Kotlin can depend on the artifacts that end in `-jvm` or `-android`,
such as `kitejs-rhino-jvm`.

To build from source instead:

1. Clone the repository.
2. In `library.module-template.yaml`, set a version of your own and set `signArtifacts` to `false`.
3. Run `./kotlin publish mavenLocal -m <module> --transitive` for each module you use.
4. Add `mavenLocal()` to the repositories of your build.

If you also want the suspending API, add the second artifact:

```kotlin
implementation("io.github.yuroyami:kitejs-coroutines:0.9.1")
```

## Run a script

```kotlin
import io.github.yuroyami.kitejs.api.KiteJs
import io.github.yuroyami.kitejs.rhino.Rhino

KiteJs(Rhino).use { js ->
    val answer = js.evaluate("1 + 1")
    println(answer.asInt())   // 2
}
```

`KiteJs` holds an engine and a global scope. Build it, use it, close it. `use { }` closes it for
you, including when the block throws.

On JavaScript and Wasm, QuickJS compiles a WebAssembly module before its first engine opens, so
call `QuickJs.load()` once and await it first. Everywhere else, and for Rhino, there is nothing to
load.

## One thread per engine

An engine belongs to the thread that opened it, the same way JavaScript itself is single
threaded: only that thread can use it or close it. Rhino also allows one open engine per thread,
and opening a second while the first is still open throws a `JsEngineError` that says so, so
close the first one or keep both inside their own `use { }` blocks that do not overlap. QuickJS
has no such limit, and one thread can hold several of its engines at once.

If you need the engine from suspending code, use `kitejs-coroutines`. It gives each engine a
thread of its own and moves every call onto that thread, so callers never overlap. See
[Promises and coroutines](promises-and-coroutines.md).

## From Swift

On iOS, macOS, tvOS and watchOS, `tools/apple_frameworks.py` links the Apple frameworks. Each has the whole API and
the coroutine support, so an app links exactly one: `KiteJSQuickJS`, `KiteJSRhino`, or `KiteJS` with
both engines. Two Kotlin frameworks in one app cannot share an object.

```bash
./kotlin build -m kitejs-quickjs -m kitejs-coroutines -p iosArm64 -p iosSimulatorArm64
python3 tools/apple_frameworks.py --framework KiteJSQuickJS --platforms iosArm64,iosSimulatorArm64 --xcframework
```

Swift sees the same API, with five rules:

- Objective-C gives names that begin with `new` a meaning of its own, so `newObject()` is
  `doNewObject()` in Swift, and so are the others. The typed forms of `function` and `convertTo`
  exist in Kotlin alone.
- `JsValue.true` and `JsValue.false` are `trueValue` and `falseValue`.
- `KiteJs.companion.open` builds an engine, and an engine object such as `QuickJs` is `QuickJs.shared`.
- A call into an engine that can fail is a `throws` function. A script error, a syntax error and a
  stop by a limit all reach the `catch` as an error, and the app goes on.
- `JsValue` is a class. `type` and `typeOf` say what it holds, and `asString()`, `asDouble()`,
  `asBoolean()`, `asObject()` and `toKotlin()` read it.

```swift
import KiteJSQuickJS

do {
    let js = try KiteJs.companion.open(engine: QuickJs.shared)
    defer { js.close() }

    let flags = PropertyFlags(writable: true, enumerable: false, configurable: true)
    _ = try js.global.function(name: "greet", arity: 1, flags: flags) { args in "Hello, \(args[0])" }

    let answer = try js.evaluate(source: "greet('Swift')")
    print(answer.typeOf, try answer.asString())   // string Hello, Swift
} catch {
    print(error)
}
```

Objective-C has no default arguments, so Swift passes every argument, such as `flags` above. Go
through an iterable with `nextOrNull()` of `iterator()`, which is a `throws` function.
`close()`, of an engine and of an iterator, and the property getters, such as `keys` and `length`, cannot be marked `throws`. Call
`close()` on the engine's thread, and read the getters only while the engine is open.

## From Java

`KiteJs.open` builds the engine, and the binding functions are static methods of `HostBinding`:

```java
try (KiteJs js = KiteJs.open(Rhino.INSTANCE, config -> config.setSealBuiltins(true))) {
    HostBinding.function(js.getGlobal(), "twice", args -> args.get(0).asDouble() * 2);
    js.evaluate("twice(21)").asDouble();   // 42.0
}
```

## Configure it

Everything is optional and has a working default:

```kotlin
KiteJs(Rhino) {
    languageVersion = LanguageVersion.ES6
    timeZone = TimeZone.of("Europe/Berlin")
    clock = { fixedMillis }
    console = ConsolePrinters.stdout
    instructionBudget = 5_000_000
    sealBuiltins = true
}.use { js -> /* ... */ }
```

These work on both engines:

| Setting | What it does |
|---|---|
| `timeZone` | The zone `Date` reads local time in |
| `clock` | Where `Date.now()` reads the time from, in epoch milliseconds |
| `console` | Where `console.log` goes. Leave it unset and there is no `console` |
| `instructionBudget` | How many instructions one call may run before the engine gives up |
| `interruptWhen` | Asked now and then while a script runs. Answer `true` to stop it |
| `sealBuiltins` | Makes the built-ins read only, so a script cannot replace `Array.prototype.push` |
| `moduleLoader` | Where `import` gets a module's source, see [Modules](evaluating.md#modules) |
| `onUnhandledRejection` | Told about each rejected promise that has no handler |

These are Rhino's own:

| Setting | What it does |
|---|---|
| `languageVersion` | Which JavaScript the engine speaks. `LATEST` by default |
| `safeBuiltins` | Makes `eval` and `Function` refuse a string, and leaves out Rhino's own globals |
| `littleEndian` | The byte order of typed array views. True by default, as in every browser |
| `asmJs` | Whether `"use asm"` modules are compiled. True by default |

And these are QuickJS's own:

| Setting | What it does |
|---|---|
| `memoryLimit` | Bytes the engine may allocate before a call ends with `JsEngineError`. 0, no limit, by default |
| `maxStackSize` | Bytes of native stack a script may use before recursion throws `RangeError`. 512 KiB by default |
