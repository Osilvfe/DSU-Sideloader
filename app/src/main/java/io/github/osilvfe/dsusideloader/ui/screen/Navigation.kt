package io.github.osilvfe.dsusideloader.ui.screen

import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.osilvfe.dsusideloader.ui.screen.about.AboutScreen
import io.github.osilvfe.dsusideloader.ui.screen.adb.AdbScreen
import io.github.osilvfe.dsusideloader.ui.screen.home.Home
import io.github.osilvfe.dsusideloader.ui.screen.libraries.LibrariesScreen
import io.github.osilvfe.dsusideloader.ui.screen.settings.Settings

object Destinations {
    const val Homepage = "home"
    const val Preferences = "preferences"
    const val ADBInstallation = "adb_installation"
    const val About = "about"
    const val Libraries = "libraries"
    const val Up = "up"
}

@Composable
fun Navigation() {
    val navController = rememberNavController()

    // Shared axis X transitions, using the predictive back transitions from the
    // Navigation guide so the gesture progress drives the animation:
    // https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture
    NavHost(
        navController = navController,
        startDestination = Destinations.Homepage,
        enterTransition = { slideInHorizontally(initialOffsetX = { it }) },
        exitTransition = { slideOutHorizontally(targetOffsetX = { -it / 4 }) },
        popEnterTransition = { slideInHorizontally(initialOffsetX = { -it / 4 }) },
        popExitTransition = { slideOutHorizontally(targetOffsetX = { it }) },
        predictivePopEnterTransition = { slideInHorizontally(initialOffsetX = { -it / 4 }) },
        predictivePopExitTransition = { slideOutHorizontally(targetOffsetX = { it }) },
    ) {
        fun navigate(destination: String) {
            if (destination == Destinations.Up) {
                navController.navigateUp()
            } else {
                navController.navigate(destination)
            }
        }

        composable(Destinations.Homepage) { Home(navigate = { navigate(it) }) }
        composable(Destinations.Preferences) { Settings(navigate = { navigate(it) }) }
        composable(Destinations.ADBInstallation) { AdbScreen(navigate = { navigate(it) }) }
        composable(Destinations.About) { AboutScreen(navigate = { navigate(it) }) }
        composable(Destinations.Libraries) { LibrariesScreen(navigate = { navigate(it) }) }
    }
}
