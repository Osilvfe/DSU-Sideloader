package io.github.osilvfe.dsusideloader.ui.screen

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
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

/**
 * Duration of the predictive back transition.
 *
 * The transition has to be seekable so it can follow the progress of the back gesture,
 * which is why it uses a linear tween instead of the expressive spring specs.
 */
private const val PREDICTIVE_BACK_DURATION = 250

private const val ENTERING_SCALE = 0.92F
private const val EXITING_SCALE = 0.90F

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Navigation() {
    val navController = rememberNavController()
    val motionScheme = MaterialTheme.motionScheme

    NavHost(
        navController = navController,
        startDestination = Destinations.Homepage,
        enterTransition = {
            fadeIn(motionScheme.defaultEffectsSpec()) +
                scaleIn(motionScheme.defaultSpatialSpec(), initialScale = ENTERING_SCALE)
        },
        exitTransition = {
            fadeOut(motionScheme.fastEffectsSpec()) +
                scaleOut(motionScheme.fastSpatialSpec(), targetScale = ENTERING_SCALE)
        },
        popEnterTransition = {
            fadeIn(motionScheme.defaultEffectsSpec()) +
                scaleIn(motionScheme.defaultSpatialSpec(), initialScale = ENTERING_SCALE)
        },
        popExitTransition = {
            fadeOut(motionScheme.fastEffectsSpec()) +
                scaleOut(motionScheme.fastSpatialSpec(), targetScale = ENTERING_SCALE)
        },
        // Predictive back: the previous screen scales up while the current one scales away,
        // driven by the progress of the system back gesture.
        predictivePopEnterTransition = {
            fadeIn(tween(durationMillis = PREDICTIVE_BACK_DURATION, easing = LinearEasing)) +
                scaleIn(
                    animationSpec = tween(durationMillis = PREDICTIVE_BACK_DURATION, easing = LinearEasing),
                    initialScale = EXITING_SCALE,
                )
        },
        predictivePopExitTransition = {
            scaleOut(
                animationSpec = tween(durationMillis = PREDICTIVE_BACK_DURATION, easing = LinearEasing),
                targetScale = EXITING_SCALE,
            )
        },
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
