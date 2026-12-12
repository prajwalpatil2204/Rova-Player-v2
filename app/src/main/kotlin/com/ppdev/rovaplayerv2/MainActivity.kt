package com.ppdev.rovaplayerv2

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppdev.rovaplayerv2.designsystem.RovaTheme
import com.ppdev.rovaplayerv2.designsystem.colors

class MainActivity : ComponentActivity() {
    private val model: RovaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by model.settings.collectAsStateWithLifecycle()
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val availableWidth = maxWidth
                RovaTheme(settings, availableWidth) {
                    val light = colors.surface.luminance() > .5f
                    SideEffect {
                        WindowCompat.getInsetsController(window, window.decorView).apply {
                            isAppearanceLightNavigationBars = light
                            isAppearanceLightStatusBars = light
                        }
                    }
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.safeDrawingPadding()) {
                            RovaApp(model, settings, rail = availableWidth >= 600.dp, expanded = availableWidth >= 840.dp)
                        }
                    }
                }
            }
        }
    }
}
