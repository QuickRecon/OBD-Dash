package com.obddash

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.obddash.ui.DashColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.obddash.ui.App
import com.obddash.ui.ObdTheme

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        (application as ObdApp).controller.setPhoneVisible(true)
    }

    override fun onStop() {
        if (!isChangingConfigurations) (application as ObdApp).controller.setPhoneVisible(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A dashboard shouldn't let the screen sleep.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = (application as ObdApp).controller
        val initialTheme = controller.state.value.appTheme
        setContent {
            // Only the theme setting, so live data updates don't recompose this level.
            val theme by remember { controller.state.map { it.appTheme }.distinctUntilChanged() }
                .collectAsStateWithLifecycle(initialTheme)
            val dark = when (theme) {
                AppTheme.SYSTEM -> isSystemInDarkTheme()
                AppTheme.LIGHT -> false
                AppTheme.DARK -> true
            }
            ObdTheme(dark) {
                // Status/navigation bar icons and the window behind the app follow the app theme,
                // not the phone's, so they stay readable when the two differ.
                DisposableEffect(dark) {
                    val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    window.setBackgroundDrawable(ColorDrawable(DashColors.Bg.toArgb()))
                    onDispose { }
                }
                App()
            }
        }
    }
}
