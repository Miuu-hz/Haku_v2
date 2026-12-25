package com.bbpillow.haku.job

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/** Table `ai_jobs`: booked jobs only, never more than [AiJobRules.MAX_BOOKED]. No logging. */
class AiJobStore(private val db: SQLiteConnection) : AiJobRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS ai_jobs(" +
        "id TEXT PRIMARY KEY, " +
        "title TEXT NOT NULL, " +
        "prompt TEXT NOT NULL, " +
        "created_ms INTEGER NOT NULL, " +
        "source_key TEXT, " +
        "state TEXT NOT NULL, " +
        "pc_failed INTEGER NOT NULL, " +
        "claimed_by TEXT, " +
        "claim_until_ms INTEGER NOT NULL)",
    )
    if (!hasColumn("category_ids")) db.execSQL("ALTER TABLE ai_jobs ADD COLUMN category_ids TEXT NOT NULL DEFAULT ''")
  }

  override fun all(): List<AiJobRecord> = query("ORDER BY created_ms, id")

  override fun find(id: String): AiJobRecord? = query("WHERE id = ?", id).firstOrNull()

  override fun book(record: AiJobRecord): Boolean {
    if (all().size >= AiJobRules.MAX_BOOKED) return false
    write("INSERT INTO ai_jobs(title, prompt, created_ms, source_key, state, pc_failed, claimed_by, claim_until_ms, category_ids, id) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", record)
    return true
  }

  /** Does nothing when the job is gone: a late answer must not bring a cancelled job back. */
  override fun update(record: AiJobRecord) = write(
    "UPDATE ai_jobs SET title = ?, prompt = ?, created_ms = ?, source_key = ?, state = ?, pc_failed = ?, claimed_by = ?, claim_until_ms = ?, category_ids = ? WHERE id = ?",
    record,
  )

  override fun delete(id: String) {
    db.prepare("DELETE FROM ai_jobs WHERE id = ?").use { it.bindText(1, id); it.step() }
  }

  override fun clear() = db.execSQL("DELETE FROM ai_jobs")

  private fun write(sql: String, r: AiJobRecord) {
    db.prepare(sql).use { st ->
      st.bindText(1, r.title)
      st.bindText(2, r.prompt)
      st.bindLong(3, r.createdUtcMs)
      st.bindTextOrNull(4, r.sourceKey)
      st.bindText(5, r.state.name)
      st.bindLong(6, if (r.pcFailed) 1L else 0L)
      st.bindTextOrNull(7, r.claimedBy)
      st.bindLong(8, r.claimUntilMs)
      st.bindText(9, r.categoryIds.joinToString("\n"))
      st.bindText(10, r.id)
      st.step()
    }
  }

  private fun hasColumn(column: String): Boolean = db.prepare("PRAGMA table_info(ai_jobs)").use { st ->
    generateSequence { if (st.step()) st.getText(1) else null }.any { it == column }
  }

  private fun SQLiteStatement.bindTextOrNull(i: Int, value: String?) = if (value == null) bindNull(i) else bindText(i, value)

  private fun query(tail: String, id: String? = null): List<AiJobRecord> =
    db.prepare("SELECT id, title, prompt, created_ms, source_key, state, pc_failed, claimed_by, claim_until_ms, category_ids FROM ai_jobs $tail").use { st ->
      if (id != null) st.bindText(1, id)
      buildList {
        while (st.step()) {
          add(
            AiJobRecord(
              id = st.getText(0),
              title = st.getText(1),
              prompt = st.getText(2),
              createdUtcMs = st.getLong(3),
              sourceKey = if (st.isNull(4)) null else st.getText(4),
              state = AiJobState.entries.firstOrNull { it.name == st.getText(5) } ?: AiJobState.WAITING,
              pcFailed = st.getLong(6) != 0L,
              claimedBy = if (st.isNull(7)) null else st.getText(7),
              claimUntilMs = st.getLong(8),
              categoryIds = st.getText(9).split('\n').filterTo(LinkedHashSet()) { it.isNotEmpty() },
            ),
          )
        }
      }
    }
}
