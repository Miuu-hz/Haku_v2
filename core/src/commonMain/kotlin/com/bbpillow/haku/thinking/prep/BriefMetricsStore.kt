package com.bbpillow.haku.thinking.prep

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.bbpillow.haku.surface.settings.BriefKind

enum class BriefMetric { GENERATED, POSTED, SUPPRESSED, OPENED, DISMISSED }

interface BriefMetricsRepository {
  fun increment(kind: BriefKind, metric: BriefMetric)
  fun count(kind: BriefKind, metric: BriefMetric): Long
  fun counts(kind: BriefKind): Map<BriefMetric, Long>
  fun clear()
}

/**
 * SQLite store (`brief_metrics`) holding aggregate counters only (no text, no timestamps).
 * Not thread-safe: callers serialize DB access.
 */
class BriefMetricsStore(private val db: SQLiteConnection) : BriefMetricsRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS brief_metrics(" +
        "kind TEXT NOT NULL, " +
        "metric TEXT NOT NULL, " +
        "count INTEGER NOT NULL, " +
        "PRIMARY KEY(kind, metric))",
    )
  }

  override fun increment(kind: BriefKind, metric: BriefMetric) {
    db.prepare(
      "INSERT INTO brief_metrics(kind, metric, count) VALUES(?, ?, 1) " +
        "ON CONFLICT(kind, metric) DO UPDATE SET count = count + 1",
    ).use { st ->
      st.bindText(1, kind.name)
      st.bindText(2, metric.name)
      st.step()
    }
  }

  override fun count(kind: BriefKind, metric: BriefMetric): Long =
    db.prepare("SELECT count FROM brief_metrics WHERE kind = ? AND metric = ?").use { st ->
      st.bindText(1, kind.name)
      st.bindText(2, metric.name)
      if (st.step()) st.getLong(0) else 0L
    }

  override fun counts(kind: BriefKind): Map<BriefMetric, Long> {
    val stored = mutableMapOf<BriefMetric, Long>()
    db.prepare("SELECT metric, count FROM brief_metrics WHERE kind = ?").use { st ->
      st.bindText(1, kind.name)
      while (st.step()) {
        val metric = BriefMetric.entries.firstOrNull { it.name == st.getText(0) } ?: continue
        stored[metric] = st.getLong(1)
      }
    }
    return BriefMetric.entries.associateWith { stored[it] ?: 0L }
  }

  override fun clear() {
    db.execSQL("DELETE FROM brief_metrics")
  }
}
