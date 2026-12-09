package com.flashlaunch.data

/**
 * Launch history of one app: how often it was opened, and when it was last
 * opened. Ordering looks at [count] only — there is no recency window — so a
 * launch keeps counting for good. The timestamp is still recorded (and kept in
 * the stored format) purely as history.
 */
data class Usage(
    val count: Int,
    val lastUsedAt: Long = 0L,
)
