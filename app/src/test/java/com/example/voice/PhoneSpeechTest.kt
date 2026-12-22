package com.example.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSpeechTest {
    @Test fun interruptedBeforeStartCannotReopenMouth() {
        val phone = PhoneSpeech()
        val id = phone.queue(VoiceManager.Utterance(1L, "Wait."))
        assertTrue(phone.cancel())
        assertNull(phone.matching(id))
        assertFalse(phone.finish(id))
        assertFalse(phone.cancel())
    }

    @Test fun staleCallbacksCannotStartOrFinishAnotherReadingOfTheSameText() {
        val phone = PhoneSpeech()
        val first = phone.queue(VoiceManager.Utterance(1L, "Hello."))
        val newer = VoiceManager.Utterance(2L, "Hello.")
        val second = phone.queue(newer)
        assertNull(phone.matching(first))
        assertNull(phone.matching(null))
        assertFalse(phone.finish(null))
        assertFalse(phone.finish(first))
        assertSame(newer, phone.matching(second))
        assertTrue(phone.finish(second))
        assertFalse(phone.finish(second))
        assertNull(phone.matching(second))
    }
}
