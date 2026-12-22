package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.RepiNavViewModel
import com.example.ui.screens.CockpitScreen
import com.example.ui.screens.DevicesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.RepiNavTheme

private sealed class RepiRoute(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    data object Cockpit : RepiRoute(
        route = "cockpit",
        labelRes = R.string.nav_tab_cockpit,
        selectedIcon = Icons.Rounded.Navigation,
        unselectedIcon = Icons.Outlined.Navigation,
        testTag = "nav_cockpit"
    )

    data object Devices : RepiRoute(
        route = "devices",
        labelRes = R.string.nav_tab_band,
        selectedIcon = Icons.Rounded.CastConnected,
        unselectedIcon = Icons.Outlined.Cast,
        testTag = "nav_devices"
    )

    data object Settings : RepiRoute(
        route = "settings",
        labelRes = R.string.nav_tab_settings,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings"
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: RepiNavViewModel = viewModel()
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            val shouldCloseApp by viewModel.shouldCloseApp.collectAsStateWithLifecycle()

            LaunchedEffect(shouldCloseApp) {
                if (shouldCloseApp) {
                    finishAndRemoveTask()
                }
            }

            RepiNavTheme(darkTheme = prefs.darkCockpitTheme) {
                RepiNavAppShell(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun RepiNavAppShell(viewModel: RepiNavViewModel) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val items = listOf(RepiRoute.Cockpit, RepiRoute.Devices, RepiRoute.Settings)

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar {
                        items.forEach { item ->
                            val selected = currentDestination?.hierarchy?.any { it.route == item.route } == true
                            val label = stringResource(item.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail {
                        items.forEach { item ->
                            val selected = currentDestination?.hierarchy?.any { it.route == item.route } == true
                            val label = stringResource(item.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = RepiRoute.Cockpit.route,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(RepiRoute.Cockpit.route) {
                        CockpitScreen(
                            viewModel = viewModel,
                            onNavigateToDevices = { navigateTo(RepiRoute.Devices.route) },
                            onNavigateToSettings = { navigateTo(RepiRoute.Settings.route) }
                        )
                    }
                    composable(RepiRoute.Devices.route) {
                        DevicesScreen(viewModel = viewModel)
                    }
                    composable(RepiRoute.Settings.route) {
                        SettingsScreen(viewModel = viewModel)
                    }
                }
            }
        }
    }
}
