package com.syndicate.app.ui.daily

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.syndicate.app.BuildConfig
import com.syndicate.app.data.ai.GeneratedTask
import com.syndicate.app.data.ai.GoalDecomposer
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.game.GameState
import com.syndicate.app.data.game.LootReward
import com.syndicate.app.data.game.QuestProgress
import com.syndicate.app.data.model.Task
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.data.model.TimeWindow
import com.syndicate.app.data.model.User
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.service.FrictionLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DailyUiState(
    val user: User,
    val game: GameState,
    val todayTasks: List<Task>,
    val quests: List<QuestProgress>,
    val chestReady: Boolean,
    val repairAvailable: Boolean,
    val lockEnabled: Boolean,
    val maxActive: Int,
    /** Task with a running focus session, if any. */
    val focusTaskId: String? = null,
    val solo: Boolean = true
) {
    /** Tasks still awaiting proof; only these count against the cap. */
    val activeCount: Int get() = todayTasks.count { it.status == TaskStatus.PENDING }
    val remainingSlots: Int get() = (maxActive - activeCount).coerceAtLeast(0)
    val canAddTask: Boolean get() = remainingSlots > 0

    /** True once the user already holds a full day's worth of tasks, so new ones are bonus commitments. */
    val nextIsBonus: Boolean get() = todayTasks.size >= maxActive
}

data class AiUiState(
    val loading: Boolean = false,
    val tasks: List<GeneratedTask> = emptyList(),
    val usedAi: Boolean = false,
    val note: String? = null
)

class DailyViewModel : ViewModel() {

    private val repository = SyndicateRepository

    private fun build(user: User, game: GameState, lockEnabled: Boolean, focusTaskId: String?) = DailyUiState(
        user = user,
        game = game,
        todayTasks = repository.tasksForToday(user.uid).sortedBy { it.createdAt },
        quests = GameEngine.todaysQuests(),
        chestReady = GameEngine.chestAvailable(),
        repairAvailable = GameEngine.repairAvailable(),
        lockEnabled = lockEnabled,
        maxActive = SyndicateRepository.MAX_ACTIVE_TASKS,
        focusTaskId = focusTaskId,
        solo = !repository.hasRealTeammates()
    )

    val uiState: StateFlow<DailyUiState> = combine(
        repository.currentUser,
        repository.tasks,
        repository.lockEnabled,
        repository.focusSession,
        GameEngine.state
    ) { user, _, lockEnabled, focus, game ->
        build(user, game, lockEnabled, focus?.taskId)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = build(
            repository.currentUser.value,
            GameEngine.state.value,
            repository.lockEnabled.value,
            repository.focusSession.value?.taskId
        )
    )

    /**
     * Starts a focus session on [taskId]. When the lock permissions are granted, the lock is switched
     * on too so BlockerService guards the session. Returns false if a session could not start.
     */
    fun startFocus(context: Context, taskId: String, minutes: Int): Boolean {
        if (!repository.startFocusSession(taskId, minutes * 60_000L)) return false
        if (FrictionLock.permissionsGranted(context)) FrictionLock.enable(context)
        return true
    }

    /**
     * Creates an implementation-intention task. All three fields are mandatory.
     * Returns an error message, or null when the task was created.
     */
    fun addTask(action: String, timeWindow: String, proofType: String): String? {
        if (action.isBlank() || timeWindow.isBlank() || proofType.isBlank()) {
            return "Fill in what, when and how you'll prove it."
        }
        val window = TimeWindow.normalize(timeWindow) ?: return "Time must look like 16:00 - 17:30 or 5pm - 6pm."
        val created = repository.addTask(action, window, proofType)
        return if (created == null) {
            "You already have ${SyndicateRepository.MAX_ACTIVE_TASKS} open missions. Prove one to free a slot."
        } else {
            null
        }
    }

    fun openChest(): LootReward? = GameEngine.openChest()

    fun repairStreak(): Boolean = GameEngine.repairStreak()

    fun retakeProof(taskId: String) = repository.retakeProof(taskId)

    // ------------------------------------------------------------------ AI goal breakdown

    private val _ai = MutableStateFlow(AiUiState())
    val ai: StateFlow<AiUiState> = _ai.asStateFlow()

    /** The user's peak energy window if it is a valid range, otherwise a sensible evening default. */
    fun defaultWindow(): String {
        val peak = repository.currentUser.value.peakEnergyWindow
        return if (GoalDecomposer.isValidWindow(peak)) peak else GoalDecomposer.DEFAULT_WINDOW
    }

    private fun effectiveKey(): String =
        repository.geminiApiKey.value.ifBlank { BuildConfig.GEMINI_API_KEY }

    fun generateTasks(goal: String, window: String, slots: Int) {
        if (goal.isBlank() || slots <= 0 || _ai.value.loading) return
        _ai.value = AiUiState(loading = true)
        viewModelScope.launch {
            val result = GoalDecomposer.decompose(goal.trim(), window, slots, effectiveKey())
            _ai.value = AiUiState(tasks = result.tasks, usedAi = result.usedAi, note = result.note)
        }
    }

    /** Adds the chosen (possibly edited) tasks to today's list and clears the preview. */
    fun commitGenerated(chosen: List<GeneratedTask>): Int {
        val drafts = chosen.map { Triple(it.action, it.timeWindow, it.proofDescription) }
        val added = repository.addTasks(drafts)
        _ai.value = AiUiState()
        return added
    }

    fun resetAi() {
        _ai.value = AiUiState()
    }

    fun deleteTask(taskId: String) = repository.deleteTask(taskId)

    fun markFailed(taskId: String) = repository.markTaskFailed(taskId)
}
