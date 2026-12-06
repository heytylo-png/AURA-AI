package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AuraPrompt
import com.example.ai.Expression
import com.example.ai.ExpressionRules
import com.example.ai.ExpressionStickers
import com.example.ai.ExpressionTag
import com.example.data.local.AppDatabase
import com.example.data.model.AiIdentityConfig
import com.example.data.model.ChatMessageEntity
import com.example.data.model.MediaFolderEntity
import com.example.data.model.MediaLibrary
import com.example.data.model.SavedMediaEntity
import com.example.data.model.Sender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Starai's expression stickers: the hidden tag, when one may show, and which sticker it is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpressionStickersTest {
    private fun lib(n: Int) = "lib_00000000-0000-0000-0000-0000000000%02d.png".format(n)
    private val stickers = MediaFolderEntity(id = 1, name = "starai STICKERS")
    private val other = MediaFolderEntity(id = 2, name = "Pets")
    private fun sticker(id: Long, label: String, folder: Long? = 1, description: String = "", kind: String = MediaLibrary.KIND_STICKER, createdAt: Long = id) =
        SavedMediaEntity(id = id, fileName = lib(id.toInt()), kind = kind, label = label, description = description, folderId = folder, createdAt = createdAt)

    @Test fun theTagIsRemovedAndReadButNeverShown() {
        val parsed = ExpressionTag.parse("Told you it would work.\n\n<<mood:smug>>")
        assertEquals("Told you it would work.", parsed.text)
        assertEquals(Expression.SMUG, parsed.expression)
        assertEquals(Expression.HEART_HANDS, ExpressionTag.parse("Aww <<MOOD: heart hands>>").expression)
        assertEquals(Expression.HEART_HANDS, ExpressionTag.parse("Aww <<mood:heart_hands>>").expression)
        // Unknown expressions are hidden too, and show nothing.
        val unknown = ExpressionTag.parse("Hmm. <<mood:furious>>")
        assertEquals("Hmm.", unknown.text)
        assertNull(unknown.expression)
        // No tag: the reply is untouched.
        assertEquals(ExpressionTag.Parsed("Plain reply", null), ExpressionTag.parse("Plain reply"))
        // A tag in the middle is removed too.
        assertEquals("One. Two.", ExpressionTag.parse("One. <<mood:sleepy>>Two.").text)
    }

    @Test fun aHalfArrivedTagNeverFlashesWhileStreaming() {
        listOf("Done! <", "Done! <<", "Done! <<mo", "Done! <<mood", "Done! <<mood:", "Done! <<mood:celeb", "Done! <<mood:celebrating>>").forEach {
            assertEquals(it, "Done!", ExpressionTag.stripStreaming(it))
        }
        assertEquals("1 < 2 is true", ExpressionTag.stripStreaming("1 < 2 is true"))
    }

    @Test fun neverTwoInARowAndNeverOnSeriousTopics() {
        assertEquals(Expression.SMUG, ExpressionRules.keep(Expression.SMUG, null, "Did it work?", "It did."))
        assertNull(ExpressionRules.keep(Expression.SMUG, "sleepy", "Did it work?", "It did."))
        assertNull(ExpressionRules.keep(Expression.CELEBRATING, null, "My grandmother died last night", "I'm so sorry."))
        assertNull(ExpressionRules.keep(Expression.HEART_HANDS, null, "Thanks", "That sounds like a panic attack, let's breathe."))
        assertNull(ExpressionRules.keep(Expression.SULKING, null, "I've been so depressed lately", "I'm here."))
        // Ordinary words that only look like serious ones don't count.
        assertEquals(Expression.SMUG, ExpressionRules.keep(Expression.SMUG, null, "The deadline is Friday and I'm fired up", "You've got this."))
        assertNull(ExpressionRules.keep(null, null, "hi", "hi"))
    }

    @Test fun onlyCanonStickersInTheFolderAreUsed() {
        val items = listOf(
            sticker(1, "Smug Starai"),
            sticker(2, "smug starai alt"),
            sticker(3, "Sleepy starai (don't use)"),
            sticker(4, "sleepy starai", description = "alternate pose"),
            sticker(5, "Sleepy Starai 2"),
            sticker(6, "flustered starai", folder = 2),
            sticker(7, "celebrating starai", kind = MediaLibrary.KIND_VIDEO),
            sticker(8, "Starai heart hands"),
            sticker(9, "hands up starai"),
            sticker(10, "sulking starai, non-canon")
        )
        val candidates = ExpressionStickers.candidates(items, listOf(stickers, other))
        assertEquals(listOf(1L, 5L, 8L, 9L), candidates.map { it.id })
        assertEquals(lib(1), ExpressionStickers.match(Expression.SMUG, candidates)?.fileName)
        assertEquals(lib(5), ExpressionStickers.match(Expression.SLEEPY, candidates)?.fileName)
        assertEquals(lib(8), ExpressionStickers.match(Expression.HEART_HANDS, candidates)?.fileName)
        assertNull(ExpressionStickers.match(Expression.FLUSTERED, candidates))
        assertNull(ExpressionStickers.match(Expression.CELEBRATING, candidates))
        assertNull(ExpressionStickers.match(Expression.SULKING, candidates))
        // Several matches: the shortest label, then the oldest, every time.
        val two = listOf(sticker(11, "smug starai", createdAt = 5), sticker(12, "smug starai", createdAt = 1), sticker(13, "smug starai grin"))
        assertEquals(lib(12), ExpressionStickers.match(Expression.SMUG, two)?.fileName)
    }

    @Test fun aChoiceInSettingsWinsAndMissingOnesFallBack() {
        val items = listOf(sticker(1, "smug starai"), sticker(2, "grin"))
        val folders = listOf(stickers)
        assertEquals(lib(1), ExpressionStickers.fileFor(Expression.SMUG, items, folders, emptyMap()))
        assertEquals(lib(2), ExpressionStickers.fileFor(Expression.SMUG, items, folders, mapOf("smug" to lib(2))))
        assertNull(ExpressionStickers.fileFor(Expression.SMUG, items, folders, mapOf("smug" to ExpressionStickers.NONE)))
        // The chosen sticker was deleted: back to the automatic match, never an error.
        assertEquals(lib(1), ExpressionStickers.fileFor(Expression.SMUG, items, folders, mapOf("smug" to lib(40))))
        // No folder or nothing that matches: nothing.
        assertNull(ExpressionStickers.fileFor(Expression.SMUG, items, emptyList(), emptyMap()))
        assertNull(ExpressionStickers.fileFor(Expression.SULKING, items, folders, emptyMap()))
        assertNull(Expression.of("not-a-mood"))
        assertNull(Expression.of(null))
    }

    @Test fun staraiIsToldOnlyWhenTheSwitchIsOn() {
        val on = AuraPrompt.system(AiIdentityConfig(), expressions = true)
        assertTrue(on.contains("<<mood:KEY>>"))
        assertTrue(on.contains("heart_hands"))
        assertTrue(on.contains("never a claim that you feel anything"))
        assertFalse(AuraPrompt.system(AiIdentityConfig()).contains("<<mood"))
    }

    @Test fun theExpressionIsSavedWithTheReply() = runBlocking {
        val app: Application = ApplicationProvider.getApplicationContext()
        val db = AppDatabase.createInMemory(app)
        try {
            db.chatMessageDao().insertMessage(ChatMessageEntity(sender = Sender.AI, text = "Nailed it.", expression = "smug", sessionId = 1))
            db.chatMessageDao().insertMessage(ChatMessageEntity(sender = Sender.AI, text = "Plain.", sessionId = 1))
            val saved = db.chatMessageDao().getMessagesForSession(1).first().sortedBy { it.id }
            assertEquals(listOf("smug", null), saved.map { it.expression })
        } finally {
            db.close()
        }
    }
}
