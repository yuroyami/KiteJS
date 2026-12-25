/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/** What the host tells the engine about modules. */
internal interface ModuleHost {
    /** The name of the module that [specifier] means in the module or script [referrer]. */
    fun resolve(specifier: String, referrer: String): String

    /** The source of the module [name], or null when there is none. */
    fun load(name: String): String?
}

/**
 * One module of a realm: a Cyclic Module Record and a Source Text Module Record of ECMA-262, 16.2.1.5
 * and 16.2.1.6. The names below are the spec's. The module's scope is the activation of the
 * function [Parser.parseModule] makes of it, and the names it imports are in a scope around that.
 */
internal class ModuleRecord(val name: String, private val syntax: ModuleSyntax, private val script: Script, private val realm: ScriptableObject) {

    private enum class Status { UNLINKED, LINKING, LINKED, EVALUATING, EVALUATING_ASYNC, EVALUATED }

    private class Failure(val value: Any?, val cause: RhinoException? = null)

    /** The modules behind [ModuleSyntax.requests], once they are loaded. */
    val requested = LinkedHashMap<String, ModuleRecord>()

    val requests: Collection<String> get() = syntax.requests

    /** Whether every module this one leads to is in [requested], and so for each of those. */
    var isLoaded = false

    private var status = Status.UNLINKED
    private var failure: Failure? = null
    /** What to throw for the failure of this module, with the script stack when there is one, or null. */
    val thrown: RhinoException? get() = failure?.let { it.cause ?: JavaScriptException(it.value, null, 0) }

    private var dfsIndex = 0
    private var dfsAncestorIndex = 0
    private var cycleRoot: ModuleRecord? = null
    private var topLevelCapability: NativePromise? = null
    private val asyncParentModules = ArrayList<ModuleRecord>()
    private var pendingAsyncDependencies = 0

    /** When the module began to wait among all that do, or 0 when it never has. */
    private var asyncOrder = 0
    private var asyncDone = false

    private var environment: Scriptable? = null
    private var body: Any? = null
    private var namespaceObject: ModuleNamespace? = null
    private var metaObject: Scriptable? = null

    // ---- Exports --------------------------------------------------------------------------------

    /** A binding of [module], or its namespace object when [name] is null. */
    class ResolvedBinding(val module: ModuleRecord, val name: String?) {
        fun isSameAs(other: ResolvedBinding): Boolean = module === other.module && name == other.name

        /** The value, or [UniqueTag.UNINITIALIZED] for a binding in its dead zone. */
        fun read(cx: Context): Any? {
            if (name == null) return module.namespace(cx)
            val scope = module.environment ?: return UniqueTag.UNINITIALIZED
            return scope.get(name, scope)
        }
    }

    /** What [resolveExport] found: a binding, nothing, or two different ones. */
    class Resolution(val binding: ResolvedBinding?, val isAmbiguous: Boolean)

    private fun exportedNames(visited: MutableSet<ModuleRecord>, into: MutableSet<String>, isStar: Boolean, depth: Int) {
        if (!visited.add(this)) return
        checkDepth(Context.getContext(), depth)
        for (name in syntax.localExports.keys + syntax.indirectExports.keys) if (!isStar || name != "default") into.add(name)
        for (request in syntax.starExports) requested.getValue(request).exportedNames(visited, into, true, depth + 1)
    }

    fun resolveExport(exportName: String, resolveSet: MutableSet<Pair<ModuleRecord, String>> = HashSet(), depth: Int = 0): Resolution {
        if (!resolveSet.add(this to exportName)) return NOTHING
        checkDepth(Context.getContext(), depth)
        syntax.localExports[exportName]?.let { return Resolution(ResolvedBinding(this, it), false) }
        syntax.indirectExports[exportName]?.let {
            val module = requested.getValue(it.request)
            return if (it.name == null) Resolution(ResolvedBinding(module, null), false) else module.resolveExport(it.name, resolveSet, depth + 1)
        }
        if (exportName == "default") return NOTHING
        var star: ResolvedBinding? = null
        for (request in syntax.starExports) {
            val resolution = requested.getValue(request).resolveExport(exportName, resolveSet, depth + 1)
            if (resolution.isAmbiguous) return resolution
            val binding = resolution.binding ?: continue
            if (star == null) star = binding else if (!star.isSameAs(binding)) return AMBIGUOUS
        }
        return Resolution(star, false)
    }

    /** GetModuleNamespace. */
    fun namespace(cx: Context): ModuleNamespace {
        namespaceObject?.let { return it }
        val names = LinkedHashSet<String>()
        exportedNames(HashSet(), names, false, 0)
        val bindings = LinkedHashMap<String, ResolvedBinding>()
        for (name in names.sorted()) resolveExport(name).binding?.let { bindings[name] = it }
        return ModuleNamespace(bindings, realm).also { namespaceObject = it }
    }

    /** `import.meta`: an object without a prototype whose `url` is the module's name. */
    fun meta(cx: Context): Scriptable = metaObject ?: NativeObject().also {
        it.parentScope = realm
        it.put("url", it, name)
        metaObject = it
    }

    // ---- Linking ----------------------------------------------------------------------------------

    /** Link: every import finds its export, and every module gets its scope with the functions in it. */
    fun link(cx: Context) {
        val stack = ArrayList<ModuleRecord>()
        try {
            innerLink(cx, stack, 0, 0)
        } catch (e: Throwable) {
            for (module in stack) {
                module.status = Status.UNLINKED
                module.environment = null
                module.body = null
            }
            throw e
        }
    }

    private fun innerLink(cx: Context, stack: ArrayList<ModuleRecord>, startIndex: Int, depth: Int): Int {
        if (status != Status.UNLINKED) return startIndex
        checkDepth(cx, depth)
        status = Status.LINKING
        dfsIndex = startIndex
        dfsAncestorIndex = startIndex
        var index = startIndex + 1
        stack.add(this)
        for (module in requested.values) {
            index = module.innerLink(cx, stack, index, depth + 1)
            if (module.status == Status.LINKING) dfsAncestorIndex = minOf(dfsAncestorIndex, module.dfsAncestorIndex)
        }
        initializeEnvironment(cx)
        if (dfsAncestorIndex == dfsIndex) {
            do {
                val module = stack.removeAt(stack.lastIndex)
                module.status = Status.LINKED
            } while (module !== this)
        }
        return index
    }

    private fun initializeEnvironment(cx: Context) {
        for ((exported, import) in syntax.indirectExports) if (import.name != null) bindingOf(resolveExport(exported), name, exported)
        val bindings = HashMap<String, ResolvedBinding>()
        for ((local, import) in syntax.imports) {
            val module = requested.getValue(import.request)
            bindings[local] = if (import.name == null) ResolvedBinding(module, null) else bindingOf(module.resolveExport(import.name), module.name, import.name)
        }
        val imports = NativeWith.create(realm, ImportedNames(this, bindings), false)
        val function = script.exec(cx, imports, Undefined.SCRIPTABLE_UNDEFINED) as JSFunction
        cx.moduleBeingLinked = this
        try {
            function.call(cx, realm, Undefined.SCRIPTABLE_UNDEFINED, ScriptRuntime.emptyArgs)
        } finally {
            cx.moduleBeingLinked = null
        }
    }

    private fun bindingOf(resolution: Resolution, module: String, export: String): ResolvedBinding =
        resolution.binding ?: throw ScriptRuntime.constructError(
            "SyntaxError",
            ScriptRuntime.getMessageById(if (resolution.isAmbiguous) "msg.module.ambiguous" else "msg.module.no.export", module, export),
        )

    /** The interpreter has the frame of the body ready, with [scope] as its activation. */
    fun started(cx: Context, frame: Any, scope: Scriptable) {
        body = frame
        environment = scope
        Interpreter.resumeAsync(cx, NativeGenerator.GENERATOR_SEND, frame, Undefined.instance)
    }

    // ---- Evaluating -------------------------------------------------------------------------------

    /** Evaluate: a promise of undefined, which every call for the same cycle of modules shares. */
    fun evaluate(cx: Context): NativePromise {
        var module = this
        if (status == Status.EVALUATING_ASYNC || status == Status.EVALUATED) module = cycleRoot ?: this
        module.topLevelCapability?.let { return it }
        val capability = NativePromise.newIntrinsic(cx, realm)
        module.topLevelCapability = capability
        val stack = ArrayList<ModuleRecord>()
        try {
            val thrown = try {
                module.innerEvaluate(cx, stack, 0, 0)
            } catch (e: RhinoException) {
                Failure(NativePromise.errorValue(cx, realm, e), e)
            }
            if (thrown != null) {
                for (m in stack) m.fail(thrown)
                capability.rejectFromEngine(cx, realm, thrown.value)
            } else if (module.asyncOrder == 0 || module.asyncDone) {
                capability.resolveFromEngine(cx, realm, Undefined.instance)
            }
        } catch (e: Throwable) {
            val stopped = module.stopped(cx)
            for (m in stack) m.fail(stopped)
            capability.rejectFromEngine(cx, realm, stopped.value)
            throw e
        }
        return capability
    }

    /** The host stopped the script while this module ran, so what waits for the module never runs. */
    private fun stopped(cx: Context): Failure =
        Failure(ScriptRuntime.newNativeError(cx, realm, TopLevel.NativeErrors.Error, arrayOf(ScriptRuntime.getMessageById("msg.module.stopped", name))))

    private fun fail(reason: Failure) {
        status = Status.EVALUATED
        failure = reason
    }

    /** InnerModuleEvaluation. The answer is what a module threw, or null. The index is in [dfsNext]. */
    private fun innerEvaluate(cx: Context, stack: ArrayList<ModuleRecord>, startIndex: Int, depth: Int): Failure? {
        dfsNext = startIndex
        if (status == Status.EVALUATING_ASYNC || status == Status.EVALUATED) return failure
        if (status == Status.EVALUATING) return null
        checkDepth(cx, depth)
        status = Status.EVALUATING
        dfsIndex = startIndex
        dfsAncestorIndex = startIndex
        pendingAsyncDependencies = 0
        var index = startIndex + 1
        stack.add(this)
        for (next in requested.values) {
            var module = next
            module.innerEvaluate(cx, stack, index, depth + 1)?.let { return it }
            index = module.dfsNext
            if (module.status == Status.EVALUATING) {
                dfsAncestorIndex = minOf(dfsAncestorIndex, module.dfsAncestorIndex)
            } else {
                module = module.cycleRoot!!
                module.failure?.let { return it }
            }
            if (module.asyncOrder != 0 && !module.asyncDone) {
                pendingAsyncDependencies++
                module.asyncParentModules.add(this)
            }
        }
        if (pendingAsyncDependencies > 0 || syntax.hasAwait) {
            asyncOrder = registryOf(realm).nextAsyncOrder++
            if (pendingAsyncDependencies == 0) executeAsync(cx)
        } else {
            execute(cx)?.let { return it }
        }
        if (dfsAncestorIndex == dfsIndex) {
            do {
                val module = stack.removeAt(stack.lastIndex)
                module.status = if (module.asyncOrder == 0) Status.EVALUATED else Status.EVALUATING_ASYNC
                module.cycleRoot = this
            } while (module !== this)
        }
        dfsNext = index
        return null
    }

    private var dfsNext = 0

    /** Runs the body of a module that awaits nothing. */
    private fun execute(cx: Context): Failure? = try {
        Interpreter.resumeAsync(cx, NativeGenerator.GENERATOR_SEND, body, Undefined.instance)
        body = null
        null
    } catch (e: RhinoException) {
        body = null
        Failure(NativePromise.errorValue(cx, realm, e), e)
    }

    /** ExecuteAsyncModule: the body settles a promise, and what waits for the module waits for that. */
    private fun executeAsync(cx: Context) {
        val capability = NativePromise.newIntrinsic(cx, realm)
        NativePromise.await(cx, realm, capability, reaction { c, _ -> executionFulfilled(c) }, reaction { c, e -> executionRejected(c, Failure(e)) })
        step(cx, capability, NativeGenerator.GENERATOR_SEND, Undefined.instance)
    }

    private fun reaction(body: (Context, Any?) -> Unit): Callable = NativeAsyncGenerator.HostReaction(realm, true, body)

    private fun step(cx: Context, capability: NativePromise, operation: Int, value: Any?) {
        var op = operation
        var v = value
        while (true) {
            val result = try {
                Interpreter.resumeAsync(cx, op, body, v)
            } catch (e: RhinoException) {
                return capability.rejectFromEngine(cx, realm, NativePromise.errorValue(cx, realm, e))
            } catch (e: Throwable) {
                executionRejected(cx, stopped(cx))
                throw e
            }
            if (result !is AsyncFunctionDriver.AwaitRequest) return capability.resolveFromEngine(cx, realm, Undefined.instance)
            try {
                return NativePromise.await(
                    cx, realm, result.value,
                    reaction { c, answer -> step(c, capability, NativeGenerator.GENERATOR_SEND, answer) },
                    reaction { c, reason -> step(c, capability, NativeGenerator.GENERATOR_THROW, reason) },
                )
            } catch (e: RhinoException) {
                op = NativeGenerator.GENERATOR_THROW
                v = NativePromise.errorValue(cx, realm, e)
            }
        }
    }

    private fun evaluated(cx: Context) {
        asyncDone = true
        status = Status.EVALUATED
        topLevelCapability?.resolveFromEngine(cx, realm, Undefined.instance)
    }

    /** AsyncModuleExecutionFulfilled. */
    private fun executionFulfilled(cx: Context) {
        if (status == Status.EVALUATED) return
        evaluated(cx)
        val ready = availableAncestors().sortedBy { it.asyncOrder }
        var current = this
        try {
            for (module in ready) {
                current = module
                if (module.status == Status.EVALUATED) continue
                if (module.syntax.hasAwait) {
                    module.executeAsync(cx)
                } else {
                    val thrown = module.execute(cx)
                    if (thrown != null) module.executionRejected(cx, thrown) else module.evaluated(cx)
                }
            }
        } catch (e: Throwable) {
            val stopped = current.stopped(cx)
            for (module in ready) module.executionRejected(cx, stopped)
            throw e
        }
    }

    /** GatherAvailableAncestors: the modules that waited for this one alone. */
    private fun availableAncestors(): Set<ModuleRecord> {
        val ready = LinkedHashSet<ModuleRecord>()
        val pending = arrayListOf(this)
        while (pending.isNotEmpty()) {
            for (module in pending.removeAt(pending.lastIndex).asyncParentModules) {
                // A module that failed before its cycle was known has no root.
                if (module in ready || (module.cycleRoot ?: module).failure != null) continue
                if (--module.pendingAsyncDependencies > 0) continue
                ready.add(module)
                if (!module.syntax.hasAwait) pending.add(module)
            }
        }
        return ready
    }

    /** AsyncModuleExecutionRejected: the parents fail with this module, each before its own promise is rejected. */
    private fun executionRejected(cx: Context, reason: Failure) {
        if (status == Status.EVALUATED) return
        rejectedAlone(reason)
        val path = arrayListOf(this to asyncParentModules.iterator())
        while (path.isNotEmpty()) {
            val (module, parents) = path.last()
            if (parents.hasNext()) {
                val parent = parents.next()
                if (parent.status == Status.EVALUATED) continue
                parent.rejectedAlone(reason)
                path.add(parent to parent.asyncParentModules.iterator())
            } else {
                path.removeAt(path.lastIndex)
                module.topLevelCapability?.rejectFromEngine(cx, realm, reason.value)
            }
        }
    }

    private fun rejectedAlone(reason: Failure) {
        fail(reason)
        asyncDone = true
    }

    companion object {
        private val NOTHING = Resolution(null, false)
        private val AMBIGUOUS = Resolution(null, true)
        private val REGISTRY_TAG: Any = "ModuleRegistry"
        private const val STACK_CHECK_INTERVAL = 16

        /** How long a chain of modules that import each other can be. Half a megabyte of stack holds three times as many. */
        private const val MAX_DEPTH = 1000

        /** The walks over the modules recurse, and a host can have any number of them import each other. */
        private fun checkDepth(cx: Context, depth: Int) {
            if (depth > MAX_DEPTH || depth % STACK_CHECK_INTERVAL == 0 && !cx.hasNativeStackSpace()) throw ScriptRuntime.rangeError("Maximum call stack size exceeded")
        }

        fun registryOf(realm: ScriptableObject): Modules =
            realm.getAssociatedValue(REGISTRY_TAG) as? Modules ?: realm.associateValue(REGISTRY_TAG, Modules(realm)) as Modules
    }
}

/** The names a module imports, as the scope around it: each one reads the binding of another module. */
private class ImportedNames(private val module: ModuleRecord, private val bindings: Map<String, ModuleRecord.ResolvedBinding>) : ScriptableObject() {

    override val className: String get() = "ImportedNames"

    override fun has(name: String, start: Scriptable): Boolean = name in bindings || name == ModuleSyntax.META_BINDING

    override fun get(name: String, start: Scriptable): Any? {
        val binding = bindings[name]
        if (binding != null) return binding.read(Context.getContext())
        return if (name == ModuleSyntax.META_BINDING) module.meta(Context.getContext()) else Scriptable.NOT_FOUND
    }

    override fun put(name: String, start: Scriptable, value: Any?) {
        throw ScriptRuntime.typeErrorById("msg.modify.readonly", name)
    }
}
