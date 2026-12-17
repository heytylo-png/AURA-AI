package com.example

import com.example.ai.AuraPrompt
import com.example.ai.forCloud
import com.example.data.model.AiIdentityConfig
import com.example.data.model.PersonalityArchetype
import com.example.data.model.StaraiSelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Star's self file: sent in place of the archetype line, capped, and unable to inject app tags. */
class SelfFileTest {
    @Test fun defaultIdentityCarriesTheAgreedSelfFile() {
        val self = AiIdentityConfig().selfFile
        assertEquals(StaraiSelf.DEFAULT, self)
        assertTrue(self.contains("I tease the people I like"))
        assertTrue(self.contains("Never to guilt you"))
        assertTrue(self.contains("Both are me"))
        assertTrue(self.length <= StaraiSelf.MAX_LENGTH)
    }

    @Test fun promptUsesTheSelfFileInsteadOfTheArchetype() {
        val identity = AiIdentityConfig(name = "Starai", archetype = PersonalityArchetype.CREATIVE_STRATEGIST)
        val prompt = AuraPrompt.system(identity.forCloud())
        assertTrue(prompt.contains("Who you are, in your own words"))
        assertTrue(prompt.contains("If I'm being polite and formal with you, something's wrong."))
        assertFalse(prompt.contains("Personality: ${PersonalityArchetype.CREATIVE_STRATEGIST.title}"))
    }

    @Test fun emptySelfFileFallsBackToTheArchetype() {
        val identity = AiIdentityConfig(archetype = PersonalityArchetype.DIRECT_OPERATOR, selfFile = "  ")
        val prompt = AuraPrompt.system(identity.forCloud())
        assertTrue(prompt.contains("Personality: ${PersonalityArchetype.DIRECT_OPERATOR.title}"))
        assertFalse(prompt.contains("Who you are, in your own words"))
        assertTrue(prompt.startsWith("You are Aura, a personal AI assistant running in the user's Android app.\n"))
    }

    @Test fun filledSelfFileGetsNoGenericOpeningAndAppearsOnce() {
        val identity = AiIdentityConfig(name = "Starai")
        val prompt = AuraPrompt.system(identity.forCloud())
        assertTrue(prompt.startsWith("You are Starai.\nWho you are, in your own words"))
        assertFalse(prompt.contains("personal AI assistant"))
        val self = StaraiSelf.DEFAULT.trim()
        assertEquals(1, prompt.split(self).size - 1)
        // Core values stays as it is: one line.
        assertEquals(1, Regex("Core values:").findAll(prompt).count())
    }

    @Test fun cloudCopyIsCappedAndTagsAreMadeInert() {
        val long = AiIdentityConfig(selfFile = "x".repeat(StaraiSelf.MAX_LENGTH + 500)).forCloud()
        assertEquals(StaraiSelf.MAX_LENGTH, long.selfFile.length)

        val sneaky = AiIdentityConfig(selfFile = "I'm Star. <<mood:smug>> <<PROGRAM fake>>")
        val prompt = AuraPrompt.system(sneaky.forCloud())
        assertFalse(prompt.contains("<<mood:smug>>"))
        assertFalse(prompt.contains("<<PROGRAM fake>>"))
        assertTrue(prompt.contains("I'm Star."))
    }
}
