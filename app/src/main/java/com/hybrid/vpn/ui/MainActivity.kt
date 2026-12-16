package com.hybrid.vpn.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.google.android.material.color.DynamicColors
import com.hybrid.vpn.R
import com.hybrid.vpn.ui.theme.HybridVpnTheme
import com.hybrid.vpn.ui.viewmodel.MainViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // Apply dynamic colors on Android 12+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            DynamicColors.applyToActivitiesIfAvailable(this)
        }

        // Handle intent actions
        handleIntent(intent)

        setContent {
            HybridVpnTheme {
                Surface(
                    modifier = androidx.compose.ui.Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val navController = rememberNavController()
                    NavHost(navController, startDestination = "cascade") {
                        composable("cascade") {
                            CascadeScreen(
                                viewModel = viewModel,
                                onNavigateToSettings = { screen ->
                                    navController.navigate("settings/$screen")
                                }
                            )
                        }
                        composable(
                            route = "settings/{screen}",
                            arguments = listOf(androidx.navigation.navArgument("screen") { type = androidx.navigation.NavType.StringType })
                        ) { backStackEntry ->
                            val screen = backStackEntry.getString() ?: "general"
                            SettingsScreen(
                                viewModel = viewModel,
                                screen = screen,
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable("logs") {
                            LogsScreen(viewModel = viewModel)
                        }
                        composable("diagnostics") {
                            DiagnosticsScreen(viewModel = viewModel)
                        }
                    }
                }
            }
        }

        // Observe service lifecycle
        observeServices()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent?.action?.let { action ->
            when (action) {
                "com.hybrid.vpn.ACTION_OPEN_LOGS" -> {
                    // Navigate to logs
                }
                "com.hybrid.vpn.ACTION_OPEN_DIAGNOSTICS" -> {
                    // Navigate to diagnostics
                }
            }
        }
    }

    private fun observeServices() {
        lifecycleScope.launch {
            viewModel.cascadeState.collect { state ->
                // Update UI based on cascade state
            }
        }
    }
}