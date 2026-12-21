package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.apartment.ApartmentCharacter
import com.example.apartment.ApartmentPrefs
import com.example.apartment.ApartmentViewModel
import com.example.apartment.DualApartmentState
import com.example.apartment.Station
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DualApartmentTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    @Before fun reset() {
        app.getSharedPreferences(ApartmentPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }
    @Test fun previewIsOptInAndIndependent() {
        val vm = ApartmentViewModel(app)
        assertNull(vm.dual.value)
        vm.setDualPreview(true)
        vm.selectCharacter(ApartmentCharacter.NOVA)
        vm.moveSelected(Station.EASEL)
        assertEquals(Station.EASEL, vm.dual.value!!.nova)
        assertEquals(Station.COUCH, vm.starai.value.station)
        vm.moveSelected(Station.COUCH)
        assertEquals(Station.EASEL, vm.dual.value!!.nova)
        vm.testCharacterRoute()
        vm.selectCharacter(ApartmentCharacter.STAR)
        assertEquals(0, vm.dual.value!!.starTests)
        assertEquals(1, vm.dual.value!!.novaTests)
        vm.moveSelected(Station.WORKSTATION)
        assertEquals(Station.WORKSTATION, vm.starai.value.station)
        assertEquals(Station.EASEL, vm.dual.value!!.nova)
    }
    @Test fun locationsAndSelectionRestoreButReceiptsDoNot() {
        val vm = ApartmentViewModel(app)
        vm.setDualPreview(true)
        vm.moveSelected(Station.CORKBOARD)
        vm.selectCharacter(ApartmentCharacter.NOVA)
        vm.moveSelected(Station.TURNTABLE)
        vm.testCharacterRoute()
        val restored = ApartmentViewModel(app)
        assertEquals(Station.CORKBOARD, restored.starai.value.station)
        assertEquals(Station.TURNTABLE, restored.dual.value!!.nova)
        assertEquals(ApartmentCharacter.NOVA, restored.dual.value!!.selected)
        assertEquals(0, restored.dual.value!!.novaTests)
        restored.setDualPreview(false)
        assertNull(ApartmentViewModel(app).dual.value)
    }
    @Test fun invalidSavedLocationsRecoverWithoutCollision() {
        val state = DualApartmentState.restore("invalid", "easel", "easel")
        assertEquals(ApartmentCharacter.STAR, state.selected)
        assertNotEquals(state.star, state.nova)
        assertEquals(state, state.move(ApartmentCharacter.NOVA, state.star))
    }
}
