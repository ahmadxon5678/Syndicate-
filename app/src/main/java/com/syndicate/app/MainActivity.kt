package com.syndicate.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.notify.EngagementWorker
import com.syndicate.app.service.BlockerService
import com.syndicate.app.service.FrictionLock
import com.syndicate.app.ui.camera.CameraProofScreen
import com.syndicate.app.ui.celebrate.CelebrationHost
import com.syndicate.app.ui.daily.DailyViewScreen
import com.syndicate.app.ui.daily.FocusScreen
import com.syndicate.app.ui.daily.FocusSessionBanner
import com.syndicate.app.ui.feedback.FeedbackHost
import com.syndicate.app.ui.feedback.findActivity
import com.syndicate.app.ui.feedback.rememberFeedbackState
import com.syndicate.app.ui.lock.LockEngineScreen
import com.syndicate.app.ui.onboarding.OnboardingScreen
import com.syndicate.app.ui.profile.ProfileScreen
import com.syndicate.app.ui.profile.RecapDialog
import com.syndicate.app.ui.profile.recapFor
import com.syndicate.app.ui.syndicate.SyndicateScreen
import com.syndicate.app.ui.theme.Syn
import com.syndicate.app.ui.theme.SyndicateTheme
import kotlinx.coroutines.flow.first
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

private const val ROUTE_DAILY = "daily"
private const val ROUTE_SYNDICATE = "syndicate"
private const val ROUTE_LOCK = "lock"
private const val ROUTE_PROFILE = "profile"
private const val ROUTE_FOCUS = "focus"
private const val ROUTE_CAMERA = "camera/{taskId}"

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(ROUTE_DAILY, "Today", Icons.Default.LocalFireDepartment),
    Tab(ROUTE_SYNDICATE, "Syndicate", Icons.Default.Groups),
    Tab(ROUTE_LOCK, "Lock", Icons.Default.Shield),
    Tab(ROUTE_PROFILE, "You", Icons.Default.Person)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyndicateRepository.init(applicationContext)
        EngagementWorker.schedule(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            SyndicateTheme {
                SyndicateApp()
            }
        }
    }
}

@Composable
private fun SyndicateApp() {
    val context = LocalContext.current
    val ready by SyndicateRepository.ready.collectAsStateWithLifecycle()
    val game by GameEngine.state.collectAsStateWithLifecycle()
    var entered by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // Re-arm the lock after the process was killed while it was switched on.
        SyndicateRepository.ready.first { it }
        if (SyndicateRepository.lockEnabled.value && FrictionLock.permissionsGranted(context)) {
            BlockerService.start(context)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (ready) GameEngine.rollover() }

    if (!ready) {
        Box(Modifier.fillMaxSize().background(Syn.Night))
        return
    }

    if (!game.onboarded && !entered) {
        OnboardingScreen(onFinished = { entered = true })
    } else {
        MainShell()
    }
}

@Composable
private fun MainShell() {
    val navController = rememberNavController()
    val context = LocalContext.current
    val game by GameEngine.state.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val feedbackState = rememberFeedbackState()
    val showBars = currentRoute in TABS.map { it.route }
    val focus by SyndicateRepository.focusSession.collectAsStateWithLifecycle()
    val showBanner = showBars && focus != null

    val week = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
    var recapOpen by remember {
        // Offer the recap once at the start of each week, after any activity last week.
        mutableStateOf(game.recapSeenWeek != week && recapFor(game).xp > 0 && LocalDate.now().dayOfWeek == DayOfWeek.MONDAY)
    }

    Box(Modifier.fillMaxSize().background(Syn.Night)) {
        Column(Modifier.fillMaxSize()) {
            if (showBanner) {
                FocusSessionBanner(onOpenFocus = { navController.navigate(ROUTE_FOCUS) { launchSingleTop = true } })
            }
            NavHost(
                navController = navController,
                startDestination = ROUTE_DAILY,
                modifier = Modifier
                    .weight(1f)
                    // The banner already sits below the status bar, so screens must not pad for it again.
                    .then(if (showBanner) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)
            ) {
                composable(ROUTE_DAILY) {
                    DailyViewScreen(
                        onSubmitProof = { taskId -> navController.navigate("camera/$taskId") },
                        onOpenFocus = { navController.navigate(ROUTE_FOCUS) { launchSingleTop = true } },
                        onOpenLock = { navController.switchTab(ROUTE_LOCK) }
                    )
                }
                composable(ROUTE_SYNDICATE) { SyndicateScreen() }
                composable(ROUTE_LOCK) { LockEngineScreen() }
                composable(ROUTE_PROFILE) {
                    ProfileScreen(onFeedback = { feedbackState.open(context.findActivity()) })
                }
                composable(ROUTE_FOCUS) {
                    FocusScreen(
                        onProve = { taskId ->
                            navController.popBackStack()
                            navController.navigate("camera/$taskId")
                        },
                        onClose = { navController.popBackStack() }
                    )
                }
                composable(
                    route = ROUTE_CAMERA,
                    arguments = listOf(navArgument("taskId") { type = NavType.StringType })
                ) { entry ->
                    CameraProofScreen(
                        taskId = entry.arguments?.getString("taskId").orEmpty(),
                        onSubmitted = { navController.popBackStack() },
                        onCancel = { navController.popBackStack() }
                    )
                }
            }
            if (showBars) {
                BottomBar(currentRoute) { navController.switchTab(it) }
            }
        }
        FeedbackHost(feedbackState)
        CelebrationHost(
            level = game.level,
            paused = currentRoute == ROUTE_CAMERA || currentRoute == ROUTE_FOCUS,
            suppressToast = currentRoute == ROUTE_CAMERA,
            skinProvider = { GameEngine.state.value.emberSkin }
        )
    }

    if (recapOpen) {
        RecapDialog(game = game, onDismiss = {
            GameEngine.markRecapSeen()
            recapOpen = false
        })
    }
}

@Composable
private fun BottomBar(currentRoute: String?, onSelect: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Syn.Surface)
            .border(0.5.dp, Syn.Stroke)
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TABS.forEach { tab ->
                val selected = tab.route == currentRoute
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(tab.route) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) Syn.Ember else Syn.InkFaint,
                        modifier = Modifier.size(25.dp)
                    )
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) Syn.Ink else Syn.InkFaint
                    )
                }
            }
        }
    }
}

private fun NavController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
