/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

/*
 * Compiles small sources with one allocation failing, for every allocation the compile makes, and
 * with every later one failing too. Each compile has its own process, so that a crash is counted
 * and the next one still runs. A compile that fails has to say that the memory ran out. One failed
 * allocation can also go without notice, as a table that did not grow is only slower.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

#include "../kitejs_quickjs.h"

static long until_failure = -1; /* allocations that still succeed, or -1 when none fails */
static int only_one, failed;

static int must_fail(void)
{
    if (until_failure < 0 || until_failure-- > 0)
        return 0;
    failed = 1;
    until_failure = only_one ? -1 : 0;
    return 1;
}

void *test_malloc(size_t size) { return must_fail() ? NULL : malloc(size); }
void *test_calloc(size_t count, size_t size) { return must_fail() ? NULL : calloc(count, size); }
void *test_realloc(void *ptr, size_t size) { return must_fail() ? NULL : realloc(ptr, size); }

static int32_t host_call(int32_t engine, int32_t fn, int32_t argc) { return -1; }
static int32_t host_interrupt(int32_t engine) { return 0; }
static double host_now(int32_t engine) { return 0; }
static int32_t host_tz_offset(int32_t engine, double time) { return 0; }

/* What a compile exits with. */
enum { NONE_FAILED, OUT_OF_MEMORY, COMPILED, OTHER_ERROR };

/* A source that starts with "module:" is compiled as a module. */
static void compile(const char *code, long at)
{
    int is_module = !strncmp(code, "module:", 7);
    code += is_module ? 7 : 0;
    uint16_t file[] = { 't' }, *source = malloc((strlen(code) + 1) * sizeof(*source));
    int32_t length = 0;
    for (const char *c = code; *c; c++)
        source[length++] = (uint16_t)*c;
    KiteEngine *e = kite_new(1, 0, 0, 0);
    kite_enter(e);
    int32_t text = kite_new_string(e, source, length), name = kite_new_string(e, file, 1);
    until_failure = at;
    int32_t script = is_module ? kite_compile_module(e, text, name, name) : kite_compile(e, source, length, file, 1);
    until_failure = -1;
    int result = script >= 0 ? COMPILED : kite_stop_reason(e) == KITE_STOP_MEMORY ? OUT_OF_MEMORY : OTHER_ERROR;
    kite_release(e, script < 0 ? kite_exception(e) : script);
    kite_release(e, text);
    kite_release(e, name);
    kite_free(e);
    free(source);
    exit(failed ? result : NONE_FAILED);
}

int main(void)
{
    static const char *const sources[] = {
        "function f(a,b=1,...c){if(a)return b+c[0];else a=b*2;for(let i=0;i<9;i++){f(()=>i)}return a?b:c}",
        "for(const [k,v] of o){f(k,v);continue}for(let k in o){if(k)break;(()=>k)}",
        "function f(){try{g()}catch(e){h(e)}try{g()}catch({a,b}){return a}finally{h()}}",
        "class A extends B{#x=1;static s=2;static{f()}get x(){return this.#x}set x(v){this.#x=v}static async *g(){yield* 1}has(o){return #x in o}}",
        "class A{}var b=class{constructor(){new.target}};",
        "switch(a){case 1:let q=1;(()=>q);break;default:f();case 2:g()}",
        "a:while(1){do{if(x)continue a;break a}while(y)}with(o){z=1;f();delete z;z++}",
        "var {a,b:{c=1},...d}=o,[e,,f=2,...g]=h;({a,b:[c]}=o);a?" "?=b;a.b||=c;a?.b?.[c]?.(d)",
        "async function f(){for await(const x of y)await x;await using r=q();using s=t}",
        "function*g(){const x=yield 1;try{yield*g()}finally{yield 2}}var t=`a${b}c${d}`,u=t`x${1}y`;",
        "var r=/a(?<n>b|c)*[d-f]{2,3}(?=x)\\u{61}/u,s=/[\\p{L}--[a-z]]/v;",
        "function f(a){arguments[0]=1;eval('a');return typeof q}var o={a,b(){super.x},get c(){return 1},[d]:2,__proto__:e,'f':1n};",
        "'use strict';let x=1;{let x=2;function y(){return x}}function z(){return x+y+123456789012345678901234567890n}",
        "function f(){'use strict';typeof a==='undefined';var s='';s+='';return 1}",
        "(function(){'use strict';let a=1;{let b=2;eval('y')}})()",
        "class P{#a;#m(){return this.#a}get #z(){return 1}static #s(){}}class Q{#m(){}}",
        "/(?<year>\\d{4})-(?<m>\\d\\d)|(?<year>x)[^\\w\\S]/v",
        "module:import d,{a,b as c} from 't';import * as n from 't';export default function(){a();c.d;q=>n[c]}export class K extends a{#x=1;m(){return c(this.#x)}}export {d as 'e'};export * from 't';let t=await d;",
        "module:'use strict';import {a,b} from 't';export let v=()=>{a=1;b++;v=2;return ()=>typeof b};with_=eval('a')",
    };
    int crashes = 0, wrong = 0, compiled = 0, total = 0;

    for (only_one = 0; only_one < 2; only_one++) {
        for (size_t kind = 0; kind < sizeof(sources) / sizeof(*sources); kind++) {
            for (long at = 0;; at++) {
                int status;
                fflush(stdout); /* or each child prints it again */
                pid_t child = fork();
                if (child == 0)
                    compile(sources[kind], at);
                waitpid(child, &status, 0);
                if (WIFEXITED(status) && WEXITSTATUS(status) == 0)
                    break;
                total++;
                int result = WIFEXITED(status) ? WEXITSTATUS(status) : -1;
                if (result == COMPILED) {
                    compiled++;
                } else if (result == OTHER_ERROR) {
                    wrong++;
                    printf("wrong error: source %zu, allocation %ld, %s\n", kind, at, only_one ? "one" : "all later");
                } else if (result != OUT_OF_MEMORY) {
                    crashes++;
                    printf("crashed: source %zu, allocation %ld, %s\n", kind, at, only_one ? "one" : "all later");
                }
            }
        }
    }
    printf("%d compiles with a failed allocation, %d compiled, %d gave another error, %d crashed\n", total, compiled, wrong, crashes);
    return total == 0 || crashes != 0 || wrong != 0;
}
