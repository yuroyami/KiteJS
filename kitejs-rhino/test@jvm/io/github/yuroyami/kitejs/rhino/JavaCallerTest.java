/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino;

import static org.junit.Assert.assertEquals;

import io.github.yuroyami.kitejs.api.HostBinding;
import io.github.yuroyami.kitejs.api.JsIteration;
import io.github.yuroyami.kitejs.api.JsIterator;
import io.github.yuroyami.kitejs.api.JsObject;
import io.github.yuroyami.kitejs.api.KiteJs;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** What a Java program writes to use the API, which has to compile without a default argument or a Unit spelled out. */
public class JavaCallerTest {

    @Test
    public void javaOpensAnEngineBindsAFunctionAndRunsAScript() {
        try (KiteJs js = KiteJs.open(Rhino.INSTANCE)) {
            assertEquals(2.0, js.evaluate("1 + 1").asDouble(), 0.0);
            assertEquals("a", js.compile("'a'").run().asString());
            HostBinding.function(js.getGlobal(), "twice", args -> args.get(0).asDouble() * 2);
            assertEquals(6.0, js.evaluate("twice(3)").asDouble(), 0.0);
            JsObject app = HostBinding.obj(js.getGlobal(), "app");
            HostBinding.property(app, "name", "kite");
            HostBinding.getter(app, "size", () -> 4);
            assertEquals("kite4", js.evaluate("app.name + app.size").asString());
            List<String> seen = new ArrayList<>();
            JsIterator values = JsIteration.iterator(js.evaluate("[1, 'b']").asObject());
            while (values.hasNext()) seen.add(values.next().toString());
            assertEquals(List.of("1", "b"), seen);
        }
    }

    @Test
    public void javaConfiguresAnEngineWithoutAUnit() {
        try (KiteJs js = KiteJs.open(Rhino.INSTANCE, config -> config.setClock(() -> 5.0))) {
            assertEquals(5.0, js.evaluate("Date.now()").asDouble(), 0.0);
        }
    }
}
