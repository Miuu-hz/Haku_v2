package com.bbpillow.haku.surface.widget

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

enum class WidgetBackground { SYSTEM, LIGHT, DARK, TRANSPARENT }

/** Settings of one home-screen widget, keyed by its AppWidgetManager id. [fields] is the CSV of shown quadrants. */
data class WidgetConfigRecord(
  val widgetId: Int,
  val fields: String = DEFAULT_FIELDS,
  val background: WidgetBackground = WidgetBackground.SYSTEM,
  val opacityPct: Int = DEFAULT_OPACITY_PCT,
  val showWhenLocked: Boolean = false,
) {
  init {
    require(opacityPct in 0..100) { "opacity must be 0..100" }
  }

  companion object {
    const val DEFAULT_FIELDS = "URGENT,IMPORTANT"
    const val DEFAULT_OPACITY_PCT = 60
  }
}

/** Widget settings. Holds no personal data, but forget-everything clears it. */
interface WidgetConfigRepository {
  /** The saved config, or the defaults when the widget has none yet. */
  fun get(widgetId: Int): WidgetConfigRecord
  fun put(record: WidgetConfigRecord)
  fun delete(widgetId: Int)
  fun clear()
}

/** SQLite store for widget settings. Table `widget_configs`. Not thread-safe; no logging. */
class WidgetConfigStore(private val db: SQLiteConnection) : WidgetConfigRepository {
  init {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS widget_configs(" +
        "widget_id INTEGER PRIMARY KEY, " +
        "fields TEXT NOT NULL DEFAULT '${WidgetConfigRecord.DEFAULT_FIELDS}', " +
        "background TEXT NOT NULL DEFAULT 'SYSTEM', " +
        "opacity_pct INTEGER NOT NULL DEFAULT ${WidgetConfigRecord.DEFAULT_OPACITY_PCT} CHECK(opacity_pct BETWEEN 0 AND 100), " +
        "show_when_locked INTEGER NOT NULL DEFAULT 0)",
    )
    val ddl = query("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'widget_configs'", emptyList()) {
      it.getText(0)
    }.firstOrNull()
    if (ddl != null && ddl.contains("CHECK(background")) {
      db.execSQL("BEGIN IMMEDIATE")
      try {
        db.execSQL(
          "CREATE TABLE widget_configs_new(" +
            "widget_id INTEGER PRIMARY KEY, " +
            "fields TEXT NOT NULL DEFAULT '${WidgetConfigRecord.DEFAULT_FIELDS}', " +
            "background TEXT NOT NULL DEFAULT 'SYSTEM', " +
            "opacity_pct INTEGER NOT NULL DEFAULT ${WidgetConfigRecord.DEFAULT_OPACITY_PCT} CHECK(opacity_pct BETWEEN 0 AND 100), " +
            "show_when_locked INTEGER NOT NULL DEFAULT 0)",
        )
        db.execSQL(
          "INSERT INTO widget_configs_new(widget_id, fields, background, opacity_pct, show_when_locked) " +
            "SELECT widget_id, fields, background, opacity_pct, show_when_locked FROM widget_configs",
        )
        db.execSQL("DROP TABLE widget_configs")
        db.execSQL("ALTER TABLE widget_configs_new RENAME TO widget_configs")
        db.execSQL("COMMIT")
      } catch (t: Throwable) {
        runCatching { db.execSQL("ROLLBACK") }
        throw t
      }
    }
  }

  override fun get(widgetId: Int): WidgetConfigRecord =
    query(
      "SELECT widget_id, fields, background, opacity_pct, show_when_locked FROM widget_configs WHERE widget_id = ?",
      listOf(widgetId),
    ) { mapRow(it) }.firstOrNull() ?: WidgetConfigRecord(widgetId)

  override fun put(record: WidgetConfigRecord) {
    exec(
      "INSERT OR REPLACE INTO widget_configs(widget_id, fields, background, opacity_pct, show_when_locked) VALUES(?, ?, ?, ?, ?)",
      listOf(record.widgetId, record.fields, record.background.name, record.opacityPct, record.showWhenLocked),
    )
  }

  override fun delete(widgetId: Int) {
    exec("DELETE FROM widget_configs WHERE widget_id = ?", listOf(widgetId))
  }

  override fun clear() {
    exec("DELETE FROM widget_configs", emptyList())
  }

  private fun mapRow(st: SQLiteStatement) = WidgetConfigRecord(
    widgetId = st.getLong(0).toInt(),
    fields = st.getText(1),
    background = WidgetBackground.entries.firstOrNull { it.name == st.getText(2) } ?: WidgetBackground.SYSTEM,
    opacityPct = st.getLong(3).toInt(),
    showWhenLocked = st.getLong(4) != 0L,
  )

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
}
