package com.bbpillow.haku.surface.chat

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/** One labeled routing exemplar (built-in or saved from a user's grey-zone switch). */
data class RouteExampleRecord(
  val question: String,
  val route: ChatRoute,
  val atEpochMs: Long = 0L,
)

/** On-device store of user-corrected routing examples (PDPA: cleared by ForgetEverything, never logged). */
interface RouteExampleRepository {
  fun save(record: RouteExampleRecord)
  fun list(): List<RouteExampleRecord>
  fun clear()
}

/**
 * SQLite store for user-corrected routing examples (`route_examples` table).
 * Keeps at most [MAX_EXAMPLES] newest rows, upserting by trimmed question text.
 * Not thread-safe: callers serialize DB access on the DB dispatcher.
 */
class RouteExampleStore(private val db: SQLiteConnection) : RouteExampleRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS route_examples(" +
        "question TEXT PRIMARY KEY, " +
        "route TEXT NOT NULL, " +
        "at_ms INTEGER NOT NULL)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_route_examples_at_ms ON route_examples(at_ms)")
  }

  override fun save(record: RouteExampleRecord) {
    val trimmed = record.question.trim()
    if (trimmed.isEmpty()) return
    inTransaction {
      // INSERT OR REPLACE advances rowid on tie so the most recently saved item stays newest.
      exec(
        "INSERT OR REPLACE INTO route_examples(question, route, at_ms) VALUES(?, ?, ?)",
        listOf(trimmed, record.route.name, record.atEpochMs),
      )
      exec(
        "DELETE FROM route_examples WHERE question NOT IN (" +
          "SELECT question FROM route_examples ORDER BY at_ms DESC, rowid DESC LIMIT ?" +
          ")",
        listOf(MAX_EXAMPLES),
      )
    }
  }

  override fun list(): List<RouteExampleRecord> = query(
    "SELECT question, route, at_ms FROM route_examples ORDER BY at_ms DESC, rowid DESC",
    emptyList(),
  ) { st ->
    val routeName = st.getText(1)
    val route = ChatRoute.entries.firstOrNull { it.name == routeName } ?: return@query null
    RouteExampleRecord(
      question = st.getText(0),
      route = route,
      atEpochMs = st.getLong(2),
    )
  }.filterNotNull()

  override fun clear() = inTransaction {
    exec("DELETE FROM route_examples", emptyList())
  }

  private fun <T> inTransaction(block: () -> T): T {
    db.execSQL("BEGIN")
    try {
      return block().also { db.execSQL("COMMIT") }
    } catch (e: Throwable) {
      db.execSQL("ROLLBACK")
      throw e
    }
  }

  private fun exec(sql: String, args: List<Any?>) {
    db.prepare(sql).use { bind(it, args); it.step() }
  }

  private fun <T> query(sql: String, args: List<Any?>, row: (SQLiteStatement) -> T): List<T> =
    db.prepare(sql).use { st ->
      bind(st, args)
      buildList { while (st.step()) add(row(st)) }
    }

  private fun bind(st: SQLiteStatement, args: List<Any?>) = args.forEachIndexed { i, a ->
    when (a) {
      null -> st.bindNull(i + 1)
      is Long -> st.bindLong(i + 1, a)
      is Int -> st.bindLong(i + 1, a.toLong())
      is Boolean -> st.bindLong(i + 1, if (a) 1L else 0L)
      else -> st.bindText(i + 1, a.toString())
    }
  }

  companion object {
    const val MAX_EXAMPLES = 200
  }
}
