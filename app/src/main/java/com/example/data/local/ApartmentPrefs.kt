package com.example.data.local

import android.content.Context

class ApartmentPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("aura_apartment", Context.MODE_PRIVATE)
    var station: String
        get() = prefs.getString("station", "couch") ?: "couch"
        set(value) { prefs.edit().putString("station", value).apply() }
    var cameraMotion: Boolean
        get() = prefs.getBoolean("camera_motion", true)
        set(value) { prefs.edit().putBoolean("camera_motion", value).apply() }
}
