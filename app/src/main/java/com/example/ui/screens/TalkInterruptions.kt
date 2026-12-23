package com.example.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.viewmodel.AuraViewModel

/** Only the foreground conversation owns the playback mic. It survives the change
 * from SPEAKING to LISTENING, but never navigation, a session switch or backgrounding. */
@Composable
internal fun TalkInterruptions(
    viewModel: AuraViewModel, home: Boolean, active: Boolean, onSpoken: (String, () -> Boolean) -> Unit
) {
    val enabled by viewModel.voiceInterruptions.collectAsState()
    if (!active || !enabled) return
    val session by viewModel.activeSession.collectAsState()
    val deliver by rememberUpdatedState(onSpoken)
    LifecycleResumeEffect(viewModel, home, session?.id) {
        val detach = viewModel.bindVoiceInterruptions(home) { text, valid -> deliver(text, valid) }
        onPauseOrDispose { detach() }
    }
}
