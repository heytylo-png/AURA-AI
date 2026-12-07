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

    /** "Reduce apartment motion": the camera cuts instead of moving; no fades, rain or animated light. */
    var reduceMotion: Boolean
        get() = prefs.getBoolean(KEY_REDUCE_MOTION, false)
        set(value) { prefs.edit().putBoolean(KEY_REDUCE_MOTION, value).apply() }

    /** "Show apartment test buttons": pretend task buttons and faint outlines around the touch areas. */
    var testButtons: Boolean
        get() = prefs.getBoolean(KEY_TEST_BUTTONS, false)
        set(value) { prefs.edit().putBoolean(KEY_TEST_BUTTONS, value).apply() }

    /** The station the camera was last looking at; null = Overview. */
    var cameraStation: Station?
        get() = Station.of(prefs.getString(KEY_CAMERA_STATION, null))
        set(value) { prefs.edit().putString(KEY_CAMERA_STATION, value?.id ?: OVERVIEW).apply() }

    /** Motion is off when the user asked for less, or when Android's "Remove animations" is on. */
    fun motionOff(): Boolean = reduceMotion || systemAnimationsOff(app)

    companion object {
        const val FILE = "aura_privacy_prefs"
        const val KEY_REDUCE_MOTION = "apartment_reduce_motion"
        const val KEY_TEST_BUTTONS = "apartment_test_buttons"
        const val KEY_CAMERA_STATION = "apartment_camera_station"
        const val OVERVIEW = "overview"

        /** Android's animator duration scale is 0 when "Remove animations" is on. */
        fun systemAnimationsOff(context: Context): Boolean =
            runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
                .getOrDefault(false)
    }
}
