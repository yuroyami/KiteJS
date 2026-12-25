/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.quickjs.facade

/** The file name the prelude runs under, which the stack frames a host sees leave out. */
internal const val PRELUDE_FILE = "kitejs:prelude"

/*
 * What the facade does in JavaScript rather than in C: calls of a method by name, the promise watching `onSettled` needs, the console, and sealing the
 * built-ins. It runs once, before any script, and keeps the built-ins it relies on, so a script
 * that later replaces `Object.defineProperty` or `Promise.prototype.then` changes nothing here.
 * For the same reason each descriptor has no prototype, where a script could have put a `get`.
 *
 * Its own frames are left out of the stacks the host sees.
 *
 * The console formats exactly as Rhino's does (NativeConsole.format there), so a host that
 * switches engines sees the same lines, and `toLocaleString` of Number and BigInt goes to the
 * formatter Rhino uses too.
 */
internal const val PRELUDE: String = """
(function (print, monotonic, formatNumber, formatDate, sealBuiltins, natives) {
    var promiseThen = natives[0];
    var contentKind = natives[1];
    var apply = Reflect.apply;
    var slice = Function.prototype.call.bind(Array.prototype.slice);
    var push = Function.prototype.call.bind(Array.prototype.push);
    var defineProperty = Object.defineProperty;
    var getOwnPropertyNames = Object.getOwnPropertyNames;
    var ownKeys = Reflect.ownKeys;
    var getOwnPropertyDescriptor = Object.getOwnPropertyDescriptor;
    var getPrototypeOf = Object.getPrototypeOf;
    var freeze = Object.freeze;
    var keys = Object.keys;
    var bindFn = Function.prototype.bind;
    var Promise_ = Promise;
    var resolved = Promise.resolve(undefined);
    var rejectWith = function (reason) { return new Promise_(function (res, rej) { rej(reason); }); };
    var syntaxErrorPrototype = SyntaxError.prototype;
    var stackOf = getOwnPropertyDescriptor(Error.prototype, 'stack').get;
    var substring = Function.prototype.call.bind(String.prototype.substring);
    var BigInt_ = BigInt;
    var String_ = String;
    var Number_ = Number;
    var TypeError_ = TypeError;
    var Error_ = Error;
    var captureStackTrace = Error.captureStackTrace;
    var nativeErrors = { __proto__: null, TypeError: TypeError, RangeError: RangeError, ReferenceError: ReferenceError,
        SyntaxError: SyntaxError, EvalError: EvalError, URIError: URIError };
    var stringify = JSON.stringify;
    var isFinite_ = isFinite;
    var trunc = Math.trunc;
    var regexpExec = Function.prototype.call.bind(RegExp.prototype.exec);

    var uncurry = function (f) { return Function.prototype.call.bind(f); };
    var Date_ = Date;
    var dateValue = uncurry(Date.prototype.getTime);
    var mapForEach = uncurry(Map.prototype.forEach);
    var setForEach = uncurry(Set.prototype.forEach);
    var unboxers = [uncurry(Number.prototype.valueOf), uncurry(String.prototype.valueOf), uncurry(Boolean.prototype.valueOf),
        uncurry(Symbol.prototype.valueOf), uncurry(BigInt.prototype.valueOf)];
    var wellKnownSymbols = { __proto__: null };
    getOwnPropertyNames(Symbol).forEach(function (name) {
        if (typeof Symbol[name] === 'symbol') wellKnownSymbols[name] = Symbol[name];
    });

    // Keep the primitive itself, including BigInt, before the facade applies its reader.
    var toPrimitiveKey = Symbol.toPrimitive;
    function primitive(o, hint) {
        function isPrimitive(v) { return v === null || (typeof v !== 'object' && typeof v !== 'function'); }
        var exotic = o[toPrimitiveKey];
        if (exotic !== undefined && exotic !== null) {
            if (typeof exotic !== 'function') throw new TypeError_('Symbol.toPrimitive is not a function');
            var v = apply(exotic, o, [hint]);
            if (isPrimitive(v)) return v;
            throw new TypeError_('Cannot convert object to primitive value');
        }
        var names = hint === 'string' ? ['toString', 'valueOf'] : ['valueOf', 'toString'];
        for (var i = 0; i < names.length; i++) {
            var method = o[names[i]];
            if (typeof method === 'function') {
                var value = apply(method, o, []);
                if (isPrimitive(value)) return value;
            }
        }
        throw new TypeError_('Cannot convert object to primitive value');
    }

    var helpers = {
        keys: function (o) { return keys(o); },
        callMethod: function (o, k) {
            var f = o[k];
            if (typeof f !== 'function') throw new TypeError_(String_(k) + ' is not a function');
            return apply(f, o, slice(arguments, 2));
        },
        bind: function (f) { return apply(bindFn, f, slice(arguments, 1)); },
        toStringPrimitive: function (o) { return primitive(o, 'string'); },
        toNumberPrimitive: function (o) { return primitive(o, 'number'); },
        defineValue: function (o, k, v, w, e, c) {
            // `var` and `function` make a global that keeps its flags, and still takes a value.
            var d = getOwnPropertyDescriptor(o, k);
            if (d && d.writable && !d.configurable) {
                defineProperty(o, k, { __proto__: null, value: v, writable: w });
                return;
            }
            defineProperty(o, k, { __proto__: null, value: v, writable: w, enumerable: e, configurable: c });
        },
        defineAccessor: function (o, k, g, s, e, c) {
            defineProperty(o, k, { __proto__: null, get: g, set: s, enumerable: e, configurable: c });
        },
        thenable: function (o) { return typeof o.then === 'function'; },
        watch: function (v, ok, fail, isPromise) {
            if (isPromise) {
                promiseThen(v, ok, fail);
                return true;
            }
            if (v === null || (typeof v !== 'object' && typeof v !== 'function')) return false;
            var t;
            try {
                t = v.then;
            } catch (e) {
                promiseThen(rejectWith(e), ok, fail);
                return true;
            }
            if (typeof t !== 'function') return false;
            // As the Promise resolve functions do with a thenable: `then` is read once, here, and
            // called from a job, and what it resolves with is followed to the end.
            var p = new Promise_(function (res, rej) {
                promiseThen(resolved, function () {
                    try { apply(t, v, [res, rej]); } catch (e) { rej(e); }
                });
            });
            promiseThen(p, ok, fail);
            return true;
        },
        bigint: function (s) { return BigInt_(s); },
        description: function (s) { return s.description; },
        // The message and the stack of a SyntaxError of the engine's own, whatever a script made of its name.
        syntaxError: function (e) {
            if (e === null || typeof e !== 'object' || getPrototypeOf(e) !== syntaxErrorPrototype) return undefined;
            var message = getOwnPropertyDescriptor(e, 'message');
            return [message ? message.value : undefined, apply(stackOf, e, [])];
        },
        newPromise: function () {
            var resolve, reject;
            var promise = new Promise_(function (res, rej) { resolve = res; reject = rej; });
            return [promise, resolve, reject];
        },
        makeConstructor: function (name, arity, build) {
            var F = function () {
                if (new.target === undefined) throw new TypeError_('Constructor ' + name + " requires 'new'");
                apply(build, this, slice(arguments));
            };
            defineProperty(F, 'name', { __proto__: null, value: name, configurable: true });
            defineProperty(F, 'length', { __proto__: null, value: arity, configurable: true });
            return F;
        },
        nativeError: function nativeError(name, message) {
            var e = new nativeErrors[name](message);
            captureStackTrace(e, nativeError);
            return e;
        },
        // The helpers for a symbol as the key. An assignment that is refused does nothing, as in C.
        get: function (o, k) { return o[k]; },
        set: function (o, k, v) { o[k] = v; },
        has: function (o, k) { return k in o; },
        'delete': function (o, k) { return delete o[k]; },
        wellKnownSymbol: function (name) { return wellKnownSymbols[name]; },
        newDate: function (ms) { return new Date_(ms); },
        // What an object keeps outside its properties, read without running any script.
        dateContent: function (o) { return [dateValue(o)]; },
        mapContent: function (o) {
            var parts = [];
            mapForEach(o, function (v, k) { add(parts, k); add(parts, v); });
            return parts;
        },
        setContent: function (o) {
            var parts = [];
            setForEach(o, function (v) { add(parts, v); });
            return parts;
        },
        boxedContent: function (o) {
            for (var i = 0; i < unboxers.length; i++) {
                try { return [unboxers[i](o)]; } catch (e) {}
            }
            return [undefined];
        },
    };
    // As push, but a setter that a script gave Array.prototype never sees the value.
    var add = function (list, v) {
        defineProperty(list, list.length, { __proto__: null, value: v, writable: true, enumerable: true, configurable: true });
    };

    // ---- The console ------------------------------------------------------------------------

    var formatString = function (v) {
        if (typeof v === 'bigint') return String_(v) + 'n';
        return String_(v);
    };
    var formatInt = function (v) {
        if (typeof v === 'bigint') return String_(v) + 'n';
        if (typeof v === 'symbol') return 'NaN';
        var n = Number_(v);
        if (!isFinite_(n)) return String_(n);
        // What a Kotlin Long holds, as Rhino's console gives it.
        var t = trunc(n);
        if (t >= 9223372036854775807) return '9223372036854775807';
        if (t <= -9223372036854775808) return '-9223372036854775808';
        return String_(t === 0 ? 0 : t);
    };
    var formatFloat = function (v) {
        if (typeof v === 'bigint' || typeof v === 'symbol') return 'NaN';
        return String_(Number_(v));
    };
    // What NativeConsole.Inspector of kitejs-rhino prints, in the same words.
    var MAX_DEPTH = 50;
    var isArray = Array.isArray;
    var Map_ = Map, Set_ = Set, RegExp_ = RegExp;
    var textOf = function (o) {
        try { return String_(o); } catch (e) { return '[object ' + classOf(o) + ']'; }
    };
    // A script can put a proxy in the prototype chain, or a Symbol.hasInstance on Error, that throws.
    var isError = function (o) { try { return o instanceof Error_; } catch (e) { return false; } };
    var isText = function (o) { try { return isError(o) || o instanceof RegExp_; } catch (e) { return false; } };
    var classOf = function (o) { return isError(o) ? 'Error' : contentKind(o) === OPAQUE && isText(o) ? 'RegExp' : 'Object'; };
    // The numbers of QuickJsBridge.TYPE_*.
    var MAP = 12, SET = 13, BOXED = 14, OPAQUE = 15;
    // k is the key that v came from. rawJson says that v came from a toJSON, which is asked once.
    var inspect = function (v, path, k, rawJson) {
        if (v === null) return 'null';
        if (v === undefined) return 'undefined';
        if (typeof v === 'string') return stringify(v);
        if (typeof v === 'function') {
            var name;
            try { name = v.name; } catch (e) { name = ''; }
            return stringify('function ' + (typeof name === 'string' ? name : '') + '() {...}');
        }
        if (typeof v !== 'object') return formatString(v);
        if (rawJson && path[path.length - 1] === v) return inspectProperties(v, path, k, true);
        for (var i = 0; i < path.length; i++) if (path[i] === v) return '[Circular]';
        // The host's bridge tells the built-in classes apart, which a script cannot disguise.
        var kind = contentKind(v);
        if (kind === BOXED) return inspect(helpers.boxedContent(v)[0], path);
        if (kind === OPAQUE && isText(v)) return textOf(v);
        if (path.length >= MAX_DEPTH) return kind === 7 ? '[Array]' : '[Object]';
        var depth = path.length;
        add(path, v);
        var out;
        try {
            if (kind === MAP) out = inspectParts('Map(', helpers.mapContent(v), 2, path);
            else if (kind === SET) out = inspectParts('Set(', helpers.setContent(v), 1, path);
            else out = inspectProperties(v, path, k, rawJson);
        } catch (e) {
            // What a script throws is caught where it is read, so e comes from the engine. Out of stack
            // is one depth more to stop at, as the caller may have used most of the stack.
            if (e.message !== 'Maximum call stack size exceeded') throw e;
            out = kind === 7 ? '[Array]' : '[Object]';
        }
        path.length = depth;
        return out;
    };
    var inspectParts = function (open, parts, step, path) {
        var out = open + parts.length / step + ') {';
        for (var i = 0; i < parts.length; i += step) {
            if (i > 0) out += ',';
            out += inspect(parts[i], path);
            if (step === 2) out += ' => ' + inspect(parts[i + 1], path);
        }
        return out + '}';
    };
    var inspectList = function (list, length, path) {
        var out = '[';
        for (var i = 0; i < length; i++) out += (i > 0 ? ',' : '') + inspectRead(list, i, path);
        return out + ']';
    };
    var inspectRead = function (o, k, path) {
        var v;
        try { v = o[k]; } catch (e) { return threw(e); }
        return inspect(v, path, k);
    };
    var threw = function (e) {
        return '[Threw ' + (e !== null && (typeof e === 'object' || typeof e === 'function') ? textOf(e) : formatString(e)) + ']';
    };
    var inspectProperties = function (o, path, k, rawJson) {
        var names, json, hasJson, length = -1;
        try {
            var toJSON = rawJson ? undefined : o.toJSON;
            hasJson = typeof toJSON === 'function';
            if (hasJson) json = apply(toJSON, o, [k === undefined ? '' : String_(k)]);
            else if (isArray(o)) length = o.length;
            else names = keys(o);
        } catch (e) { return threw(e); }
        if (hasJson) return inspect(json, path, k, true);
        if (length >= 0) return inspectList(o, length, path);
        var out = '{';
        for (var i = 0; i < names.length; i++) {
            out += (i > 0 ? ',' : '') + stringify(names[i]) + ':' + inspectRead(o, names[i], path);
        }
        return out + '}';
    };
    var formatObj = function (arg) {
        if (arg !== null && typeof arg === 'object' && contentKind(arg) === OPAQUE && isError(arg)) {
            var stack;
            try { stack = String_(arg.stack); } catch (e) { stack = ''; }
            return textOf(arg) + '\n' + stack;
        }
        return inspect(arg, []);
    };
    var format = function (args) {
        if (args.length === 0) return '';
        var out = '';
        var i = 0;
        if (typeof args[0] === 'string') {
            var msg = args[0];
            var spec = /%[sfdioOc%]/g;
            var last = 0;
            var m;
            i = 1;
            while ((m = regexpExec(spec, msg)) !== null) {
                out += substring(msg, last, m.index);
                last = m.index + 2;
                var p = m[0];
                if (p === '%%') {
                    out += '%';
                } else if (i >= args.length) {
                    out += p;
                    i++;
                } else {
                    var v = args[i++];
                    if (p === '%s') out += formatString(v);
                    else if (p === '%d' || p === '%i') out += formatInt(v);
                    else if (p === '%f') out += formatFloat(v);
                    else if (p === '%o' || p === '%O') out += formatObj(v);
                }
            }
            out += substring(msg, last);
        }
        for (; i < args.length; i++) {
            if (out.length > 0) out += ' ';
            var a = args[i];
            out += typeof a === 'string' ? formatString(a) : formatObj(a);
        }
        return out;
    };

    var TRACE = 0, DEBUG = 1, INFO = 2, WARN = 3, ERROR = 4;

    if (print !== undefined) {
        // What console.group puts in front of each line, and the open groups past the deepest indent.
        var indent = '';
        var unindented = 0;
        var indexOf = uncurry(String.prototype.indexOf);
        var write = function (lvl, text) {
            if (indent !== '') text = indent + indented(text);
            print(lvl, text);
        };
        // Splits by hand, as a regular expression looks up methods that a script can change.
        var indented = function (text) {
            var out = '', last = 0, at;
            while ((at = indexOf(text, '\n', last)) >= 0) {
                out += substring(text, last, at + 1) + indent;
                last = at + 1;
            }
            return out + substring(text, last);
        };
        var counters = new Map();
        var timers = new Map();
        var mapGet = Function.prototype.call.bind(Map.prototype.get);
        var mapSet = Function.prototype.call.bind(Map.prototype.set);
        var mapHas = Function.prototype.call.bind(Map.prototype.has);
        var mapDelete = Function.prototype.call.bind(Map.prototype['delete']);
        var labelOf = function (args) { return args.length > 0 ? String_(args[0]) : 'default'; };
        var console = {};
        var method = function (name, length, body) {
            defineProperty(body, 'name', { __proto__: null, value: name, configurable: true });
            defineProperty(body, 'length', { __proto__: null, value: length, configurable: true });
            defineProperty(console, name, { __proto__: null, value: body, writable: false, enumerable: false, configurable: true });
        };
        var level = function (name, lvl) {
            method(name, 1, function () { write(lvl, format(slice(arguments))); });
        };
        level('debug', DEBUG);
        level('log', INFO);
        level('info', INFO);
        level('warn', WARN);
        level('error', ERROR);
        method('trace', 1, function () { write(TRACE, format(slice(arguments))); });
        method('assert', 2, function () {
            var args = slice(arguments);
            if (args.length > 0 && args[0]) return;
            if (args.length < 2) {
                write(ERROR, format(['Assertion failed: console.assert']));
                return;
            }
            var first = args[1];
            var rest;
            if (typeof first === 'string') {
                rest = ['Assertion failed: ' + first];
                for (var i = 2; i < args.length; i++) push(rest, args[i]);
            } else {
                rest = ['Assertion failed:'];
                for (var j = 1; j < args.length; j++) push(rest, args[j]);
            }
            write(ERROR, format(rest));
        });
        method('count', 1, function () {
            var label = labelOf(arguments);
            var count = (mapGet(counters, label) || 0) + 1;
            mapSet(counters, label, count);
            write(INFO, label + ': ' + count);
        });
        method('countReset', 1, function () {
            var label = labelOf(arguments);
            if (!mapDelete(counters, label)) write(WARN, "Count for '" + label + "' does not exist.");
        });
        method('time', 1, function () {
            var label = labelOf(arguments);
            if (mapHas(timers, label)) {
                write(WARN, "Timer '" + label + "' already exists.");
                return;
            }
            mapSet(timers, label, monotonic());
        });
        method('timeEnd', 1, function () {
            var label = labelOf(arguments);
            if (!mapHas(timers, label)) {
                write(WARN, "Timer '" + label + "' does not exist.");
                return;
            }
            var start = mapGet(timers, label);
            mapDelete(timers, label);
            write(INFO, label + ': ' + (monotonic() - start) + 'ms');
        });
        method('timeLog', 2, function () {
            var label = labelOf(arguments);
            if (!mapHas(timers, label)) {
                write(WARN, "Timer '" + label + "' does not exist.");
                return;
            }
            var msg = label + ': ' + (monotonic() - mapGet(timers, label)) + 'ms';
            for (var i = 1; i < arguments.length; i++) msg += ' ' + String_(arguments[i]);
            write(INFO, msg);
        });
        var group = function () {
            if (arguments.length > 0) write(INFO, format(slice(arguments)));
            // A script that never ends its groups does not make each line longer for ever.
            if (indent.length < 200) indent += '  '; else unindented++;
        };
        method('group', 0, function () { apply(group, undefined, arguments); });
        method('groupCollapsed', 0, function () { apply(group, undefined, arguments); });
        method('groupEnd', 0, function () {
            if (unindented > 0) unindented--; else indent = substring(indent, 2);
        });
        method('dir', 1, function (v) { write(INFO, typeof v === 'string' ? v : formatObj(v)); });
        method('table', 1, function (v) { write(INFO, typeof v === 'string' ? v : formatObj(v)); });
        method('clear', 0, function () {});
        if (sealBuiltins) freeze(console);
        defineProperty(globalThis, 'console', { __proto__: null, value: console, writable: true, enumerable: false, configurable: true });
    }

    // ---- toLocaleString of Number, BigInt and Date ------------------------------------------

    // What Intl.NumberFormat and Intl.DateTimeFormat print for "en-US" and the options, from the
    // host's EnUsNumberFormat and EnUsDateFormat, which Rhino uses too. The method is a proxy of the host function, so it prints as native code,
    // and its trap turns what the host reports into an error a script can catch.
    var Proxy_ = Proxy;
    var RangeError_ = RangeError;
    var numberValue = Function.prototype.call.bind(Number.prototype.valueOf);
    var bigintValue = Function.prototype.call.bind(BigInt.prototype.valueOf);
    var Object_ = Object;
    var localeFormat = function (target, x, args) {
        var options = args.length > 1 ? args[1] : undefined;
        if (options === null) throw new TypeError_('cannot convert to object');
        if (options !== undefined) options = Object_(options);
        var r = apply(target, undefined, [x, options]);
        if (typeof r === 'string') return r;
        if (r[0] === 0) throw r[1];
        throw r[0] === 1 ? new RangeError_(r[1]) : new TypeError_(r[1]);
    };
    var localeMethod = function (thisValue) {
        return new Proxy_(formatNumber, {
            __proto__: null,
            apply: function (target, self, args) { return localeFormat(target, thisValue(self), args); },
        });
    };
    defineProperty(Number.prototype, 'toLocaleString', { __proto__: null, value: localeMethod(numberValue), writable: true, configurable: true });
    defineProperty(BigInt.prototype, 'toLocaleString', { __proto__: null, value: localeMethod(bigintValue), writable: true, configurable: true });
    var dateValue = Function.prototype.call.bind(Date.prototype.getTime);
    formatDate.forEach(function (format) {
        var method = new Proxy_(format, {
            __proto__: null,
            apply: function (target, self, args) {
                var time = dateValue(self);
                return time !== time ? 'Invalid Date' : localeFormat(target, time, args);
            },
        });
        defineProperty(Date.prototype, format.name, { __proto__: null, value: method, writable: true, configurable: true });
    });

    // ---- Sealing the built-ins --------------------------------------------------------------

    if (sealBuiltins) {
        // Freezing a prototype would make `obj.toString = f` fail silently on every object that
        // inherits it, the "override mistake". These few names are the ones scripts assign that
        // way, so on prototypes they become accessors: assigning through an heir defines the
        // heir's own property, and only assigning to the built-in itself is refused.
        var overridable = ['constructor', 'toString', 'valueOf', 'toLocaleString', 'toJSON', 'name', 'message',
            'hasOwnProperty', 'isPrototypeOf', 'propertyIsEnumerable'];
        var shield = function (holder, name) {
            var d = getOwnPropertyDescriptor(holder, name);
            if (!d || !('value' in d) || !d.configurable) return;
            var value = d.value;
            defineProperty(holder, name, { __proto__: null,
                get: function () { return value; },
                set: function (v) {
                    if (this === holder) throw new TypeError_("Cannot assign to read only property '" + name + "'");
                    defineProperty(this, name, { __proto__: null, value: v, writable: true, enumerable: true, configurable: true });
                },
                enumerable: d.enumerable,
                configurable: false,
            });
        };
        var seen = new Set();
        var seenHas = Function.prototype.call.bind(Set.prototype.has);
        var seenAdd = Function.prototype.call.bind(Set.prototype.add);
        var harden = function (o) {
            if (o === null || (typeof o !== 'object' && typeof o !== 'function') || o === globalThis) return;
            if (seenHas(seen, o)) return;
            seenAdd(seen, o);
            var names = ownKeys(o);
            var isPrototype = (typeof o === 'object' || o === Function.prototype) && o !== Math && o !== JSON && o !== Reflect;
            for (var i = 0; i < names.length; i++) {
                var d = getOwnPropertyDescriptor(o, names[i]);
                if ('value' in d) {
                    harden(d.value);
                } else {
                    harden(d.get);
                    harden(d.set);
                }
            }
            if (isPrototype) {
                for (var j = 0; j < overridable.length; j++) shield(o, overridable[j]);
            }
            harden(getPrototypeOf(o));
            freeze(o);
        };
        // Freezing leaves a setter callable, and these two change the stack text of every error.
        ['prepareStackTrace', 'stackTraceLimit'].forEach(function (name) {
            defineProperty(Error, name, { __proto__: null, set: undefined, configurable: false });
        });
        var globals = getOwnPropertyNames(globalThis);
        for (var g = 0; g < globals.length; g++) {
            var gd = getOwnPropertyDescriptor(globalThis, globals[g]);
            if ('value' in gd) harden(gd.value);
        }
        // The prototypes no global names: the iterators, the generators, async functions.
        harden(getPrototypeOf([][Symbol.iterator]()));
        harden(getPrototypeOf(new Map()[Symbol.iterator]()));
        harden(getPrototypeOf(new Set()[Symbol.iterator]()));
        harden(getPrototypeOf(''[Symbol.iterator]()));
        harden(getPrototypeOf('x'.matchAll(/x/g)));
        harden(getPrototypeOf(function* () {}));
        harden(getPrototypeOf(async function () {}));
        harden(getPrototypeOf(async function* () {}));
    }

    // In the order the facade's Helper enum lists them.
    return [helpers.keys, helpers.callMethod, helpers.bind, helpers.toStringPrimitive, helpers.toNumberPrimitive,
        helpers.defineValue, helpers.defineAccessor, helpers.thenable, helpers.watch, helpers.bigint,
        helpers.description, helpers.syntaxError, helpers.newPromise, helpers.makeConstructor,
        helpers.nativeError, helpers.get, helpers.set, helpers.has, helpers['delete'], helpers.wellKnownSymbol,
        helpers.newDate, helpers.dateContent, helpers.mapContent, helpers.setContent, helpers.boxedContent];
})
"""
