package com.syndicate.app.data.model

import java.text.DateFormat
import java.util.Date

enum class FeedbackCategory(val label: String) {
    BUG("Bug"),
    FEATURE("Feature Idea"),
    FRICTION("Friction Too Hard/Easy"),
    UX("UX / Confusing")
}

/** A tester's bug report or idea, stored in Firestore `feedback/{id}` with a Base64 screenshot. */
data class FeedbackReport(
    val id: String,
    val userId: String,
    val userDisplayName: String,
    val syndicateId: String,
    /** The [FeedbackCategory.label] chosen by the tester. */
    val category: String,
    val message: String,
    /** JPEG, max 600px, Base64 encoded; null when no screenshot was attached. */
    val screenshotBase64: String?,
    val deviceModel: String,
    val androidVersion: String,
    val earnedMinutesAtTime: Int,
    val isLockEnabledAtTime: Boolean,
    val createdAt: Long
)

/** Formats feedback as Markdown for project documentation or a portfolio; screenshots are noted, not embedded. */
fun List<FeedbackReport>.toMarkdown(): String {
    // Inside buildString `this` is a StringBuilder (a CharSequence), so list operations need an explicit receiver.
    val reports = this
    return buildString {
    appendLine("# Syndicate Tester Feedback (${reports.size} reports)")
    appendLine()
    val byCategory = reports.groupingBy { it.category }.eachCount()
    if (byCategory.isNotEmpty()) {
        appendLine("## Summary")
        byCategory.entries.sortedByDescending { it.value }.forEach { (category, count) ->
            appendLine("- $category: $count")
        }
        appendLine()
    }
    appendLine("## Reports")
    reports.forEachIndexed { index, report ->
        val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(report.createdAt))
        appendLine()
        appendLine("### ${index + 1}. [${report.category}] ${report.userDisplayName}")
        appendLine("- When: $time")
        appendLine("- Device: ${report.deviceModel}, Android ${report.androidVersion}")
        appendLine("- State: ${report.earnedMinutesAtTime} earned minutes, lock ${if (report.isLockEnabledAtTime) "armed" else "off"}")
        appendLine("- Screenshot: ${if (report.screenshotBase64 != null) "attached" else "none"}")
        appendLine()
        report.message.lines().forEach { appendLine("> $it") }
    }
    }
}
