package com.example.voice

internal object GroupSpeech {
    data class Profile(val slot: Int, val pitch: Float, val speed: Float)

    fun profile(name: String) = when (name) {
        "Nova" -> Profile(1, 1.12f, .97f)
        "Grok" -> Profile(2, .86f, 1.07f)
        else -> Profile(0, .98f, 1.01f)
    }

    fun pick(profile: Profile, saved: String?, installed: List<String>): String? =
        saved?.takeIf { it in installed } ?: installed.getOrNull(profile.slot) ?: installed.firstOrNull()
}
