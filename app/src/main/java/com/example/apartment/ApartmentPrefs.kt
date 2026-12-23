package com.example.apartment

import android.content.Context
import android.provider.Settings

/**
 * The apartment's saved choices. They live in the same file as Aura's other privacy and display choices
 * ("aura_privacy_prefs"), so backups include them.
 */
class ApartmentPrefs(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // Network consent is local to this installation and excluded from Aura preference exports.
    private val nova = app.getSharedPreferences("starpartment_local", Context.MODE_PRIVATE)
    var novaEnabled: Boolean
        get() = nova.getBoolean("live_nova", false)
        set(value) { nova.edit().putBoolean("live_nova", value).apply() }

    /** "Reduce apartment motion": the camera cuts instead of moving; no fades, rain or animated light. */
    var reduceMotion: Boolean
        get() = prefs.getBoolean(KEY_REDUCE_MOTION, false)
        set(value) { prefs.edit().putBoolean(KEY_REDUCE_MOTION, value).apply() }

    /** "Show apartment test buttons": pretend task buttons and faint outlines around the touch areas. */
    var testButtons: Boolean
        get() = prefs.getBoolean(KEY_TEST_BUTTONS, false)
        set(value) { prefs.edit().putBoolean(KEY_TEST_BUTTONS, value).apply() }

    /** "Show apartment anchors" (test only): foot and seat marks and her sprite's box over the room. */
    var showAnchors: Boolean
        get() = prefs.getBoolean(KEY_SHOW_ANCHORS, false)
        set(value) { prefs.edit().putBoolean(KEY_SHOW_ANCHORS, value).apply() }

    /** The station picked for Manual, kept even when you switch to Overview or Follow; null = none yet. */
    var cameraStation: Station?
        get() = Station.of(prefs.getString(KEY_CAMERA_STATION, null))
        set(value) { prefs.edit().putString(KEY_CAMERA_STATION, value?.id ?: OVERVIEW).apply() }

    /**
     * The camera's mode and station, as you last left them. First launch is Overview. A station saved by the
     * first test build (before modes existed) comes back as Manual on that station.
     */
    var camera: CameraState
        get() {
            val station = cameraStation
            return when (CameraMode.of(prefs.getString(KEY_CAMERA_MODE, null))) {
                CameraMode.FOLLOW -> CameraState(CameraMode.FOLLOW, station)
                CameraMode.MANUAL -> station?.let { CameraState.manual(it) } ?: CameraState.OVERVIEW
                CameraMode.OVERVIEW -> CameraState(CameraMode.OVERVIEW, station)
                null -> station?.let { CameraState.manual(it) } ?: CameraState.OVERVIEW
            }
        }
        set(value) {
            prefs.edit()
                .putString(KEY_CAMERA_MODE, value.mode.key)
                .putString(KEY_CAMERA_STATION, value.manualStation?.id ?: OVERVIEW)
                .apply()
        }

    /** Only physical preview locations and selection are persisted, not chat or test events. */
    var dualPreview: Boolean
        get() = prefs.getBoolean("apartment_dual_preview", false)
        set(value) { prefs.edit().putBoolean("apartment_dual_preview", value).apply() }

    var dualState: DualApartmentState
        get() = DualApartmentState.restore(prefs.getString("apartment_selected_character", null),
            prefs.getString("apartment_star_station", null), prefs.getString("apartment_nova_station", null))
        set(value) {
            prefs.edit().putString("apartment_selected_character", value.selected.id)
                .putString("apartment_star_station", value.star.id)
                .putString("apartment_nova_station", value.nova.id).apply()
        }

    /** Motion is off when the user asked for less, or when Android's "Remove animations" is on. */
    fun motionOff(): Boolean = reduceMotion || systemAnimationsOff(app)

    /** The one motion switch everything that moves in the apartment reads; see [ApartmentMotion]. */
    fun motion(): ApartmentMotion = ApartmentMotion.of(reduceMotion = reduceMotion, systemAnimationsOff = systemAnimationsOff(app))

    companion object {
        const val FILE = "aura_privacy_prefs"
        const val KEY_REDUCE_MOTION = "apartment_reduce_motion"
        const val KEY_TEST_BUTTONS = "apartment_test_buttons"
        const val KEY_CAMERA_STATION = "apartment_camera_station"
        const val KEY_SHOW_ANCHORS = "apartment_show_anchors"
        const val KEY_CAMERA_MODE = "apartment_camera_mode"
        const val OVERVIEW = "overview"

        /** Android's animator duration scale is 0 when "Remove animations" is on. */
        fun systemAnimationsOff(context: Context): Boolean =
            runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
                .getOrDefault(false)
    }
}
