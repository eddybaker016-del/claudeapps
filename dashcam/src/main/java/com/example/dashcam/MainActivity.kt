package com.example.dashcam

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DashcamTheme { DashcamApp() }
        }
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
