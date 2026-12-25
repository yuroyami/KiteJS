// A Swift program over the KiteJSQuickJS framework, as docs/getting-started.md shows it. The macOS job
// of .github/workflows/quickjs.yml compiles and runs it, so a change that breaks Swift callers shows up.
import Foundation
import KiteJSQuickJS

func check(_ condition: Bool, _ what: String) {
    guard condition else {
        print("FAILED: \(what)")
        exit(1)
    }
    print("ok: \(what)")
}

do {
    let js = try KiteJs.companion.open(engine: QuickJs.shared)
    defer { js.close() }

    let answer = try js.evaluate(source: "6 * 7")
    check(try answer.asDouble() == 42, "evaluate answers a number")
    check(answer.typeOf == "number", "a value says its type")

    _ = try js.global.function(name: "greet", arity: 1, flags: PropertyFlags(writable: true, enumerable: false, configurable: true)) { args in
        "Hello, \(args[0])"
    }
    check(try js.evaluate(source: "greet('Swift')").asString() == "Hello, Swift", "a script calls a Swift closure")

    do {
        _ = try js.evaluate(source: "null.x")
        check(false, "a script error reaches the catch")
    } catch {
        check((error as NSError).userInfo["KotlinException"] is JsError, "a script error is a JsError")
    }

    do {
        _ = try js.evaluate(source: "1 +")
        check(false, "a syntax error reaches the catch")
    } catch {
        check((error as NSError).userInfo["KotlinException"] is JsSyntaxError, "a syntax error is a JsSyntaxError")
    }

    check(JsValue.companion.trueValue.asBoolean(), "a constant has a name that Swift can read")

    let iterator = try js.evaluate(source: "new Set([1, 2])").asObject().iterator()
    var sum = 0.0
    while let value = try iterator.nextOrNull() { sum += try value.asDouble() }
    check(sum == 3, "Swift goes through an iterable")

    let limited = try JsEngineKt.KiteJs(engine: QuickJs.shared) { config in
        (config as! QuickJsConfig).memoryLimit = 8 * 1024 * 1024
    }
    defer { limited.close() }
    check(try limited.evaluate(source: "1 + 1").asDouble() == 2, "a configured engine opens")
} catch {
    print("FAILED: \(error)")
    exit(1)
}
