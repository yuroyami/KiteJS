# Binding host objects

A script can only reach what you give it. Everything on this page attaches to `js.global`, which
is the global object a script sees.

None of this uses reflection, so it behaves the same on every target.

## Functions

```kotlin
js.global.function("log") { args ->
    println(args.joinToString(" ") { it.asString() })
}

js.evaluate("log('hello', 42)")   // hello 42
```

The lambda takes a `List<JsValue>` and answers anything the conversion table understands. Missing
arguments are not an error: the list is simply shorter.

### Typed functions

If you name the types, the arguments and the answer are converted for you.

```kotlin
js.global.function<Double, Double, Double>("hypot") { a, b -> sqrt(a * a + b * b) }
js.global.function<String, Int>("length") { s -> s.length }

js.evaluate("hypot(3, 4)").asDouble()   // 5.0
```

One, two and three arguments are supported. Past that, take the list.

| Parameter type | What it takes |
|---|---|
| `Double`, `Float`, `String`, `Boolean` | Any value, converted as JavaScript does |
| `Int`, `Long`, `Short`, `Byte` | A number that is an exact integer in the range. `4294967297`, `2.9` and `NaN` for an `Int` are a `RangeError` |
| `Char` | A string of one character |
| `List`, `Set`, the primitive arrays | An array or a `Set`, with the elements converted too, so `List<Int>` holds `Int`s |
| `Map` | A `Map` or another object, with the keys and values converted too |
| `Instant` | A `Date` that holds a time |
| `ByteArray` | An `ArrayBuffer`, a typed array, a `DataView`, or an array of bytes |
| `JsObject`, `JsArray`, `JsFunction`, `JsSymbol`, `KBigInt` | That kind of value and no other |
| `JsValue`, `Any` | Any value, as it is or as `toKotlin()` gives it |

- `method` hands you the `this` of the call as the script gave it, so a primitive stays one.
- `constructor` needs `new`. A call without it is a `TypeError`.
- A binding that the object cannot take, on a frozen object or over a constant, is a `JsError`
  with a `TypeError`, and the object stays as it was.
- A nullable parameter is null for `null`, for `undefined` and for a missing argument.
- An argument that cannot be converted is a `TypeError` or a `RangeError` in the script, which can catch it.
- Any other type, such as a class of your own, is refused with a `JsEngineError` when you bind the function.

`value.convertTo<T>()` does the same for a `JsValue` you have.

### Functions that need `this`

```kotlin
js.global.method("describe") { self, _ ->
    "n=" + self.asObject()["n"].asString()
}

js.evaluate("var o = { n: 4, d: describe }; o.d()")   // "n=4"
```

### Throwing an error the script can catch

A host function that throws `JsThrow` throws its value in the script, where a `try` can catch
it. `newError` makes the error object with a constructor of the global object:

```kotlin
js.global.function<Double, Double>("checkedSqrt") { x ->
    if (x < 0) throw JsThrow(js.newError("RangeError", "negative input").value)
    sqrt(x)
}

js.evaluate("try { checkedSqrt(-1) } catch (e) { e instanceof RangeError }")   // true
```

- `newError` takes any constructor that the global object has, such as `TypeError`, or a
  `DOMException` that a script defined.
- `JsThrow` can throw any value, not only an error.
- A `JsThrow` that no `try` catches comes out of the call as a `JsError`, like any script error.
- A `JsError` that leaves a host function goes on in the script as the value that was thrown. So a
  callback of the script that throws inside your function behaves as if the function were written in
  JavaScript.
- Any other exception from a host function is not a script exception. No `catch` in the script
  sees it, and it ends the call from the host.

## Values and properties

```kotlin
js.global.obj("app") {
    property("name", "Reader")           // readable and writable
    constant("version", "1.4.0")         // a script cannot change it
    getter("uptime") { clock.seconds }   // computed on every read
    accessor(
        "theme",
        read = { settings.theme },
        write = { v -> settings.theme = v.asString() },
    )
}
```

`obj` builds a nested object and returns it, so you can keep a handle:

```kotlin
val app = js.global.obj("app") { property("name", "Reader") }
app["name"] = "Reader Pro"
```

### Symbols as keys

`js.symbols` has the well-known symbols, and any `JsSymbol` works as a key where a name does. This
makes a host object work in a `for...of` loop:

```kotlin
val rows = js.global.obj("rows")
rows.method(js.symbols.iterator) { _, _ -> js.newArray("a", "b").call(js.symbols.iterator) }

js.evaluate("[...rows].join()").asString()   // a,b
```

### Property flags

Every binding takes a `PropertyFlags`. The defaults match what `obj.x = 1` gives you in a script.

```kotlin
property("id", 7, PropertyFlags(writable = false, enumerable = false))
```

| Flag | Default | What false means |
|---|---|---|
| `writable` | true | A script cannot assign to it |
| `enumerable` | true | It does not show up in `Object.keys` or `for...in` |
| `configurable` | true | It cannot be deleted or redefined |

Functions default to `enumerable = false`, the same as the engine's own built-ins.

## Constructors

```kotlin
js.global.constructor("Point", 2) { obj, args ->
    obj["x"] = args[0].asDouble()
    obj["y"] = args[1].asDouble()
}

js.evaluate("new Point(3, 4).x").asDouble()   // 3.0
```

## Binding a Kotlin object

`bind` exposes the members you name, and nothing else.

```kotlin
class Session(var user: String) {
    val startedAt: Long = now()
    fun renew(): Boolean = true
}

js.global.bind("session", session) {
    property("user", Session::user)          // a var, so a script can write it too
    property("startedAt", Session::startedAt) // a val, so it is read only
    method("renew") { renew() }
}
```

A write converts the value to the type of the property, by the table above.

The property references are resolved at compile time. There is no reflection library involved,
and nothing you did not name is reachable.

## Calling back into the script

```kotlin
val handler = js.evaluate("(function (event) { return event.type + ':ok' })").asFunction()

println(handler(mapOf("type" to "click")).asString())   // "click:ok"
```

| Call | What it does |
|---|---|
| `f(args)` | Calls it with `this` set to `undefined` in strict functions, or the global object in sloppy functions |
| `f.callOn(thisArg, args)` | Calls it with the `this` you name; sloppy functions replace null or undefined with the global object |
| `f.construct(args)` | Calls it with `new` |
| `f.bind(thisArg, args)` | A new function with `this` and the leading arguments fixed |
| `obj.call("name", args)` | Calls a method on an object, as `obj.name(...)` does |

## What a script cannot reach

Anything you did not bind. There is no `require`, no file system, no network, and no way to
reach a Kotlin class you did not hand over. A script that needs one of those needs you to bind a
function that does it.
