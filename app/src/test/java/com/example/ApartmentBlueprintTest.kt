package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.apartment.ApartmentBlueprint
import com.example.data.local.ApartmentPrefs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApartmentBlueprintTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun blueprintHasSixStationsAndNonInteractiveWindow() {
        val room = ApartmentBlueprint.load(context)
        assertEquals(2f, room.aspect, .001f)
        assertEquals(.82f, room.floorY, .001f)
        assertEquals(6, room.stations.size)
        assertFalse(room.zones.single { it.id == "window" }.interactive)
        assertTrue(room.stations.single { it.id == "couch" }.seated)
    }

    @Test fun mapTargetsAreLargeAndDisjoint() {
        val room = ApartmentBlueprint.load(context)
        for (width in listOf(320f, 360f, 411f)) {
            val targets = room.touchTargets(width, width / 2)
            assertEquals("width " + width, 6, targets.size)
            val values = targets.values.toList()
            values.forEach { assertTrue(it.w >= 47.999f && it.h >= 47.999f) }
            values.indices.forEach { i -> (i+1 until values.size).forEach { j ->
                assertFalse(values[i].overlaps(values[j]))
            } }
        }
        assertTrue(room.touchTargets(280f, 140f).isEmpty())
    }

    @Test fun preferencesSurviveNewInstance() {
        context.getSharedPreferences("aura_apartment", Context.MODE_PRIVATE).edit().clear().commit()
        ApartmentPrefs(context).apply { station = "easel"; cameraMotion = false }
        ApartmentPrefs(context).apply {
            assertEquals("easel", station)
            assertFalse(cameraMotion)
        }
    }
}
