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

    private val _starai = MutableStateFlow(StaraiState())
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
        _starai.value = ApartmentRules.simulate(task, event)
    }

    fun moveStarai(station: Station) {
        _starai.value = ApartmentRules.moveTo(station)
    }

    /** Test button: shows one of the extra mood poses; her task and station stay as they are. */
    fun showMood(pose: Pose) {
        _starai.value = _starai.value.copy(mood = pose)
    }

    fun resetSimulation() {
        _starai.value = StaraiState()
    }

    companion object {
        /** Builds it from the creating screen's own Application (never a cached one). */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { ApartmentViewModel(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!) }
        }
    }
}
