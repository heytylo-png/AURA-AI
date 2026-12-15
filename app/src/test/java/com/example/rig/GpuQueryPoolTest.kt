package com.example.rig

import org.junit.Assert.*
import org.junit.Test

class GpuQueryPoolTest {
    private class Fake : GpuQueryBackend {
        val ready = mutableSetOf<Int>()
        val reads = mutableListOf<Int>()
        val begins = mutableListOf<Int>()
        var disjointNext = false
        var disjointOnRead = false
        var deleted = false
        var ends = 0
        override fun createQueries(count: Int) = IntArray(count) { it + 1 }
        override fun deleteQueries(ids: IntArray) { deleted = true }
        override fun begin(id: Int) { ready.remove(id); begins.add(id) }
        override fun end() { ends++ }
        override fun available(id: Int) = id in ready
        override fun resultNs(id: Int): Long {
            check(id in ready) { "blocking result read" }
            reads.add(id)
            if (disjointOnRead) disjointNext = true
            return 5_000_000_000L + id
        }
        override fun disjoint(): Boolean = disjointNext.also { disjointNext = false }
    }

    @Test fun exhaustedPoolDropsWithoutReadingAndPreserves64BitFrameIdentity() {
        val gl = Fake()
        val pool = GpuQueryPool(gl, 2)
        assertTrue(pool.begin(100)); pool.end()
        assertTrue(pool.begin(101)); pool.end()
        val results = mutableListOf<Pair<Long, Long>>()
        pool.poll { frame, ns -> results.add(frame to ns) }
        assertTrue(gl.reads.isEmpty())
        assertFalse(pool.begin(102))
        assertEquals(1L, pool.dropped)
        gl.ready.add(2)
        pool.poll { frame, ns -> results.add(frame to ns) }
        assertEquals(listOf(101L to 5_000_000_002L), results)
        assertTrue(pool.begin(103)); pool.end()
        assertEquals(listOf(1, 2, 2), gl.begins)
    }

    @Test fun disjointInvalidatesAllPendingEvenWhenOnlyOneIsReady() {
        val gl = Fake()
        val pool = GpuQueryPool(gl, 2)
        assertTrue(pool.begin(1)); pool.end()
        assertTrue(pool.begin(2)); pool.end()
        gl.ready.add(1)
        gl.disjointNext = true
        pool.poll { _, _ -> fail("invalid sample published") }
        assertEquals(2L, pool.invalidated)
        assertTrue(gl.reads.isEmpty())
        assertTrue(pool.begin(3)); pool.end()
        assertFalse(pool.begin(4))
        gl.ready.add(2)
        pool.poll { _, _ -> fail("invalid sample published") }
        assertTrue(gl.reads.isEmpty())
        assertTrue(pool.begin(5)); pool.end()
    }

    @Test fun disjointDuringResultReadDiscardsStagedAndOutstandingSamples() {
        val gl = Fake()
        val pool = GpuQueryPool(gl, 2)
        assertTrue(pool.begin(1)); pool.end()
        assertTrue(pool.begin(2)); pool.end()
        gl.ready.addAll(listOf(1, 2))
        gl.disjointOnRead = true
        pool.poll { _, _ -> fail("invalid sample published") }
        assertEquals(listOf(1), gl.reads)
        assertEquals(2L, pool.invalidated)
        assertTrue(pool.begin(3)); pool.end()
        assertTrue(pool.begin(4)); pool.end()
    }

    @Test fun closeEndsActiveAndDeletesWithoutReading() {
        val gl = Fake()
        val pool = GpuQueryPool(gl, 2)
        assertTrue(pool.begin(1)); pool.end()
        assertTrue(pool.begin(2))
        pool.close()
        pool.close()
        assertEquals(2, gl.ends)
        assertTrue(gl.deleted)
        assertTrue(gl.reads.isEmpty())
    }
}
