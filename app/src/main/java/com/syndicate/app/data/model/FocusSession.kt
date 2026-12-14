package com.syndicate.app.data.model

enum class CheckInState {
    /** The hidden random check-in mark has not been reached yet. */
    WAITING,

    /** The check-in alert is showing and the 90-second window is running. */
    PROMPTED,

    /** The user confirmed they were working in time. */
    PASSED,

    /** The 90-second window expired without a confirmation. */
    MISSED
}

/** A running deep-work session on one task, with its hidden variable-interval check-in. */
data class FocusSession(
    val taskId: String,
    val taskTitle: String,
    val startedAt: Long,
    val endsAt: Long,
    /** Hidden random moment between 25% and 75% of the session when the check-in fires. */
    val checkInAt: Long,
    val checkInState: CheckInState = CheckInState.WAITING,
    /** End of the 90-second answer window; 0 until the check-in has fired. */
    val checkInDeadline: Long = 0L
)
