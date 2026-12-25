# Promises and coroutines

## Promises on their own

`Promise` works without any extra dependency. Reactions run on the engine's microtask queue,
which drains when a top level call returns.

```kotlin
KiteJs(Rhino).use { js ->
    js.evaluate("var log = []; Promise.resolve(1).then(function (v) { log.push(v) })")
    js.evaluate("log.join()").asString()   // "1"
}
```

The reaction has already run by the time `evaluate` returns. That is why the second line sees it.

The queue also drains when the script throws. The call then throws the script's error, after the
reactions have run, as a browser runs them after a script that threw. An error that a reaction
throws then is dropped, so you see the first one. When the budget or the interrupt hook stops a
script, its reactions are dropped instead.

If a host callback settles a promise after the call has finished, drain the queue yourself:

```kotlin
js.evaluate("resolveIt('done')")
js.runMicrotasks()
```

To hear from a promise in Kotlin, `onSettled` attaches to it the way `await` does in a script,
and `isThenable` says whether a value is one `await` would wait for:

```kotlin
val promise = js.evaluate("fetchUser(7)")
if (promise.isThenable) {
    js.onSettled(promise) { value, error -> if (error == null) show(value) else report(error) }
}
```

A script can use `async` and `await` too:

```kotlin
val name = js.evaluate("(async () => { const user = await fetchUser(7); return user.name })()")
```

`name` is a promise like any other.

## Rejections nobody handles

A browser prints "Uncaught (in promise)" for a rejected promise that has no handler. To hear about
one in Kotlin, set `onUnhandledRejection`:

```kotlin
KiteJs(QuickJs) {
    onUnhandledRejection = { reason -> failures += reason.toString() }
}.use { js ->
    js.evaluate("Promise.reject(new Error('x'))")   // failures holds "Error: x"
}
```

- The hook runs when an outermost call has drained its reactions, so a handler that the same call
  adds later, in a reaction, still counts.
- It runs on the engine's thread, after the script. It can read the reason, and an exception that
  it throws is ignored.
- When the budget or the interrupt hook stops a script, its rejections are dropped with its
  reactions and are not reported.

## The suspending API

`kitejs-coroutines` is a separate artifact. Add it when you want the engine from suspending code.

```kotlin
implementation("io.github.yuroyami:kitejs-coroutines:0.8.0")
```

```kotlin
val js = asyncKiteJs(Rhino)
try {
    println(js.evaluate("2 + 2").asDouble())
} finally {
    js.close()
}
```

The engine is single threaded, as JavaScript is, and the thread that opens it holds it.
`asyncKiteJs` gives the engine a thread of its own and moves every call onto that thread, so two
callers never overlap. `close()` stops a script that still runs and releases the engine on that
thread, and the thread then ends. Every later call throws a `JsEngineError`, as it does on `KiteJs`.

To run the engine on a dispatcher of your own, pass one that runs everything on one thread, such
as one from `newSingleThreadContext`. You close that dispatcher yourself, once the engine is
released:

```kotlin
js.closeAndJoin()
thread.close()
```

A pool view such as
`Dispatchers.Default.limitedParallelism(1)` does not work, because it moves calls between threads.

Reach the engine directly with `onEngine`:

```kotlin
js.onEngine { engine ->
    engine.global.function("double") { args -> args.first().asDouble() * 2 }
}
```

What comes back from the engine is the engine's own. A number, a string, a boolean, a BigInt,
null or undefined is a copy you can read anywhere. An object, an array or a function still
belongs to the engine, so read it inside `onEngine`; from another thread it throws
`JsEngineError` instead of running script there.

## Awaiting a promise

```kotlin
val user = js.evaluateAwaiting("fetchUser(7)")
println(js.onEngine { user.asObject()["name"].asString() })
```

`evaluateAwaiting` runs the script and, if the answer is a promise, waits for it to settle.
`await` does the same for a value you already have, the way `await` does in a script: any object
with a callable `then` is waited for, a thenable that answers with another promise or thenable is
followed to the value at the end, and a value that is not thenable comes straight back.

A rejection arrives as the `JsError` it carried:

```kotlin
try {
    js.evaluateAwaiting("Promise.reject(new TypeError('nope'))")
} catch (e: JsError) {
    println(e.name)          // TypeError
    println(e.errorMessage)  // nope
}
```

Any value can be a rejection reason. When reading its `name` or `message` fails, the error is
still raised, named `Error`, with the original value in `JsError.value`.

Closing the engine ends every `await` still waiting with a `JsEngineError`, because nothing can settle the promise any more. A waiting coroutine that is cancelled simply stops waiting.

## Giving a script a promise

```kotlin
val deferred = async { loadFromDisk() }
val promise = js.deferredToPromise(deferred, this)

js.onEngine { it.global["data"] = promise }
js.evaluate("data.then(function (rows) { render(rows) })")
```

## Host functions that suspend

The script sees an ordinary function that answers a promise. Your suspending body settles it.

```kotlin
js.suspendFunction(js.onEngine { it.global }, "fetch", 1, scope) { args ->
    httpClient.get(args.first().asString()).bodyAsText()
}

val length = js.evaluateAwaiting("fetch('/a').then(function (body) { return body.length })")
```

If the body throws, the promise rejects. `JsThrow` rejects with its value, and a `JsError` with the
value the script threw. Every other failure rejects with an `Error` that has the failure's message,
so `load().catch(e => show(e.message))` works as it does with any promise. The body runs on `scope`, off the
engine's thread, so read an object or a function argument inside `onEngine`; scalars can be read
as they are.

Every promise these hand out settles once, whatever happens to the work behind it:

| What happens | The script sees |
|---|---|
| The body returns, or the `Deferred` completes | The promise fulfils with the value |
| The body throws, or the `Deferred` fails | It rejects with the value of a `JsThrow` or a `JsError`, or an `Error` with the failure's message |
| `scope` is cancelled, before the work starts or while it runs, or the `Deferred` is cancelled | It rejects with an `Error` whose name is `AbortError` |
| The engine is closed first | Nothing: the engine is gone, and the work carries on in its scope |

Settling a promise runs the script's reactions to it. If one of them fails in a way the script
cannot catch, the failure goes to the `CoroutineExceptionHandler` in `scope`. If there is none:

- A stop by a limit, such as the instruction budget, is dropped. A script can cause it at will.
- Any other failure, such as an exception from your own host function, goes to the platform's
  handler for uncaught exceptions. That handler ends the app on Android and on Kotlin/Native.

No call of yours waits for these reactions. Cancelling `scope` stops one that is still running, and
so does closing the engine. For a script you do not trust, set an `instructionBudget` too: a
reaction to the rejection of a `scope` that was cancelled already has no scope left to stop it.

## Long scripts on the web

`evaluatePausing` lets a long script pause so the page stays responsive, as `KiteJs.evaluatePausing`
does ([Evaluating scripts](evaluating.md)):

```kotlin
val answer = js.evaluatePausing(longScript, "long.js", slice = 16.milliseconds)
```

- While the script is paused, every other call to this engine waits until the script ends.
- Cancelling the caller stops the script at its next pause.
- Closing the engine stops the script too. The script's caller then gets an
  `JsEngineError`, and the engine is released once the script has ended.
- Where the script cannot pause, it runs like `evaluate`.

## Cancellation

Cancelling the coroutine that called into the engine stops the running script.

```kotlin
val job = launch { js.evaluate(untrustedScript) }
delay(1000)
job.cancel()     // the script stops, and the engine is usable again
```

This works because the engine asks a hook between instructions. You can use the same hook
yourself for a deadline or a stop button:

```kotlin
val deadline = now() + 2000
KiteJs(Rhino) { interruptWhen = { now() > deadline } }.use { js -> /* ... */ }
```

Setting `interruptWhen` turns the check on even when you set no instruction budget. Whatever you
set is still asked when `asyncKiteJs` adds its own cancellation check on top.

**One limit.** Cancelling from another coroutine cannot work on Kotlin/JS. The engine and the
canceller share the one thread there, so while a script loops nothing else can run and no signal
arrives. The hook itself works everywhere, because it is asked from inside the running script.
Use `instructionBudget` or a clock-reading `interruptWhen` if you need to stop a script on JS.
