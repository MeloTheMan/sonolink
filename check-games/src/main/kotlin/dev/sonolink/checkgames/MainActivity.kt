package dev.sonolink.checkgames

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sonolink.checkgames.ui.AppViewModel
import dev.sonolink.checkgames.ui.HomeScreen
import dev.sonolink.checkgames.ui.PracticeSetupScreen
import dev.sonolink.checkgames.ui.Screen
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
}

@Composable
private fun CheckGamesApp(vm: AppViewModel) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val table by vm.table.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }
    BackHandler(enabled = screen != Screen.Home) { vm.goHome() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when (val s = screen) {
            Screen.Home -> HomeScreen(onPractice = vm::openPracticeSetup, modifier = modifier)
            is Screen.PracticeSetup -> PracticeSetupScreen(
                botCount = s.botCount,
                onBotCount = vm::setBotCount,
                onStart = { vm.startPractice(s.botCount) },
                onBack = vm::goHome,
                modifier = modifier,
            )
            Screen.Table -> table?.let { view ->
                TableScreen(
                    view = view,
                    actions = TableActions(
                        onCard = vm::toggleCard,
                        onCheck = vm::setCheck,
                        onPlay = vm::playSelection,
                        onDraw = vm::draw,
                        onPlayAgain = vm::playAgain,
                        onHome = vm::goHome,
                    ),
                    modifier = modifier,
                )
            }
        }
    }
}
