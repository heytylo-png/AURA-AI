package com.example.rig

import android.util.Log

/** Optional EXT_disjoint_timer_query implementation; only use with its EGL context current. */
internal class NativeGpuQueryBackend private constructor() : GpuQueryBackend {
    private external fun nativeProbe(): Boolean
    private external fun nativeCreate(count: Int): IntArray
    private external fun nativeDelete(ids: IntArray)
    private external fun nativeBegin(id: Int)
    private external fun nativeEnd()
    private external fun nativeAvailable(id: Int): Boolean
    private external fun nativeResultNs(id: Int): Long
    private external fun nativeDisjoint(): Boolean

    override fun createQueries(count: Int) = nativeCreate(count)
    override fun deleteQueries(ids: IntArray) = nativeDelete(ids)
    override fun begin(id: Int) = nativeBegin(id)
    override fun end() = nativeEnd()
    override fun available(id: Int) = nativeAvailable(id)
    override fun resultNs(id: Int) = nativeResultNs(id)
    override fun disjoint() = nativeDisjoint()

    companion object {
        fun open(): NativeGpuQueryBackend? = try {
            System.loadLibrary("starai_timer")
            NativeGpuQueryBackend().takeIf { it.nativeProbe() }
        } catch (e: LinkageError) {
            Log.w("StarRig", "GPU timer native library unavailable", e)
            null
        } catch (e: RuntimeException) {
            Log.w("StarRig", "GPU timer probe failed", e)
            null
        }
    }
}
