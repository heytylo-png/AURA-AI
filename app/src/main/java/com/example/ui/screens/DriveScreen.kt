package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.viewmodel.AuraViewModel
import com.example.voice.DriveMode
import com.example.voice.VoiceState

/**
 * The drive screen: black, nearly empty, and hands-free. Starai listens, answers aloud, then listens
 * again. Tap anywhere to pause or resume; "End drive" (or Back) returns to the app.
 */
@Composable
fun DriveScreen(viewModel: AuraViewModel) {
    val context = LocalContext.current
    val voiceState by viewModel.voiceManager.voiceState.collectAsState()
    val generating by viewModel.isGenerating.collectAsState()
    val busy by viewModel.driveBusy.collectAsState()
    val identity by viewModel.identity.collectAsState()
    var paused by remember { mutableStateOf(false) }
    var misses by remember { mutableIntStateOf(0) }
    var hasMic by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMic = granted
        if (!granted) paused = true
    }

    BackHandler { viewModel.endDrive() }

    // The screen stays on for the whole drive.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(Unit) { if (!hasMic) micPermission.launch(Manifest.permission.RECORD_AUDIO) }

    // The hands-free loop: whenever nothing is being heard, thought or said, listen again.
    LaunchedEffect(voiceState, generating, busy, paused, hasMic) {
        if (paused || !hasMic || generating || busy || voiceState != VoiceState.IDLE) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        viewModel.voiceManager.startListening(
            onResult = { spoken ->
                misses = 0
                viewModel.sendMessage(spoken)
            },
            onError = {
                misses += 1
                if (misses >= DriveMode.MAX_MISSES) {
                    paused = true
                    misses = 0
                }
            }
        )
    }

    val status = when {
        !hasMic -> "Microphone needed"
        paused -> "Paused · tap to talk"
        generating || busy -> "Thinking"
        voiceState == VoiceState.SPEAKING -> "Speaking"
        voiceState == VoiceState.PROCESSING -> "Thinking"
        voiceState == VoiceState.LISTENING -> "Listening"
        else -> "…"
    }
    val active = !paused && hasMic
    val pulse = rememberInfiniteTransition(label = "drive")
    val scale by pulse.animateFloat(
        initialValue = 0.92f,
        targetValue = if (active && voiceState != VoiceState.IDLE) 1.08f else 0.96f,
        animationSpec = infiniteRepeatable(tween(if (voiceState == VoiceState.SPEAKING) 700 else 1400), RepeatMode.Reverse),
        label = "pulse"
    )
    val ring = when {
        !active -> Color(0xFF3A3A3A)
        voiceState == VoiceState.LISTENING -> Color(0xFF7FD1AE)
        voiceState == VoiceState.SPEAKING -> Color(0xFFB9A4FF)
        else -> Color(0xFF8A8A8A)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("drive_screen")
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (!hasMic) {
                    micPermission.launch(Manifest.permission.RECORD_AUDIO)
                } else if (paused) {
                    misses = 0
                    paused = false
                } else {
                    paused = true
                    viewModel.stopVoice()
                }
            }
            .safeDrawingPadding()
    ) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Driving with ${identity.name}", color = Color(0xFF9A9A9A), fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(180.dp).scale(scale).clip(CircleShape).background(ring.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(110.dp).clip(CircleShape).background(ring))
                }
                Spacer(Modifier.height(32.dp))
                Text(status, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Medium)
            }
            Button(
                onClick = { viewModel.endDrive() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A), contentColor = Color.White),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().height(72.dp).testTag("end_drive")
            ) { Text("End drive", fontSize = 22.sp) }
        }
    }
}
