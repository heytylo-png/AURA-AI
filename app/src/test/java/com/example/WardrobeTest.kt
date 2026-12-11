package com.example

import com.example.ai.AuraPrompt
import com.example.ai.Outfit
import com.example.ai.OutfitTag
import com.example.ai.WardrobePrompt
import com.example.ai.WardrobeState
import com.example.data.model.AiIdentityConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Star's outfit tag: she chooses, the tag never shows, and only known outfits count. */
class WardrobeTest {
    @Test fun parsesHerChoiceAndReasonAndHidesTheTag() {
        val p = OutfitTag.parse("Brr. Fine, I'm changing. <<outfit:cardigan|cold out, cardigan day>>")
        assertEquals("Brr. Fine, I'm changing.", p.text)
        assertEquals(Outfit.CARDIGAN, p.choice?.outfit)
        assertEquals("cold out, cardigan day", p.choice?.reason)
    }

    @Test fun reasonIsOptionalAndCapped() {
        assertNull(OutfitTag.parse("ok <<outfit:painter_coat>>").choice?.reason)
        val long = OutfitTag.parse("x <<outfit:cardigan|" + "a".repeat(150) + ">>")
        assertEquals(OutfitTag.MAX_REASON, long.choice?.reason?.length)
    }

    @Test fun unknownOutfitsAreDroppedButStillHidden() {
        val p = OutfitTag.parse("Ta-da <<outfit:ballgown|fancy>>")
        assertEquals("Ta-da", p.text)
        assertNull(p.choice)
    }

    @Test fun lastChoiceWinsAndMoodTagsAreLeftForTheirOwnParser() {
        val p = OutfitTag.parse("a <<outfit:cardigan|x>> b <<outfit:painter_coat|y>> <<mood:smug>>")
        assertEquals(Outfit.PAINTER_COAT, p.choice?.outfit)
        assertTrue(p.text.contains("<<mood:smug>>"))
        assertFalse(p.text.contains("outfit"))
    }

    @Test fun halfArrivedTagIsHiddenWhileStreaming() {
        assertEquals("Changing", OutfitTag.stripStreaming("Changing <<outf"))
        assertEquals("Changing", OutfitTag.stripStreaming("Changing <<outfit:cardigan|cold o"))
        assertEquals("Plain text", OutfitTag.stripStreaming("Plain text"))
    }

    @Test fun promptListsHerOutfitsAndWhatSheWears() {
        val state = WardrobeState(Outfit.CARDIGAN, "cold out <<sneaky>>", "2026-12-10")
        val guide = WardrobePrompt.guide(state)
        Outfit.entries.forEach { assertTrue(guide.contains(it.key)) }
        assertTrue(guide.contains("You're wearing cardigan since 2026-12-10"))
        assertFalse("her stored reason can't inject tags", guide.contains("<<sneaky>>"))

        val prompt = AuraPrompt.system(AiIdentityConfig(), wardrobe = state)
        assertTrue(prompt.contains("Your wardrobe"))
        assertFalse(AuraPrompt.system(AiIdentityConfig()).contains("Your wardrobe"))
        assertFalse("not in chat summaries", AuraPrompt.system(AiIdentityConfig(), wardrobe = state, summaryGuide = "Summarize.").contains("Your wardrobe"))
    }
}
