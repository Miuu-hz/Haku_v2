package com.bbpillow.haku.network.external

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/**
 * SQLite store for the external-AI gateway (`ext_*` tables). Values are always bound as parameters.
 * Keeps the newest [MAX_LOG_ROWS] access-log rows. Not thread-safe: callers serialize DB access.
 */
class ExternalMemoryStore(private val db: SQLiteConnection) : ExternalMemoryRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS ext_projects(id TEXT PRIMARY KEY, name TEXT NOT NULL, categories TEXT NOT NULL, " +
        "access TEXT NOT NULL, created_ms INTEGER NOT NULL)",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS ext_connections(id TEXT PRIMARY KEY, label TEXT NOT NULL, project_ids TEXT NOT NULL, " +
        "created_ms INTEGER NOT NULL, revoked INTEGER NOT NULL)",
    )
    db.execSQL(CREATE_EXT_GRANTS_SQL)
    val grantCols = query("PRAGMA table_info(ext_grants)", emptyList()) { it.getText(1) }
    if ("scope" !in grantCols) {
      // Ephemeral short-lived grants only: fail-closed drop & recreate when upgrading pre-scope schema.
      db.execSQL("DROP TABLE ext_grants")
      db.execSQL(CREATE_EXT_GRANTS_SQL)
    }
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS ext_consent_requests(id TEXT PRIMARY KEY, connection_id TEXT NOT NULL, " +
        "project_id TEXT NOT NULL, tool TEXT NOT NULL, summary TEXT NOT NULL, at_ms INTEGER NOT NULL, page_id TEXT)",
    )
    val consentCols = query("PRAGMA table_info(ext_consent_requests)", emptyList()) { it.getText(1) }
    if ("page_id" !in consentCols) {
      db.execSQL("ALTER TABLE ext_consent_requests ADD COLUMN page_id TEXT")
    }
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS ext_access_log(at_ms INTEGER NOT NULL, connection_id TEXT NOT NULL, project_id TEXT, " +
        "tool TEXT NOT NULL, outcome TEXT NOT NULL, chars_sent INTEGER NOT NULL)",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS ext_notes(id TEXT PRIMARY KEY, connection_id TEXT NOT NULL, project_id TEXT NOT NULL, " +
        "text TEXT NOT NULL, at_ms INTEGER NOT NULL, target_page_id TEXT)",
    )
    val noteCols = query("PRAGMA table_info(ext_notes)", emptyList()) { it.getText(1) }
    if ("target_page_id" !in noteCols) {
      db.execSQL("ALTER TABLE ext_notes ADD COLUMN target_page_id TEXT")
    }
    db.execSQL("CREATE TABLE IF NOT EXISTS ext_settings(key TEXT PRIMARY KEY, value INTEGER NOT NULL)")
    db.execSQL(createPcLinkSql("ext_chat_link"))
    db.execSQL(CREATE_EXT_PC_LINK_SQL)
    val pcLinkCols = query("PRAGMA table_info(ext_pc_link)", emptyList()) { it.getText(1) }
    if ("mailbox" !in pcLinkCols) {
      // Dev-only upgrade from the LAN host/port schema: a re-pair is required, so drop & recreate.
      db.execSQL("DROP TABLE ext_pc_link")
      db.execSQL(CREATE_EXT_PC_LINK_SQL)
    }
  }

  override fun putProject(record: ExternalProjectRecord) = exec(
    "INSERT OR REPLACE INTO ext_projects(id, name, categories, access, created_ms) VALUES(?, ?, ?, ?, ?)",
    listOf(record.id, record.name, record.categories.joinToString("\n"), record.access.name, record.createdEpochMs),
  )

  override fun project(id: String): ExternalProjectRecord? =
    projects("WHERE id = ?", listOf(id)).firstOrNull()

  override fun projects(): List<ExternalProjectRecord> = projects("", emptyList())

  private fun projects(where: String, args: List<Any?>): List<ExternalProjectRecord> = query(
    "SELECT id, name, categories, access, created_ms FROM ext_projects $where ORDER BY created_ms, id",
    args,
  ) { st ->
    val access = ExternalAccess.entries.firstOrNull { it.name == st.getText(3) } ?: return@query null
    ExternalProjectRecord(st.getText(0), st.getText(1), split(st.getText(2)), access, st.getLong(4))
  }.filterNotNull()

  override fun deleteProject(id: String) = exec("DELETE FROM ext_projects WHERE id = ?", listOf(id))

  override fun putConnection(record: ExternalConnectionRecord) = exec(
    "INSERT OR REPLACE INTO ext_connections(id, label, project_ids, created_ms, revoked) VALUES(?, ?, ?, ?, ?)",
    listOf(record.id, record.label, record.projectIds.joinToString("\n"), record.createdEpochMs, record.revoked),
  )

  override fun connection(id: String): ExternalConnectionRecord? =
    connections("WHERE id = ?", listOf(id)).firstOrNull()

  override fun connections(): List<ExternalConnectionRecord> = connections("", emptyList())

  private fun connections(where: String, args: List<Any?>): List<ExternalConnectionRecord> = query(
    "SELECT id, label, project_ids, created_ms, revoked FROM ext_connections $where ORDER BY created_ms, id",
    args,
  ) { st -> ExternalConnectionRecord(st.getText(0), st.getText(1), split(st.getText(2)), st.getLong(3), st.getLong(4) != 0L) }

  // Drop grants and pending consent requests too, so a re-added connection with the same id must ask again.
  override fun revokeConnection(id: String) = inTransaction {
    exec("UPDATE ext_connections SET revoked = 1 WHERE id = ?", listOf(id))
    exec("DELETE FROM ext_grants WHERE connection_id = ?", listOf(id))
    exec("DELETE FROM ext_consent_requests WHERE connection_id = ?", listOf(id))
  }

  override fun deleteRevokedConnections(prefix: String) = inTransaction {
    val ids = connections().filter { it.revoked && it.id.startsWith(prefix) }.map { it.id }
    for (id in ids) {
      exec("DELETE FROM ext_grants WHERE connection_id = ?", listOf(id))
      exec("DELETE FROM ext_consent_requests WHERE connection_id = ?", listOf(id))
      exec("DELETE FROM ext_connections WHERE id = ?", listOf(id))
    }
  }

  override fun putGrant(record: ExternalGrantRecord) = exec(
    "INSERT OR REPLACE INTO ext_grants(connection_id, project_id, scope, allowed_tool, until_ms, once) VALUES(?, ?, ?, ?, ?, ?)",
    listOf(record.connectionId, record.projectId, record.scope, record.allowedTool, record.untilEpochMs, record.once),
  )

  override fun activeGrant(connectionId: String, projectId: String, nowMs: Long, scope: String): ExternalGrantRecord? = query(
    "SELECT connection_id, project_id, until_ms, once, scope, allowed_tool FROM ext_grants " +
      "WHERE connection_id = ? AND project_id = ? AND scope = ? AND until_ms > ?",
    listOf(connectionId, projectId, scope, nowMs),
    ::mapGrantRow,
  ).firstOrNull()

  override fun activeGrantsByScopePrefix(
    connectionId: String,
    projectId: String,
    nowMs: Long,
    scopePrefix: String,
  ): List<ExternalGrantRecord> = query(
    "SELECT connection_id, project_id, until_ms, once, scope, allowed_tool FROM ext_grants " +
      "WHERE connection_id = ? AND project_id = ? AND substr(scope, 1, length(?)) = ? AND until_ms > ?",
    listOf(connectionId, projectId, scopePrefix, scopePrefix, nowMs),
    ::mapGrantRow,
  )

  private fun mapGrantRow(st: SQLiteStatement) = ExternalGrantRecord(
    connectionId = st.getText(0),
    projectId = st.getText(1),
    untilEpochMs = st.getLong(2),
    once = st.getLong(3) != 0L,
    scope = st.getText(4),
    allowedTool = if (st.isNull(5)) null else st.getText(5),
  )

  override fun consumeOnceGrant(connectionId: String, projectId: String, scope: String) = exec(
    "DELETE FROM ext_grants WHERE connection_id = ? AND project_id = ? AND scope = ? AND once = 1",
    listOf(connectionId, projectId, scope),
  )

  override fun clearGrants(connectionId: String) = inTransaction {
    exec("DELETE FROM ext_grants WHERE connection_id = ?", listOf(connectionId))
    exec("DELETE FROM ext_consent_requests WHERE connection_id = ?", listOf(connectionId))
  }

  override fun pcLink(slot: PcLinkSlot): PcLinkRecord? = query(
    "SELECT pair_id, desktop_id, desktop_name, mailbox, root_key_b64, created_ms FROM ${linkTable(slot)} WHERE id = 1",
    emptyList(),
  ) { st ->
    PcLinkRecord(
      pairId = st.getText(0),
      desktopId = st.getText(1),
      desktopName = st.getText(2),
      mailbox = st.getText(3),
      rootKeyBase64Url = st.getText(4),
      createdEpochMs = st.getLong(5),
    )
  }.firstOrNull()

  override fun putPcLink(record: PcLinkRecord, slot: PcLinkSlot) = exec(
    "INSERT OR REPLACE INTO ${linkTable(slot)}(id, pair_id, desktop_id, desktop_name, mailbox, root_key_b64, created_ms) " +
      "VALUES(1, ?, ?, ?, ?, ?, ?)",
    listOf(
      record.pairId,
      record.desktopId,
      record.desktopName,
      record.mailbox,
      record.rootKeyBase64Url,
      record.createdEpochMs,
    ),
  )

  override fun cloudMemory(): CloudMemoryOptions {
    val on = query("SELECT key FROM ext_settings WHERE value = 1", emptyList()) { it.getText(0) }.toSet()
    return CloudMemoryOptions(
      core = KEY_CLOUD_CORE in on,
      daily = KEY_CLOUD_DAILY in on,
      lockedTitles = KEY_CLOUD_LOCKED_TITLES in on,
      lockedSummaries = KEY_LOCKED_SUMMARIES in on,
    )
  }

  override fun putCloudMemory(options: CloudMemoryOptions) = inTransaction {
    for ((key, on) in listOf(
      KEY_CLOUD_CORE to options.core,
      KEY_CLOUD_DAILY to options.daily,
      KEY_CLOUD_LOCKED_TITLES to options.lockedTitles,
      KEY_LOCKED_SUMMARIES to options.lockedSummaries,
    )) {
      exec("INSERT OR REPLACE INTO ext_settings(key, value) VALUES(?, ?)", listOf(key, on))
    }
  }

  override fun deletePcLink(slot: PcLinkSlot) = exec("DELETE FROM ${linkTable(slot)} WHERE id = 1", emptyList())

  private fun linkTable(slot: PcLinkSlot) = if (slot == PcLinkSlot.AI_CHAT) "ext_chat_link" else "ext_pc_link"

  override fun addConsentRequest(record: ExternalConsentRequestRecord) = exec(
    "INSERT OR REPLACE INTO ext_consent_requests(id, connection_id, project_id, tool, summary, at_ms, page_id) VALUES(?, ?, ?, ?, ?, ?, ?)",
    listOf(record.id, record.connectionId, record.projectId, record.tool, record.summary, record.atEpochMs, record.pageId),
  )

  override fun consentRequests(): List<ExternalConsentRequestRecord> = query(
    "SELECT id, connection_id, project_id, tool, summary, at_ms, page_id FROM ext_consent_requests ORDER BY at_ms, rowid",
    emptyList(),
  ) { st ->
    ExternalConsentRequestRecord(
      st.getText(0),
      st.getText(1),
      st.getText(2),
      st.getText(3),
      st.getText(4),
      st.getLong(5),
      if (st.isNull(6)) null else st.getText(6),
    )
  }

  override fun removeConsentRequest(id: String) = exec("DELETE FROM ext_consent_requests WHERE id = ?", listOf(id))

  override fun appendLog(record: ExternalAccessLogRecord) = inTransaction {
    exec(
      "INSERT INTO ext_access_log(at_ms, connection_id, project_id, tool, outcome, chars_sent) VALUES(?, ?, ?, ?, ?, ?)",
      listOf(record.atEpochMs, record.connectionId, record.projectId, record.tool, record.outcome.name, record.charsSent),
    )
    exec(
      "DELETE FROM ext_access_log WHERE rowid NOT IN (SELECT rowid FROM ext_access_log ORDER BY rowid DESC LIMIT ?)",
      listOf(MAX_LOG_ROWS),
    )
  }

  override fun log(limit: Int): List<ExternalAccessLogRecord> = query(
    "SELECT at_ms, connection_id, project_id, tool, outcome, chars_sent FROM ext_access_log ORDER BY rowid DESC LIMIT ?",
    listOf(limit.coerceAtLeast(0)),
  ) { st ->
    val outcome = ExternalOutcome.entries.firstOrNull { it.name == st.getText(4) } ?: return@query null
    ExternalAccessLogRecord(
      st.getLong(0), st.getText(1), if (st.isNull(2)) null else st.getText(2), st.getText(3), outcome, st.getLong(5).toInt(),
    )
  }.filterNotNull()

  override fun addNote(record: ExternalNoteRecord) = exec(
    "INSERT OR REPLACE INTO ext_notes(id, connection_id, project_id, text, at_ms, target_page_id) VALUES(?, ?, ?, ?, ?, ?)",
    listOf(record.id, record.connectionId, record.projectId, record.text, record.atEpochMs, record.targetPageId),
  )

  override fun note(id: String): ExternalNoteRecord? = query(
    "SELECT id, connection_id, project_id, text, at_ms, target_page_id FROM ext_notes WHERE id = ?",
    listOf(id),
  ) { st ->
    ExternalNoteRecord(
      st.getText(0),
      st.getText(1),
      st.getText(2),
      st.getText(3),
      st.getLong(4),
      if (st.isNull(5)) null else st.getText(5),
    )
  }.firstOrNull()

  override fun notes(): List<ExternalNoteRecord> = query(
    "SELECT id, connection_id, project_id, text, at_ms, target_page_id FROM ext_notes ORDER BY at_ms, rowid",
    emptyList(),
  ) { st ->
    ExternalNoteRecord(
      st.getText(0),
      st.getText(1),
      st.getText(2),
      st.getText(3),
      st.getLong(4),
      if (st.isNull(5)) null else st.getText(5),
    )
  }

  override fun deleteNote(id: String) = exec("DELETE FROM ext_notes WHERE id = ?", listOf(id))

  override fun clear() = inTransaction {
    for (t in TABLES) exec("DELETE FROM $t", emptyList())
  }

  private fun split(s: String): Set<String> = if (s.isEmpty()) emptySet() else s.split('\n').toSet()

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
    const val MAX_LOG_ROWS = 1_000
    private const val KEY_CLOUD_CORE = "cloud_core"
    private const val KEY_CLOUD_DAILY = "cloud_daily"
    private const val KEY_CLOUD_LOCKED_TITLES = "cloud_locked_titles"
    private const val KEY_LOCKED_SUMMARIES = "locked_summaries"
    private const val CREATE_EXT_GRANTS_SQL =
      "CREATE TABLE IF NOT EXISTS ext_grants(connection_id TEXT NOT NULL, project_id TEXT NOT NULL, " +
        "scope TEXT NOT NULL DEFAULT 'read', allowed_tool TEXT, until_ms INTEGER NOT NULL, once INTEGER NOT NULL, " +
        "PRIMARY KEY(connection_id, project_id, scope))"
    private fun createPcLinkSql(table: String) =
      "CREATE TABLE IF NOT EXISTS $table(id INTEGER PRIMARY KEY CHECK(id = 1), pair_id TEXT NOT NULL, " +
        "desktop_id TEXT NOT NULL, desktop_name TEXT NOT NULL, mailbox TEXT NOT NULL, " +
        "root_key_b64 TEXT NOT NULL, created_ms INTEGER NOT NULL)"
    private val CREATE_EXT_PC_LINK_SQL = createPcLinkSql("ext_pc_link")
    private val TABLES = listOf(
      "ext_projects", "ext_connections", "ext_grants", "ext_consent_requests", "ext_access_log", "ext_notes", "ext_pc_link", "ext_chat_link", "ext_settings",
    )
  }
}
