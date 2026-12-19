package com.itantra.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.itantra.app.ui.AppRoot
import com.itantra.app.ui.theme.ITantraTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as ITantraApp
        // Show the SOS alert over the lock screen.
        lifecycleScope.launch {
            app.session.sosAlert.collect { alert ->
                if (android.os.Build.VERSION.SDK_INT >= 27) {
                    setShowWhenLocked(alert != null); setTurnScreenOn(alert != null)
                }
                if (alert != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        setContent {
            ITantraTheme {
                AppRoot(app)
            }
        }
    }
}
