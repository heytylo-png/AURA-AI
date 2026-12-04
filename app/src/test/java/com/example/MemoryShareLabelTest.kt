package com.example

import com.example.ui.screens.memoryShareLabel
import org.junit.Assert.assertEquals
import org.junit.Test

/** The share chip says plainly whether a memory is being sent, and if not, why. */
class MemoryShareLabelTest {
    @Test
    fun labels() {
        val S = com.example.data.model.MemorySharing
        assertEquals("Never sent", memoryShareLabel(S.NEVER, active = true, sharingOn = true))
        assertEquals("When relevant · memory is off", memoryShareLabel(S.RELEVANT, active = false, sharingOn = true))
        assertEquals("Always sent · sharing is off in Settings", memoryShareLabel(S.ALWAYS, active = true, sharingOn = false))
        assertEquals("When relevant", memoryShareLabel(S.RELEVANT, active = true, sharingOn = true))
    }
}
