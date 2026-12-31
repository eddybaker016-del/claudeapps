package com.example.dashcam

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {
    /** Counts up each time the widget's clips button asks for the Videos tab. */
    private var clipsAsked by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        Thread { runCatching { FullVideo.tidyShared(applicationContext) } }.start()
        enableEdgeToEdge()
        setContent {
            DashcamTheme { DashcamApp(clipsAsked) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action == ACTION_CLIPS) clipsAsked++
    }

    companion object {
        const val ACTION_CLIPS = "com.example.dashcam.CLIPS"
    }
}

@Composable
fun DashcamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFFF6B5E),
            onPrimary = Color(0xFF3A0905),
            primaryContainer = Color(0xFF5C1A14),
            onPrimaryContainer = Color(0xFFFFDAD5),
            secondaryContainer = Color(0xFF3A3F45),
            onSecondaryContainer = Color(0xFFE2E6EA),
            background = Color(0xFF101214),
            surface = Color(0xFF101214),
            surfaceContainer = Color(0xFF1A1D21),
        ),
        content = content,
    )
}
