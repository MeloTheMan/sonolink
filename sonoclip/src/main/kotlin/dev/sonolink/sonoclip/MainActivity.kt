package dev.sonolink.sonoclip

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sonolink.android.SonoLinkAndroid
import dev.sonolink.sonoclip.ui.ClipViewModel
import dev.sonolink.sonoclip.ui.ConfirmDialog
import dev.sonolink.sonoclip.ui.MainActions
import dev.sonolink.sonoclip.ui.MainScreen
import dev.sonolink.sonoclip.ui.MainState
import dev.sonolink.sonoclip.ui.Screen
import dev.sonolink.sonoclip.ui.SettingsScreen
import dev.sonolink.sonoclip.ui.theme.SonoClipTheme
import kotlinx.coroutines.delay

/** Single activity of SonoClip; screens are Compose state, not activities. */
class MainActivity : ComponentActivity() {
    private val viewModel: ClipViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SonoClipTheme { SonoClipApp(viewModel) }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onPermission(hasMic())
        viewModel.onForeground()
    }

    override fun onResume() {
        super.onResume()
        viewModel.onVolumeRatio(SonoLinkAndroid.mediaVolumeRatio(this))
        viewModel.onResumed()
    }

    override fun onPause() {
        viewModel.onPaused()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) viewModel.onFocusGained()
    }

    override fun onStop() {
        viewModel.onBackground()
        super.onStop()
    }

    private fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
}

@Composable
private fun SonoClipApp(vm: ClipViewModel) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val micGranted by vm.micGranted.collectAsStateWithLifecycle()
    val sending by vm.sending.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val volumeHint by vm.volumeHint.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val confirm by vm.confirm.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var askedOnce by rememberSaveable { mutableStateOf(false) }
    val now by produceState(SonoLinkAndroid.clock.nowMs()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = SonoLinkAndroid.clock.nowMs()
        }
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onPermission(granted)
    }

    LaunchedEffect(micGranted) {
        // First launch: ask once; afterwards the permission card's button asks again (K-R7.1).
        if (!micGranted && !askedOnce) {
            askedOnce = true
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }
    BackHandler(enabled = screen != Screen.Main) { vm.openMain() }
    confirm?.let { ConfirmDialog(it, onConfirm = vm::confirmShare, onDismiss = vm::dismissConfirm) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when (screen) {
            Screen.Main -> MainScreen(
                state = MainState(status, micGranted, sending, entries, volumeHint, now),
                actions = MainActions(
                    onShare = vm::shareClipboard,
                    onCancel = vm::cancelShare,
                    onCopy = vm::copy,
                    onSettings = vm::openSettings,
                    onAllowMic = {
                        val activity = context as? Activity
                        val canAsk = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
                        if (askedOnce && canAsk == false) {
                            // "Don't ask again": the system no longer shows the dialog, open the app's settings.
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(Uri.fromParts("package", context.packageName, null)),
                            )
                        } else {
                            askedOnce = true
                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                ),
                modifier = modifier,
            )
            Screen.Settings -> SettingsScreen(settings = settings, onSave = vm::updateSettings, modifier = modifier)
        }
    }
}

private const val CLOCK_TICK_MS = 30_000L
