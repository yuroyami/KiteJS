# Dates and time zones

## Two settings decide what `Date` does

```kotlin
KiteJs(Rhino) {
    timeZone = TimeZone.of("Europe/Berlin")
    clock = { 1_700_000_000_000.0 }
}.use { js ->
    js.evaluate("new Date().toISOString()").asString()   // 2023-11-14T22:13:20.000Z
    js.evaluate("new Date(0).getHours()").asDouble()     // 1.0
}
```

`timeZone` is the zone local time is read in. `clock` answers the current time in epoch
milliseconds. Both default to the system's, which is what you want in production and never what
you want in a test.

## Pin the clock in tests

A script that reads the time gives a different answer every run. Fix the clock and it stops.

```kotlin
val fixed = 1_700_000_000_000.0
KiteJs(Rhino) { clock = { fixed }; timeZone = TimeZone.UTC }.use { js ->
    assertEquals("2023-11-14", js.evaluate("new Date().toISOString().slice(0, 10)").asString())
}
```

A `clock` is a lambda, so it can move:

```kotlin
var now = 0.0
KiteJs(Rhino) { clock = { now } }.use { js ->
    js.evaluate("var t0 = Date.now()")
    now += 5000
    js.evaluate("Date.now() - t0").asDouble()   // 5000.0
}
```

## Parsing strings

Rhino reads the standard ISO format first. An ISO date without a time, such as `2024-01-15`,
means UTC; a date-time without an offset means the configured local zone. An explicit `Z` or
numeric offset fixes the instant independently of that zone.

Local getters and printed GMT offsets use the zone's rules at the represented instant,
including historical changes and shifts of less than an hour. Constructors, offset-free parsing
and local setters use ECMAScript's compatible rule: choose the earlier instant when a local time
occurs twice, and move forward by the gap when a local time does not exist. For example, in
America/New_York, `new Date(2024, 10, 3, 1, 30)` means `2024-11-03T05:30:00.000Z`, and
`new Date(2024, 2, 10, 2, 30)` means `2024-03-10T07:30:00.000Z`.

The zone rules come from the host. On Windows they come from the registry, which holds the
history of most zones only from the 2000s. So a date before that can read a different offset on
Windows than in a browser, for example `Asia/Kathmandu` in 1985 or `Africa/Algiers` in 1970. A native
Windows binary also knows some zones by their older name alone, such as `Asia/Calcutta` for
`Asia/Kolkata`, and `TimeZone.of` throws for the other.

The non-ISO fallback also accepts common browser formats: `2024-01-15 10:30:00`, `2024-1-5`,
`Jan 2024` (day 1), and named-month dates with fractional seconds. These are local times unless
they supply a zone. Fractional digits beyond milliseconds are discarded. Two-digit fallback
years 00–49 mean 2000–2049, and 50–99 mean 1950–1999. This pivot does not affect `Date.UTC` or
numeric Date constructors, whose years 0–99 still mean 1900–1999.

Non-ISO parsing is implementation-defined. The year-first parser rejects invalid calendar dates
such as February 30 and numeric offsets outside 00:00–23:59, even where a browser normalizes or
accepts them. Prefer ISO strings with an explicit offset for interchange.

## The arithmetic is the engine's own

Leap years, month lengths, the day of the week, `Date.UTC`, and calendar field normalization are
computed inside the engine. Local-to-instant conversion uses the configured zone through
kotlinx-datetime; UTC arithmetic is independent of zone rules.

The one thing the engine cannot compute is which offset a zone used on a given day. Those rules
change by political decision and have to come from a database. KiteJS reads them through
kotlinx-datetime. Different runtime timezone database versions can differ for rules that changed
between releases.

### JavaScript and WebAssembly need one npm package

On those two targets the zone database is a separate npm package, `@js-joda/timezone`. KiteJS
imports it, but its JavaScript and Wasm libraries cannot declare it, so add it to your build.
Without it a named zone throws and only UTC and fixed offsets work. With Gradle:

```kotlin
jsMain.dependencies { implementation(npm("@js-joda/timezone", "3.2.1")) }
wasmJsMain.dependencies { implementation(npm("@js-joda/timezone", "3.2.1")) }
```

KiteJS 0.8.0 needs `@js-joda/timezone` 2.23.0 instead. Its kotlinx-datetime accepts only `@js-joda/core` 3.2.0,
and timezone 3.x needs core 5.7 or later.

KiteJS 0.7.0 and earlier declared the package themselves, so their builds picked it up without this.

If you bundle the output yourself, make sure the package survives tree shaking. KiteJS holds an
eager reference to it for exactly this reason.

## Two gaps worth knowing

`toString` prints the zone's id where a browser prints its abbreviation:

```
KiteJS:  Tue Nov 14 2023 23:13:20 GMT+0100 (Europe/Berlin)
Chrome:  Tue Nov 14 2023 23:13:20 GMT+0100 (Central European Standard Time)
```

`toLocaleString`, `toLocaleDateString` and `toLocaleTimeString` print what
`Intl.DateTimeFormat("en-US", options)` prints in a browser, with every option, and ignore their
locale argument:

```js
const d = new Date(1700000000000)
d.toLocaleString("de-DE", { timeZone: "UTC" })                                       // "11/14/2023, 10:13:20 PM"
d.toLocaleDateString("en-US", { dateStyle: "full", timeZone: "UTC" })                // "Tuesday, November 14, 2023"
d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", hourCycle: "h23", timeZone: "Asia/Tokyo" })   // "07:13"
```

Formatting a date for a user of another language is better done in Kotlin, where you have the
platform's formatter, than in the script.
