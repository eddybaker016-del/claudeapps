package com.example.approw.allapps

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.example.approw.AppTheme

/** Every app on the phone under your own categories. Opened by the All apps button and icon. */
class AllAppsActivity : ComponentActivity() {
    private val refresh = mutableIntStateOf(0)
    private val opened = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { AllAppsScreen(refresh.intValue, opened.intValue, onOpened = { finish() }) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        opened.intValue++ // tapped again while still open behind: start fresh at the top
    }

    override fun onResume() {
        super.onResume()
        refresh.intValue++ // an app may have been installed or removed meanwhile
    }
}
