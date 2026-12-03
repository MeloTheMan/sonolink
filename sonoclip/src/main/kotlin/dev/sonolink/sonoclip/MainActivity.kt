package dev.sonolink.sonoclip

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import dev.sonolink.sonoclip.ui.MainScreen
import dev.sonolink.sonoclip.ui.theme.SonoClipTheme

/** Single activity of SonoClip; screens are Compose state, not activities. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SonoClipTheme {
                Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
                    MainScreen(Modifier.padding(padding))
                }
            }
        }
    }
}
