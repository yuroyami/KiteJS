/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.rhino

/**
 * An immutable set of code points: sorted, inclusive ranges that do not touch, the start and the end of
 * each in turn. The class of a regular expression and the properties of Unicode are both such sets.
 */
internal class CodePointSet(private val bounds: IntArray) {

    val isEmpty: Boolean get() = bounds.isEmpty()

    /** The number of ranges. */
    val rangeCount: Int get() = bounds.size / 2

    fun rangeStart(index: Int): Int = bounds[2 * index]

    fun rangeEnd(index: Int): Int = bounds[2 * index + 1]

    operator fun contains(codePoint: Int): Boolean {
        var lo = 0
        var hi = bounds.size / 2 - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            when {
                codePoint < bounds[2 * mid] -> hi = mid - 1
                codePoint > bounds[2 * mid + 1] -> lo = mid + 1
                else -> return true
            }
        }
        return false
    }

    /** The code points that are not in this set. */
    fun complement(): CodePointSet {
        val out = Builder(rangeCount + 1)
        var next = 0
        for (i in 0 until rangeCount) {
            if (rangeStart(i) > next) out.add(next, rangeStart(i) - 1)
            next = rangeEnd(i) + 1
        }
        if (next <= MAX) out.add(next, MAX)
        return out.build()
    }

    infix fun union(other: CodePointSet): CodePointSet {
        if (isEmpty) return other
        if (other.isEmpty) return this
        val out = Builder(rangeCount + other.rangeCount)
        for (i in 0 until rangeCount) out.add(rangeStart(i), rangeEnd(i))
        for (i in 0 until other.rangeCount) out.add(other.rangeStart(i), other.rangeEnd(i))
        return out.build()
    }

    infix fun intersect(other: CodePointSet): CodePointSet {
        val out = Builder(8)
        var i = 0
        var j = 0
        while (i < rangeCount && j < other.rangeCount) {
            val start = maxOf(rangeStart(i), other.rangeStart(j))
            val end = minOf(rangeEnd(i), other.rangeEnd(j))
            if (start <= end) out.add(start, end)
            if (rangeEnd(i) < other.rangeEnd(j)) i++ else j++
        }
        return out.build()
    }

    infix fun subtract(other: CodePointSet): CodePointSet =
        if (isEmpty || other.isEmpty) this else this intersect other.complement()

    /** Collects ranges in any order; they may overlap. */
    class Builder(capacity: Int = 4) {
        private var ranges = IntArray(maxOf(2, capacity * 2))
        private var size = 0
        private var sorted = true

        fun add(codePoint: Int) = add(codePoint, codePoint)

        fun add(start: Int, end: Int) {
            if (size > 0 && sorted) {
                val last = ranges[size - 1]
                if (start >= ranges[size - 2] && start <= last + 1) {
                    if (end > last) ranges[size - 1] = end
                    return
                }
                if (start < last) sorted = false
            }
            if (size == ranges.size) ranges = ranges.copyOf(size * 2)
            ranges[size++] = start
            ranges[size++] = end
        }

        fun add(set: CodePointSet) {
            for (i in 0 until set.rangeCount) add(set.rangeStart(i), set.rangeEnd(i))
        }

        fun build(): CodePointSet {
            if (size == 0) return EMPTY
            if (sorted) return CodePointSet(ranges.copyOf(size))
            // The start and the end of a range in one Long, so that a primitive sort orders them.
            val order = LongArray(size / 2) { (ranges[2 * it].toLong() shl 32) or ranges[2 * it + 1].toLong() }
            order.sort()
            val out = IntArray(size)
            var n = 0
            for (range in order) {
                val start = (range ushr 32).toInt()
                val end = range.toInt()
                if (n > 0 && start <= out[n - 1] + 1) {
                    if (end > out[n - 1]) out[n - 1] = end
                } else {
                    out[n++] = start
                    out[n++] = end
                }
            }
            return CodePointSet(out.copyOf(n))
        }
    }

    companion object {
        const val MAX: Int = 0x10FFFF

        val EMPTY: CodePointSet = CodePointSet(IntArray(0))
        val ALL: CodePointSet = CodePointSet(intArrayOf(0, MAX))

        /** The set of the ranges in [bounds], which are sorted and do not touch. */
        fun of(vararg bounds: Int): CodePointSet = CodePointSet(bounds)
    }
}
