package com.voltlog.battery.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.voltlog.battery.R
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.ui.analytics.AnalyticsScreen
import com.voltlog.battery.ui.analytics.AnalyticsViewModel
import com.voltlog.battery.ui.benchmark.ChargerBenchmarkViewModel
import com.voltlog.battery.ui.calculator.CALCULATOR_TAB_SMART_PLAN
import com.voltlog.battery.ui.dashboard.DashboardScreen
import com.voltlog.battery.ui.dashboard.DashboardViewModel
import com.voltlog.battery.ui.onboarding.OnboardingSheet
import com.voltlog.battery.ui.sessions.SessionDetailScreen
import com.voltlog.battery.ui.sessions.SessionsScreen
import com.voltlog.battery.ui.sessions.SessionsViewModel
import com.voltlog.battery.ui.settings.SettingsScreen
import com.voltlog.battery.ui.settings.SettingsViewModel
import com.voltlog.battery.util.ShortcutAction

private enum class TopLevelDestination(
    val route: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector
) {
    LIVE("live", R.string.nav_live, Icons.Rounded.Bolt),
    ANALYTICS("analytics", R.string.nav_analytics, Icons.Rounded.Analytics),
    SESSIONS("sessions", R.string.nav_sessions, Icons.Rounded.History),
    SETTINGS("settings", R.string.nav_settings, Icons.Rounded.Settings)
}

private const val SESSION_DETAIL_ROUTE = "session/{sessionId}"
private const val SESSION_ID_ARG = "sessionId"

@Composable
fun VoltLogNavHost(
    container: VoltLogContainer,
    shortcutAction: ShortcutAction? = null,
    onConsumeShortcutAction: () -> Unit = {}
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val topRoutes = TopLevelDestination.entries.map { it.route }.toSet()
    val showBottomBar = currentDestination == null || currentDestination.route in topRoutes

    val dashboardViewModel: DashboardViewModel = viewModel(
        factory = DashboardViewModel.factory(container)
    )
    val benchmarkViewModel: ChargerBenchmarkViewModel = viewModel(
        factory = ChargerBenchmarkViewModel.factory(container)
    )
    val analyticsViewModel: AnalyticsViewModel = viewModel(
        factory = AnalyticsViewModel.factory(container)
    )
    val sessionsViewModel: SessionsViewModel = viewModel(
        factory = SessionsViewModel.factory(container)
    )
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.factory(container)
    )
    // Null initial value avoids flashing onboarding before DataStore emits persisted settings.
    val loadedSettings by container.settingsRepository.settingsFlow
        .collectAsStateWithLifecycle(initialValue = null)
    var manualShowOnboarding by rememberSaveable { mutableStateOf(false) }
    var benchmarkShortcutTrigger by rememberSaveable { mutableIntStateOf(0) }
    var calculatorShortcutTrigger by rememberSaveable { mutableIntStateOf(0) }
    var calculatorInitialTab by rememberSaveable { mutableStateOf<Int?>(null) }

    LaunchedEffect(shortcutAction) {
        val action = shortcutAction ?: return@LaunchedEffect
        val targetRoute = when (action) {
            ShortcutAction.CHARGER_BENCHMARK -> {
                benchmarkShortcutTrigger += 1
                TopLevelDestination.LIVE.route
            }
            ShortcutAction.CALCULATOR -> {
                calculatorInitialTab = null
                calculatorShortcutTrigger += 1
                TopLevelDestination.LIVE.route
            }
            ShortcutAction.ANALYTICS -> TopLevelDestination.ANALYTICS.route
            ShortcutAction.SESSIONS -> TopLevelDestination.SESSIONS.route
        }
        navController.navigate(targetRoute) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
        onConsumeShortcutAction()
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    TopLevelDestination.entries.forEach { dest ->
                        val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(dest.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = dest.icon,
                                    contentDescription = stringResource(dest.labelRes)
                                )
                            },
                            label = {
                                Text(text = stringResource(dest.labelRes))
                            }
                        )
                    }
                }
            }
        }
    ) { outerPadding ->
        val bottomPadding = outerPadding.calculateBottomPadding()
        NavHost(
            navController = navController,
            startDestination = TopLevelDestination.LIVE.route,
            modifier = Modifier
                .padding(bottom = bottomPadding)
                .consumeWindowInsets(PaddingValues(bottom = bottomPadding))
        ) {
            composable(TopLevelDestination.LIVE.route) {
                DashboardScreen(
                    viewModel = dashboardViewModel,
                    benchmarkViewModel = benchmarkViewModel,
                    openBenchmarkTrigger = benchmarkShortcutTrigger,
                    openCalculatorTrigger = calculatorShortcutTrigger,
                    calculatorInitialTab = calculatorInitialTab,
                    onConsumeBenchmarkTrigger = { benchmarkShortcutTrigger = 0 },
                    onConsumeCalculatorTrigger = {
                        calculatorShortcutTrigger = 0
                        calculatorInitialTab = null
                    }
                )
            }
            composable(TopLevelDestination.ANALYTICS.route) {
                AnalyticsScreen(
                    viewModel = analyticsViewModel,
                    onOpenSmartPlanner = {
                        calculatorInitialTab = CALCULATOR_TAB_SMART_PLAN
                        calculatorShortcutTrigger += 1
                        navController.navigate(TopLevelDestination.LIVE.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onOpenSession = { sessionId ->
                        navController.navigate("session/$sessionId")
                    }
                )
            }
            composable(TopLevelDestination.SESSIONS.route) {
                SessionsScreen(
                    viewModel = sessionsViewModel,
                    onSessionClick = { sessionId ->
                        navController.navigate("session/$sessionId")
                    }
                )
            }
            composable(
                route = SESSION_DETAIL_ROUTE,
                arguments = listOf(
                    navArgument(SESSION_ID_ARG) { type = NavType.LongType }
                )
            ) { entry ->
                val sessionId = entry.arguments?.getLong(SESSION_ID_ARG) ?: -1L
                SessionDetailScreen(
                    sessionId = sessionId,
                    viewModel = sessionsViewModel,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            composable(TopLevelDestination.SETTINGS.route) {
                SettingsScreen(
                    viewModel = settingsViewModel,
                    onReplayOnboarding = { manualShowOnboarding = true }
                )
            }
        }
    }

    val currentSettings = loadedSettings
    if (manualShowOnboarding || (currentSettings != null && !currentSettings.onboardingCompleted)) {
        OnboardingSheet(
            container = container,
            settings = currentSettings ?: VoltLogSettings(),
            onDismiss = { manualShowOnboarding = false }
        )
    }
}
