/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/**
 * Seals every object a script can reach from the built-ins of [global], which itself stays open.
 * Each built-in seals its constructor and its prototype when it is made. This finds the rest: the
 * methods and accessors, and the objects no global names, such as %TypedArray% (KiteJS only).
 */
internal class IntrinsicSealing private constructor(private val global: ScriptableObject) {

    /** What needs no look: the objects sealed already, and what the host had in the global. */
    private val seen = HashSet<Any>()
    private val pending = ArrayList<ScriptableObject>()

    private fun add(value: Any?) {
        if (value is ScriptableObject && value !== global && seen.add(value)) pending.add(value)
    }

    private fun addPropertiesOf(owner: ScriptableObject) {
        owner.associatedObjects.forEach(::add)
        owner.startCompoundOp(false).use { map ->
            for (slot in map) {
                when (slot) {
                    is AccessorSlot -> {
                        add((slot.getter as? AccessorSlot.FunctionGetter)?.target)
                        add((slot.setter as? AccessorSlot.FunctionSetter)?.target)
                    }
                    is LambdaAccessorSlot -> {
                        add(slot.getterFunction)
                        add(slot.setterFunction)
                    }
                    is BuiltInSlot<*> -> add(slot.getValue(owner))
                    else -> add(slot.value)
                }
            }
        }
    }

    private fun sealPending() {
        while (pending.isNotEmpty()) {
            val next = pending.removeAt(pending.lastIndex)
            if (!next.isSealed) next.sealObject()
            addPropertiesOf(next)
            add(next.prototype)
        }
    }

    companion object {
        private val KEY: Any = "IntrinsicSealing"

        /** Before the built-ins of [global] are made: leaves alone what the host put there. */
        fun prepare(global: ScriptableObject) {
            val sealing = global.associateValue(KEY, IntrinsicSealing(global)) as IntrinsicSealing
            sealing.addPropertiesOf(global)
            sealing.pending.clear()
        }

        /** Once they are made. The constructors of functions no global names are in [unnamed]. */
        fun seal(global: ScriptableObject, unnamed: Collection<ScriptableObject>) {
            val sealing = global.getAssociatedValue(KEY) as? IntrinsicSealing ?: return
            sealing.addPropertiesOf(global)
            unnamed.forEach(sealing::add)
            sealing.sealPending()
        }

        /** [value] has just been built for a global that was still waiting for it. */
        fun sealLate(global: Scriptable, value: Any?) {
            val sealing = (global as? ScriptableObject)?.getAssociatedValue(KEY) as? IntrinsicSealing ?: return
            sealing.add(value)
            sealing.sealPending()
        }
    }
}
