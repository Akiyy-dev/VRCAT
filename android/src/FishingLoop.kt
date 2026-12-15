package dev.akiyy.vrcat

data class FishingConfig(
    val threshold: Double = 0.68,
    val delayMs: Long = 2000L,
    val retry: Boolean = false,
    val timeoutMs: Long = 60000L
) {
    init {
        require(threshold in 0.30..0.98)
        require(delayMs in 500L..15000L)
        require(timeoutMs in 10000L..300000L)
    }
}

enum class RodAction { REEL, CAST, RETRY }

/** One session. Serialize ticks and releases on the same monotonic clock. */
class FishingLoop(val config: FishingConfig) {
    private data class Scheduled(val action: RodAction, val dueMs: Long)
    private var next: Scheduled? = null
    private var sending: RodAction? = null
    private var stopped = false

    val deadlineMs: Long? get() = next?.dueMs
    val pending: RodAction? get() = next?.action
    val inFlight: RodAction? get() = sending

    /** Reserve the returned action until its button release is confirmed. */
    fun tick(nowMs: Long, hit: Boolean): RodAction? {
        if (stopped || sending != null) return null
        val timed = next
        // A bite wins even on the retry deadline. Ignore hits until a recast finishes.
        val action = when {
            hit && timed?.action != RodAction.CAST -> RodAction.REEL
            timed != null && nowMs >= timed.dueMs -> timed.action
            else -> return null
        }
        next = null
        sending = action
        return action
    }

    fun completed(action: RodAction, nowMs: Long) {
        if (sending != action) return
        sending = null
        next = when (action) {
            RodAction.REEL -> Scheduled(RodAction.CAST, nowMs + config.delayMs)
            RodAction.CAST -> if (config.retry) Scheduled(RodAction.RETRY, nowMs + config.timeoutMs) else null
            RodAction.RETRY -> null
        }
    }

    /** Terminal. The sender still owns the release of any key already pressed. */
    fun stop() {
        stopped = true
        next = null
        sending = null
    }
}
