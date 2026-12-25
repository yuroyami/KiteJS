/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "kitejs_quickjs.h"
#include "quickjs/quickjs.h"

#if defined(__APPLE__) || defined(__linux__)
#include <pthread.h>
#endif

/* How many interrupt checks the budget counts one poll of the handler as. Kept in step with
 * JS_INTERRUPT_COUNTER_INIT, which the build sets. */
#ifndef JS_INTERRUPT_COUNTER_INIT
#define JS_INTERRUPT_COUNTER_INIT 10000
#endif

struct KiteEngine {
    int32_t id;
    JSRuntime *rt;
    JSContext *ctx;

    /* The handle table: a value per slot, and a free list threaded through `next`. */
    JSValue *slots;
    int32_t *next;
    int32_t capacity;
    int32_t free_head;

    /* Arguments pushed for the next call. */
    JSValue *args;
    int32_t argc;
    int32_t args_capacity;
    int args_lost;      /* whether one did not fit in memory */

    /* What finds modules, or undefined when the host has no loader. */
    JSValue resolve_module;
    JSValue load_module;

    /* The host call in progress, for kite_cb_this and kite_cb_arg. */
    JSValueConst cb_this;
    JSValueConst *cb_argv;
    int32_t cb_argc;

    /* The last string handed out. */
    const uint16_t *string;
    int32_t string_length;

    /* The last bytes handed out, such as a script's bytecode. */
    uint8_t *bytes;
    int32_t bytes_length;

    /* Host functions QuickJS has collected, for the host to forget. */
    JSClassID host_class;
    int32_t *dead;
    int32_t dead_count;
    int32_t dead_capacity;

    /* The stack limit that the host asked for, in bytes, or 0 for none. */
    size_t max_stack;

    /* Rejected promises that no handler has taken yet, with their reasons, oldest first. */
    JSValue *rejected;
    JSValue *reasons;
    int32_t rejected_count;
    int32_t rejected_capacity;

    double budget;      /* what is left, when has_budget */
    int32_t host_depth; /* host functions running, which a pause cannot wait inside */
    int has_budget;
    int ask_host;
    int32_t stop_reason;
    /* The runtime's out-of-memory count when the outermost call began. */
    uint32_t out_of_memory;
};

#if defined(__wasm__)
__attribute__((import_module("kitejs"), import_name("call")))
int32_t kite_host_call(int32_t engine, int32_t fn, int32_t argc);
__attribute__((import_module("kitejs"), import_name("interrupt")))
int32_t kite_host_interrupt(int32_t engine);
__attribute__((import_module("kitejs"), import_name("pause")))
void kite_host_pause(int32_t engine);
__attribute__((import_module("kitejs"), import_name("now")))
double kite_host_now(int32_t engine);
__attribute__((import_module("kitejs"), import_name("tz_offset")))
int32_t kite_host_tz_offset(int32_t engine, double time);
#else
static kite_host_call_fn kite_host_call;
static kite_host_interrupt_fn kite_host_interrupt;
static kite_host_now_fn kite_host_now;
static kite_host_tz_offset_fn kite_host_tz_offset;

void kite_set_host(kite_host_call_fn call, kite_host_interrupt_fn interrupt,
                   kite_host_now_fn now, kite_host_tz_offset_fn tz_offset)
{
    kite_host_call = call;
    kite_host_interrupt = interrupt;
    kite_host_now = now;
    kite_host_tz_offset = tz_offset;
}
#endif

static KiteEngine *engine_of(JSContext *ctx)
{
    return (KiteEngine *)JS_GetContextOpaque(ctx);
}

/* ---- The handle table ---------------------------------------------------------------------- */

#define FIXED_HANDLES 4

/* The table counts for the memory limit, so a script that fills it is stopped by that limit. */
static int grow(KiteEngine *e)
{
    int32_t capacity = e->capacity * 2;
    JSValue *slots = js_realloc_rt(e->rt, e->slots, sizeof(JSValue) * capacity);
    if (!slots)
        return -1;
    e->slots = slots;
    int32_t *next = js_realloc_rt(e->rt, e->next, sizeof(int32_t) * capacity);
    if (!next)
        return -1;
    e->next = next;
    for (int32_t i = capacity - 1; i >= e->capacity; i--) {
        e->slots[i] = JS_UNDEFINED;
        e->next[i] = e->free_head;
        e->free_head = i;
    }
    e->capacity = capacity;
    return 0;
}

/* Takes [v] over and answers its handle, or -1 with an out-of-memory error pending. */
static int32_t keep(KiteEngine *e, JSValue v)
{
    if (e->free_head < 0 && grow(e) < 0) {
        JS_FreeValue(e->ctx, v);
        JS_ThrowOutOfMemory(e->ctx);
        return -1;
    }
    int32_t h = e->free_head;
    e->free_head = e->next[h];
    e->next[h] = -2;
    e->slots[h] = v;
    return h;
}

static JSValueConst at(KiteEngine *e, int32_t h)
{
    return e->slots[h];
}

/* [keep], or -1 with what [v], the answer of a call into the engine, left pending. */
static int32_t answer(KiteEngine *e, JSValue v)
{
    if (JS_IsException(v))
        return -1;
    return keep(e, v);
}

void kite_release(KiteEngine *e, int32_t h)
{
    if (h < FIXED_HANDLES || h >= e->capacity || e->next[h] != -2)
        return;
    JS_FreeValue(e->ctx, e->slots[h]);
    e->slots[h] = JS_UNDEFINED;
    e->next[h] = e->free_head;
    e->free_head = h;
}

int32_t kite_dup(KiteEngine *e, int32_t h)
{
    return keep(e, JS_DupValue(e->ctx, at(e, h)));
}

/* ---- Callbacks from QuickJS ---------------------------------------------------------------- */

/* Out of memory ends the call even when a script caught it, as it can: it may be caught as null. */
static int ran_out_of_memory(KiteEngine *e)
{
    if (e->stop_reason == KITE_STOP_NONE && JS_KiteOutOfMemoryCount(e->rt) != e->out_of_memory)
        e->stop_reason = KITE_STOP_MEMORY;
    return e->stop_reason == KITE_STOP_MEMORY;
}

static int interrupt_handler(JSContext *ctx, void *opaque)
{
    KiteEngine *e = opaque;
    if (ran_out_of_memory(e) || e->stop_reason != KITE_STOP_NONE)
        return 1;
    if (e->has_budget) {
        e->budget -= (double)JS_KiteInterruptSteps(ctx);
        if (e->budget <= 0) {
            e->stop_reason = KITE_STOP_BUDGET;
            return 1;
        }
    }
    if (e->ask_host) {
        int32_t answer = kite_host_interrupt(e->id);
        if (answer == KITE_INTERRUPT_PAUSE) {
#if defined(__wasm__)
            if (e->host_depth == 0)
                kite_host_pause(e->id);
#endif
            return 0;
        }
        if (answer != 0) {
            e->stop_reason = answer == 1 ? KITE_STOP_HOOK : KITE_STOP_HOOK_THREW;
            return 1;
        }
    }
    return 0;
}

/* A whole number of milliseconds or NaN, and infinity when the host's clock threw. */
static double now_hook(void *opaque)
{
    return kite_host_now(((KiteEngine *)opaque)->id);
}

static int tz_offset_hook(void *opaque, int64_t time)
{
    return kite_host_tz_offset(((KiteEngine *)opaque)->id, (double)time);
}

/* Throws an error no catch in the script sees, for a host that threw. */
static JSValue throw_uncatchable(JSContext *ctx, const char *message)
{
    JSValue error = JS_NewInternalError(ctx, "%s", message);
    JS_SetUncatchableError(ctx, error);
    return JS_Throw(ctx, error);
}

/* Keeps each rejection that has no handler, and forgets it when a handler comes later. */
static void rejection_tracker(JSContext *ctx, JSValueConst promise, JSValueConst reason,
                              bool is_handled, void *opaque)
{
    KiteEngine *e = opaque;
    if (is_handled) {
        for (int32_t i = 0; i < e->rejected_count; i++) {
            if (JS_VALUE_GET_PTR(e->rejected[i]) != JS_VALUE_GET_PTR(promise))
                continue;
            JS_FreeValue(ctx, e->rejected[i]);
            JS_FreeValue(ctx, e->reasons[i]);
            int32_t rest = e->rejected_count - i - 1;
            memmove(&e->rejected[i], &e->rejected[i + 1], sizeof(JSValue) * rest);
            memmove(&e->reasons[i], &e->reasons[i + 1], sizeof(JSValue) * rest);
            e->rejected_count--;
            return;
        }
        return;
    }
    if (e->rejected_count == e->rejected_capacity) {
        int32_t capacity = e->rejected_capacity ? e->rejected_capacity * 2 : 8;
        JSValue *rejected = realloc(e->rejected, sizeof(JSValue) * capacity);
        if (!rejected)
            return;
        e->rejected = rejected;
        JSValue *reasons = realloc(e->reasons, sizeof(JSValue) * capacity);
        if (!reasons)
            return;
        e->reasons = reasons;
        e->rejected_capacity = capacity;
    }
    e->rejected[e->rejected_count] = JS_DupValue(ctx, promise);
    e->reasons[e->rejected_count] = JS_DupValue(ctx, reason);
    e->rejected_count++;
}

static void discard_rejections(KiteEngine *e)
{
    for (int32_t i = 0; i < e->rejected_count; i++) {
        JS_FreeValue(e->ctx, e->rejected[i]);
        JS_FreeValue(e->ctx, e->reasons[i]);
    }
    e->rejected_count = 0;
}

/* Each host function carries one of these, so the host hears when it is collected. */
static void host_token_finalizer(JSRuntime *rt, JSValueConst val)
{
    KiteEngine *e = JS_GetRuntimeOpaque(rt);
    int32_t fn = (int32_t)(intptr_t)JS_GetOpaque(val, e->host_class) - 1;
    if (fn < 0)
        return;
    if (e->dead_count == e->dead_capacity) {
        int32_t capacity = e->dead_capacity ? e->dead_capacity * 2 : 16;
        int32_t *dead = realloc(e->dead, sizeof(int32_t) * capacity);
        if (!dead)
            return;
        e->dead = dead;
        e->dead_capacity = capacity;
    }
    e->dead[e->dead_count++] = fn;
}

static JSValue host_function(JSContext *ctx, JSValueConst this_val, int argc, JSValueConst *argv,
                             int magic, JSValueConst *data)
{
    KITEJS_HOST_FRAME();
    KiteEngine *e = engine_of(ctx);
    JSValueConst saved_this = e->cb_this;
    JSValueConst *saved_argv = e->cb_argv;
    int32_t saved_argc = e->cb_argc;
    e->cb_this = this_val;
    e->cb_argv = argv;
    e->cb_argc = argc;
    int32_t fn = (int32_t)(intptr_t)JS_GetOpaque(data[0], e->host_class) - 1;
    e->host_depth++;
    int32_t result = kite_host_call(e->id, fn, argc);
    e->host_depth--;
    e->cb_this = saved_this;
    e->cb_argv = saved_argv;
    e->cb_argc = saved_argc;
    if (result == -1)
        return throw_uncatchable(ctx, "the host threw");
    if (result < -1) {
        /* The host threw a value for the script to catch, at handle -2 - result. */
        int32_t h = -2 - result;
        JSValue thrown = JS_DupValue(ctx, at(e, h));
        kite_release(e, h);
        return JS_Throw(ctx, thrown);
    }
    JSValue v = JS_DupValue(ctx, at(e, result));
    kite_release(e, result);
    return v;
}

/* ---- Memory -------------------------------------------------------------------------------- */

/* QuickJS counts each block by its usable size when it allocates and when it frees it, and aborts
 * when the two differ. A libc may grow a live block: emmalloc, which zig 0.14 links on
 * wasm32-wasi, does so when it aligns the next one (#124). So every block keeps the size QuickJS
 * asked for in a header of its own, which also makes the count, and a memory limit, the same on
 * every platform. Keep this workaround until #124's upstream blocker is resolved; the standalone
 * reproducer and report are under tools/quickjs-emmalloc-repro. */
#define KITE_BLOCK_HEADER _Alignof(max_align_t)

static void *kite_block(void *raw, size_t size)
{
    if (!raw)
        return NULL;
    *(size_t *)raw = size;
    return (char *)raw + KITE_BLOCK_HEADER;
}

static void *kite_malloc(void *opaque, size_t size)
{
    (void)opaque;
    if (size > SIZE_MAX - KITE_BLOCK_HEADER)
        return NULL;
    return kite_block(malloc(size + KITE_BLOCK_HEADER), size);
}

static void *kite_calloc(void *opaque, size_t count, size_t size)
{
    (void)opaque;
    if (size != 0 && count > (SIZE_MAX - KITE_BLOCK_HEADER) / size)
        return NULL;
    return kite_block(calloc(1, count * size + KITE_BLOCK_HEADER), count * size);
}

static void kite_mfree(void *opaque, void *ptr)
{
    (void)opaque;
    if (ptr)
        free((char *)ptr - KITE_BLOCK_HEADER);
}

static void *kite_realloc(void *opaque, void *ptr, size_t size)
{
    if (!ptr)
        return kite_malloc(opaque, size);
    if (size > SIZE_MAX - KITE_BLOCK_HEADER)
        return NULL;
    return kite_block(realloc((char *)ptr - KITE_BLOCK_HEADER, size + KITE_BLOCK_HEADER), size);
}

static size_t kite_usable_size(const void *ptr)
{
    return ptr ? *(const size_t *)((const char *)ptr - KITE_BLOCK_HEADER) : 0;
}

static const JSMallocFunctions kite_malloc_functions = {
    kite_calloc, kite_malloc, kite_mfree, kite_realloc, kite_usable_size,
};

/* ---- Engines ------------------------------------------------------------------------------- */

KiteEngine *kite_new(int32_t id, double memory_limit, double stack_size, int32_t options)
{
    KiteEngine *e = calloc(1, sizeof(KiteEngine));
    if (!e)
        return NULL;
    e->id = id;
    JSRuntimeOptions runtime = {
        .version = JS_RUNTIME_OPTIONS_VERSION,
        .malloc_functions = &kite_malloc_functions,
        .realtime_clock = (options & KITE_OPT_CLOCK) ? now_hook : NULL,
        .timezone_offset = (options & KITE_OPT_TIME_ZONE) ? tz_offset_hook : NULL,
        .clock_opaque = e,
    };
    e->rt = JS_NewRuntime3(&runtime);
    if (!e->rt)
        goto fail;
    if (memory_limit > 0)
        JS_SetMemoryLimit(e->rt, (size_t)memory_limit);
#ifdef KITEJS_WASM_STACK_LIMIT
    /* Past this, the host's own stack can run out before QuickJS's check fires; see kitejs_config.h. */
    if (stack_size <= 0 || stack_size > KITEJS_WASM_STACK_LIMIT)
        stack_size = KITEJS_WASM_STACK_LIMIT;
#endif
    if (stack_size > 0) {
        e->max_stack = (size_t)stack_size;
        JS_SetMaxStackSize(e->rt, e->max_stack);
    }
    e->ctx = JS_NewContext(e->rt);
    if (!e->ctx)
        goto fail;
    e->resolve_module = JS_UNDEFINED;
    e->load_module = JS_UNDEFINED;
    JS_SetContextOpaque(e->ctx, e);
    JS_SetRuntimeOpaque(e->rt, e);
    JSClassDef host_token = { .class_name = "HostFunction", .finalizer = host_token_finalizer };
    JS_NewClassID(e->rt, &e->host_class);
    if (JS_NewClass(e->rt, e->host_class, &host_token) < 0)
        goto fail;
    JS_SetInterruptHandler(e->rt, interrupt_handler, e);
    e->ask_host = (options & KITE_OPT_INTERRUPT) != 0;
    if (options & KITE_OPT_REJECTIONS)
        JS_SetHostPromiseRejectionTracker(e->rt, rejection_tracker, e);

    /* The capacity is set once both arrays exist and are filled, so kite_free never reads a
     * slot of a table that a failed allocation left missing or unwritten. */
    int32_t capacity = 64;
    e->slots = js_malloc_rt(e->rt, sizeof(JSValue) * capacity);
    e->next = js_malloc_rt(e->rt, sizeof(int32_t) * capacity);
    if (!e->slots || !e->next)
        goto fail;
    e->free_head = -1;
    for (int32_t i = capacity - 1; i >= FIXED_HANDLES; i--) {
        e->slots[i] = JS_UNDEFINED;
        e->next[i] = e->free_head;
        e->free_head = i;
    }
    e->slots[KITE_UNDEFINED] = JS_UNDEFINED;
    e->slots[KITE_NULL] = JS_NULL;
    e->slots[KITE_TRUE] = JS_TRUE;
    e->slots[KITE_FALSE] = JS_FALSE;
    for (int32_t i = 0; i < FIXED_HANDLES; i++)
        e->next[i] = -3;
    e->capacity = capacity;
    return e;

fail:
    kite_free(e);
    return NULL;
}

void kite_free(KiteEngine *e)
{
    if (!e)
        return;
    kite_string_free(e);
    kite_bytes_free(e);
    if (e->ctx) {
        for (int32_t i = 0; i < e->argc; i++)
            JS_FreeValue(e->ctx, e->args[i]);
        for (int32_t i = FIXED_HANDLES; i < e->capacity; i++) {
            if (e->next[i] == -2)
                JS_FreeValue(e->ctx, e->slots[i]);
        }
        discard_rejections(e);
        JS_KiteDiscardPendingJobs(e->rt);
        JS_FreeValue(e->ctx, e->resolve_module);
        JS_FreeValue(e->ctx, e->load_module);
        JS_FreeContext(e->ctx);
    }
    if (e->rt) {
        js_free_rt(e->rt, e->slots);
        js_free_rt(e->rt, e->next);
        JS_FreeRuntime(e->rt);
    }
    free(e->args);
    free(e->dead);
    free(e->rejected);
    free(e->reasons);
    free(e);
}

/* The lowest address of the current thread's stack, or 0 when the platform cannot say. Read once
 * per thread: on the main thread of Linux it parses /proc/self/maps. */
#if defined(__APPLE__) || defined(__linux__)
static __thread uintptr_t kite_thread_stack_low;
static __thread int kite_thread_stack_known;

static uintptr_t kite_stack_low(void)
{
    if (!kite_thread_stack_known) {
        kite_thread_stack_known = 1;
#if defined(__APPLE__)
        pthread_t self = pthread_self();
        uintptr_t top = (uintptr_t)pthread_get_stackaddr_np(self);
        size_t size = pthread_get_stacksize_np(self);
        kite_thread_stack_low = top > size ? top - size : 0;
#else
        pthread_attr_t attr;
        if (pthread_getattr_np(pthread_self(), &attr) == 0) {
            void *addr = NULL;
            size_t size = 0;
            if (pthread_attr_getstack(&attr, &addr, &size) == 0)
                kite_thread_stack_low = (uintptr_t)addr;
            pthread_attr_destroy(&attr);
        }
#endif
    }
    return kite_thread_stack_low;
}
#else
static uintptr_t kite_stack_low(void)
{
    return 0;
}
#endif

/* What the host's own frames need below the deepest script frame: a host function the script
 * calls, and the RangeError itself. */
#define KITE_STACK_RESERVE (128 * 1024)

void kite_enter(KiteEngine *e)
{
    JS_UpdateStackTop(e->rt);
    /* A thread with less stack left than the limit, such as a secondary thread on Apple at
     * 512 KiB, would overflow before QuickJS throws its RangeError. Lower the limit to fit. */
    uintptr_t low = kite_stack_low();
    if (low != 0) {
        uintptr_t sp = (uintptr_t)__builtin_frame_address(0);
        size_t room = sp > low + KITE_STACK_RESERVE ? (size_t)(sp - low - KITE_STACK_RESERVE) : 1;
        size_t limit = e->max_stack != 0 && e->max_stack < room ? e->max_stack : room;
        JS_SetMaxStackSize(e->rt, limit);
    }
    e->stop_reason = KITE_STOP_NONE;
    e->out_of_memory = JS_KiteOutOfMemoryCount(e->rt);
}

void kite_set_budget(KiteEngine *e, double budget)
{
    JS_KiteResetInterruptSteps(e->ctx);
    e->has_budget = budget > 0;
    e->budget = budget;
}

void kite_ask_host(KiteEngine *e, int32_t ask)
{
    e->ask_host = ask != 0;
}

int32_t kite_stop_reason(KiteEngine *e)
{
    ran_out_of_memory(e);
    return e->stop_reason;
}

/* ---- Values -------------------------------------------------------------------------------- */

static int32_t type_of(KiteEngine *e, JSValueConst v)
{
    switch (JS_VALUE_GET_NORM_TAG(v)) {
    case JS_TAG_UNDEFINED:
        return KITE_TYPE_UNDEFINED;
    case JS_TAG_NULL:
        return KITE_TYPE_NULL;
    case JS_TAG_BOOL:
        return KITE_TYPE_BOOLEAN;
    case JS_TAG_INT:
    case JS_TAG_FLOAT64:
        return KITE_TYPE_NUMBER;
    case JS_TAG_SHORT_BIG_INT:
    case JS_TAG_BIG_INT:
        return KITE_TYPE_BIGINT;
    case JS_TAG_STRING:
    case JS_TAG_STRING_ROPE:
        /* A long concatenation is a rope until something flattens it; to a script it is a string. */
        return KITE_TYPE_STRING;
    case JS_TAG_SYMBOL:
        return KITE_TYPE_SYMBOL;
    case JS_TAG_OBJECT:
        if (JS_IsArray(v))
            return KITE_TYPE_ARRAY;
        if (JS_IsFunction(e->ctx, v))
            return KITE_TYPE_FUNCTION;
        {
            uint8_t *data;
            size_t length;
            if (JS_KiteGetViewedBytes(v, &data, &length))
                return KITE_TYPE_BYTES;
        }
        switch (JS_KiteGetContentKind(v)) {
        case JS_KITE_CONTENT_DATE:
            return KITE_TYPE_DATE;
        case JS_KITE_CONTENT_MAP:
            return KITE_TYPE_MAP;
        case JS_KITE_CONTENT_SET:
            return KITE_TYPE_SET;
        case JS_KITE_CONTENT_BOXED:
            return KITE_TYPE_BOXED;
        case JS_KITE_CONTENT_OPAQUE:
            return KITE_TYPE_OPAQUE;
        default:
            return KITE_TYPE_OBJECT;
        }
    default:
        /* What a script cannot see, such as the bytecode kite_compile makes. */
        return KITE_TYPE_OBJECT;
    }
}

int32_t kite_type(KiteEngine *e, int32_t h)
{
    return type_of(e, at(e, h));
}

double kite_number(KiteEngine *e, int32_t h)
{
    JSValueConst v = at(e, h);
    if (JS_VALUE_GET_TAG(v) == JS_TAG_BOOL)
        return JS_VALUE_GET_BOOL(v) ? 1 : 0;
    double d = 0;
    JS_ToFloat64(e->ctx, &d, v);
    return d;
}

const uint16_t *kite_string(KiteEngine *e, int32_t h)
{
    kite_string_free(e);
    size_t length = 0;
    e->string = JS_ToCStringLenUTF16(e->ctx, &length, at(e, h));
    e->string_length = e->string ? (int32_t)length : 0;
    return e->string;
}

int32_t kite_string_length(KiteEngine *e)
{
    return e->string_length;
}

void kite_string_free(KiteEngine *e)
{
    if (e->string) {
        JS_FreeCStringUTF16(e->ctx, e->string);
        e->string = NULL;
        e->string_length = 0;
    }
}

double kite_identity(KiteEngine *e, int32_t h)
{
    JSValueConst v = at(e, h);
    if (!JS_VALUE_HAS_REF_COUNT(v))
        return 0;
    /* Android on arm64 puts a tag in the top byte of a heap pointer. Without that byte an address
     * takes 56 bits at most, of which a double keeps every one, as the low bits are zero (#193). */
    return (double)((uint64_t)(uintptr_t)JS_VALUE_GET_PTR(v) & 0x00ffffffffffffffull);
}

int32_t kite_is_promise(KiteEngine *e, int32_t h)
{
    return JS_IsPromise(at(e, h));
}

int32_t kite_new_number(KiteEngine *e, double d)
{
    return keep(e, JS_NewFloat64(e->ctx, d));
}

int32_t kite_new_string(KiteEngine *e, const uint16_t *chars, int32_t length)
{
    JSValue s = JS_NewStringUTF16(e->ctx, chars, length);
    if (JS_IsException(s))
        return -1;
    return keep(e, s);
}

int32_t kite_new_object(KiteEngine *e)
{
    return answer(e, JS_NewObject(e->ctx));
}

int32_t kite_new_array(KiteEngine *e)
{
    return answer(e, JS_NewArray(e->ctx));
}

int32_t kite_new_bytes(KiteEngine *e, const uint8_t *bytes, int32_t length)
{
    return answer(e, JS_NewUint8ArrayCopy(e->ctx, bytes, (size_t)length));
}

const uint8_t *kite_view_bytes(KiteEngine *e, int32_t h)
{
    uint8_t *data;
    size_t length;
    kite_bytes_free(e);
    if (!JS_KiteGetViewedBytes(at(e, h), &data, &length))
        return NULL;
    if (length > INT32_MAX) {
        JS_ThrowRangeError(e->ctx, "the bytes are more than 2 GiB");
        return NULL;
    }
    /* One byte at least, so an empty view still answers a pointer. */
    uint8_t *copy = js_malloc(e->ctx, length ? length : 1);
    if (!copy)
        return NULL;
    if (length)
        memcpy(copy, data, length);
    e->bytes = copy;
    e->bytes_length = (int32_t)length;
    return copy;
}

int32_t kite_array_push(KiteEngine *e, int32_t array, int32_t value)
{
    int64_t length = 0;
    if (JS_GetLength(e->ctx, at(e, array), &length) < 0)
        return -1;
    return JS_DefinePropertyValueUint32(e->ctx, at(e, array), (uint32_t)length,
                                        JS_DupValue(e->ctx, at(e, value)), JS_PROP_C_W_E) < 0 ? -1 : 0;
}

/* The atom of a property name, or JS_ATOM_NULL when it threw. */
static JSAtom atom_of(KiteEngine *e, const uint16_t *key, int32_t key_length)
{
    JSValue name = JS_NewStringUTF16(e->ctx, key, key_length);
    if (JS_IsException(name))
        return JS_ATOM_NULL;
    JSAtom atom = JS_ValueToAtom(e->ctx, name);
    JS_FreeValue(e->ctx, name);
    return atom;
}

int32_t kite_object_put(KiteEngine *e, int32_t obj, const uint16_t *key, int32_t key_length, int32_t value)
{
    JSAtom atom = atom_of(e, key, key_length);
    if (atom == JS_ATOM_NULL)
        return -1;
    int r = JS_DefinePropertyValue(e->ctx, at(e, obj), atom, JS_DupValue(e->ctx, at(e, value)), JS_PROP_C_W_E);
    JS_FreeAtom(e->ctx, atom);
    return r < 0 ? -1 : 0;
}

int32_t kite_array_length(KiteEngine *e, int32_t array)
{
    int64_t length = 0;
    if (JS_GetLength(e->ctx, at(e, array), &length) < 0)
        return -1;
    if (length > INT32_MAX) {
        JS_ThrowRangeError(e->ctx, "the array is too long");
        return -1;
    }
    return (int32_t)length;
}

/* A hole runs no code, so each element counts as one step: a script can claim any length. */
static JSValue element_of(KiteEngine *e, int32_t array, uint32_t index)
{
    if (JS_KiteChargeStep(e->ctx))
        return JS_EXCEPTION;
    return JS_GetPropertyUint32(e->ctx, at(e, array), index);
}

int32_t kite_array_get(KiteEngine *e, int32_t array, int32_t index)
{
    return answer(e, element_of(e, array, (uint32_t)index));
}

int32_t kite_array_read(KiteEngine *e, int32_t array, int32_t start, int32_t count, double *out)
{
    for (int32_t i = 0; i < count; i++) {
        JSValue v = element_of(e, array, (uint32_t)start + (uint32_t)i);
        int32_t type = JS_IsException(v) ? -1 : type_of(e, v);
        double held = 0;
        if (type == KITE_TYPE_NUMBER) {
            JS_ToFloat64(e->ctx, &held, v);
        } else if (type == KITE_TYPE_BOOLEAN) {
            held = JS_VALUE_GET_BOOL(v) ? 1 : 0;
        } else if (type != KITE_TYPE_UNDEFINED && type != KITE_TYPE_NULL) {
            int32_t h = answer(e, v);
            if (h < 0) {
                while (i-- > 0) {
                    if (out[2 * i] >= KITE_TYPE_BIGINT)
                        kite_release(e, (int32_t)out[2 * i + 1]);
                }
                return -1;
            }
            held = h;
        }
        out[2 * i] = type;
        out[2 * i + 1] = held;
    }
    return count;
}

int32_t kite_get(KiteEngine *e, int32_t obj, const uint16_t *key, int32_t key_length)
{
    JSAtom atom = atom_of(e, key, key_length);
    if (atom == JS_ATOM_NULL)
        return -1;
    JSValue v = JS_GetProperty(e->ctx, at(e, obj), atom);
    JS_FreeAtom(e->ctx, atom);
    return answer(e, v);
}

static int32_t set_atom(KiteEngine *e, int32_t obj, JSAtom atom, int32_t value)
{
    if (atom == JS_ATOM_NULL)
        return -1;
    int r = JS_KiteSetPropertySloppy(e->ctx, at(e, obj), atom, JS_DupValue(e->ctx, at(e, value)));
    JS_FreeAtom(e->ctx, atom);
    return r < 0 ? -1 : 0;
}

int32_t kite_set(KiteEngine *e, int32_t obj, const uint16_t *key, int32_t key_length, int32_t value)
{
    return set_atom(e, obj, atom_of(e, key, key_length), value);
}

int32_t kite_set_index(KiteEngine *e, int32_t obj, int32_t index, int32_t value)
{
    return set_atom(e, obj, JS_NewAtomUInt32(e->ctx, (uint32_t)index), value);
}

int32_t kite_has(KiteEngine *e, int32_t obj, const uint16_t *key, int32_t key_length)
{
    JSAtom atom = atom_of(e, key, key_length);
    if (atom == JS_ATOM_NULL)
        return -1;
    int r = JS_HasProperty(e->ctx, at(e, obj), atom);
    JS_FreeAtom(e->ctx, atom);
    return r;
}

int32_t kite_delete(KiteEngine *e, int32_t obj, const uint16_t *key, int32_t key_length)
{
    JSAtom atom = atom_of(e, key, key_length);
    if (atom == JS_ATOM_NULL)
        return -1;
    int r = JS_DeleteProperty(e->ctx, at(e, obj), atom, 0);
    JS_FreeAtom(e->ctx, atom);
    return r;
}

int32_t kite_global(KiteEngine *e)
{
    return answer(e, JS_GetGlobalObject(e->ctx));
}

/* ---- Running ------------------------------------------------------------------------------- */

static JSValue compile_text(JSContext *ctx, JSValue text, const char *file, int flags)
{
    size_t length;
    /* UTF-8, not CESU-8: the lexer reads a pair written as two 3-byte halves as two code points,
     * so an identifier outside the Basic Multilingual Plane would not parse. A lone surrogate
     * still takes 3 bytes, so string literals keep it. */
    const char *utf8 = JS_ToCStringLen2(ctx, &length, text, false);
    JS_FreeValue(ctx, text);
    if (!utf8)
        return JS_EXCEPTION;
    JS_SetHostCompiles(JS_GetRuntime(ctx), true);
    JSValue compiled = JS_Eval(ctx, utf8, length, file, flags | JS_EVAL_FLAG_COMPILE_ONLY);
    JS_SetHostCompiles(JS_GetRuntime(ctx), false);
    JS_FreeCString(ctx, utf8);
    return compiled;
}

/* Compiles the module [text] as [file], with every module it imports, and answers it as a value. */
static JSValue compile_module(JSContext *ctx, JSValue text, const char *file, JSValueConst url)
{
    JSValue module = compile_text(ctx, text, file, JS_EVAL_TYPE_MODULE);
    if (JS_IsException(module))
        return module;
    JSValue meta = JS_GetImportMeta(ctx, JS_VALUE_GET_PTR(module));
    if (JS_IsException(meta) ||
        JS_DefinePropertyValueStr(ctx, meta, "url", JS_DupValue(ctx, url), JS_PROP_C_W_E) < 0) {
        JS_FreeValue(ctx, meta);
        JS_FreeValue(ctx, module);
        return JS_EXCEPTION;
    }
    JS_FreeValue(ctx, meta);
    return module;
}

/* The name of the module that [specifier] means in [referrer], from the host. */
static char *resolve_module(JSContext *ctx, const char *referrer, const char *specifier, void *opaque)
{
    KiteEngine *e = opaque;
    JSValue args[2] = { JS_NewString(ctx, specifier), JS_NewString(ctx, referrer) };
    JSValue name = JS_EXCEPTION;
    if (!JS_IsException(args[0]) && !JS_IsException(args[1]))
        name = JS_Call(ctx, e->resolve_module, JS_UNDEFINED, 2, (JSValueConst *)args);
    JS_FreeValue(ctx, args[0]);
    JS_FreeValue(ctx, args[1]);
    if (JS_IsException(name))
        return NULL;
    const char *utf8 = JS_ToCString(ctx, name);
    JS_FreeValue(ctx, name);
    if (!utf8)
        return NULL;
    char *out = js_strdup(ctx, utf8);
    JS_FreeCString(ctx, utf8);
    return out;
}

/* The module [name], whose text and url the host answers in an array, or undefined for none. */
static JSModuleDef *load_module(JSContext *ctx, const char *name, void *opaque, JSValueConst attributes)
{
    KiteEngine *e = opaque;
    JSValue arg = JS_NewString(ctx, name);
    if (JS_IsException(arg))
        return NULL;
    JSValue found = JS_Call(ctx, e->load_module, JS_UNDEFINED, 1, (JSValueConst *)&arg);
    JS_FreeValue(ctx, arg);
    if (JS_IsException(found))
        return NULL;
    /* The host can have run a module that loaded this one, which must not run twice. */
    JSModuleDef *loaded = JS_FindLoadedModule(ctx, name, attributes);
    if (loaded || JS_HasException(ctx)) {
        JS_FreeValue(ctx, found);
        return loaded;
    }
    if (!JS_IsObject(found)) {
        JS_FreeValue(ctx, found);
        JS_ThrowReferenceError(ctx, "could not load module '%s'", name);
        return NULL;
    }
    JSValue text = JS_GetPropertyUint32(ctx, found, 0);
    JSValue url = JS_GetPropertyUint32(ctx, found, 1);
    JS_FreeValue(ctx, found);
    JSValue module = JS_EXCEPTION;
    if (JS_IsException(url))
        JS_FreeValue(ctx, text);
    else if (!JS_IsException(text))
        module = compile_module(ctx, text, name, url);
    JS_FreeValue(ctx, url);
    if (JS_IsException(module))
        return NULL;
    /* The context keeps every module, so this reference can go. */
    JSModuleDef *def = JS_VALUE_GET_PTR(module);
    JS_FreeValue(ctx, module);
    return def;
}

/* No attribute is supported: a module that `with { type: 'json' }` asks for must not run as code. */
static int check_import_attributes(JSContext *ctx, void *opaque, JSValueConst attributes)
{
    JSPropertyEnum *names;
    uint32_t count;
    if (JS_GetOwnPropertyNames(ctx, &names, &count, attributes, JS_GPN_STRING_MASK) < 0)
        return -1;
    JS_FreePropertyEnum(ctx, names, count);
    if (count == 0)
        return 0;
    JS_ThrowTypeError(ctx, "import attributes are not supported");
    return -1;
}

void kite_set_module_loader(KiteEngine *e, int32_t resolve, int32_t load)
{
    e->resolve_module = JS_DupValue(e->ctx, at(e, resolve));
    e->load_module = JS_DupValue(e->ctx, at(e, load));
    JS_SetModuleLoaderFunc2(e->rt, resolve_module, load_module, check_import_attributes, e);
}

int32_t kite_compile_module(KiteEngine *e, int32_t source, int32_t file, int32_t url)
{
    const char *name = JS_ToCString(e->ctx, at(e, file));
    if (!name)
        return -1;
    JSValue module = compile_module(e->ctx, JS_DupValue(e->ctx, at(e, source)), name, at(e, url));
    JS_FreeCString(e->ctx, name);
    return answer(e, module);
}

int32_t kite_module_namespace(KiteEngine *e, int32_t module, int32_t promise)
{
    JSContext *ctx = e->ctx;
    if (JS_PromiseState(ctx, at(e, promise)) == JS_PROMISE_REJECTED) {
        JS_Throw(ctx, JS_PromiseResult(ctx, at(e, promise)));
        return -1;
    }
    return answer(e, JS_GetModuleNamespace(ctx, JS_VALUE_GET_PTR(at(e, module))));
}

int32_t kite_compile(KiteEngine *e, const uint16_t *source, int32_t length,
                     const uint16_t *file, int32_t file_length)
{
    JSContext *ctx = e->ctx;
    JSValue text = JS_NewStringUTF16(ctx, source, length);
    if (JS_IsException(text))
        return -1;
    JSValue name = JS_NewStringUTF16(ctx, file, file_length);
    if (JS_IsException(name)) {
        JS_FreeValue(ctx, text);
        return -1;
    }
    const char *file_utf8 = JS_ToCString(ctx, name);
    JS_FreeValue(ctx, name);
    if (!file_utf8) {
        JS_FreeValue(ctx, text);
        return -1;
    }
    /* The functions of the prelude are built-ins to a script, so they print as such. */
    JS_SetDropSource(e->rt, !strcmp(file_utf8, "kitejs:prelude"));
    JSValue compiled = compile_text(ctx, text, file_utf8, JS_EVAL_TYPE_GLOBAL);
    JS_SetDropSource(e->rt, false);
    JS_FreeCString(ctx, file_utf8);
    return answer(e, compiled);
}

const uint8_t *kite_write_script(KiteEngine *e, int32_t compiled)
{
    kite_bytes_free(e);
    size_t length = 0;
    uint8_t *bytes = JS_WriteObject(e->ctx, &length, at(e, compiled), JS_WRITE_OBJ_BYTECODE);
    if (!bytes)
        return NULL;
    if (length > INT32_MAX) {
        js_free(e->ctx, bytes);
        JS_ThrowRangeError(e->ctx, "the bytecode is larger than 2 GiB");
        return NULL;
    }
    e->bytes = bytes;
    e->bytes_length = (int32_t)length;
    return bytes;
}

int32_t kite_bytes_length(KiteEngine *e)
{
    return e->bytes_length;
}

void kite_bytes_free(KiteEngine *e)
{
    if (e->bytes) {
        js_free(e->ctx, e->bytes);
        e->bytes = NULL;
        e->bytes_length = 0;
    }
}

int32_t kite_read_script(KiteEngine *e, const uint8_t *bytes, int32_t length)
{
    JSValue v = JS_ReadObject(e->ctx, bytes, (size_t)length, JS_READ_OBJ_BYTECODE);
    if (JS_IsException(v))
        return -1;
    /* Only global code that kite_compile made runs; any other value is not a script. */
    if (JS_VALUE_GET_TAG(v) != JS_TAG_FUNCTION_BYTECODE) {
        JS_FreeValue(e->ctx, v);
        JS_ThrowTypeError(e->ctx, "the bytes are not the bytecode of a script");
        return -1;
    }
    return keep(e, v);
}

int32_t kite_run(KiteEngine *e, int32_t compiled)
{
    return answer(e, JS_EvalFunction(e->ctx, JS_DupValue(e->ctx, at(e, compiled))));
}

void kite_push_arg(KiteEngine *e, int32_t h)
{
    if (e->argc == e->args_capacity) {
        int32_t capacity = e->args_capacity ? e->args_capacity * 2 : 8;
        JSValue *args = realloc(e->args, sizeof(JSValue) * capacity);
        if (!args) {
            /* The call these arguments are for then fails, rather than run with one missing. */
            e->args_lost = 1;
            return;
        }
        e->args = args;
        e->args_capacity = capacity;
    }
    e->args[e->argc++] = JS_DupValue(e->ctx, at(e, h));
}

/* Takes the pushed arguments, leaving the list empty for a call they might make, or answers -1
 * when they do not fit in memory. */
static int32_t take_args(KiteEngine *e, JSValue **argv)
{
    int32_t argc = e->argc;
    int lost = e->args_lost;
    *argv = NULL;
    e->argc = 0;
    e->args_lost = 0;
    if (argc > 0 && !lost)
        *argv = malloc(sizeof(JSValue) * argc);
    if (lost || (argc > 0 && !*argv)) {
        for (int32_t i = 0; i < argc; i++)
            JS_FreeValue(e->ctx, e->args[i]);
        return -1;
    }
    if (argc > 0)
        memcpy(*argv, e->args, sizeof(JSValue) * argc);
    return argc;
}

static void free_args(KiteEngine *e, JSValue *argv, int32_t argc)
{
    for (int32_t i = 0; i < argc; i++)
        JS_FreeValue(e->ctx, argv[i]);
    free(argv);
}

int32_t kite_call(KiteEngine *e, int32_t fn, int32_t self)
{
    JSValue *argv;
    int32_t argc = take_args(e, &argv);
    if (argc < 0) {
        JS_ThrowOutOfMemory(e->ctx);
        return -1;
    }
    JSValue result = JS_Call(e->ctx, at(e, fn), at(e, self), argc, (JSValueConst *)argv);
    free_args(e, argv, argc);
    return answer(e, result);
}

int32_t kite_construct(KiteEngine *e, int32_t fn)
{
    JSValue *argv;
    int32_t argc = take_args(e, &argv);
    if (argc < 0) {
        JS_ThrowOutOfMemory(e->ctx);
        return -1;
    }
    JSValue result = JS_CallConstructor(e->ctx, at(e, fn), argc, (JSValueConst *)argv);
    free_args(e, argv, argc);
    return answer(e, result);
}

int32_t kite_drain(KiteEngine *e)
{
    JSContext *ctx;
    for (;;) {
        int r = JS_ExecutePendingJob(e->rt, &ctx);
        if (r == 0)
            return 0;
        if (r < 0)
            return -1;
    }
}

void kite_discard_jobs(KiteEngine *e)
{
    JS_KiteDiscardPendingJobs(e->rt);
    discard_rejections(e);
}

int32_t kite_take_rejection(KiteEngine *e)
{
    if (e->rejected_count == 0)
        return -1;
    JS_FreeValue(e->ctx, e->rejected[0]);
    JSValue reason = e->reasons[0];
    int32_t rest = e->rejected_count - 1;
    memmove(&e->rejected[0], &e->rejected[1], sizeof(JSValue) * rest);
    memmove(&e->reasons[0], &e->reasons[1], sizeof(JSValue) * rest);
    e->rejected_count--;
    int32_t h = keep(e, reason);
    if (h < 0)
        JS_FreeValue(e->ctx, JS_GetException(e->ctx));
    return h;
}

int32_t kite_exception(KiteEngine *e)
{
    JSValue error = JS_GetException(e->ctx);
    /* The host has it now; a script that sees it again may catch it. */
    JS_ClearUncatchableError(e->ctx, error);
    int32_t h = keep(e, error);
    if (h >= 0)
        return h;
    /* No room for it: the stop reason says so, and nothing may stay pending. */
    JS_FreeValue(e->ctx, JS_GetException(e->ctx));
    return KITE_UNDEFINED;
}

/* What the prelude watches a promise with: the reactions of `then`, without what `then` looks up
 * on the promise, which a script can change. */
static JSValue promise_then(JSContext *ctx, JSValueConst this_val, int argc, JSValueConst *argv)
{
    JSValue promise = JS_PromiseThen(ctx, argv[0], argv[1], argv[2]);
    if (JS_IsException(promise))
        return promise;
    JS_FreeValue(ctx, promise);
    return JS_UNDEFINED;
}

static JSValue type_number(JSContext *ctx, JSValueConst this_val, int argc, JSValueConst *argv)
{
    return JS_NewInt32(ctx, type_of((KiteEngine *)JS_GetContextOpaque(ctx), argv[0]));
}

int32_t kite_new_natives(KiteEngine *e)
{
    JSContext *ctx = e->ctx;
    JSValue list = JS_NewArray(ctx);
    if (JS_IsException(list))
        return -1;
    if (JS_SetPropertyUint32(ctx, list, 0, JS_NewCFunction(ctx, promise_then, "", 3)) < 0 ||
        JS_SetPropertyUint32(ctx, list, 1, JS_NewCFunction(ctx, type_number, "", 1)) < 0) {
        JS_FreeValue(ctx, list);
        return -1;
    }
    return answer(e, list);
}

int32_t kite_new_function(KiteEngine *e, int32_t fn, const uint16_t *name, int32_t name_length, int32_t arity)
{
    JSContext *ctx = e->ctx;
    JSValue text = JS_NewStringUTF16(ctx, name, name_length);
    if (JS_IsException(text))
        return -1;
    const char *utf8 = JS_ToCString(ctx, text);
    if (!utf8) {
        JS_FreeValue(ctx, text);
        return -1;
    }
    JSValue token = JS_NewObjectClass(ctx, e->host_class);
    if (JS_IsException(token)) {
        JS_FreeCString(ctx, utf8);
        JS_FreeValue(ctx, text);
        return -1;
    }
    JS_SetOpaque(token, (void *)(intptr_t)(fn + 1));
    JSValue f = JS_NewCFunctionData2(ctx, host_function, utf8, arity, 0, 1, (JSValueConst *)&token);
    JS_FreeValue(ctx, token);
    JS_FreeCString(ctx, utf8);
    /* The C name ends at the first NUL, so a name that holds one is set again from the string. */
    bool has_nul = false;
    for (int32_t i = 0; i < name_length; i++) {
        if (name[i] == 0) {
            has_nul = true;
            break;
        }
    }
    if (has_nul && !JS_IsException(f)) {
        if (JS_DefinePropertyValueStr(ctx, f, "name", text, JS_PROP_CONFIGURABLE) < 0) {
            JS_FreeValue(ctx, f);
            return -1;
        }
    } else {
        JS_FreeValue(ctx, text);
    }
    return answer(e, f);
}

int32_t kite_dead_function(KiteEngine *e)
{
    if (e->dead_count == 0)
        return -1;
    return e->dead[--e->dead_count];
}

int32_t kite_cb_this(KiteEngine *e)
{
    return keep(e, JS_DupValue(e->ctx, e->cb_this));
}

int32_t kite_cb_arg(KiteEngine *e, int32_t index)
{
    if (index < 0 || index >= e->cb_argc)
        return KITE_UNDEFINED;
    return keep(e, JS_DupValue(e->ctx, e->cb_argv[index]));
}

/* ---- Memory -------------------------------------------------------------------------------- */

void *kite_alloc(int32_t size)
{
    return malloc(size > 0 ? (size_t)size : 1);
}

void kite_dealloc(void *ptr)
{
    free(ptr);
}

const char *kite_version(void)
{
    static char version[32];
    if (!version[0]) {
        const char *v = JS_GetVersion();
        strcpy(version, "QuickJS-ng ");
        strncat(version, v, sizeof(version) - strlen(version) - 1);
    }
    return version;
}
