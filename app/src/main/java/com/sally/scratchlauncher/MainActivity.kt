package com.sally.scratchlauncher

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.sally.scratchlauncher.ui.screens.HomeScreen
import com.sally.scratchlauncher.ui.screens.VersionsScreen
import com.sally.scratchlauncher.ui.theme.ScratchLauncherTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ScratchLauncherTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LauncherNavHost()
                }
            }
        }
    }
}

object Routes {
    const val HOME = "home"
    const val VERSIONS = "versions"
}

@androidx.compose.runtime.Composable
fun LauncherNavHost() {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(onOpenVersions = { navController.navigate(Routes.VERSIONS) })
        }
        composable(Routes.VERSIONS) {
            VersionsScreen(onBack = { navController.popBackStack() })
        }
    }
}
