package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import com.example.overlay.FloatingTerminalService
import com.example.service.TermuxSessionService
import com.example.ui.ScxTermuxScreen
import com.example.ui.TerminalViewModel
import com.example.ui.theme.ScxTermuxTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val terminalViewModel: TerminalViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        // Start persistent Termux notification panel with Acquire/Release Wakelock & Exit
        TermuxSessionService.start(this)

        lifecycleScope.launch {
            TermuxSessionService.exitRequests.collect {
                finishAndRemoveTask()
                finishAffinity()
            }
        }

        setContent {
            ScxTermuxTheme {
                ScxTermuxScreen(viewModel = terminalViewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (FloatingTerminalService.isRunning) {
            FloatingTerminalService.stop(this)
        }
        terminalViewModel.syncOverlayClosedOnAppForeground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (FloatingTerminalService.isRunning) {
            FloatingTerminalService.stop(this)
            terminalViewModel.syncOverlayClosedOnAppForeground()
        }
    }
}
