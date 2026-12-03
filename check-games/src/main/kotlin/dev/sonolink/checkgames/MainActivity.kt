package dev.sonolink.checkgames

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sonolink.android.SonoLinkAndroid
import dev.sonolink.checkgames.multiplayer.LobbyPresenter
import dev.sonolink.checkgames.ui.AppViewModel
import dev.sonolink.checkgames.ui.HomeActions
import dev.sonolink.checkgames.ui.HomeScreen
import dev.sonolink.checkgames.ui.JoinListScreen
import dev.sonolink.checkgames.ui.LeaveDialog
import dev.sonolink.checkgames.ui.LobbyScreen
import dev.sonolink.checkgames.ui.PracticeSetupScreen
import dev.sonolink.checkgames.ui.RulesScreen
import dev.sonolink.checkgames.ui.Screen
import dev.sonolink.checkgames.ui.SettingsScreen
import dev.sonolink.checkgames.ui.TableActions
import dev.sonolink.checkgames.ui.TableScreen
import dev.sonolink.checkgames.ui.theme.CheckGamesTheme

/** Single activity of Check Games; screens are Compose state, not activities. */
class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CheckGamesTheme { CheckGamesApp(viewModel) }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onVolumeRatio(SonoLinkAndroid.mediaVolumeRatio(this))
    }
}

/** What to do once the microphone permission is granted. */
private enum class PendingMic { HOST, JOIN, NONE }

@Composable
private fun CheckGamesApp(vm: AppViewModel) {
    val context = LocalContext.current
    val screen by vm.screen.collectAsStateWithLifecycle()
    val table by vm.table.collectAsStateWithLifecycle()
    val lobby by vm.lobby.collectAsStateWithLifecycle()
    val joinList by vm.joinList.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val permissionDenied by vm.permissionDenied.collectAsStateWithLifecycle()
    val volumeHint by vm.volumeHint.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var pending by remember { mutableStateOf(PendingMic.NONE) }
    var confirmLeave by remember { mutableStateOf(false) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onPermissionResult(granted)
        if (granted) {
            when (pending) {
                PendingMic.HOST -> vm.hostGame()
                PendingMic.JOIN -> vm.openJoinList()
                PendingMic.NONE -> Unit
            }
        }
        pending = PendingMic.NONE
    }
    val withMic = { action: PendingMic ->
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        vm.onVolumeRatio(SonoLinkAndroid.mediaVolumeRatio(context))
        when {
            granted && action == PendingMic.HOST -> vm.hostGame()
            granted && action == PendingMic.JOIN -> vm.openJoinList()
            granted -> vm.onPermissionResult(true)
            else -> {
                pending = action
                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }
    BackHandler(enabled = screen != Screen.Home) {
        if (screen == Screen.Table && vm.inMultiplayerGame && table?.winnerName == null) {
            confirmLeave = true
        } else {
            vm.goHome()
        }
    }
    if (confirmLeave) {
        LeaveDialog(
            onConfirm = {
                confirmLeave = false
                vm.goHome()
            },
            onDismiss = { confirmLeave = false },
        )
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when (val s = screen) {
            Screen.Home -> HomeScreen(
                actions = HomeActions(
                    onPractice = vm::openPracticeSetup,
                    onHost = { withMic(PendingMic.HOST) },
                    onJoin = { withMic(PendingMic.JOIN) },
                    onRules = vm::openRules,
                    onSettings = vm::openSettings,
                    onRetryPermission = { withMic(PendingMic.NONE) },
                ),
                playerName = settings.name,
                permissionText = if (permissionDenied) LobbyPresenter.PERMISSION_TEXT else null,
                modifier = modifier,
            )
            is Screen.PracticeSetup -> PracticeSetupScreen(
                botCount = s.botCount,
                onBotCount = vm::setBotCount,
                onStart = { vm.startPractice(s.botCount) },
                onBack = vm::goHome,
                modifier = modifier,
            )
            Screen.Lobby -> LobbyScreen(
                view = lobby,
                volumeHint = volumeHint,
                onStart = vm::startGame,
                onLeave = vm::goHome,
                modifier = modifier,
            )
            Screen.JoinList -> JoinListScreen(
                view = joinList,
                volumeHint = volumeHint,
                onJoin = vm::join,
                onBack = vm::goHome,
                modifier = modifier,
            )
            Screen.Settings -> SettingsScreen(
                settings = settings,
                onSave = { edited ->
                    vm.updateSettings(edited)
                    vm.goHome()
                },
                modifier = modifier,
            )
            Screen.Rules -> RulesScreen(onBack = vm::goHome, modifier = modifier)
            Screen.Table -> table?.let { view ->
                TableScreen(
                    view = view,
                    actions = TableActions(
                        onCard = vm::toggleCard,
                        onCheck = vm::setCheck,
                        onPlay = vm::playSelection,
                        onDraw = vm::draw,
                        onPlayAgain = if (vm.canPlayAgain) vm::playAgain else null,
                        onHome = vm::goHome,
                    ),
                    modifier = modifier,
                )
            }
        }
    }
}
