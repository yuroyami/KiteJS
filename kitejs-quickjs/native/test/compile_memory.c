/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

/*
 * Compiles sources under many memory limits, so that the memory runs out in every part of the
 * compiler, and checks that each compile answers a script or a stop for lack of memory.
 */

#include <stdio.h>
#include <stdlib.h>

#include "../kitejs_quickjs.h"

enum { LINES = 5000 };

static int32_t host_call(int32_t engine, int32_t fn, int32_t argc) { return -1; }
static int32_t host_interrupt(int32_t engine) { return 0; }
static double host_now(int32_t engine) { return 0; }
static int32_t host_tz_offset(int32_t engine, double time) { return 0; }

int main(void)
{
    static const char *const lines[] = {
        "x.p(1,'k',y[2]);\n", "f(a,b,c.d,1+2);\n", "if(q)z=w+1-u*2;\n", "{let a=1;(()=>a)}\n",
        "for(let i=0;i<1;i++){f(i)}\n", "for(let k in o){f(k)}\n", "try{f()}catch(e){g(e)}\n",
    };
    uint16_t file[] = { 't' };
    int stopped = 0, wrong = 0;

    kite_set_host(host_call, host_interrupt, host_now, host_tz_offset);
    for (size_t kind = 0; kind < sizeof(lines) / sizeof(*lines); kind++) {
        uint16_t *source = malloc(LINES * 32 * sizeof(*source));
        int32_t length = 0;
        for (int i = 0; i < LINES; i++) {
            for (const char *c = lines[kind]; *c; c++)
                source[length++] = (uint16_t)*c;
        }
        for (int kilobytes = 500; kilobytes < 4000; kilobytes += 97) {
            KiteEngine *e = kite_new(1, kilobytes * 1024.0, 0, 0);
            if (!e)
                continue;
            kite_enter(e);
            int32_t script = kite_compile(e, source, length, file, 1);
            if (script < 0) {
                kite_release(e, kite_exception(e));
                stopped++;
                wrong += kite_stop_reason(e) != KITE_STOP_MEMORY;
            }
            kite_release(e, script);
            kite_free(e);
        }
        free(source);
    }
    printf("%d compiles ran out of memory, %d answered something else\n", stopped, wrong);
    return stopped == 0 || wrong != 0;
}
