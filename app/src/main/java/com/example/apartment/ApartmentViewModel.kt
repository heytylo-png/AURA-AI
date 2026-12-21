package com.example.apartment

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The apartment's own state, kept apart from Aura's main view model. The camera and Starai are separate:
 * moving the camera never changes what she's doing, and her moving only moves the camera in Follow.
 */
class ApartmentViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = ApartmentPrefs(application)

    /** The blueprint, or why it couldn't be read. */
    val blueprint: Result<Blueprint> = runCatching { ApartmentBlueprint.load(application) }

    private val _camera = MutableStateFlow(if (blueprint.isSuccess) prefs.camera else CameraState.OVERVIEW)
    /** The camera's mode and picked station. Restored from the last visit; Overview on first launch. */
    val camera: StateFlow<CameraState> = _camera.asStateFlow()

    private val _dual = MutableStateFlow(if (prefs.dualPreview) prefs.dualState else null)
    val dual: StateFlow<DualApartmentState?> = _dual.asStateFlow()

    private val _starai = MutableStateFlow(_dual.value?.let { ApartmentRules.moveTo(it.star) } ?: StaraiState())

    fun setDualPreview(enabled: Boolean) {
        if (enabled && _dual.value == null) {
            val saved = prefs.dualState
            val next = DualApartmentState.restore(saved.selected.id, _starai.value.station.id, saved.nova.id)
            _dual.value = next
            prefs.dualState = next
        } else if (!enabled) {
            _dual.value = null
        }
        prefs.dualPreview = enabled
    }

    private fun updateDual(next: DualApartmentState) {
        _dual.value = next
        prefs.dualState = next
    }

    fun selectCharacter(character: ApartmentCharacter) {
        _dual.value?.let { updateDual(it.copy(selected = character)) }
    }

    fun moveSelected(station: Station) {
        val current = _dual.value ?: return
        val next = current.move(current.selected, station)
        if (next == current) return
        updateDual(next)
        if (current.selected == ApartmentCharacter.STAR) _starai.value = ApartmentRules.moveTo(next.star)
    }

    fun testCharacterRoute() {
        _dual.value?.let { updateDual(it.testRoute()) }
    }
    /** Starai's state. Only the test buttons change it for now; real task events come later. */
    val starai: StateFlow<StaraiState> = _starai.asStateFlow()

    /** Sets the camera and remembers it for next time. Never touches Starai. */
    fun setCamera(state: CameraState) {
        _camera.value = state
        prefs.camera = state
    }

    fun overview() = setCamera(_camera.value.copy(mode = CameraMode.OVERVIEW))
    fun follow() = setCamera(_camera.value.copy(mode = CameraMode.FOLLOW))
    fun look(station: Station) = setCamera(CameraState.manual(station))

    /** A tap on [station]: moves the camera, or returns the screen to open. */
    fun tap(station: Station): Destination? =
        when (val r = ApartmentRules.onTap(station, _camera.value, _starai.value.station)) {
            is TapResult.Look -> { setCamera(r.camera); null }
            is TapResult.Open -> r.destination
        }

    fun simulate(task: SimTask, event: SimEvent) {
        if (_dual.value != null) return
        _starai.value = ApartmentRules.simulate(task, event)
    }

    fun moveStarai(station: Station) {
        if (_dual.value != null) return
        _starai.value = ApartmentRules.moveTo(station)
    }

    /** Test button: shows one of the extra mood poses; her task and station stay as they are. */
    fun showMood(pose: Pose) {
        _starai.value = _starai.value.copy(mood = pose)
    }

    fun resetSimulation() {
        if (_dual.value != null) return
        _starai.value = StaraiState()
    }

    companion object {
        /** Builds it from the creating screen's own Application (never a cached one). */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { ApartmentViewModel(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!) }
        }
    }
}
