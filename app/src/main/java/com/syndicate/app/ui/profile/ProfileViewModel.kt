package com.syndicate.app.ui.profile

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.syndicate.app.BuildConfig
import com.syndicate.app.MainActivity
import com.syndicate.app.data.game.EmberSkin
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.game.GameState
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.data.model.User
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.service.FrictionLock
import com.syndicate.app.ui.feedback.FeedbackInbox
import com.syndicate.app.ui.share.RecapStats
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.system.exitProcess

data class ProfileUiState(
    val user: User,
    val game: GameState,
    val verifiedTasks: Int,
    val committedTasks: Int,
    val isFounder: Boolean,
    val demoEnabled: Boolean
) {
    val followThrough: Int get() = if (committedTasks == 0) 0 else verifiedTasks * 100 / committedTasks
}

/** Sums the last seven days for the weekly recap. */
fun recapFor(game: GameState): RecapStats {
    val days = (0L..6L).map { LocalDate.now().minusDays(it).toString() }
    return RecapStats(
        proofs = days.sumOf { game.dayProofs[it] ?: 0 },
        focusMinutes = days.sumOf { game.dayFocus[it] ?: 0 },
        resisted = days.sumOf { game.dayResists[it] ?: 0 },
        xp = days.sumOf { game.dayXp[it] ?: 0 },
        activeDays = days.count { (game.dayXp[it] ?: 0) > 0 },
        streak = game.streak
    )
}

class ProfileViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SyndicateRepository

    val uiState: StateFlow<ProfileUiState> = combine(
        repository.currentUser,
        GameEngine.state,
        repository.tasks,
        repository.isFounderUnlocked,
        repository.demoEnabled
    ) { user, game, tasks, founder, demo ->
        val mine = tasks.filter { it.userId == user.uid }
        ProfileUiState(user, game, mine.count { it.status == TaskStatus.VERIFIED }, mine.size, founder || BuildConfig.DEBUG, demo)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProfileUiState(
            repository.currentUser.value,
            GameEngine.state.value,
            0,
            0,
            repository.isFounderUnlocked.value,
            repository.demoEnabled.value
        )
    )

    /** Live tester feedback. Only founders ever start the Firestore listener. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val feedback: StateFlow<FeedbackInbox> = repository.isFounderUnlocked
        .flatMapLatest { founder ->
            if (founder) {
                repository.observeFeedback()
                    .map { FeedbackInbox(reports = it) }
                    .catch { emit(FeedbackInbox(error = it.message ?: "Could not load feedback.")) }
            } else {
                flowOf(FeedbackInbox())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FeedbackInbox())

    fun setName(name: String) = repository.setDisplayName(name)

    fun selectSkin(skin: EmberSkin) = GameEngine.selectSkin(skin)

    fun setNotifications(on: Boolean) = GameEngine.setNotificationsOn(on)

    fun setReminderHours(morning: Int, evening: Int) = GameEngine.setReminderHours(morning, evening)

    fun buyFreeze(): Boolean = GameEngine.buyFreeze()

    fun setDemoEnabled(enabled: Boolean) = repository.setDemoEnabled(enabled)

    fun setApiKey(key: String) = repository.setGeminiApiKey(key)

    fun toggleDemoMinutes(): String = repository.toggleDemoEarnedMinutes()

    fun resetDemoTeammates(): String = repository.resetDemoTeammates()

    fun fireDemoCheckIn(context: Context): String {
        val startedFresh = !repository.isFocusActive()
        val message = repository.fireDemoCheckIn()
        if (startedFresh && repository.isFocusActive() && FrictionLock.permissionsGranted(context)) {
            FrictionLock.enable(context)
        }
        return message
    }

    /** Erases the account everywhere, then restarts the app at onboarding. */
    fun deleteAccount(context: Context) {
        viewModelScope.launch {
            FrictionLock.disable(context)
            repository.deleteAccount(context)
            val restart = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            context.startActivity(restart)
            exitProcess(0)
        }
    }
}
