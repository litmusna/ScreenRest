package com.litmus.screenrest.data

data class ScreenSession(
    val id: Long,
    val screenOffMs: Long,
    val screenOnMs: Long?,
    val reviewStatus: ReviewStatus,
    val source: String
) {
    val durationMs: Long?
        get() = screenOnMs?.let { (it - screenOffMs).coerceAtLeast(0L) }
}

enum class ReviewStatus(val value: Int) {
    PENDING(0),
    REST(1),
    IGNORED(2);

    companion object {
        fun from(value: Int): ReviewStatus =
            entries.firstOrNull { it.value == value } ?: PENDING
    }
}

data class DiagnosticSummary(
    val total: Int = 0,
    val pending: Int = 0,
    val rest: Int = 0,
    val open: Int = 0
)

