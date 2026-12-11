package com.lifelive.streaming

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.lifelive.streaming.camera.CameraModeScreen
import com.lifelive.streaming.ui.DirectorScreen
import com.lifelive.streaming.ui.HomeScreen
import com.lifelive.streaming.ui.LifeLiveTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A control room must never fall asleep mid-show.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val app = application as LifeLiveApp
        setContent {
            LifeLiveTheme {
                AppRoot(app)
            }
        }
    }
}

private enum class Screen { HOME, DIRECTOR, CAMERA }

@Composable
private fun AppRoot(app: LifeLiveApp) {
    val context = LocalContext.current
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var pending by rememberSaveable { mutableStateOf<Screen?>(null) }

    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val target = pending
        pending = null
        when (target) {
            Screen.DIRECTOR -> {
                if (result[Manifest.permission.RECORD_AUDIO] == true || granted(Manifest.permission.RECORD_AUDIO)) {
                    screen = Screen.DIRECTOR
                } else {
                    Toast.makeText(context, "Microphone permission is needed to go live.", Toast.LENGTH_LONG).show()
                }
            }
            Screen.CAMERA -> {
                if (result[Manifest.permission.CAMERA] == true || granted(Manifest.permission.CAMERA)) {
                    screen = Screen.CAMERA
                } else {
                    Toast.makeText(context, "Camera permission is needed for camera mode.", Toast.LENGTH_LONG).show()
                }
            }
            else -> {}
        }
    }

    fun open(target: Screen) {
        val needed = buildList {
            if (target == Screen.DIRECTOR) {
                add(Manifest.permission.RECORD_AUDIO)
                add(Manifest.permission.CAMERA)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.CAMERA)
            }
        }.filterNot { granted(it) }
        if (needed.isEmpty()) {
            screen = target
        } else {
            pending = target
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    when (screen) {
        Screen.HOME -> HomeScreen(
            onDirector = { open(Screen.DIRECTOR) },
            onCamera = { open(Screen.CAMERA) },
        )
        Screen.DIRECTOR -> DirectorScreen(engine = app.engine, onExit = { screen = Screen.HOME })
        Screen.CAMERA -> CameraModeScreen(onExit = { screen = Screen.HOME })
    }
}
