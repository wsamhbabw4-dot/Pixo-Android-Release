package com.pixoapp.android.ui.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.pixoapp.android.PixoLocaleManager
import com.pixoapp.android.R
import com.pixoapp.android.ui.screens.HelpFaqScreen
import com.pixoapp.android.ui.screens.HomeScreen
import com.pixoapp.android.ui.screens.PixelAnimationScreen
import com.pixoapp.android.ui.screens.SettingsScreen
import com.pixoapp.android.ui.screens.ThreeDStudioScreen

private const val HOME_ROUTE = "home"
private const val DRAW_ROUTE = "pixel_animation"
private const val THREE_D_ROUTE = "studio_3d"
private const val HELP_ROUTE = "help"
private const val SETTINGS_ROUTE = "settings"
private val TABLET_RAIL_WIDTH = 600.dp
private val DESTINATIONS = listOf(
    PixoDestination(HOME_ROUTE, R.string.nav_home, "⌂"),
    PixoDestination(DRAW_ROUTE, R.string.nav_drawing, "✎"),
    PixoDestination(THREE_D_ROUTE, R.string.nav_3d, "3D"),
    PixoDestination(SETTINGS_ROUTE, R.string.nav_settings, "⚙"),
)

private data class PixoDestination(val route: String, val labelRes: Int, val mark: String)

@OptIn(ExperimentalMaterial3Api::class)
@androidx.media3.common.util.UnstableApi
@Composable
fun PixoNavHost() {
    val context = LocalContext.current
    var showFirstRunLanguagePicker by remember {
        mutableStateOf(!PixoLocaleManager.hasCompletedInitialLanguageChoice(context))
    }
    val chooseLanguage: (String) -> Unit = { languageTag ->
        PixoLocaleManager.setLanguage(context, languageTag)
        showFirstRunLanguagePicker = false
        PixoLocaleManager.recreateActivityForLegacyLanguage(context)
    }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: HOME_ROUTE

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wideLayout = maxWidth >= TABLET_RAIL_WIDTH
        if (showFirstRunLanguagePicker) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.first_language_title)) },
                text = { Text(stringResource(R.string.first_language_message)) },
                confirmButton = {
                    Column {
                        TextButton(onClick = { chooseLanguage(PixoLocaleManager.ARABIC) }) {
                            Text(stringResource(R.string.language_arabic))
                        }
                        TextButton(onClick = { chooseLanguage(PixoLocaleManager.ENGLISH) }) {
                            Text(stringResource(R.string.language_english))
                        }
                        TextButton(onClick = { chooseLanguage(PixoLocaleManager.SYSTEM_LANGUAGE) }) {
                            Text(stringResource(R.string.language_system))
                        }
                    }
                },
            )
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text("Pixo", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    },
                    actions = {
                        TextButton(onClick = { navigateTo(navController, HELP_ROUTE) }) {
                            Text(stringResource(R.string.nav_help))
                        }
                    },
                )
            },
            bottomBar = {
                if (!wideLayout) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        DESTINATIONS.forEach { destination ->
                            NavigationBarItem(
                                selected = currentRoute == destination.route,
                                onClick = { navigateTo(navController, destination.route) },
                                icon = { Text(destination.mark) },
                                label = { Text(stringResource(destination.labelRes)) },
                            )
                        }
                    }
                }
            },
        ) { contentPadding ->
            Row(Modifier.fillMaxSize().padding(contentPadding)) {
                if (wideLayout) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        DESTINATIONS.forEach { destination ->
                            NavigationRailItem(
                                selected = currentRoute == destination.route,
                                onClick = { navigateTo(navController, destination.route) },
                                icon = { Text(destination.mark) },
                                label = { Text(stringResource(destination.labelRes)) },
                            )
                        }
                    }
                }
                PixoRoutes(navController = navController, modifier = Modifier.weight(1f))
            }
        }
    }
}

@androidx.media3.common.util.UnstableApi
@Composable
private fun PixoRoutes(navController: NavHostController, modifier: Modifier = Modifier) {
    NavHost(navController = navController, startDestination = HOME_ROUTE, modifier = modifier) {
        composable(HOME_ROUTE) {
            HomeScreen(onOpen3dStudio = { navigateTo(navController, THREE_D_ROUTE) })
        }
        composable(DRAW_ROUTE) { PixelAnimationScreen() }
        composable(THREE_D_ROUTE) {
            ThreeDStudioScreen(onBack = { navigateTo(navController, HOME_ROUTE) })
        }
        composable(HELP_ROUTE) { HelpFaqScreen() }
        composable(SETTINGS_ROUTE) { SettingsScreen() }
    }
}

private fun navigateTo(navController: NavHostController, route: String) {
    navController.navigate(route) {
        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
