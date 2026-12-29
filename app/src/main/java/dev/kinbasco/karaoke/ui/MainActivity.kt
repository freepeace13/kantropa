package dev.kinbasco.karaoke.ui

import android.Manifest
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.kinbasco.karaoke.KaraokeApp
import dev.kinbasco.karaoke.service.HostService
import dev.kinbasco.karaoke.service.RoomRuntime

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            KaraokeTheme {
                Surface(Modifier.fillMaxSize()) {
                    val room by RoomRuntime.room.collectAsStateWithLifecycle()
                    val r = room
                    val config by (application as KaraokeApp).config.config.collectAsStateWithLifecycle()
                    if (r == null) StartScreen(config) { HostService.start(this) } else RoomScreen(r) { HostService.stop(this) }
                }
            }
        }
    }

    /** The app can stay in memory for days, so the check when its process starts isn't enough to notice a new version. */
    override fun onStart() {
        super.onStart()
        if (RoomRuntime.room.value == null) (application as KaraokeApp).config.checkIfOld()
    }
}
