package com.bbpillow.haku.surface.chat

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.bbpillow.haku.agent.AgentStore
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.thinking.prep.PrepSourceKind

data class ChatSessionSummary(
  val id: Long,
  val title: String,
  val lastAtMs: Long,
  val turns: Int,
  val pinned: Boolean,
  val folderId: String = AgentStore.DIARY,
)

/** One saved chat turn with its timestamp, for PDPA s.30 right-of-access export. */
data class ChatTurnRecord(val atEpochMs: Long, val question: String, val answer: String)

/** Source item referenced by a proactive turn, used to resolve replies back to live records. */
data class TurnSourceRef(
  val kind: PrepSourceKind,
  val refId: String,
  val label: String,
  val summary: String,
  val day: String? = null,
)

class ChatHistoryStore(private val db: SQLiteConnection) {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS chat_sessions(" +
        "id INTEGER PRIMARY KEY, " +
        "title TEXT NOT NULL, " +
        "last_at_ms INTEGER NOT NULL, " +
        "pinned INTEGER NOT NULL DEFAULT 0, " +
        "folder_id TEXT NOT NULL DEFAULT '${AgentStore.DIARY}')",
    )
    migrateColumns()
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_sessions_folder_last ON chat_sessions(folder_id, last_at_ms DESC)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS chat_turns(" +
        "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
        "session_id INTEGER NOT NULL, " +
        "at_ms INTEGER NOT NULL, " +
        "question TEXT NOT NULL, " +
        "answer TEXT NOT NULL, " +
        "source TEXT NOT NULL, " +
        "stopped INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS chat_citations(" +
        "turn_id INTEGER NOT NULL, " +
        "position INTEGER NOT NULL, " +
        "label TEXT NOT NULL, " +
        "day TEXT, " +
        "text TEXT NOT NULL, " +
        "at_ms INTEGER NOT NULL, " +
        "level TEXT NOT NULL, " +
        "grp TEXT NOT NULL, " +
        "mem_id TEXT NOT NULL)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_turns_session_id ON chat_turns(session_id)")
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_citations_turn_id ON chat_citations(turn_id)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS chat_turn_refs(" +
        "turn_id INTEGER NOT NULL, " +
        "position INTEGER NOT NULL, " +
        "kind TEXT NOT NULL, " +
        "ref_id TEXT NOT NULL, " +
        "label TEXT NOT NULL, " +
        "summary TEXT NOT NULL, " +
        "day TEXT)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_turn_refs_turn_id ON chat_turn_refs(turn_id)")
  }

  private fun migrateColumns() {
    val existing = query("PRAGMA table_info(chat_sessions)", emptyList()) { it.getText(1) }.toSet()
    if ("folder_id" !in existing) {
      // Legacy DBs predate agent folders; existing sessions belonged to the built-in diary folder.
      db.execSQL("ALTER TABLE chat_sessions ADD COLUMN folder_id TEXT NOT NULL DEFAULT '${AgentStore.DIARY}'")
    }
  }

  /** Saves a finished answer under its chat; a chat is created by its first answer, titled from that question. Blank answers are not saved. Also runs [purge]. Returns the turn id, or -1. */
  fun append(sessionId: Long, atMs: Long, answer: ChatAnswerOutput, folderId: String = AgentStore.DIARY): Long {
    var turnId = -1L
    if (answer.text.isNotBlank()) {
      inTransaction {
        val existingLast = query("SELECT last_at_ms FROM chat_sessions WHERE id = ?", listOf(sessionId)) { it.getLong(0) }.firstOrNull()
        if (existingLast == null) {
          val main = sessionId == MAIN_SESSION_ID
          val title = if (main) MAIN_TITLE else answer.question.take(TITLE_CHARS)
          exec(
            "INSERT INTO chat_sessions(id, title, last_at_ms, pinned, folder_id) VALUES(?, ?, ?, ?, ?)",
            listOf(sessionId, title, atMs, if (main) 1L else 0L, folderId),
          )
        } else {
          // Keep the original folder_id on follow-up turns so a session never drifts between folders.
          val newest = maxOf(existingLast, atMs)
          exec("UPDATE chat_sessions SET last_at_ms = ? WHERE id = ?", listOf(newest, sessionId))
        }

        turnId = insertTurn(sessionId, atMs, answer)
      }
    }
    purge(atMs)
    return turnId
  }

  /**
   * Appends a proactive brief turn on [MAIN_SESSION_ID] (pinned so [purge] never removes it) along with its [TurnSourceRef]s.
   * Executes [onWrittenInTx] inside the same transaction after inserting refs. Returns the created turn id, or `-1L` when blank.
   */
  fun appendProactive(
    atMs: Long,
    answer: ChatAnswerOutput,
    refs: List<TurnSourceRef>,
    onWrittenInTx: () -> Unit = {},
  ): Long {
    var turnId = -1L
    if (answer.text.isNotBlank()) {
      inTransaction {
        val existingLast = query("SELECT last_at_ms FROM chat_sessions WHERE id = ?", listOf(MAIN_SESSION_ID)) { it.getLong(0) }.firstOrNull()
        if (existingLast == null) {
          exec(
            "INSERT INTO chat_sessions(id, title, last_at_ms, pinned, folder_id) VALUES(?, ?, ?, 1, ?)",
            listOf(MAIN_SESSION_ID, MAIN_TITLE, atMs, AgentStore.DIARY),
          )
        } else {
          val newest = maxOf(existingLast, atMs)
          exec("UPDATE chat_sessions SET last_at_ms = ?, title = ?, pinned = 1 WHERE id = ?", listOf(newest, MAIN_TITLE, MAIN_SESSION_ID))
        }
        turnId = insertTurn(MAIN_SESSION_ID, atMs, answer)
        refs.forEachIndexed { pos, r ->
          exec(
            "INSERT INTO chat_turn_refs(turn_id, position, kind, ref_id, label, summary, day) VALUES(?, ?, ?, ?, ?, ?, ?)",
            listOf(turnId, pos.toLong(), r.kind.name, r.refId, r.label, r.summary, r.day),
          )
        }
        onWrittenInTx()
      }
    }
    purge(atMs)
    return turnId
  }

  private fun insertTurn(sessionId: Long, atMs: Long, answer: ChatAnswerOutput): Long {
    exec(
      "INSERT INTO chat_turns(session_id, at_ms, question, answer, source, stopped) VALUES(?, ?, ?, ?, ?, ?)",
      listOf(sessionId, atMs, answer.question, answer.text, answer.source.name, if (answer.stopped) 1L else 0L),
    )
    val turnId = query("SELECT last_insert_rowid()", emptyList()) { it.getLong(0) }.single()
    answer.citations.forEachIndexed { pos, c ->
      exec(
        "INSERT INTO chat_citations(turn_id, position, label, day, text, at_ms, level, grp, mem_id) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)",
        listOf(turnId, pos.toLong(), c.label, c.day, c.text, c.atEpochMs, c.source.level.name, c.source.group, c.source.id),
      )
    }
    return turnId
  }

  fun refsForTurn(turnId: Long): List<TurnSourceRef> = query(
    "SELECT kind, ref_id, label, summary, day FROM chat_turn_refs WHERE turn_id = ? ORDER BY position ASC",
    listOf(turnId),
  ) { st ->
    val kind = PrepSourceKind.entries.firstOrNull { it.name == st.getText(0) } ?: return@query null
    TurnSourceRef(
      kind = kind,
      refId = st.getText(1),
      label = st.getText(2),
      summary = st.getText(3),
      day = if (st.isNull(4)) null else st.getText(4),
    )
  }.filterNotNull()

  /** Newest activity first. Pass [folderId] = null to span every folder (e.g. PDPA export). */
  fun sessions(folderId: String? = null): List<ChatSessionSummary> {
    val where = if (folderId == null) "" else "WHERE s.folder_id = ? "
    val args = if (folderId == null) emptyList() else listOf(folderId)
    return query(
      "SELECT s.id, s.title, s.last_at_ms, count(t.id), s.pinned, s.folder_id " +
        "FROM chat_sessions s " +
        "LEFT JOIN chat_turns t ON s.id = t.session_id " +
        where +
        "GROUP BY s.id, s.title, s.last_at_ms, s.pinned, s.folder_id " +
        "ORDER BY s.last_at_ms DESC, s.id DESC",
      args,
    ) { st ->
      ChatSessionSummary(
        id = st.getLong(0),
        title = st.getText(1),
        lastAtMs = st.getLong(2),
        turns = st.getLong(3).toInt(),
        pinned = st.getLong(4) != 0L,
        folderId = st.getText(5),
      )
    }
  }

  /** Oldest first, with citations in their original order; empty for an unknown id. [sinceMs] keeps only turns from then on. */
  fun answers(sessionId: Long, sinceMs: Long = 0L): List<ChatAnswerOutput> {
    val turnRows = query(
      "SELECT id, question, answer, source, stopped FROM chat_turns WHERE session_id = ? AND at_ms >= ? ORDER BY id ASC",
      listOf(sessionId, sinceMs),
    ) { st ->
      TurnRow(
        id = st.getLong(0),
        question = st.getText(1),
        answer = st.getText(2),
        sourceName = st.getText(3),
        stopped = st.getLong(4) != 0L,
      )
    }
    if (turnRows.isEmpty()) return emptyList()

    val citationsByTurn = query(
      "SELECT turn_id, label, day, text, at_ms, level, grp, mem_id FROM chat_citations " +
        "WHERE turn_id IN (SELECT id FROM chat_turns WHERE session_id = ?) ORDER BY turn_id ASC, position ASC",
      listOf(sessionId),
    ) { st ->
      CitationRow(
        turnId = st.getLong(0),
        label = st.getText(1),
        day = if (st.isNull(2)) null else st.getText(2),
        text = st.getText(3),
        atMs = st.getLong(4),
        levelName = st.getText(5),
        grp = st.getText(6),
        memId = st.getText(7),
      )
    }.groupBy { it.turnId }

    val turnsWithRefs = query(
      "SELECT DISTINCT turn_id FROM chat_turn_refs WHERE turn_id IN (SELECT id FROM chat_turns WHERE session_id = ?)",
      listOf(sessionId),
    ) { it.getLong(0) }.toSet()

    return buildList {
      for (turn in turnRows) {
        val source = ChatAnswerSource.entries.firstOrNull { it.name == turn.sourceName } ?: continue
        val citations = buildList {
          for (c in citationsByTurn[turn.id].orEmpty()) {
            val level = MemoryLevel.entries.firstOrNull { it.name == c.levelName } ?: continue
            add(
              ChatCitation(
                label = c.label,
                day = c.day,
                text = c.text,
                atEpochMs = c.atMs,
                source = MemoryRef(level, c.grp, c.memId),
              ),
            )
          }
        }
        add(
          ChatAnswerOutput(
            question = turn.question,
            text = turn.answer,
            citations = citations,
            source = source,
            stopped = turn.stopped,
            turnId = turn.id,
            hasRefs = turn.id in turnsWithRefs,
          ),
        )
      }
    }
  }

  /** Oldest first, with timestamps, for PDPA export; empty for an unknown id. */
  fun turns(sessionId: Long): List<ChatTurnRecord> = query(
    "SELECT at_ms, question, answer FROM chat_turns WHERE session_id = ? ORDER BY id ASC",
    listOf(sessionId),
  ) { st -> ChatTurnRecord(st.getLong(0), st.getText(1), st.getText(2)) }

  fun setPinned(sessionId: Long, pinned: Boolean) {
    exec("UPDATE chat_sessions SET pinned = ? WHERE id = ?", listOf(if (pinned) 1L else 0L, sessionId))
  }

  /** Removes the chat and everything under it. */
  fun delete(sessionId: Long) = inTransaction {
    deleteInternal(sessionId)
  }

  /** Removes every chat in [folderId] (both pinned and unpinned) along with its turns and citations. Returns how many sessions went. */
  fun deleteFolder(folderId: String): Int = inTransaction {
    val ids = query("SELECT id FROM chat_sessions WHERE folder_id = ?", listOf(folderId)) { it.getLong(0) }
    for (id in ids) {
      deleteInternal(id)
    }
    ids.size
  }

  /** Removes unpinned chats whose last activity is older than RETENTION_MS. The main chat is pinned, so it stays. Returns how many chats went. */
  fun purge(nowMs: Long): Int = inTransaction {
    val cutoff = nowMs - RETENTION_MS
    val expiredIds = query("SELECT id FROM chat_sessions WHERE pinned = 0 AND last_at_ms < ?", listOf(cutoff)) { it.getLong(0) }
    for (id in expiredIds) {
      deleteInternal(id)
    }
    expiredIds.size
  }

  /** Everything, for "forget everything". */
  fun clear() = inTransaction {
    exec("DELETE FROM chat_turn_refs", emptyList())
    exec("DELETE FROM chat_citations", emptyList())
    exec("DELETE FROM chat_turns", emptyList())
    exec("DELETE FROM chat_sessions", emptyList())
  }

  private fun deleteInternal(sessionId: Long) {
    exec("DELETE FROM chat_turn_refs WHERE turn_id IN (SELECT id FROM chat_turns WHERE session_id = ?)", listOf(sessionId))
    exec("DELETE FROM chat_citations WHERE turn_id IN (SELECT id FROM chat_turns WHERE session_id = ?)", listOf(sessionId))
    exec("DELETE FROM chat_turns WHERE session_id = ?", listOf(sessionId))
    exec("DELETE FROM chat_sessions WHERE id = ?", listOf(sessionId))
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

  private data class TurnRow(
    val id: Long,
    val question: String,
    val answer: String,
    val sourceName: String,
    val stopped: Boolean,
  )

  private data class CitationRow(
    val turnId: Long,
    val label: String,
    val day: String?,
    val text: String,
    val atMs: Long,
    val levelName: String,
    val grp: String,
    val memId: String,
  )

  companion object {
    /** The [stored] turns missing from a screen that shows the turn ids [shown]: those that go before them, and those that go after. */
    fun unseen(shown: Set<Long>, stored: List<ChatAnswerOutput>): Pair<List<ChatAnswerOutput>, List<ChatAnswerOutput>> {
      val first = shown.minOrNull()
      return stored.filter { it.turnId !in shown }.partition { first != null && (it.turnId ?: Long.MAX_VALUE) < first }
    }

    /** The one chat "ถาม Haku" opens: questions, Haku speaking first, and results from the PC and booked jobs. */
    const val MAIN_SESSION_ID = 1L
    const val MAIN_TITLE = "แชทกับ Haku"
    const val RETENTION_DAYS = 7L
    const val RETENTION_MS = RETENTION_DAYS * 86_400_000L
    const val TITLE_CHARS = 60
  }
}

/** The chat as it stood after these answers, to carry on from. */
fun List<ChatAnswerOutput>.toSession(id: Long): ChatSessionState = fold(ChatSessionState(id)) { s, a -> s.after(a) }
