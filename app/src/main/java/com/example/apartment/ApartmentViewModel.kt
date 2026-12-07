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
 * The apartment's own state, kept apart from Aura's main view model. The camera and Starai's state are
 * separate: moving the camera never changes what she's doing, and (in this version) her state never moves
 * the camera. Follow mode comes later.
 */
class ApartmentViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = ApartmentPrefs(application)

    /** The blueprint, or why it couldn't be read. */
    val blueprint: Result<Blueprint> = runCatching { ApartmentBlueprint.load(application) }

    private val _focused = MutableStateFlow(prefs.cameraStation?.takeIf { blueprint.isSuccess })
    /** The station the camera is looking at; null = Overview. Restored from the last visit. */
    val focused: StateFlow<Station?> = _focused.asStateFlow()

    private val _starai = MutableStateFlow(StaraiState())
    /** Starai's state. Only the test buttons change it for now; real task events come later. */
    val starai: StateFlow<StaraiState> = _starai.asStateFlow()

    /** Looks at [station] (null = Overview) and remembers it for next time. */
    fun look(station: Station?) {
        _focused.value = station
        prefs.cameraStation = station
    }

    fun simulate(task: SimTask, event: SimEvent) {
        _starai.value = ApartmentRules.simulate(task, event)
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
