package com.example

import com.example.ai.MemoryMatcher
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntity
import com.example.data.model.MemorySharing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only the memories that matter to a message go; Never never goes; Always always goes (within the cap). */
class MemoryMatcherTest {
    private var nextId = 1L
    private fun m(text: String, sharing: MemorySharing = MemorySharing.RELEVANT, importance: Int = 3, active: Boolean = true, category: MemoryCategory = MemoryCategory.FACT) =
        MemoryEntity(id = nextId++, content = text, category = category, importance = importance, isActive = active, sharing = sharing)

    private val memories = listOf(
        m("I'm vegetarian and I don't eat fish", category = MemoryCategory.PREFERENCE),
        m("My sister Ana lives in Denver"),
        m("I edit YouTube videos on Sundays", category = MemoryCategory.CONTEXT),
        m("Allergic to peanuts", importance = 5),
        m("I prefer short answers", sharing = MemorySharing.ALWAYS, category = MemoryCategory.IDENTITY_RULE),
        m("My bank PIN hint is the dog's name", sharing = MemorySharing.NEVER)
    )
    private fun picked(message: String, previous: String? = null) = MemoryMatcher.pick(memories, message, previous).map { it.content }

    @Test fun dinnerQuestionPicksFoodNotWork() {
        val p = picked("What should I cook for dinner tonight? Something vegetarian")
        assertTrue(p.contains("I'm vegetarian and I don't eat fish"))
        assertFalse(p.contains("I edit YouTube videos on Sundays"))
        assertFalse(p.contains("My sister Ana lives in Denver"))
    }

    @Test fun alwaysGoesNeverDoesnt() {
        for (msg in listOf("hi", "my dog's name and my bank", "what's the weather in Denver")) {
            val p = picked(msg)
            assertTrue(msg, p.contains("I prefer short answers"))
            assertFalse(msg, p.contains("My bank PIN hint is the dog's name"))
        }
    }

    @Test fun ordinaryWordsDontCount() {
        assertEquals(listOf("I prefer short answers"), picked("Can you tell me what you think about this?"))
    }

    @Test fun followUpUsesTheLastMessage() {
        assertTrue(picked("what about next weekend?", previous = "Plan a visit to my sister in Denver").contains("My sister Ana lives in Denver"))
    }

    @Test fun simpleWordEndingsMatch() {
        assertTrue(picked("I'm editing a video for the channel").contains("I edit YouTube videos on Sundays"))
    }

    @Test fun capsAndOffMemories() {
        val many = (1..10).map { m("Note $it about guitar practice", sharing = MemorySharing.ALWAYS, importance = it % 5 + 1) } +
            (1..10).map { m("Guitar string gauge $it", sharing = MemorySharing.RELEVANT) } +
            (1..10).map { m("Recipe for soup number $it", sharing = MemorySharing.RELEVANT) } +
            m("Guitar memory that is off", active = false)
        val p = MemoryMatcher.pick(many, "help me with guitar")
        assertEquals(MemoryMatcher.MAX_ALWAYS, p.count { it.sharing == MemorySharing.ALWAYS })
        assertEquals(MemoryMatcher.MAX_RELEVANT, p.count { it.sharing == MemorySharing.RELEVANT })
        assertTrue(p.none { !it.isActive })
    }
}
