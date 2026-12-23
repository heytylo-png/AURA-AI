package com.example.apartment

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.AuraTabs
import com.example.viewmodel.AuraViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The private room survives updates. The old station shortcuts stay available in Classic. */
@Composable
fun Starpartment(viewModel: AuraViewModel, onImmersiveChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val file = remember(context) { ApartmentPack.file(context) }
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(file.isFile) }
    var classic by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !importing) {
            importing = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(context.contentResolver.openInputStream(uri)).use {
                            ApartmentPack.install(it, file)
                        }
                    }
                    installed = true
                    classic = false
                    error = null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IllegalArgumentException) {
                    error = "That file doesn’t match the V1 room. Choose the original Nova_V1_Home.html download."
                } catch (_: Exception) {
                    error = "Couldn’t copy the room. Check free space and select the downloaded file again."
                } finally {
                    importing = false
                }
            }
        }
    }
    BackHandler(enabled = classic) { classic = false }
    Column(Modifier.fillMaxSize().imePadding()) {
        val problem = error
        if (classic) {
            TextButton(onClick = { classic = false }) { Text("Back to Starpartment") }
        } else if (!installed || problem != null) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Starpartment · Star, Nova & Pip", style = MaterialTheme.typography.titleMedium)
                    Text(problem ?: "Choose Nova_V1_Home.html once. Aura keeps the 3D room on this phone.",
                        style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(enabled = !importing, onClick = { picker.launch(arrayOf("*/*")) },
                            modifier = Modifier.testTag("apartment_import")) {
                            Text(if (importing) "Checking room…" else "Import 3D room")
                        }
                        if (installed && problem != null) {
                            TextButton(onClick = { error = null }) { Text("Retry") }
                        }
                    }
                }
            }
        }
        if (!installed || classic || problem != null) {
            Box(Modifier.weight(1f)) { ApartmentScreen(viewModel) }
        } else {
            Box(Modifier.weight(1f)) {
                RoomView(
                    onImmersiveChange = onImmersiveChange,
                    onNavigate = { destination ->
                        when (destination) {
                            RoomDestination.MORE -> viewModel.setSelectedTab(AuraTabs.MORE)
                            RoomDestination.STAR_CHAT -> viewModel.setSelectedTab(AuraTabs.CHAT)
                            RoomDestination.SETTINGS -> viewModel.openSettingsAt(AuraViewModel.SETTINGS_APARTMENT)
                            RoomDestination.CLASSIC -> classic = true
                        }
                    },
                    failed = { error = it }
                )
            }
        }
    }
}

@Composable
private fun RoomView(
    onImmersiveChange: (Boolean) -> Unit,
    onNavigate: (RoomDestination) -> Unit,
    failed: (String) -> Unit
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    val browser = remember(context) {
        RoomBrowser(scope, ApartmentPrefs(context), { loading = false }, onNavigate, failed)
    }
    val view = remember(context) { WebView(context) }
    // The app bar remains available until the verified page can handle navigation.
    BackHandler(enabled = !loading) { browser.back(view) }
    if (!loading) {
        DisposableEffect(view) {
            onImmersiveChange(true)
            onDispose { onImmersiveChange(false) }
        }
    }
    DisposableEffect(view, owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> browser.visibility(view, true)
                Lifecycle.Event.ON_PAUSE -> browser.visibility(view, false)
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { view.also(browser::load) }, modifier = Modifier.fillMaxSize().testTag("apartment_3d"),
            onRelease = { browser.release(it) })
        if (loading) {
            Surface(Modifier.fillMaxSize()) {
                Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text("Opening Starpartment…", Modifier.padding(16.dp))
                }
            }
        }
    }
}
