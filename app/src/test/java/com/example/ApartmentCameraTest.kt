package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.apartment.ApartmentBlueprint
import com.example.ui.apartment.ApartmentCamera
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApartmentCameraTest {
    @Test fun allStationsFitAndStayInBounds() {
        val room = ApartmentBlueprint.load(ApplicationProvider.getApplicationContext<Context>())
        val frames = room.stations.map { zone ->
            val crop = ApartmentCamera.frame(room, zone, 1.5f)
            assertTrue(crop.x >= 0f && crop.y >= 0f)
            assertTrue(crop.right <= 1.0001f && crop.bottom <= 1.0001f)
            assertTrue(crop.x <= zone.rect.x + .0001f && crop.right >= zone.rect.right - .0001f)
            assertTrue(crop.y <= zone.rect.y + .0001f && crop.bottom >= zone.rect.bottom - .0001f)
            assertTrue(crop.x <= zone.anchorX && crop.right >= zone.anchorX)
            assertTrue(crop.y <= zone.anchorY && crop.bottom >= zone.anchorY)
            crop
        }
        assertTrue(frames.map { it.w }.distinct().size > 1)
    }
}
