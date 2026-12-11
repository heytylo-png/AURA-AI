package com.example

import com.example.ai.SpendToday
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Settings line for the relay's daily spending cap. Robolectric: parsing uses Android's org.json. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpendTodayTest {
    @Test fun parsesTheRelayAnswer() {
        val s = SpendToday.parse("""{"tracking":true,"spent_usd":0.4321,"limit_usd":3,"resets":"midnight UTC"}""")
        assertTrue(s.tracking)
        assertEquals(0.4321, s.spentUsd, 1e-9)
        assertEquals(3.0, s.limitUsd!!, 1e-9)

        val off = SpendToday.parse("""{"tracking":false,"spent_usd":0,"limit_usd":null}""")
        assertFalse(off.tracking)
        assertNull(off.limitUsd)
    }

    @Test fun describesEachState() {
        assertEquals("Spent today: $0.43 of $3.00 (an estimate; resets at midnight UTC).", SpendToday(true, 0.4321, 3.0).describe())
        assertTrue(SpendToday(true, 3.2, 3.0).describe().contains("The cap is reached"))
        assertTrue(SpendToday(false, 0.0, null).describe().contains("not on yet"))
        assertTrue(SpendToday(true, 1.0, null).describe().contains("no daily cap set"))
    }
}
