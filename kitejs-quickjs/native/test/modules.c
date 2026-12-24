/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

/*
 * Runs module graphs that are easy to get wrong in memory: cycles, graphs that fail in part and are
 * tried again, chains longer than the stack, and a loader that runs a module while another loads.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../kitejs_quickjs.h"

enum { RESOLVE = 1, LOAD = 2, RUN = 3 };

static KiteEngine *e;
static int nested;   /* whether the loader has run "nested.js" */
static int failures;

/* The C text of a name the engine passed, whose handle it releases. */
static void text_of(int32_t h, char *out, size_t size)
{
    const uint16_t *chars = kite_string(e, h);
    size_t length = chars ? (size_t)kite_string_length(e) : 0, i;
    for (i = 0; i < length && i + 1 < size; i++)
        out[i] = (char)chars[i];
    out[i] = 0;
    kite_string_free(e);
    kite_release(e, h);
}

static int32_t string_of(const char *text)
{
    size_t length = strlen(text);
    uint16_t *chars = malloc((length + 1) * sizeof(*chars));
    for (size_t i = 0; i < length; i++)
        chars[i] = (unsigned char)text[i];
    int32_t h = kite_new_string(e, chars, (int32_t)length);
    free(chars);
    return h;
}

/* Runs a module and answers its namespace, or -1 with the exception still to take. */
static int32_t run_module(const char *source, const char *name)
{
    int32_t text = string_of(source), file = string_of(name), result = -1;
    int32_t module = kite_compile_module(e, text, file, file);
    kite_release(e, text);
    kite_release(e, file);
    if (module < 0)
        return -1;
    int32_t promise = kite_run(e, module);
    if (promise >= 0) {
        while (kite_drain(e) < 0)
            kite_release(e, kite_exception(e));
        result = kite_module_namespace(e, module, promise);
        kite_release(e, promise);
    }
    kite_release(e, module);
    return result;
}

static const char *source_of(const char *name, char *buffer, size_t size)
{
    static const char *const sources[][2] = {
        { "a.js", "import { b } from 'b.js'; export const a = 1; export const f = () => b;" },
        { "b.js", "import { a, f } from 'a.js'; export * from 'a.js'; export const b = 2;" },
        { "half.js", "import 'a.js'; import 'other-half.js'; export const half = 1;" },
        { "other-half.js", "import 'half.js'; import 'missing.js';" },
        { "syntax.js", "import 'half.js'; export const = 1;" },
        { "throws.js", "import 'a.js'; throw new Error('thrown');" },
        { "waits.js", "import 'wait-loop.js'; await null; export const waited = 1;" },
        { "wait-loop.js", "import 'waits.js'; await null; export const looped = 1;" },
        { "waits-throws.js", "import 'waits.js'; await null; throw new Error('late');" },
        { "nested.js", "import 'nests.js'; import { a } from 'a.js'; export const n = a;" },
        { "nested-fails.js", "import 'nests-fails.js'; import 'missing.js';" },
        { "nests.js", "export const nests = 1;" },
        { "nests-fails.js", "export const nests = 1;" },
        { "runs.js", "run(\"import { r } from 'runs.js';\"); export const r = 1;" },
        { "runs-async.js", "await null; run(\"import 'runs-async.js';\"); export const r = 1;" },
        { "twice.js", "import 'imports-twice-1.js'; import 'imports-twice-2.js'; export const t = 1;" },
        { "barrel.js", "export * from 'late.js'; export * from 'x.js';" },
        { "late.js", "import { x } from 'barrel.js'; import * as all from 'barrel.js'; export const f = () => x + all.x;" },
        { "x.js", "export const x = 5;" },
        { "reexport.js", "export { v as r } from 'once.js';" },
        { "once.js", "globalThis.runs = (globalThis.runs || 0) + 1; export let v = 2;" },
        { "no-v.js", "import { v as i } from 'wants-v.js';" },
        { "wants-v.js", "export { v as r } from 'no-v.js'; export let w = 1;" },
        { "on-waits.js", "import 'waits.js'; export const b = 1;" },
        { "imports-twice-1.js", "export const one = 1;" },
        { "imports-twice-2.js", "export const two = 2;" },
    };
    int n;
    if (sscanf(name, "chain%d.js", &n) == 1) {
        snprintf(buffer, size, n == 0 ? "export const x = 1;" : "export * from 'chain%d.js';", n - 1);
        return buffer;
    }
    for (size_t i = 0; i < sizeof(sources) / sizeof(*sources); i++) {
        if (!strcmp(sources[i][0], name))
            return sources[i][1];
    }
    return NULL;
}

static int32_t host_call(int32_t engine, int32_t fn, int32_t argc)
{
    char name[64], buffer[64];
    if (fn == RESOLVE)
        return kite_cb_arg(e, 0);
    if (fn == RUN) {
        char source[200];
        text_of(kite_cb_arg(e, 0), source, sizeof(source));
        int32_t h = run_module(source, "run.js");
        kite_release(e, h < 0 ? kite_exception(e) : h);
        return KITE_UNDEFINED;
    }
    text_of(kite_cb_arg(e, 0), name, sizeof(name));
    if (!strcmp(name, "once.js") && !nested) {
        nested = 1;
        int32_t h = run_module("import 'reexport.js';", "once-inner.js");
        kite_release(e, h < 0 ? kite_exception(e) : h);
        nested = 0;
    }
    if (!strncmp(name, "imports-twice", 13) && !nested) {
        nested = 1;
        int32_t h = run_module("import 'twice.js';", "twice-inner.js");
        kite_release(e, h < 0 ? kite_exception(e) : h);
        nested = 0;
    }
    if (!strncmp(name, "nests", 5) && !nested) {
        nested = 1;
        int32_t h = run_module(strcmp(name, "nests.js") ? "import 'nested-fails.js';" : "import 'nested.js';", "inner.js");
        kite_release(e, h < 0 ? kite_exception(e) : h);
        nested = 0;
    }
    const char *source = source_of(name, buffer, sizeof(buffer));
    if (!source)
        return KITE_UNDEFINED;
    int32_t pair = kite_new_array(e), text = string_of(source), url = string_of(name);
    kite_array_push(e, pair, text);
    kite_array_push(e, pair, url);
    kite_release(e, text);
    kite_release(e, url);
    return pair;
}

static int32_t host_interrupt(int32_t engine) { return 0; }
static double host_now(int32_t engine) { return 0; }
static int32_t host_tz_offset(int32_t engine, double time) { return 0; }

/* Runs [source] and checks what it threw, or that it threw nothing when [thrown] is NULL. */
static void check(const char *source, const char *thrown)
{
    char message[200] = "";
    kite_enter(e);
    int32_t h = run_module(source, "main.js");
    if (h < 0)
        text_of(kite_exception(e), message, sizeof(message));
    else
        kite_release(e, h);
    if (thrown ? h >= 0 || !strstr(message, thrown) : h < 0) {
        fprintf(stderr, "%s\n  expected %s, got %s\n", source, thrown ? thrown : "no error", h < 0 ? message : "no error");
        failures++;
    }
}

static void open_engine(void)
{
    e = kite_new(1, 0, 0, KITE_OPT_REJECTIONS);
    kite_enter(e);
    uint16_t none = 0;
    int32_t resolve = kite_new_function(e, RESOLVE, &none, 0, 2);
    int32_t load = kite_new_function(e, LOAD, &none, 0, 1);
    kite_set_module_loader(e, resolve, load);
    kite_release(e, resolve);
    kite_release(e, load);
    static const uint16_t run_name[] = { 'r', 'u', 'n' };
    int32_t global = kite_global(e), run = kite_new_function(e, RUN, run_name, 3, 1);
    kite_set(e, global, run_name, 3, run);
    kite_release(e, run);
    kite_release(e, global);
}

int main(void)
{
    static const char *const cases[][2] = {
        { "import { f } from 'b.js'; if (f() !== 2) throw 1;", NULL },
        { "import 'half.js';", "could not load module 'missing.js'" },
        { "import 'half.js';", "could not load module 'missing.js'" },
        { "import 'syntax.js';", "SyntaxError" },
        { "import 'throws.js';", "thrown" },
        { "import 'throws.js';", "thrown" },
        { "import { waited } from 'waits.js'; if (waited !== 1) throw 1;", NULL },
        { "import 'waits-throws.js';", "late" },
        { "import 'waits-throws.js';", "late" },
        { "import { b } from 'on-waits.js'; if (b !== 1) throw 1;", NULL },
        { "import { b } from 'on-waits.js'; if (b !== 1) throw 1;", NULL },
        { "import { nope } from 'a.js';", "SyntaxError" },
        { "export { missing };", "SyntaxError" },
        { "await import('half.js');", "could not load module 'missing.js'" },
        { "const m = await import('b.js'); if (m.a !== 1) throw 1;", NULL },
        { "import { nests } from 'nests.js'; if (nests !== 1) throw 1;", NULL },
        { "import 'nests-fails.js';", NULL },
        { "import { x } from 'chain200.js'; if (x !== 1) throw 1;", NULL },
        { "import 'a.js' with { type: 'json' };", "SyntaxError" },
        { "await import('a.js', { with: { type: 'json' } });", "TypeError" },
        { "await import('a.js', { with: {} });", NULL },
        { "import { r } from 'runs.js'; if (r !== 1) throw 1;", NULL },
        { "import { r } from 'runs-async.js'; if (r !== 1) throw 1;", NULL },
        { "import { t } from 'twice.js'; if (t !== 1) throw 1;", NULL },
        { "import { f } from 'barrel.js'; if (f() !== 10) throw 1;", NULL },
        { "import * as i from 'reexport.js'; if (i.r !== 2 || runs !== 1) throw 1;", NULL },
        { "import 'no-v.js';", "SyntaxError" },
        { "import 'no-v.js';", "SyntaxError" },
        { "import 'chain100000.js';", "Maximum call stack" },
        { "import { a } from 'a.js'; if (a !== 1) throw 1;", NULL },
    };
    size_t count = sizeof(cases) / sizeof(*cases);

    kite_set_host(host_call, host_interrupt, host_now, host_tz_offset);
    /* All in one engine, then each in its own, freed right after. */
    open_engine();
    for (size_t i = 0; i < count; i++)
        check(cases[i][0], cases[i][1]);
    kite_free(e);
    for (size_t i = 0; i < count; i++) {
        open_engine();
        check(cases[i][0], cases[i][1]);
        kite_free(e);
    }
    printf("%zu module graphs, %d wrong\n", count, failures);
    return failures != 0;
}
