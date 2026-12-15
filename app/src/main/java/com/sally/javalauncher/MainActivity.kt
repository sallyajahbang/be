package com.sally.javalauncher

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.sally.javalauncher.ui.screens.AccountsScreen
import com.sally.javalauncher.ui.screens.HomeScreen
import com.sally.javalauncher.ui.screens.SettingsScreen
import com.sally.javalauncher.ui.screens.VersionsScreen
import com.sally.javalauncher.ui.theme.SallyJavaLauncherTheme

sealed class Destination(val route: String, val label: String) {
    data object Home : Destination("home", "Beranda")
    data object Versions : Destination("versions", "Versi")
    data object Accounts : Destination("accounts", "Akun")
    data object Settings : Destination("settings", "Pengaturan")
}

private val bottomItems = listOf(Destination.Home, Destination.Versions, Destination.Accounts, Destination.Settings)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SallyJavaLauncherTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    LauncherApp()
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
fun LauncherApp() {
    val navController = rememberNavController()

    Scaffold(
        bottomBar = {
            NavigationBar {
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentDestination = backStackEntry?.destination

                bottomItems.forEach { destination ->
                    val selected = currentDestination?.hierarchy?.any { it.route == destination.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = when (destination) {
                                    Destination.Home -> Icons.Filled.Home
                                    Destination.Versions -> Icons.Filled.List
                                    Destination.Accounts -> Icons.Filled.AccountCircle
                                    Destination.Settings -> Icons.Filled.Settings
                                },
                                contentDescription = destination.label
                            )
                        },
                        label = { Text(destination.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Destination.Home.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Destination.Home.route) { HomeScreen() }
            composable(Destination.Versions.route) { VersionsScreen() }
            composable(Destination.Accounts.route) { AccountsScreen() }
            composable(Destination.Settings.route) { SettingsScreen() }
        }
    }
}
