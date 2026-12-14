package com.syndicate.app.ui.syndicate

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.syndicate.app.data.game.EmberSkin
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.game.Progression
import com.syndicate.app.data.model.Syndicate
import com.syndicate.app.data.model.Task
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.data.repository.SyndicateRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

data class SyndicateUiState(
    val syndicate: Syndicate,
    val currentUid: String,
    val feed: List<Task>,
    val members: List<MemberLine>,
    val weekProofs: Int,
    val weekTarget: Int,
    val demoEnabled: Boolean,
    val firebaseConnected: Boolean
) {
    /** True when nobody else has joined yet. */
    val solo: Boolean get() = members.count { !it.isYou } == 0
}

/** One member row: leaderboard data plus lock and ghost status. */
data class MemberLine(
    val uid: String,
    val name: String,
    val benched: Boolean,
    val isYou: Boolean,
    val lockArmed: Boolean,
    /** True when the lock is off and was turned off within the last 24 hours. */
    val lockRecentlyDisabled: Boolean,
    val weeklyXp: Int,
    val level: Int,
    val streak: Int,
    val skin: EmberSkin,
    val provedToday: Boolean
)

class SyndicateViewModel : ViewModel() {

    private val repository = SyndicateRepository

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val core = combine(
        repository.syndicate,
        repository.currentUser,
        repository.tasks
    ) { syndicate, user, tasks -> Triple(syndicate, user, tasks) }

    private val extras = combine(
        repository.members,
        repository.demoEnabled,
        repository.firebaseConnected,
        GameEngine.state
    ) { members, demo, connected, _ -> Triple(members, demo, connected) }

    private fun weekStart(): Long = LocalDate.now()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        .atStartOfDay(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

    private fun isToday(millis: Long): Boolean =
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()

    val uiState: StateFlow<SyndicateUiState> = combine(core, extras) { (syndicate, user, tasks), (members, demo, connected) ->
        val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
        val proved = setOf(TaskStatus.AWAITING_PEER_REVIEW, TaskStatus.VERIFIED)
        val lines = members.map { member ->
            val disabledAt = member.lastLockDisabledAt
            val you = member.uid == user.uid
            MemberLine(
                uid = member.uid,
                name = member.displayName,
                benched = repository.isBenched(member),
                isYou = you,
                lockArmed = member.isFrictionLockEnabled,
                lockRecentlyDisabled = !member.isFrictionLockEnabled && disabledAt != null &&
                    System.currentTimeMillis() - disabledAt < LOCK_BROADCAST_WINDOW_MILLIS,
                weeklyXp = if (member.weekKey == monday) member.weeklyXp else 0,
                level = if (member.xp > 0) Progression.levelFor(member.xp) else member.level,
                streak = member.streak,
                skin = EmberSkin.from(member.emberSkin),
                provedToday = tasks.any { it.userId == member.uid && it.status in proved && isToday(it.createdAt) }
            )
        }.sortedByDescending { it.weeklyXp }
        val weekProofs = tasks.count { it.status in proved && it.createdAt >= weekStart() }
        SyndicateUiState(
            syndicate = syndicate,
            currentUid = user.uid,
            feed = tasks
                .filter { it.createdAt >= System.currentTimeMillis() - FEED_WINDOW_MILLIS && it.status != TaskStatus.PENDING }
                .sortedWith(
                    compareByDescending<Task> { it.status == TaskStatus.AWAITING_PEER_REVIEW && it.userId != user.uid }
                        .thenByDescending { it.createdAt }
                ),
            members = lines,
            weekProofs = weekProofs,
            weekTarget = (lines.count { !it.benched } * PROOFS_PER_MEMBER_WEEK).coerceAtLeast(PROOFS_PER_MEMBER_WEEK),
            demoEnabled = demo,
            firebaseConnected = connected
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SyndicateUiState(
            syndicate = repository.syndicate.value,
            currentUid = repository.currentUser.value.uid,
            feed = emptyList(),
            members = emptyList(),
            weekProofs = 0,
            weekTarget = PROOFS_PER_MEMBER_WEEK,
            demoEnabled = repository.demoEnabled.value,
            firebaseConnected = repository.firebaseConnected.value
        )
    )

    fun verify(taskId: String) = repository.verifyTask(taskId)

    fun callBullshit(taskId: String) = repository.callBullshit(taskId)

    fun simulateVerify(taskId: String) = repository.simulateTeammateVerify(taskId)

    fun simulateBsFlag(taskId: String) = repository.simulateTeammateBsFlag(taskId)

    fun react(taskId: String, emoji: String) = repository.react(taskId, emoji)

    fun report(task: Task, reason: String) {
        repository.reportAndHide(task, reason)
        _message.value = "Reported. You won't see ${task.userDisplayName}'s posts any more."
    }

    fun nudge(member: MemberLine) {
        _message.value = if (repository.nudge(member.uid)) {
            "Nudge sent to ${member.name}."
        } else {
            "You already nudged ${member.name} today."
        }
    }

    fun createSyndicate(name: String) {
        viewModelScope.launch {
            _busy.value = true
            repository.createSyndicate(name)
                .onSuccess { _message.value = "${it.name} is live. Invite your friends with code ${it.inviteCode}." }
                .onFailure { _message.value = "Could not create the Syndicate: ${it.message}" }
            _busy.value = false
        }
    }

    fun joinByCode(code: String) {
        viewModelScope.launch {
            _busy.value = true
            repository.joinSyndicateByCode(code)
                .onSuccess {
                    GameEngine.onJoinedSquad()
                    _message.value = "You joined ${it.name}."
                }
                .onFailure { _message.value = it.message ?: "Could not join that Syndicate." }
            _busy.value = false
        }
    }

    fun leave() {
        viewModelScope.launch {
            _busy.value = true
            repository.leaveSyndicate()
                .onSuccess { _message.value = "You left. This is your own Syndicate now." }
                .onFailure { _message.value = "Could not leave: ${it.message}" }
            _busy.value = false
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    private companion object {
        const val FEED_WINDOW_MILLIS = 48L * 60 * 60 * 1000
        const val LOCK_BROADCAST_WINDOW_MILLIS = 24L * 60 * 60 * 1000
        const val PROOFS_PER_MEMBER_WEEK = 5
    }
}
