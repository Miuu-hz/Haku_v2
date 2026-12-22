package com.bbpillow.haku.network

import com.bbpillow.haku.surface.onboarding.ModelChoice

/** One queued model download entry preserving its own metered-network consent. */
data class QueuedDownload(
  val choice: ModelChoice,
  val allowMetered: Boolean = false,
)

/**
 * Pure immutable FIFO queue of pending model downloads (no duplicate [ModelChoice] entries).
 */
data class DownloadQueue(
  val entries: List<QueuedDownload> = emptyList(),
) {
  val choices: List<ModelChoice> get() = entries.map { it.choice }
  val isEmpty: Boolean get() = entries.isEmpty()

  operator fun contains(choice: ModelChoice): Boolean = entries.any { it.choice == choice }

  fun enqueue(choice: ModelChoice, allowMetered: Boolean = false): DownloadQueue {
    if (choice in this) return this
    return DownloadQueue(entries + QueuedDownload(choice, allowMetered))
  }

  fun remove(choice: ModelChoice): DownloadQueue {
    val filtered = entries.filterNot { it.choice == choice }
    return if (filtered.size == entries.size) this else DownloadQueue(filtered)
  }

  fun next(): Pair<QueuedDownload?, DownloadQueue> {
    val head = entries.firstOrNull() ?: return null to this
    return head to DownloadQueue(entries.drop(1))
  }
}
