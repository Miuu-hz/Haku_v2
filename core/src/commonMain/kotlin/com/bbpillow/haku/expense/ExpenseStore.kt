package com.bbpillow.haku.expense

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/** Whether a money entry is incoming or outgoing. */
enum class ExpenseKind { INCOME, EXPENSE }

/**
 * One money record stored in exact satang (1 THB = 100 satang) to avoid floating-point rounding drift.
 * Held in the encrypted database; cleared by ForgetEverything.
 */
data class ExpenseRecord(
  val id: String,
  val kind: ExpenseKind,
  val amountSatang: Long,
  val label: String,
  val atUtcMs: Long,
)

/**
 * Parses Thai/Arabic money amounts into exact satang using integer arithmetic only (never Double/Float).
 * Rejects zero, negative, or malformed numbers.
 */
object ExpenseParser {
  private val ZERO_WIDTH = setOf('\u200B', '\u200C', '\u200D', '\u2060', '\uFEFF')
  private val NUMBER_TOKEN = Regex("""(?<![\d.,+-])([+-])?(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d{1,2}))?(?![\d.,])""")
  private val CURRENCY_AFTER = Regex("""^\s*(?:บาท|฿)""")
  private val INCOME_STRONG = listOf("รายรับ", "income")
  private val EXPENSE_STRONG = listOf("รายจ่าย", "expense")
  private val INCOME_CUES = listOf("รับเงิน", "เงินเข้า", "เงินเดือน", "โบนัส", "ได้เงิน", "รายได้")
  private val EXPENSE_START = Regex("""^[\d,.\s฿]*(?:บาท)?\s*(?:จ่าย|ซื้อ|ค่า|โอนออก)""")
  private val INCOME_START = Regex("""^[\d,.\s฿]*(?:บาท)?\s*รับ(?!ประทาน|จ้าง|ผิด|บริจาค)""")
  private val EXPENSE_CUES = listOf("จ่าย", "ซื้อ", "ค่า", "โอนออก")

  fun parse(text: String): Pair<ExpenseKind, Long>? {
    val clean = normalizeDigits(text).trim()
    if (clean.isEmpty()) return null
    val matches = NUMBER_TOKEN.findAll(clean).toList()
    if (matches.isEmpty()) return null
    // Reject explicit negative amounts immediately (e.g. "-85" or "-100.50")
    if (matches.any { it.groupValues[1] == "-" }) return null

    val chosen = matches.firstOrNull { CURRENCY_AFTER.containsMatchIn(clean.substring(it.range.last + 1)) }
      ?: matches.last()

    val satang = toSatang(chosen.groupValues[2], chosen.groupValues[3]) ?: return null
    val kind = parseKind(clean, hasLeadingPlus = chosen.groupValues[1] == "+")
    return kind to satang
  }

  /** Infers [ExpenseKind] from Thai/English cues; defaults to [ExpenseKind.EXPENSE]. */
  fun parseKind(text: String, hasLeadingPlus: Boolean = false): ExpenseKind {
    val lower = normalizeDigits(text).lowercase()
    return when {
      INCOME_STRONG.any { it in lower } -> ExpenseKind.INCOME
      EXPENSE_STRONG.any { it in lower } -> ExpenseKind.EXPENSE
      hasLeadingPlus -> ExpenseKind.INCOME
      // a paying verb wins: "รับ" also sits inside สำหรับ, ปรับ, รับประทาน, so it only counts at the start (an amount may come first)
      EXPENSE_START.containsMatchIn(lower) -> ExpenseKind.EXPENSE
      INCOME_CUES.any { it in lower } || INCOME_START.containsMatchIn(lower) -> ExpenseKind.INCOME
      EXPENSE_CUES.any { it in lower } -> ExpenseKind.EXPENSE
      else -> ExpenseKind.EXPENSE
    }
  }

  /** Exact integer formatting for display (`8500 -> "85"`, `8550 -> "85.50"`). */
  fun formatBaht(amountSatang: Long): String {
    val baht = amountSatang / 100L
    val satang = amountSatang % 100L
    return if (satang == 0L) "$baht" else "$baht.${satang.toString().padStart(2, '0')}"
  }

  private fun normalizeDigits(text: String): String = buildString(text.length) {
    for (c in text) {
      when {
        c in ZERO_WIDTH -> Unit
        c in '๐'..'๙' -> append('0' + (c - '๐'))
        else -> append(c)
      }
    }
  }

  private fun toSatang(wholeRaw: String, fracRaw: String): Long? {
    val whole = wholeRaw.replace(",", "").toLongOrNull() ?: return null
    val frac = when (fracRaw.length) {
      0 -> 0L
      1 -> (fracRaw[0] - '0') * 10L
      2 -> (fracRaw[0] - '0') * 10L + (fracRaw[1] - '0')
      else -> return null
    }
    if (whole > (Long.MAX_VALUE - frac) / 100L) return null
    val satang = whole * 100L + frac
    return satang.takeIf { it > 0L }
  }
}

/** SQL lives in [ExpenseStore] (same encrypted DB as capture; callers serialize access). */
interface ExpenseRepository {
  fun add(record: ExpenseRecord)

  /** Records with `fromUtcMs <= atUtcMs < toUtcMs`, oldest first. */
  fun range(fromUtcMs: Long, toUtcMs: Long): List<ExpenseRecord>
  fun clear()
}

/**
 * SQLite store for income and expense records. Table `expenses`.
 * Not thread-safe: callers serialize access on the DB dispatcher.
 * Holds personal financial data: no logging.
 */
class ExpenseStore(private val db: SQLiteConnection) : ExpenseRepository {
  init {
    db.execSQL("PRAGMA secure_delete=ON")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS expenses(" +
        "id TEXT PRIMARY KEY, " +
        "kind TEXT NOT NULL, " +
        "amount_satang INTEGER NOT NULL, " +
        "label TEXT NOT NULL, " +
        "at_utc_ms INTEGER NOT NULL)",
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_expenses_at_utc_ms ON expenses(at_utc_ms)")
  }

  override fun add(record: ExpenseRecord) {
    db.prepare(
      "INSERT OR REPLACE INTO expenses(id, kind, amount_satang, label, at_utc_ms) VALUES(?, ?, ?, ?, ?)",
    ).use { st ->
      st.bindText(1, record.id)
      st.bindText(2, record.kind.name)
      st.bindLong(3, record.amountSatang)
      st.bindText(4, record.label)
      st.bindLong(5, record.atUtcMs)
      st.step()
    }
  }

  override fun range(fromUtcMs: Long, toUtcMs: Long): List<ExpenseRecord> =
    db.prepare(
      "SELECT id, kind, amount_satang, label, at_utc_ms FROM expenses " +
        "WHERE at_utc_ms >= ? AND at_utc_ms < ? ORDER BY at_utc_ms, id",
    ).use { st ->
      st.bindLong(1, fromUtcMs)
      st.bindLong(2, toUtcMs)
      buildList {
        while (st.step()) mapRow(st)?.let(::add)
      }
    }

  override fun clear() {
    db.execSQL("DELETE FROM expenses")
  }

  private fun mapRow(st: SQLiteStatement): ExpenseRecord? {
    val kind = ExpenseKind.entries.firstOrNull { it.name == st.getText(1) } ?: return null
    return ExpenseRecord(
      id = st.getText(0),
      kind = kind,
      amountSatang = st.getLong(2),
      label = st.getText(3),
      atUtcMs = st.getLong(4),
    )
  }
}
