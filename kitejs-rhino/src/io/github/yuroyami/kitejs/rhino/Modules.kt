/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/** The modules of one [realm] by name, and what loads them. */
internal class Modules(private val realm: ScriptableObject) {

    private val modules = HashMap<String, ModuleRecord>()

    /** The next [ModuleRecord.asyncOrder]. */
    var nextAsyncOrder: Int = 1

    /**
     * The module [name] with everything it imports, all of it read and parsed. [source] is its text
     * when the host has it at hand, and then it takes the place of a module of that name. A failure
     * leaves none of the modules it read behind, so a later import can try again.
     * A parse error is a `SyntaxError` object, or an exception with the position when the host has [source].
     */
    fun load(cx: Context, name: String, source: String? = null): ModuleRecord {
        if (source == null) modules[name]?.let { if (it.isLoaded) return it }
        val previous = modules[name]
        val added = ArrayList<ModuleRecord>()
        try {
            val root = modules[name].takeIf { source == null } ?: read(cx, name, source, source == null, added)
            // The loader can import a module that is still being loaded here, and then finishes it.
            val graph = linkedSetOf(root)
            val pending = arrayListOf(root)
            var next = 0
            while (next < pending.size) {
                val module = pending[next++]
                if (module.isLoaded) continue
                for (request in module.requests) {
                    val requestedName = resolve(cx, request, module.name)
                    val requested = modules[requestedName] ?: read(cx, requestedName, null, source == null, added)
                    module.requested[request] = requested
                    if (graph.add(requested)) pending.add(requested)
                }
            }
            for (module in graph) module.isLoaded = true
            return root
        } catch (e: Throwable) {
            for (module in added) modules.remove(module.name)
            if (previous != null) modules[name] = previous
            throw e
        }
    }

    private fun read(cx: Context, name: String, source: String?, forScript: Boolean, added: MutableList<ModuleRecord>): ModuleRecord {
        val text = source ?: cx.moduleHost?.load(name)
            ?: throw ScriptRuntime.constructError("ReferenceError", ScriptRuntime.getMessageById("msg.module.load", name))
        // A host can make modules without end, so each one counts toward the budget.
        cx.addInstructionCount(READ_COST + text.length)
        if (source == null) modules[name]?.let { return it }
        val syntax = ModuleSyntax()
        val module = ModuleRecord(name, syntax, cx.compileModule(text, name, syntax, forScript), realm)
        modules[name] = module
        added.add(module)
        return module
    }

    private fun resolve(cx: Context, specifier: String, referrer: String): String = cx.moduleHost?.resolve(specifier, referrer) ?: specifier

    /** Runs the module [name] with the text [source], and what it imports. */
    fun evaluate(cx: Context, name: String, source: String): Pair<ModuleRecord, NativePromise> {
        val module = load(cx, name, source)
        module.link(cx)
        return module to module.evaluate(cx)
    }

    companion object {
        private const val READ_COST = 100

        /**
         * `import(specifier, options)` (ECMAScript 2020, 13.3.10.1). The module is read here, but it
         * runs from the microtask queue, as it does when a host reads it in the background.
         */
        fun importDynamically(cx: Context, scope: Scriptable, referrer: String?, specifier: Any?, options: Any?): Any {
            val realm = ScriptableObject.getTopLevelScope(scope) as ScriptableObject
            val promise = NativePromise.newIntrinsic(cx, realm)
            fun reject(c: Context, e: RhinoException) = promise.rejectFromEngine(c, realm, NativePromise.errorValue(c, realm, e))
            val modules = ModuleRecord.registryOf(realm)
            val module = try {
                val request = ScriptRuntime.toString(specifier)
                checkOptions(cx, options)
                modules.load(cx, modules.resolve(cx, request, referrer ?: ""))
            } catch (e: RhinoException) {
                reject(cx, e)
                return promise
            }
            val run = NativeAsyncGenerator.HostReaction(realm, true) { c, _ ->
                try {
                    module.link(c)
                    NativePromise.await(
                        c, realm, module.evaluate(c),
                        NativeAsyncGenerator.HostReaction(realm, true) { c2, _ -> promise.resolveFromEngine(c2, realm, module.namespace(c2)) },
                        NativeAsyncGenerator.HostReaction(realm, true) { c2, reason -> promise.rejectFromEngine(c2, realm, reason) },
                    )
                } catch (e: RhinoException) {
                    reject(c, e)
                }
            }
            val loaded = NativePromise.newIntrinsic(cx, realm)
            loaded.resolveFromEngine(cx, realm, Undefined.instance)
            NativePromise.await(cx, realm, loaded, run, run)
            return promise
        }

        /** The import attributes in [options], none of which is supported. */
        private fun checkOptions(cx: Context, options: Any?) {
            if (Undefined.isUndefined(options)) return
            if (!ScriptRuntime.isObject(options)) throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(options))
            val attributes = ScriptableObject.getProperty(options as Scriptable, "with")
            if (attributes === Scriptable.NOT_FOUND || Undefined.isUndefined(attributes)) return
            if (!ScriptRuntime.isObject(attributes)) throw ScriptRuntime.typeErrorById("msg.arg.not.object", ScriptRuntime.typeOf(attributes))
            for (key in (attributes as Scriptable).getIds()) {
                if (ScriptRuntime.getObjectElem(attributes, key, cx, attributes) !is CharSequence) throw ScriptRuntime.typeErrorById("msg.not.a.string")
                throw ScriptRuntime.typeErrorById("msg.import.attribute", key.toString())
            }
        }
    }
}
