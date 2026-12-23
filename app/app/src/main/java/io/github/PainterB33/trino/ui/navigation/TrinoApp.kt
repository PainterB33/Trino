package io.github.PainterB33.trino.ui.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.data.preferences.SettingsStore
import io.github.PainterB33.trino.data.species.SpeciesCatalog
import io.github.PainterB33.trino.ui.account.AccountController
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.album.AlbumScreen
import io.github.PainterB33.trino.ui.album.detail.SpeciesDetailScreen
import io.github.PainterB33.trino.ui.components.TrinoTopBar
import io.github.PainterB33.trino.ui.listen.FileAnalysisController
import io.github.PainterB33.trino.ui.listen.ListenController
import io.github.PainterB33.trino.ui.listen.ListenScreen
import io.github.PainterB33.trino.ui.listen.UploadScreen
import io.github.PainterB33.trino.ui.settings.CreditsScreen
import io.github.PainterB33.trino.ui.settings.SettingsScreen
import io.github.PainterB33.trino.ui.theme.TrinoColors
import io.github.PainterB33.trino.ui.theme.trinoColors

private const val INDICATOR_ALPHA = 0.3f

/** One entry of the bottom navigation bar; [accent] marks the selected tab. */
private data class TopLevelDestination(
    val route: String,
    @param:DrawableRes val iconRes: Int,
    @param:StringRes val labelRes: Int,
    val accent: Color,
)

private fun topLevelDestinations(colors: TrinoColors): List<TopLevelDestination> =
    listOf(
        TopLevelDestination(
            route = TrinoDestinations.LISTEN,
            iconRes = R.drawable.ic_nav_listen,
            labelRes = R.string.nav_listen,
            accent = colors.leaf,
        ),
        TopLevelDestination(
            route = TrinoDestinations.UPLOAD,
            iconRes = R.drawable.ic_nav_upload,
            labelRes = R.string.nav_upload,
            accent = colors.sun,
        ),
        TopLevelDestination(
            route = TrinoDestinations.ALBUM,
            iconRes = R.drawable.ic_nav_album,
            labelRes = R.string.nav_album,
            accent = colors.aqua,
        ),
        TopLevelDestination(
            route = TrinoDestinations.SETTINGS,
            iconRes = R.drawable.ic_nav_settings,
            labelRes = R.string.nav_settings,
            accent = colors.clay,
        ),
    )

/** Screen-level dependencies shared by the top-level destinations. */
class TrinoScreens(
    val listenController: ListenController,
    val fileAnalysisController: FileAnalysisController,
    val albumController: AlbumController,
    val speciesCatalog: SpeciesCatalog,
    val settingsStore: SettingsStore,
    val accountController: AccountController,
)

/**
 * App shell: bottom navigation between the top-level destinations.
 * Tapping a tab keeps each destination's back stack state so returning
 * to Escuchar resumes exactly where the user left it.
 */
@Composable
fun TrinoApp(screens: TrinoScreens) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val colors = trinoColors

    Scaffold(
        containerColor = colors.night,
        topBar = { TrinoTopBar() },
        bottomBar = {
            TrinoBottomBar(
                currentRoute = currentRoute,
                destinations = topLevelDestinations(colors),
                onNavigate = { route ->
                    navController.navigate(route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
            )
        },
    ) { innerPadding ->
        TrinoNavHost(
            navController = navController,
            modifier = Modifier.padding(innerPadding),
            screens = screens,
        )
    }
}

@Composable
private fun TrinoBottomBar(
    currentRoute: String?,
    destinations: List<TopLevelDestination>,
    onNavigate: (String) -> Unit,
) {
    val colors = trinoColors
    NavigationBar(containerColor = colors.nightRaised) {
        destinations.forEach { destination ->
            NavigationBarItem(
                selected = isDestinationSelected(currentRoute, destination.route),
                onClick = { onNavigate(destination.route) },
                icon = {
                    Icon(
                        painter = painterResource(destination.iconRes),
                        contentDescription = stringResource(destination.labelRes),
                    )
                },
                label = { Text(stringResource(destination.labelRes)) },
                colors =
                    NavigationBarItemDefaults.colors(
                        selectedIconColor = destination.accent,
                        selectedTextColor = destination.accent,
                        indicatorColor = destination.accent.copy(alpha = INDICATOR_ALPHA),
                        unselectedIconColor = colors.mist,
                        unselectedTextColor = colors.mist,
                    ),
            )
        }
    }
}

@Composable
private fun TrinoNavHost(
    navController: NavHostController,
    modifier: Modifier,
    screens: TrinoScreens,
) {
    NavHost(
        navController = navController,
        startDestination = TrinoDestinations.LISTEN,
        modifier = modifier,
    ) {
        composable(TrinoDestinations.LISTEN) {
            ListenScreen(
                controller = screens.listenController,
                catalog = screens.speciesCatalog,
                albumController = screens.albumController,
            )
        }
        composable(TrinoDestinations.UPLOAD) {
            UploadScreen(
                controller = screens.fileAnalysisController,
                catalog = screens.speciesCatalog,
                albumController = screens.albumController,
            )
        }
        composable(TrinoDestinations.ALBUM) {
            AlbumScreen(
                controller = screens.albumController,
                onSpeciesClick = { code ->
                    navController.navigate(TrinoDestinations.speciesRoute(code))
                },
            )
        }
        composable(TrinoDestinations.SETTINGS) {
            SettingsScreen(
                settingsStore = screens.settingsStore,
                accountController = screens.accountController,
                onCreditsClick = { navController.navigate(TrinoDestinations.CREDITS) },
            )
        }
        composable(TrinoDestinations.CREDITS) {
            CreditsScreen(onBack = { navController.popBackStack() })
        }
        composable(
            route = TrinoDestinations.SPECIES,
            arguments =
                listOf(
                    navArgument(TrinoDestinations.SPECIES_ARG) {
                        type = NavType.StringType
                    },
                ),
        ) { backStackEntry ->
            SpeciesDetailScreen(
                albumController = screens.albumController,
                speciesCode =
                    backStackEntry.arguments?.getString(TrinoDestinations.SPECIES_ARG),
                onBack = { navController.popBackStack() },
            )
        }
    }
}

/** The album tab stays highlighted while a species ficha is on top. */
private fun isDestinationSelected(
    currentRoute: String?,
    destinationRoute: String,
): Boolean =
    currentRoute == destinationRoute ||
        (
            destinationRoute == TrinoDestinations.ALBUM &&
                currentRoute == TrinoDestinations.SPECIES
        ) ||
        (
            destinationRoute == TrinoDestinations.SETTINGS &&
                currentRoute == TrinoDestinations.CREDITS
        )
