package com.techdevourer.anycraft

import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.techdevourer.anycraft.ui.AnyCraftApp
import com.techdevourer.anycraft.ui.AnyCraftTheme

class MainActivity : ComponentActivity() {
    private val model: CraftViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContent {
            AnyCraftTheme { AnyCraftApp(model) }
        }
    }

    /** Android calls this when the controller is plugged in while the app is already open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        model.lookForController(ask = true)
    }

    override fun onStart() {
        super.onStart()
        model.onVisible()
    }

    override fun onStop() {
        model.onHidden()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
