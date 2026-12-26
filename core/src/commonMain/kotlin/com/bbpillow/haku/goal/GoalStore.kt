package com.bbpillow.haku.goal

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/**
 * SQLite store for goals, steps, life areas, minimums, hits and weekly reviews.
 * Not thread-safe: callers serialize access on the DB dispatcher. Holds personal data: no logging.
 * No foreign keys (the app never enables them): child rows are deleted in the same transaction as their parent.
 */
class GoalStore(private val db: SQLiteConnection) : GoalRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON") // a deleted goal's text is zeroed, not left in free pages
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS goals(" +
        "id TEXT PRIMARY KEY, " +
        "kind TEXT NOT NULL CHECK(kind IN ('WORK','LIFE')), " +
        "title TEXT NOT NULL, " +
        "reason TEXT NOT NULL DEFAULT '', " +
        "season_key TEXT NOT NULL, " +
        "starts_day TEXT NOT NULL, " +
        "ends_day TEXT NOT NULL, " +
        "weekly_hours REAL NULL, " +
        "status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK(status IN ('ACTIVE','PARKED','DONE')), " +
        "created_ms INTEGER NOT NULL, " +
        "updated_ms INTEGER NOT NULL)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_goals_season_status ON goals(season_key, status)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS goal_steps(" +
        "id TEXT PRIMARY KEY, " +
        "goal_id TEXT NOT NULL, " +
        "title TEXT NOT NULL, " +
        "due_day TEXT NULL, " +
        "done_ms INTEGER NULL, " +
        "delegate_state TEXT NOT NULL DEFAULT 'SELF' CHECK(delegate_state IN ('SELF','OPEN','DELEGATED')), " +
        "delegate_name TEXT NULL, " +
        "task_id TEXT NULL, " +
        "sort INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_goal_steps_goal ON goal_steps(goal_id)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS life_areas(" +
        "id TEXT PRIMARY KEY, " +
        "name TEXT NOT NULL, " +
        "enabled INTEGER NOT NULL DEFAULT 1, " +
        "rate TEXT NULL CHECK(rate IN ('GOOD','OK','CHECK')), " +
        "rated_ms INTEGER NULL, " +
        "source TEXT NOT NULL DEFAULT 'USER' CHECK(source IN ('USER','SUGGESTED')))",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS minimums(" +
        "id TEXT PRIMARY KEY, " +
        "area_id TEXT NOT NULL, " +
        "rule TEXT NOT NULL, " +
        "per_week INTEGER NOT NULL DEFAULT 1 CHECK(per_week BETWEEN 0 AND 7), " +
        "anchor TEXT NULL, " +
        "tiny TEXT NULL, " +
        "cue TEXT NULL CHECK(cue IS NULL OR cue IN ('TIME','PLACE','AFTER_APPOINTMENT','UNLOCK')), " +
        "cue_value TEXT NULL, " +
        "started_day TEXT NULL)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_minimums_area ON minimums(area_id)")
    addMissingColumns(
      "minimums",
      "anchor" to "TEXT NULL",
      "tiny" to "TEXT NULL",
      "cue" to "TEXT NULL CHECK(cue IS NULL OR cue IN ('TIME','PLACE','AFTER_APPOINTMENT','UNLOCK'))",
      "cue_value" to "TEXT NULL",
      "started_day" to "TEXT NULL",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS minimum_hits(" +
        "minimum_id TEXT NOT NULL, " +
        "day TEXT NOT NULL, " +
        "source TEXT NOT NULL CHECK(source IN ('USER','CALENDAR','PLACE')), " +
        "light INTEGER NOT NULL DEFAULT 0, " +
        "PRIMARY KEY(minimum_id, day))",
    )
    addMissingColumns("minimum_hits", "light" to "INTEGER NOT NULL DEFAULT 0")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS habit_days(" +
        "minimum_id TEXT NOT NULL, " +
        "day TEXT NOT NULL, " +
        "minute INTEGER NULL, " +
        "plan TEXT NOT NULL CHECK(plan IN ('FULL','LIGHT','REST')), " +
        "PRIMARY KEY(minimum_id, day))",
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS weekly_reviews(" +
        "week_key TEXT PRIMARY KEY, " +
        "reviewed_ms INTEGER NULL, " +
        "skipped INTEGER NOT NULL DEFAULT 0, " +
        "note TEXT NULL)",
    )
  }

  override fun goals(): List<GoalRecord> =
    query(
      "SELECT id, kind, title, reason, season_key, starts_day, ends_day, weekly_hours, status, created_ms, updated_ms " +
        "FROM goals ORDER BY created_ms, id",
      emptyList(),
    ) {
      GoalRecord(
        id = it.getText(0),
        kind = GoalKind.valueOf(it.getText(1)),
        title = it.getText(2),
        reason = it.getText(3),
        seasonKey = it.getText(4),
        startsDay = it.getText(5),
        endsDay = it.getText(6),
        weeklyHours = if (it.isNull(7)) null else it.getDouble(7),
        status = GoalStatus.valueOf(it.getText(8)),
        createdUtcMs = it.getLong(9),
        updatedUtcMs = it.getLong(10),
      )
    }

  override fun putGoal(record: GoalRecord) {
    exec(
      "INSERT OR REPLACE INTO goals(id, kind, title, reason, season_key, starts_day, ends_day, weekly_hours, status, created_ms, updated_ms) " +
        "VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
      listOf(
        record.id,
        record.kind.name,
        record.title,
        record.reason,
        record.seasonKey,
        record.startsDay,
        record.endsDay,
        record.weeklyHours,
        record.status.name,
        record.createdUtcMs,
        record.updatedUtcMs,
      ),
    )
  }

  override fun deleteGoal(id: String) = inTransaction {
    exec("DELETE FROM goal_steps WHERE goal_id = ?", listOf(id))
    exec("DELETE FROM goals WHERE id = ?", listOf(id))
  }

  override fun steps(goalId: String): List<GoalStepRecord> =
    query(
      "SELECT id, goal_id, title, due_day, done_ms, delegate_state, delegate_name, task_id, sort " +
        "FROM goal_steps WHERE goal_id = ? ORDER BY sort, id",
      listOf(goalId),
    ) {
      GoalStepRecord(
        id = it.getText(0),
        goalId = it.getText(1),
        title = it.getText(2),
        dueDay = nullableText(it, 3),
        doneUtcMs = if (it.isNull(4)) null else it.getLong(4),
        delegateState = DelegateState.valueOf(it.getText(5)),
        delegateName = nullableText(it, 6),
        taskId = nullableText(it, 7),
        sort = it.getLong(8).toInt(),
      )
    }

  override fun putStep(record: GoalStepRecord) {
    exec(
      "INSERT OR REPLACE INTO goal_steps(id, goal_id, title, due_day, done_ms, delegate_state, delegate_name, task_id, sort) " +
        "VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)",
      listOf(
        record.id,
        record.goalId,
        record.title,
        record.dueDay,
        record.doneUtcMs,
        record.delegateState.name,
        record.delegateName,
        record.taskId,
        record.sort,
      ),
    )
  }

  override fun deleteStep(id: String) {
    exec("DELETE FROM goal_steps WHERE id = ?", listOf(id))
  }

  override fun areas(): List<LifeAreaRecord> =
    query("SELECT id, name, enabled, rate, rated_ms, source FROM life_areas ORDER BY name, id", emptyList()) {
      LifeAreaRecord(
        id = it.getText(0),
        name = it.getText(1),
        enabled = it.getLong(2) != 0L,
        rate = nullableText(it, 3)?.let(LifeRate::valueOf),
        ratedUtcMs = if (it.isNull(4)) null else it.getLong(4),
        source = AreaSource.valueOf(it.getText(5)),
      )
    }

  override fun putArea(record: LifeAreaRecord) {
    exec(
      "INSERT OR REPLACE INTO life_areas(id, name, enabled, rate, rated_ms, source) VALUES(?, ?, ?, ?, ?, ?)",
      listOf(record.id, record.name, record.enabled, record.rate?.name, record.ratedUtcMs, record.source.name),
    )
  }

  override fun deleteArea(id: String) = inTransaction {
    exec("DELETE FROM minimum_hits WHERE minimum_id IN (SELECT id FROM minimums WHERE area_id = ?)", listOf(id))
    exec("DELETE FROM habit_days WHERE minimum_id IN (SELECT id FROM minimums WHERE area_id = ?)", listOf(id))
    exec("DELETE FROM minimums WHERE area_id = ?", listOf(id))
    exec("DELETE FROM life_areas WHERE id = ?", listOf(id))
  }

  private fun addMissingColumns(table: String, vararg columns: Pair<String, String>) {
    val existing = query("PRAGMA table_info($table)", emptyList()) { it.getText(1) }.toSet()
    for ((name, definition) in columns) {
      if (name !in existing) db.execSQL("ALTER TABLE $table ADD COLUMN $name $definition")
    }
  }

  override fun minimums(areaId: String): List<MinimumRecord> =
    query("SELECT $MINIMUM_COLUMNS FROM minimums WHERE area_id = ? ORDER BY id", listOf(areaId), ::minimumRow)

  override fun allMinimums(): List<MinimumRecord> =
    query("SELECT $MINIMUM_COLUMNS FROM minimums ORDER BY area_id, id", emptyList(), ::minimumRow)

  override fun putMinimum(record: MinimumRecord) {
    exec(
      "INSERT OR REPLACE INTO minimums($MINIMUM_COLUMNS) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)",
      listOf(
        record.id,
        record.areaId,
        record.rule,
        record.perWeek,
        record.anchor,
        record.tiny,
        record.cue?.name,
        record.cueValue,
        record.startedDay,
      ),
    )
  }

  private fun minimumRow(st: SQLiteStatement) = MinimumRecord(
    id = st.getText(0),
    areaId = st.getText(1),
    rule = st.getText(2),
    perWeek = st.getLong(3).toInt(),
    anchor = nullableText(st, 4),
    tiny = nullableText(st, 5),
    cue = nullableText(st, 6)?.let(HabitCue::valueOf),
    cueValue = nullableText(st, 7),
    startedDay = nullableText(st, 8),
  )

  override fun deleteMinimum(id: String) = inTransaction {
    exec("DELETE FROM minimum_hits WHERE minimum_id = ?", listOf(id))
    exec("DELETE FROM habit_days WHERE minimum_id = ?", listOf(id))
    exec("DELETE FROM minimums WHERE id = ?", listOf(id))
  }

  override fun hits(minimumId: String): List<MinimumHitRecord> =
    query("SELECT minimum_id, day, source, light FROM minimum_hits WHERE minimum_id = ? ORDER BY day", listOf(minimumId)) {
      MinimumHitRecord(
        minimumId = it.getText(0),
        day = it.getText(1),
        source = HitSource.valueOf(it.getText(2)),
        light = it.getLong(3) != 0L,
      )
    }

  override fun putHit(record: MinimumHitRecord) {
    exec(
      "INSERT OR REPLACE INTO minimum_hits(minimum_id, day, source, light) VALUES(?, ?, ?, ?)",
      listOf(record.minimumId, record.day, record.source.name, record.light),
    )
  }

  override fun deleteHit(minimumId: String, day: String) {
    exec("DELETE FROM minimum_hits WHERE minimum_id = ? AND day = ?", listOf(minimumId, day))
  }

  override fun habitDays(minimumId: String): List<HabitDayRecord> =
    query("SELECT minimum_id, day, minute, plan FROM habit_days WHERE minimum_id = ? ORDER BY day", listOf(minimumId)) {
      HabitDayRecord(
        minimumId = it.getText(0),
        day = it.getText(1),
        minute = if (it.isNull(2)) null else it.getLong(2).toInt(),
        plan = HabitPlan.valueOf(it.getText(3)),
      )
    }

  override fun putHabitDay(record: HabitDayRecord) {
    exec(
      "INSERT OR REPLACE INTO habit_days(minimum_id, day, minute, plan) VALUES(?, ?, ?, ?)",
      listOf(record.minimumId, record.day, record.minute, record.plan.name),
    )
  }

  // Days are stored as 'YYYY-MM-DD', so text comparison is date comparison. 'weekday 0' moves to the Sunday on or
  // after the day; six days before that Sunday is the Monday that starts the week.
  override fun weekHitCount(minimumId: String, dayInWeek: String): Int =
    query(
      "SELECT COUNT(*) FROM minimum_hits WHERE minimum_id = ? " +
        "AND day >= date(?, 'weekday 0', '-6 days') AND day <= date(?, 'weekday 0')",
      listOf(minimumId, dayInWeek, dayInWeek),
    ) { it.getLong(0).toInt() }.first()

  override fun reviews(): List<WeeklyReviewRecord> =
    query("SELECT week_key, reviewed_ms, skipped, note FROM weekly_reviews ORDER BY week_key", emptyList()) {
      WeeklyReviewRecord(
        weekKey = it.getText(0),
        reviewedUtcMs = if (it.isNull(1)) null else it.getLong(1),
        skipped = it.getLong(2) != 0L,
        note = nullableText(it, 3),
      )
    }

  override fun putReview(record: WeeklyReviewRecord) {
    exec(
      "INSERT OR REPLACE INTO weekly_reviews(week_key, reviewed_ms, skipped, note) VALUES(?, ?, ?, ?)",
      listOf(record.weekKey, record.reviewedUtcMs, record.skipped, record.note),
    )
  }

  override fun deleteReview(weekKey: String) {
    exec("DELETE FROM weekly_reviews WHERE week_key = ?", listOf(weekKey))
  }

  override fun clear() = inTransaction {
    exec("DELETE FROM minimum_hits", emptyList())
    exec("DELETE FROM habit_days", emptyList())
    exec("DELETE FROM minimums", emptyList())
    exec("DELETE FROM life_areas", emptyList())
    exec("DELETE FROM goal_steps", emptyList())
    exec("DELETE FROM goals", emptyList())
    exec("DELETE FROM weekly_reviews", emptyList())
  }

  private fun nullableText(st: SQLiteStatement, column: Int): String? = if (st.isNull(column)) null else st.getText(column)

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
      is Double -> st.bindDouble(i + 1, a)
      is Boolean -> st.bindLong(i + 1, if (a) 1L else 0L)
      else -> st.bindText(i + 1, a.toString())
    }
  }

  private companion object {
    const val MINIMUM_COLUMNS = "id, area_id, rule, per_week, anchor, tiny, cue, cue_value, started_day"
  }
}
