package com.example.dashcam

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * What the widget's round button opens: an invisible screen that starts filming and is gone again,
 * without showing the app. It looks at the camera permission at the moment of the tap (a permission
 * given "only this time" ends by itself), and if it's missing, asks right there on the home screen.
 */
class FilmActivity : ComponentActivity() {

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (has(Manifest.permission.CAMERA)) {
            film()
        } else {
            // Android stops showing the question after two refusals, so point to the switch itself.
            if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                Toast.makeText(this, "Tap Permissions, then Camera, and allow it for Dashcam", Toast.LENGTH_LONG).show()
                runCatching {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }
            } else {
                Toast.makeText(this, "Dashcam needs the camera to film", Toast.LENGTH_LONG).show()
            }
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // turned while the question is showing
        if (RecorderService.state.value.recording) {
            DashcamWidget.updateAll(this)
            finish()
        } else if (has(Manifest.permission.CAMERA)) {
            film()
        } else {
            ask.launch(
                buildList {
                    add(Manifest.permission.CAMERA)
                    if (Prefs.load(this@FilmActivity).sound) add(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                }.filterNot { has(it) }.toTypedArray(),
            )
        }
    }

    private fun film() {
        ContextCompat.startForegroundService(
            this,
            Intent(this, RecorderService::class.java)
                .setAction(RecorderService.ACTION_START)
                .putExtra(RecorderService.EXTRA_MODE, DashcamWidget.mode(this).name),
        )
        finish()
    }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this as Context, p) == PackageManager.PERMISSION_GRANTED

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
