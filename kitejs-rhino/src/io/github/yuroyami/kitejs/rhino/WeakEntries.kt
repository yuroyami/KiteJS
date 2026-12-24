/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

/**
 * The entries of one `WeakMap` or `WeakSet`, kept with their keys rather than in the collection.
 *
 * Each key carries a [WeakKeyTable] of what the collections it is in hold for it. That is the
 * inverted representation the spec's note on WeakMap describes for an engine whose collector has
 * no ephemerons: nothing in a collection leads to a key, so a value that refers back to its own
 * key, or entries that refer to each other's keys, cannot keep themselves alive, and an entry goes
 * when its key does. Upstream keeps a `WeakHashMap`, whose values hold such keys forever. It
 * also means a key is released on a target with no weak references at all, where the collection
 * stays reachable from its keys instead.
 *
 * A key that cannot carry a table falls back to a [WeakKeyMap] of the collection's own.
 */
internal class WeakEntries(private val owner: ScriptableObject) {

    private val id = WeakKeyTable.nextId()

    /** The keys that carry no table: built-in symbols, which live forever, and host objects. */
    private var others: WeakKeyMap<Any>? = null

    fun get(key: Any): Any? =
        if (carriesTable(key)) tableOf(key, create = false)?.get(id, owner) else others?.get(key)

    fun put(key: Any, value: Any) {
        if (carriesTable(key)) tableOf(key, create = true)!!.put(id, owner, value)
        else (others ?: WeakKeyMap<Any>().also { others = it }).put(key, value)
    }

    /** True when [key] was there to remove. */
    fun remove(key: Any): Boolean =
        if (carriesTable(key)) tableOf(key, create = false)?.remove(id, owner) ?: false
        else others?.remove(key) ?: false

    private companion object {
        /** Where an object keeps its [WeakKeyTable] among its associated values. */
        val TABLE = Any()

        /**
         * An object made by the engine, or a symbol made by `Symbol()`, belongs to one engine and
         * can die, so it carries its own table. A built-in symbol is shared by every engine and
         * lives forever, and a host object such as a `Delegator` has nowhere to put one.
         */
        fun carriesTable(key: Any): Boolean =
            key is ScriptableObject || (key is SymbolKey && key.kind == Symbol.Kind.REGULAR)

        fun tableOf(key: Any, create: Boolean): WeakKeyTable? = when (key) {
            is ScriptableObject -> key.getAssociatedValue(TABLE) as WeakKeyTable?
                ?: if (create) key.associateValue(TABLE, WeakKeyTable()) as WeakKeyTable else null
            is SymbolKey -> key.weakTable ?: if (create) WeakKeyTable().also { key.weakTable = it } else null
            else -> null
        }
    }
}

/**
 * What one key holds for the weak collections it is in, each found by its collection, which is
 * held weakly.
 *
 * Only the key leads here, so when the key goes, all of it goes. A collection that goes first
 * leaves its entry behind until a lookup meets it, the full table is swept, or the key goes too. It is a hash table by the number of the collection, with one bucket while it is small,
 * because most keys are in few collections.
 */
internal class WeakKeyTable {

    private class Entry(val id: Int, val owner: WeakRef<Any>, var value: Any, var next: Entry?)

    private var buckets = arrayOfNulls<Entry>(1)
    private var size = 0
    private var sweepAt = SMALL

    fun get(id: Int, owner: Any): Any? = find(id, owner)?.value

    fun put(id: Int, owner: Any, value: Any) {
        val entry = find(id, owner)
        if (entry != null) {
            entry.value = value
            return
        }
        if (size >= sweepAt) sweep()
        insert(Entry(id, WeakRef(owner), value, null))
    }

    /** True when [owner] had an entry here to remove. */
    fun remove(id: Int, owner: Any): Boolean {
        val found = find(id, owner) ?: return false
        val bucket = id and (buckets.size - 1)
        var previous: Entry? = null
        var entry = buckets[bucket]
        while (entry !== found) {
            previous = entry
            entry = entry!!.next
        }
        if (previous == null) buckets[bucket] = found.next else previous.next = found.next
        size--
        return true
    }

    /**
     * Two engines may have given the same number, so the collection itself decides. The entries of
     * collected collections on the way are dropped.
     */
    private fun find(id: Int, owner: Any): Entry? {
        val bucket = id and (buckets.size - 1)
        var previous: Entry? = null
        var entry = buckets[bucket]
        while (entry != null) {
            val collection = entry.owner.get()
            if (entry.id == id && collection === owner) return entry
            if (collection == null) {
                if (previous == null) buckets[bucket] = entry.next else previous.next = entry.next
                size--
            } else {
                previous = entry
            }
            entry = entry.next
        }
        return null
    }

    private fun insert(entry: Entry) {
        val bucket = entry.id and (buckets.size - 1)
        entry.next = buckets[bucket]
        buckets[bucket] = entry
        size++
    }

    /** Drops the entries of collected collections and makes room for as many as are left. */
    private fun sweep() {
        val live = ArrayList<Entry>()
        for (first in buckets) {
            var entry = first
            while (entry != null) {
                if (entry.owner.get() != null) live.add(entry)
                entry = entry.next
            }
        }
        sweepAt = maxOf(SMALL, live.size * 2)
        var count = 1
        if (sweepAt > SMALL) while (count < sweepAt) count *= 2
        buckets = arrayOfNulls(count)
        size = 0
        for (entry in live) insert(entry)
    }

    companion object {
        private const val SMALL = 8

        private var lastId = 0

        /** A number for a new collection. It only spreads the entries, so a repeated one does no harm. */
        fun nextId(): Int = ++lastId
    }
}
