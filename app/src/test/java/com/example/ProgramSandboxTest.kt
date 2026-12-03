package com.example

import android.app.Application
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.ProgramEntity
import com.example.programs.ProgramSandbox
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A program can compute and draw, and nothing else: no network, no files, no sensors, no way out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProgramSandboxTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun request(url: String) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = false
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    @Test fun settingsAreLockedDown() {
        val view = WebView(app)
        ProgramSandbox.configure(view) {}
        val s = view.settings
        assertTrue(s.javaScriptEnabled)
        assertTrue(s.domStorageEnabled)
        assertFalse(s.allowFileAccess)
        assertFalse(s.allowContentAccess)
        assertFalse(s.javaScriptCanOpenWindowsAutomatically)
        assertTrue(s.blockNetworkLoads)
    }

    @Test fun everyRequestIsAnsweredEmptyAndNavigationIsBlocked() {
        val view = WebView(app)
        val client = ProgramSandbox.Client {}
        for (url in listOf("https://example.com/steal?x=1", "http://10.0.0.1/", "file:///sdcard/a.jpg", "content://media/external/1")) {
            val response = client.shouldInterceptRequest(view, request(url))
            assertEquals(403, response.statusCode)
            assertEquals(-1, response.data.read())
            assertTrue(client.shouldOverrideUrlLoading(view, request(url)))
        }
    }

    @Test fun permissionRequestsAreRefused() {
        var denied = false
        var granted = false
        val req = object : PermissionRequest() {
            override fun getOrigin(): Uri = Uri.parse(ProgramSandbox.origin(3))
            override fun getResources() = arrayOf(RESOURCE_VIDEO_CAPTURE, RESOURCE_AUDIO_CAPTURE)
            override fun grant(resources: Array<out String>?) { granted = true }
            override fun deny() { denied = true }
        }
        ProgramSandbox.Chrome().onPermissionRequest(req)
        assertTrue(denied)
        assertFalse(granted)
        assertFalse(ProgramSandbox.Chrome().onCreateWindow(null, false, true, null))
    }

    @Test fun policyComesFirstAndEachProgramHasItsOwnOrigin() {
        val page = ProgramSandbox.wrap("<!doctype html><html><head><script>fetch('https://x.test')</script></head></html>")
        assertTrue(page.startsWith("<!DOCTYPE html><meta http-equiv=\"Content-Security-Policy\""))
        assertTrue(page.indexOf("Content-Security-Policy") < page.indexOf("<script>"))
        assertTrue(ProgramSandbox.CSP.contains("connect-src 'none'"))
        assertTrue(ProgramSandbox.CSP.contains("default-src 'none'"))
        assertNotEquals(ProgramSandbox.origin(1), ProgramSandbox.origin(2))
        assertTrue(ProgramSandbox.origin(7).endsWith(".invalid"))
    }

    @Test fun programsAreStoredAndProjectDeletionKeepsThem() = runBlocking {
        val db = AppDatabase.createInMemory(app)
        val dao = db.programDao()
        val id = dao.insert(ProgramEntity(title = "Tip calculator", html = "<p>hi</p>", projectId = 4))
        dao.clearProject(4)
        val p = dao.getById(id)!!
        assertNull(p.projectId)
        assertEquals("Tip calculator", dao.observeAll().first().single().title)
        dao.delete(id)
        assertEquals(0, dao.count())
        db.close()
    }
}
