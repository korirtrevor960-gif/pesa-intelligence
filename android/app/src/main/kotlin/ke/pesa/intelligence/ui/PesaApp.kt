package ke.pesa.intelligence.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.foundation.layout.padding
import ke.pesa.intelligence.R
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import ke.pesa.intelligence.PesaApplication
import ke.pesa.intelligence.ui.screens.AnalyticsScreen
import ke.pesa.intelligence.ui.screens.BudgetsScreen
import ke.pesa.intelligence.ui.screens.HomeScreen
import ke.pesa.intelligence.ui.screens.SettingsScreen
import ke.pesa.intelligence.ui.screens.TransactionsScreen

/** The five top-level sections required by the product spec. */
enum class Destination(
    val route: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @StringRes val body: Int,
    @StringRes val phase: Int,
) {
    Home("home", R.string.nav_home, R.drawable.ic_nav_home, R.string.body_home, R.string.phase_3),
    Transactions("transactions", R.string.nav_transactions, R.drawable.ic_nav_list, R.string.body_transactions, R.string.phase_3),
    Analytics("analytics", R.string.nav_analytics, R.drawable.ic_nav_analytics, R.string.body_analytics, R.string.phase_3),
    Budgets("budgets", R.string.nav_budgets, R.drawable.ic_nav_budgets, R.string.body_budgets, R.string.phase_6),
    Settings("settings", R.string.nav_settings, R.drawable.ic_nav_settings, R.string.body_settings, R.string.phase_2),
}

@Composable
fun PesaApp() {
    val context = LocalContext.current
    val vm: AppViewModel = viewModel(factory = AppViewModel.Factory((context.applicationContext as PesaApplication).container))
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar {
                Destination.entries.forEach { destination ->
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
                        icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                        label = { Text(stringResource(destination.label)) },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Destination.Home.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(Destination.Home.route) { HomeScreen(vm, onOpenSettings = { navController.navigate(Destination.Settings.route) }) }
            composable(Destination.Transactions.route) { TransactionsScreen(vm) }
            composable(Destination.Analytics.route) { AnalyticsScreen(vm) }
            composable(Destination.Budgets.route) { BudgetsScreen(vm) }
            composable(Destination.Settings.route) { SettingsScreen(vm) }
        }
    }
}
