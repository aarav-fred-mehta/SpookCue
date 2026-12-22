package dev.spookcue.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dev.spookcue.service.SpookCueService
import dev.spookcue.ui.screens.home.HomeScreen
import dev.spookcue.ui.screens.settings.SettingsScreen
import dev.spookcue.ui.screens.sync.SyncScreen

sealed class Screen(val route: String) {
    data object Home : Screen("home")
    data object Sync : Screen("sync/{tmdbId}") {
        fun createRoute(tmdbId: Int): String = "sync/$tmdbId"
    }
    data object Settings : Screen("settings")
}

@Composable
fun NavGraph(
    navController: NavHostController,
    initialTmdbId: Int? = null,
    initialSyncMode: String? = null,
    pendingSyncNav: Pair<Int, Long>? = null,
    onSyncNavHandled: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val startDestination = initialTmdbId?.let { Screen.Sync.createRoute(it) } ?: Screen.Home.route
    val stoppedEvent by SpookCueService.lastStoppedEvent.collectAsState()

    LaunchedEffect(pendingSyncNav) {
        val target = pendingSyncNav ?: return@LaunchedEffect
        navController.navigate(Screen.Sync.createRoute(target.first)) {
            launchSingleTop = true
        }
        onSyncNavHandled()
    }

    LaunchedEffect(stoppedEvent) {
        if (stoppedEvent == null) return@LaunchedEffect
        val popped = navController.popBackStack(Screen.Home.route, inclusive = false)
        if (!popped) {
            navController.navigate(Screen.Home.route) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier
    ) {
        composable(Screen.Home.route) {
            HomeScreen(
                onMovieSelected = { tmdbId ->
                    navController.navigate(Screen.Sync.createRoute(tmdbId)) {
                        launchSingleTop = true
                    }
                },
                onOpenSettings = {
                    navController.navigate(Screen.Settings.route)
                }
            )
        }

        composable(
            route = Screen.Sync.route,
            arguments = listOf(
                navArgument("tmdbId") { type = NavType.IntType }
            )
        ) { backStackEntry ->
            val tmdbId = backStackEntry.arguments?.getInt("tmdbId") ?: -1
            SyncScreen(
                tmdbId = tmdbId,
                syncModeOverride = initialSyncMode,
                onNavigateBack = {
                    navController.popBackStack()
                }
            )
        }

        composable(Screen.Settings.route) {
            SettingsScreen(
                onNavigateBack = {
                    navController.popBackStack()
                }
            )
        }
    }
}
