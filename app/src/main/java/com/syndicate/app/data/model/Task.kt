package com.syndicate.app.data.model

enum class TaskStatus {
    PENDING,
    AWAITING_PEER_REVIEW,
    VERIFIED,
    FAILED,
    BS_FLAGGED
}

data class Task(
    val id: String,
    val userId: String,
    val userDisplayName: String,
    val syndicateId: String,
    val action: String,
    val timeWindow: String,
    val proofDescription: String,
    val status: TaskStatus,
    val proofPhotoUrl: String?,
    val createdAt: Long,
    val verifiedByUid: String?,
    /** Compressed (max 480px) JPEG of the stamped proof, Base64 encoded, synced through Firestore. */
    val proofPhotoBase64: String? = null,
    /** The user answered the random mid-task check-in during a focus session in time. */
    val passedMidTaskCheckIn: Boolean = false,
    /** The user let the 90-second random mid-task check-in window expire. */
    val missedMidTaskCheckIn: Boolean = false,
    /** AI Proof Auditor confidence that the photo shows the required proof, 0-100; null until audited. */
    val aiConfidenceScore: Int? = null,
    /** "PASS", "SUSPICIOUS" or "BS_DETECTED"; null until audited. */
    val aiAuditVerdict: String? = null,
    /** One punchy sentence on what the auditor saw versus what was required. */
    val aiAuditReason: String? = null,
    /** Teammate reactions: uid to emoji. */
    val reactions: Map<String, String> = emptyMap()
)
