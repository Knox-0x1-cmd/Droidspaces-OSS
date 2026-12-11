package com.droidspaces.app.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.droidspaces.app.ui.screen.ProotScreen
import com.droidspaces.app.ui.screen.ProotTerminalScreen
import com.droidspaces.app.ui.screen.WelcomeScreen
import com.droidspaces.app.util.PreferencesManager

/**
 * PRoot is the only backend in this fork, so the graph is the setup pager, the
 * container list and a terminal. There is no root check, no installer and no
 * control panel because every one of those needed a root shell.
 */
sealed class Screen(val route: String) {
    data object Welcome : Screen("welcome")

    data object Proot : Screen("proot")

    data object ProotTerminal : Screen("proot_terminal/{containerName}") {
        fun createRoute(containerName: String) = "proot_terminal/${Uri.encode(containerName)}"
    }
}

@Composable
fun DroidspacesNavigation(
    navController: NavHostController = rememberNavController(),
    onContentReady: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefsManager = remember { PreferencesManager.getInstance(context) }

    // Synchronous read, so the first frame is already the right screen.
    val initialDestination = remember(prefsManager) {
        if (prefsManager.isSetupCompleted) Screen.Proot.route else Screen.Welcome.route
    }

    // No root probe here on purpose: this build never runs su, so there is
    // nothing to ask and nothing that could prompt.
    LaunchedEffect(Unit) {
        onContentReady()
    }

    NavHost(navController = navController, startDestination = initialDestination) {
        composable(route = Screen.Welcome.route) {
            WelcomeScreen(
                onGetStarted = {
                    prefsManager.isSetupCompleted = true
                    navController.navigate(Screen.Proot.route) {
                        popUpTo(Screen.Welcome.route) { inclusive = true }
                    }
                }
            )
        }

        composable(route = Screen.Proot.route) {
            ProotScreen(
                onOpenContainer = { name ->
                    navController.navigate(Screen.ProotTerminal.createRoute(name))
                },
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Screen.ProotTerminal.route,
            arguments = listOf(navArgument("containerName") { type = NavType.StringType })
        ) { entry ->
            ProotTerminalScreen(
                containerName = entry.arguments?.getString("containerName").orEmpty(),
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}
