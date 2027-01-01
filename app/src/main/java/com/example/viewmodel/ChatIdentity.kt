package com.example.viewmodel

import android.content.SharedPreferences
import com.example.data.model.AiIdentityConfig
import com.example.data.model.PersonalityArchetype
import com.example.data.model.ResponseLength

internal fun readChatIdentity(identityPrefs: SharedPreferences): AiIdentityConfig {
    val name = identityPrefs.getString("name", "Aura") ?: "Aura"
    val archName = identityPrefs.getString("archetype", PersonalityArchetype.ANALYTICAL.name) ?: PersonalityArchetype.ANALYTICAL.name
    val archetype = try { PersonalityArchetype.valueOf(archName) } catch (e: Exception) { PersonalityArchetype.ANALYTICAL }
    val lenName = identityPrefs.getString("responseLength", ResponseLength.BALANCED.name) ?: ResponseLength.BALANCED.name
    val responseLength = try { ResponseLength.valueOf(lenName) } catch (e: Exception) { ResponseLength.BALANCED }
    val coreValues = identityPrefs.getString("coreValues", "Clarity, Autonomy, Proactivity, High Reliability, Learning")
        ?: "Clarity, Autonomy, Proactivity, High Reliability, Learning"
    val customDirectives = identityPrefs.getString(
        "customDirectives",
        "Proactively identify reusable insights, propose tasks when commitments are made, and respect human supervision."
    ) ?: "Proactively identify reusable insights, propose tasks when commitments are made, and respect human supervision."
    val voicePitch = identityPrefs.getFloat("voicePitch", 1.0f)
    val voiceSpeed = identityPrefs.getFloat("voiceSpeed", 1.05f)
    val autoSpeak = identityPrefs.getBoolean("autoSpeakResponses", false)
    // Absent on older installs: they get Star's agreed self file.
    val selfFile = identityPrefs.getString("selfFile", null) ?: com.example.data.model.StaraiSelf.DEFAULT

    return AiIdentityConfig(
        name = name,
        archetype = archetype,
        responseLength = responseLength,
        coreValues = coreValues,
        customDirectives = customDirectives,
        voicePitch = voicePitch,
        voiceSpeed = voiceSpeed,
        autoSpeakResponses = autoSpeak,
        selfFile = selfFile
    )
}
