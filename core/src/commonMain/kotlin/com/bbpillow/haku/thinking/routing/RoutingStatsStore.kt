package com.bbpillow.haku.thinking.routing

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * SQLite-backed routing-layer counters (same DB as capture).
 * Stores strictly 3 integer rows for PDPA minimization; callers serialize DB access.
 */
class RoutingStatsStore(private val db: SQLiteConnection) : RoutingStatsRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS routing_counts(" +
        "layer TEXT PRIMARY KEY, count INTEGER NOT NULL)",
    )
  }

  override fun increment(layer: RoutingLayer) {
    db.prepare(
      "INSERT INTO routing_counts(layer, count) VALUES(?, 1) " +
        "ON CONFLICT(layer) DO UPDATE SET count = count + 1",
    ).use { st ->
      st.bindText(1, layer.name)
      st.step()
    }
  }

  override fun counts(): RoutingCountsOutput {
    var rule = 0L
    var embedding = 0L
    var model = 0L
    db.prepare("SELECT layer, count FROM routing_counts").use { st ->
      while (st.step()) {
        when (st.getText(0)) {
          RoutingLayer.RULE.name -> rule = st.getLong(1)
          RoutingLayer.EMBEDDING.name -> embedding = st.getLong(1)
          RoutingLayer.MODEL.name -> model = st.getLong(1)
        }
      }
    }
    return RoutingCountsOutput(rule = rule, embedding = embedding, model = model)
  }

  override fun clear() = db.execSQL("DELETE FROM routing_counts")
}
