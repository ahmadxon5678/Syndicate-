package com.syndicate.app.ui.lock

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.game.GameState
import com.syndicate.app.data.game.ScreenTime
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.service.BlockerService
import com.syndicate.app.service.FrictionLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledApp(val label: String, val packageName: String, val icon: Drawable?)

data class LockEngineUiState(
    val earnedMinutes: Int,
    val lockEnabled: Boolean,
    val serviceRunning: Boolean,
    val unlockRemainingSeconds: Long,
    val blocklist: Set<String>,
    val game: GameState,
    val distractionsBlocked: Int
)

class LockEngineViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SyndicateRepository

    private val installedApps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val installed: StateFlow<List<InstalledApp>> = installedApps.asStateFlow()

    private val _distractedToday = MutableStateFlow(0)
    private val _distractedYesterday = MutableStateFlow(0)

    /** Minutes spent in blocked apps today. */
    val distractedToday: StateFlow<Int> = _distractedToday.asStateFlow()
    val distractedYesterday: StateFlow<Int> = _distractedYesterday.asStateFlow()

    private val ticker = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1_000)
        }
    }

    val uiState: StateFlow<LockEngineUiState> = combine(
        combine(
            repository.currentUser,
            repository.lockEnabled,
            BlockerService.isRunning,
            repository.unlockEndsAt
        ) { user, enabled, running, endsAt -> arrayOf<Any>(user.earnedMinutes, enabled, running, endsAt, user.totalDistractionsBlocked) },
        repository.blocklist,
        GameEngine.state,
        ticker
    ) { core, blocklist, game, now ->
        val endsAt = core[3] as Long
        LockEngineUiState(
            earnedMinutes = core[0] as Int,
            lockEnabled = core[1] as Boolean,
            serviceRunning = core[2] as Boolean,
            unlockRemainingSeconds = ((endsAt - now + 999) / 1000).coerceAtLeast(0),
            blocklist = blocklist,
            game = game,
            distractionsBlocked = core[4] as Int
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LockEngineUiState(
            earnedMinutes = repository.currentUser.value.earnedMinutes,
            lockEnabled = repository.lockEnabled.value,
            serviceRunning = BlockerService.isRunning.value,
            unlockRemainingSeconds = 0,
            blocklist = repository.blocklist.value,
            game = GameEngine.state.value,
            distractionsBlocked = repository.currentUser.value.totalDistractionsBlocked
        )
    )

    init {
        loadInstalledApps()
    }

    /** Re-reads screen time; called whenever the screen comes back to the front. */
    fun refreshScreenTime() {
        val context = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val apps = repository.blocklist.value
            _distractedToday.value = ScreenTime.minutesInApps(context, apps)
            _distractedYesterday.value = ScreenTime.minutesInApps(context, apps, daysAgo = 1)
        }
    }

    /** Returns false (and changes nothing) when turning on without both permissions granted. */
    fun setLockEnabled(context: Context, enabled: Boolean): Boolean {
        if (!enabled) {
            FrictionLock.disable(context)
            return true
        }
        return FrictionLock.enable(context)
    }

    fun setBlocked(packageName: String, blocked: Boolean) = repository.setBlocked(packageName, blocked)

    fun setSchedule(always: Boolean, start: Int, end: Int) = GameEngine.setSchedule(always, start, end)

    @Suppress("DEPRECATION")
    private fun loadInstalledApps() {
        val context = getApplication<Application>()
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
                    .distinctBy { it.activityInfo.packageName }
                    .filter { it.activityInfo.packageName != context.packageName }
                    .map {
                        InstalledApp(
                            it.loadLabel(pm).toString(),
                            it.activityInfo.packageName,
                            runCatching { it.loadIcon(pm) }.getOrNull()
                        )
                    }
                    .sortedBy { it.label.lowercase() }
            }
            installedApps.value = apps
        }
    }
}
