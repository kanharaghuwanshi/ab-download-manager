package ir.amirab.downloader.queue

sealed interface QueueEvent {
    val queueId: Long

    data class QueueEndTimeReached(
        override val queueId: Long,
        val wasActive: Boolean,
    ) : QueueEvent

    /** MyIDM: nothing more to start. [failed] and [paused] items are still in the queue. */
    data class OnQueueBecomesEmpty(
        override val queueId: Long,
        val completed: Int,
        val failed: Int,
        val paused: Int,
        val lastOneFinished: Boolean,
    ) : QueueEvent {
        /** the work of the queue is really done */
        val isComplete get() = lastOneFinished && failed == 0 && paused == 0
    }

    data class OnQueueStartTimeReached(
        override val queueId: Long,
        val wasActive: Boolean,
    ) : QueueEvent
}
