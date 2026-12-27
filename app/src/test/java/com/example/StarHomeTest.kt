package com.example

import android.app.Application
import androidx.compose.ui.unit.dp
import com.example.rig.StarAttention
import com.example.ui.screens.starPortraitHeight
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.ui.AuraTabs
import com.example.ui.MainScreen
import com.example.ui.screens.StarHomeTalk
import com.example.voice.VoiceState
import com.example.ui.theme.AuraTheme
import com.example.viewmodel.AuraViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Which reply the home screen shows for a Talk exchange. */
class StarHomeTalkTest {
    @Test fun bothPartsCanUseTheCurrentReplyFaceWithoutPickingAnOldOne() {
        val full = "One peanut. He asked for two."
        assertTrue(StarHomeTalk.matchesPlayback(full, full, false))
        assertTrue(StarHomeTalk.matchesPlayback("One peanut.", full, true))
        assertTrue(StarHomeTalk.matchesPlayback("He asked for two.", full, true))
        assertFalse(StarHomeTalk.matchesPlayback("One peanut.", full, false))
        assertFalse(StarHomeTalk.matchesPlayback("two.", full, true))
    }

    @Test fun oneTapInterruptionOnlyDuringPlayback() {
        for (state in VoiceState.values()) {
            assertEquals(state == VoiceState.SPEAKING, StarHomeTalk.canInterrupt(state))
        }
    }

    @Test fun attentionFollowsChatAndYieldsToVoice() {
        assertEquals(StarAttention.IDLE, StarAttention.from(false, false, false, false))
        assertEquals(StarAttention.TYPING, StarAttention.from(false, false, false, true))
        assertEquals(StarAttention.THINKING, StarAttention.from(false, true, false, true))
        assertEquals(StarAttention.REPLYING, StarAttention.from(false, true, true, false))
        assertEquals(StarAttention.IDLE, StarAttention.from(true, true, true, true))
    }

    @Test fun portraitReservesSpaceForTheKeyboardAndComposer() {
        assertEquals(320.dp, starPortraitHeight(800.dp))
        assertEquals(152.dp, starPortraitHeight(400.dp))
        assertEquals(0.dp, starPortraitHeight(225.dp))
    }

    private val replies = listOf(100L to "old reply", 500L to "new reply")

    @Test fun nothingBeforeATalk() {
        assertNull(StarHomeTalk.replyToShow(null, generating = false, streaming = null, replies = replies))
    }

    @Test fun liveTextWhileSheWrites() {
        assertEquals("typing", StarHomeTalk.replyToShow(400L, generating = true, streaming = "typing", replies = replies))
        assertNull(StarHomeTalk.replyToShow(400L, generating = true, streaming = "", replies = replies))
    }

    @Test fun herFirstReplyAfterTheTalkNotAnOlderOne() {
        assertEquals("new reply", StarHomeTalk.replyToShow(400L, generating = false, streaming = null, replies = replies))
        assertNull(StarHomeTalk.replyToShow(600L, generating = false, streaming = null, replies = replies))
    }
}

/** Back and the More highlight, as plain rules. */
class AuraTabsTest {
    @Test fun backGoesToMoreFromItsScreensAndHomeOtherwise() {
        assertNull(AuraTabs.backFrom(AuraTabs.STAR))
        assertEquals(AuraTabs.STAR, AuraTabs.backFrom(AuraTabs.CHAT))
        assertEquals(AuraTabs.STAR, AuraTabs.backFrom(AuraTabs.MORE))
        for (tab in listOf(AuraTabs.PROJECTS, AuraTabs.TASKS, AuraTabs.MEMORY, AuraTabs.IDENTITY, AuraTabs.APARTMENT, AuraTabs.DASHBOARD)) {
            assertEquals(AuraTabs.MORE, AuraTabs.backFrom(tab))
        }
        assertEquals(AuraTabs.MORE, AuraTabs.backFrom(AuraTabs.CLOSET))
    }

    @Test fun moreIsHighlightedForEverythingButStarAndChat() {
        assertFalse(AuraTabs.moreSelected(AuraTabs.STAR))
        assertFalse(AuraTabs.moreSelected(AuraTabs.CHAT))
        assertTrue(AuraTabs.moreSelected(AuraTabs.MORE))
        assertTrue(AuraTabs.moreSelected(AuraTabs.APARTMENT))
    }
}

/** Star's home opens first; Talk and Type reach Chat; More reaches everything else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StarHomeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private var lastViewModel: AuraViewModel? = null

    @After fun close() {
        rule.runOnUiThread { lastViewModel?.setSelectedTab(AuraTabs.STAR) }
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 1_000) {
            Thread.sleep(20)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        rule.waitForIdle()
        AppDatabase.closeDatabase()
    }

    private fun open(): AuraViewModel {
        val viewModel = AuraViewModel(app).also { lastViewModel = it }
        rule.setContent { AuraTheme(darkTheme = true) { MainScreen(viewModel = viewModel) } }
        rule.waitForIdle()
        return viewModel
    }

    @Test fun appOpensToStarWithTalkAndType() {
        val viewModel = open()
        assertEquals(AuraTabs.STAR, viewModel.selectedTab.value)
        rule.onNodeWithTag("star_home").assertIsDisplayed()
        rule.onNodeWithTag("star_home_body").assertIsDisplayed()
        rule.onNodeWithTag("star_home_talk").assertIsDisplayed()
        rule.onNodeWithTag("star_home_type").assertIsDisplayed()
        rule.onNodeWithTag("star_home_talk_now").assertDoesNotExist()
        rule.onNodeWithTag("star_home_hands_free").assertIsDisplayed()
        rule.onNodeWithTag("nav_tab_star").assertIsSelected()
    }

    @Test fun previewPanelOffersTheWholeGestureSetWithoutOpeningChat() {
        rule.setContent { AuraTheme { com.example.rig.StarMotionSettingsCard() } }
        rule.onNodeWithTag("open_motion_preview").performClick()
        rule.onNodeWithTag("preview_star").assertIsDisplayed()
        for (name in listOf("nod", "shake", "shrug", "amused", "curious", "skeptical", "concerned",
            "thinking", "typing", "listening", "replying", "speaking")) {
            rule.onNodeWithTag("preview_$name").assertExists()
        }
        rule.onNodeWithTag("preview_sequence").performClick()
        rule.onNodeWithTag("chat_input_field").assertDoesNotExist()
    }

    @Test fun typeOpensChat() {
        val viewModel = open()
        rule.onNodeWithTag("star_home_type").performClick()
        rule.waitForIdle()
        assertEquals(AuraTabs.CHAT, viewModel.selectedTab.value)
        rule.onNodeWithTag("star_home_body").assertIsDisplayed()
        rule.onNodeWithTag("star_chat_panel").assertIsDisplayed()
    }

    @Test fun chatTabKeepsStarAndShowsComposer() {
        open()
        rule.onNodeWithTag("nav_tab_chat").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("star_home_body").assertIsDisplayed()
        rule.onNodeWithTag("chat_input_field").assertIsDisplayed()
        rule.onNodeWithTag("nav_tab_star").performClick()
        rule.onNodeWithTag("star_chat_panel").assertDoesNotExist()
        rule.onNodeWithTag("star_home_talk").assertIsDisplayed()
    }

    @Test fun talkStaysOnStarsHome() {
        val viewModel = open()
        rule.onNodeWithTag("star_home_talk").performClick()
        rule.waitForIdle()
        // Talk listens here (or asks for the mic); it never leaves her home.
        assertEquals(AuraTabs.STAR, viewModel.selectedTab.value)
        rule.onNodeWithTag("star_home").assertIsDisplayed()
    }

    @Test fun nothingHeardSendsNothing() {
        val viewModel = open()
        assertFalse(viewModel.sendFromHome("   "))
        assertFalse(viewModel.isGenerating.value)
    }

    @Test fun handsFreeTalkShowsStarInHerOutfitAndEndsBackHome() {
        // Same setup as the drive screen test: mic allowed, drive prefs clean, a chat to continue.
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        app.getSharedPreferences("aura_drive", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        kotlinx.coroutines.runBlocking {
            AppDatabase.getInstance(app).chatSessionDao().insertSession(com.example.data.model.ChatSessionEntity(title = "Evening"))
        }
        val viewModel = open()
        rule.onNodeWithTag("star_home_hands_free").assertExists().performClick()
        rule.waitUntil(10_000) { viewModel.driveMode.value }
        assertTrue(viewModel.talkMode.value)
        rule.onNodeWithTag("talk_screen").assertExists()
        rule.onNodeWithTag("talk_star").assertExists()
        // Tapping her when she isn't speaking does nothing (it only interrupts her voice).
        rule.onNodeWithTag("talk_star").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.talkMode.value)
        // Close the mic so the loop doesn't run under the test.
        rule.onNodeWithTag("drive_mute").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("end_drive").performClick()
        rule.waitForIdle()
        assertFalse(viewModel.driveMode.value)
        assertFalse(viewModel.talkMode.value)
        assertEquals(AuraTabs.STAR, viewModel.selectedTab.value)
        rule.runOnUiThread { viewModel.setDriveMuted(false) }
    }

    @Test fun moreReachesTheApartmentAndSettings() {
        val viewModel = open()
        rule.onNodeWithTag("nav_tab_more").performClick()
        rule.waitForIdle()
        assertEquals(AuraTabs.MORE, viewModel.selectedTab.value)
        rule.onNodeWithTag("more_apartment").performClick()
        rule.waitForIdle()
        assertEquals(AuraTabs.APARTMENT, viewModel.selectedTab.value)
        rule.onNodeWithTag("nav_tab_more").assertIsSelected()

        rule.runOnUiThread { viewModel.setSelectedTab(AuraTabs.MORE) }
        rule.waitForIdle()
        rule.onNodeWithTag("more_closet").performClick()
        rule.waitForIdle()
        assertEquals(AuraTabs.CLOSET, viewModel.selectedTab.value)
        rule.onNodeWithTag("closet_current").assertIsDisplayed()
        // Suggest only fills the chat box; it never changes what she wears.
        val before = viewModel.wardrobe.value.outfit
        val other = com.example.ai.Outfit.entries.first { it != before }
        rule.onNodeWithTag("closet_suggest_${other.key}").performClick()
        rule.waitForIdle()
        assertEquals(AuraTabs.CHAT, viewModel.selectedTab.value)
        assertEquals(before, viewModel.wardrobe.value.outfit)

        rule.runOnUiThread { viewModel.setSelectedTab(AuraTabs.MORE) }
        rule.waitForIdle()
        rule.onNodeWithTag("more_settings").performClick()
        rule.waitForIdle()
        assertTrue(viewModel.showSettings.value)
    }
}
