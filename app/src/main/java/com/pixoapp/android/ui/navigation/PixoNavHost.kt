package com.pixoapp.android.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.pixoapp.android.ui.screens.HomeScreen
import com.pixoapp.android.ui.screens.ThreeDStudioScreen

private const val HOME_ROUTE = "home"
private const val THREE_D_ROUTE = "studio_3d"

@Composable
fun PixoNavHost() {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = HOME_ROUTE,
    ) {
        composable(HOME_ROUTE) {
            HomeScreen(onOpen3dStudio = { navController.navigate(THREE_D_ROUTE) })
        }
        composable(THREE_D_ROUTE) {
            ThreeDStudioScreen(onBack = { navController.popBackStack() })
        }
    }
}
