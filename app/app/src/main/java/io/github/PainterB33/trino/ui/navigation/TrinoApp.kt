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
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.PainterB33.trino.R
import io.github.PainterB33.trino.ui.album.AlbumController
import io.github.PainterB33.trino.ui.album.AlbumScreen
import io.github.PainterB33.trino.ui.listen.FileAnalysisController
import io.github.PainterB33.trino.ui.listen.ListenController
import io.github.PainterB33.trino.ui.listen.ListenScreen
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
            route = TrinoDestinations.ALBUM,
            iconRes = R.drawable.ic_nav_album,
            labelRes = R.string.nav_album,
            accent = colors.aqua,
        ),
    )

/**
 * App shell: bottom navigation between the top-level destinations.
 * Tapping a tab keeps each destination's back stack state so returning
 * to Escuchar resumes exactly where the user left it.
 */
@Composable
fun TrinoApp(
    listenController: ListenController,
    fileAnalysisController: FileAnalysisController,
    albumController: AlbumController,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val colors = trinoColors
    val destinations = topLevelDestinations(colors)

    Scaffold(
        containerColor = colors.night,
        bottomBar = {
            NavigationBar(containerColor = colors.nightRaised) {
                destinations.forEach { destination ->
                    NavigationBarItem(
                        selected = currentRoute == destination.route,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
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
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TrinoDestinations.LISTEN,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(TrinoDestinations.LISTEN) {
                ListenScreen(
                    controller = listenController,
                    fileController = fileAnalysisController,
                )
            }
            composable(TrinoDestinations.ALBUM) {
                AlbumScreen(controller = albumController)
            }
        }
    }
}
