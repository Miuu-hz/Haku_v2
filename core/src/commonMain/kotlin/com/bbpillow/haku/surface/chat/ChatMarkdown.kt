package com.bbpillow.haku.surface.chat

data class MdSpan(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false)

sealed interface MdBlock {
  data class Heading(val spans: List<MdSpan>) : MdBlock
  data class Paragraph(val spans: List<MdSpan>) : MdBlock
  /** [marker] is "•" for a bullet or "3." for a numbered item; [depth] 0 for top level, 1 for a nested one. */
  data class ListItem(val marker: String, val depth: Int, val spans: List<MdSpan>) : MdBlock
  data class Code(val text: String) : MdBlock
  data object Divider : MdBlock
  /** A GitHub pipe table; every row has exactly as many cells as [header]. */
  data class Table(val header: List<List<MdSpan>>, val rows: List<List<List<MdSpan>>>) : MdBlock
}

object ChatMarkdown {
  private val HEADING = Regex("""^#{1,3}(?: +(.*))?$""")
  private val DIVIDER = Regex("""^\s*([-_*])(?:\s*\1){2,}\s*$""")
  private val BULLET = Regex("""^( *)([-*+]) +(.*)$""")
  private val NUMBERED = Regex("""^( *)(\d+\.) +(.*)$""")
  private val DELIMITER_CELL = Regex("""^:?-+:?$""")
  private val MATH_CMD = Regex("""\\[a-zA-Z%]""")
  private val DIGIT_OP = Regex("""\d\s*[*\/]|[*\/]\s*\d""")
  private val MATH_REPLACEMENTS = listOf(
    Regex("""\\frac\{([^{}]+)\}\{([^{}]+)\}""") to "$1/$2",
    Regex("""\\sqrt\{([^{}]+)\}""") to "√$1",
    Regex("""\\text\{([^{}]+)\}""") to "$1",
    Regex("""\\times(?![a-zA-Z])""") to "×",
    Regex("""\\div(?![a-zA-Z])""") to "÷",
    Regex("""\\cdot(?![a-zA-Z])""") to "·",
    Regex("""\\pm(?![a-zA-Z])""") to "±",
    Regex("""\\leq(?![a-zA-Z])""") to "≤",
    Regex("""\\le(?![a-zA-Z])""") to "≤",
    Regex("""\\geq(?![a-zA-Z])""") to "≥",
    Regex("""\\ge(?![a-zA-Z])""") to "≥",
    Regex("""\\neq(?![a-zA-Z])""") to "≠",
    Regex("""\\approx(?![a-zA-Z])""") to "≈",
    Regex("""\\%""") to "%",
  )

  /**
   * [partial] = the text is still streaming in. The last block then renders an unclosed `**`, `*` or `` ` ``
   * as its formatting (marker hidden) instead of showing the raw marker until the closing one arrives.
   * Earlier blocks and the default (false) render exactly as a finished message.
   */
  fun parse(text: String, partial: Boolean = false): List<MdBlock> {
    if (text.isBlank()) return emptyList()
    val blocks = mutableListOf<MdBlock>()
    val para = mutableListOf<String>()
    var inFence = false
    val fence = mutableListOf<String>()

    fun flushPara(open: Boolean = false) {
      if (para.isNotEmpty()) {
        blocks += MdBlock.Paragraph(parseSpans(para.joinToString("\n"), open))
        para.clear()
      }
    }

    val lines = text.lines()
    var tableEnd = 0 // lines below this index were already consumed by a table
    for ((idx, line) in lines.withIndex()) {
      if (idx < tableEnd) continue
      val open = partial && idx == lines.lastIndex
      if (inFence) {
        if (line.trimStart().startsWith("```")) {
          blocks += MdBlock.Code(fence.joinToString("\n"))
          fence.clear()
          inFence = false
        } else {
          fence += line
        }
      } else if (line.trimStart().startsWith("```")) {
        flushPara()
        inFence = true
        fence.clear()
      } else if (line.isBlank()) {
        flushPara()
      } else {
        val d = DIVIDER.matches(line)
        val h = HEADING.matchEntire(line)
        val b = BULLET.matchEntire(line)
        val n = NUMBERED.matchEntire(line)
        when {
          d -> {
            flushPara()
            blocks += MdBlock.Divider
          }
          h != null -> {
            flushPara()
            // a stream stopped right after "###" has no heading text yet: nothing to draw
            if (h.groupValues[1].isNotBlank()) blocks += MdBlock.Heading(parseSpans(h.groupValues[1], open))
          }
          b != null -> {
            flushPara()
            val depth = if (b.groupValues[1].length >= 2) 1 else 0
            blocks += MdBlock.ListItem("•", depth, parseSpans(b.groupValues[3], open))
          }
          n != null -> {
            flushPara()
            val depth = if (n.groupValues[1].length >= 2) 1 else 0
            blocks += MdBlock.ListItem(n.groupValues[2], depth, parseSpans(n.groupValues[3], open))
          }
          else -> {
            val header = tableHeader(line, lines.getOrNull(idx + 1))
            if (header == null) {
              para += line
            } else {
              flushPara()
              var end = idx + 2
              val rows = mutableListOf<List<List<MdSpan>>>()
              while (end < lines.size && '|' in lines[end] && !lines[end].trimStart().startsWith("```")) {
                val cells = splitRow(lines[end])
                val openRow = partial && end == lines.lastIndex
                rows += List(header.size) { c -> parseSpans(cells.getOrElse(c) { "" }, openRow && c == cells.lastIndex) }
                end++
              }
              blocks += MdBlock.Table(header.map { parseSpans(it) }, rows)
              tableEnd = end
            }
          }
        }
      }
    }
    if (inFence) blocks += MdBlock.Code(fence.joinToString("\n")) else flushPara(partial)
    return blocks
  }

  /** The header cells when [line] and the delimiter row [next] under it start a table, else null. */
  private fun tableHeader(line: String, next: String?): List<String>? {
    if (next == null || '|' !in line || '|' !in next) return null
    val header = splitRow(line)
    val delimiter = splitRow(next)
    return header.takeIf { it.isNotEmpty() && it.size == delimiter.size && delimiter.all(DELIMITER_CELL::matches) }
  }

  /** Cells of one table row. `\|` is a literal pipe and a pipe inside `code` does not split. */
  private fun splitRow(line: String): List<String> {
    val row = line.trim()
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var i = 0
    while (i < row.length) {
      if (row.startsWith("\\|", i)) {
        cell.append('|')
        i += 2
        continue
      }
      if (row[i] == '`') {
        val close = row.indexOf('`', i + 1)
        if (close != -1) {
          cell.append(row.substring(i, close + 1).replace("\\|", "|"))
          i = close + 1
          continue
        }
      }
      if (row[i] == '|') {
        cells += cell.toString().trim()
        cell.clear()
      } else {
        cell.append(row[i])
      }
      i++
    }
    cells += cell.toString().trim()
    // the optional outer pipes leave an empty cell at either end
    if (row.startsWith("|")) cells.removeAt(0)
    if (row.endsWith("|") && cells.lastOrNull()?.isEmpty() == true) cells.removeAt(cells.lastIndex)
    return cells
  }

  private fun parseSpans(raw: String, partial: Boolean = false): List<MdSpan> {
    if (raw.isEmpty()) return emptyList()
    val text = formatMath(raw)
    val spans = mutableListOf<MdSpan>()
    val plain = StringBuilder()
    fun flushPlain() {
      if (plain.isNotEmpty()) {
        spans += MdSpan(plain.toString())
        plain.clear()
      }
    }

    var i = 0
    while (i < text.length) {
      if (text[i] == '`') {
        val close = text.indexOf('`', i + 1)
        if (close > i + 1) {
          flushPlain()
          spans += MdSpan(text.substring(i + 1, close), code = true)
          i = close + 1
          continue
        }
        if (partial && close == -1) {
          // streaming: an unclosed backtick opens inline code
          flushPlain()
          if (i + 1 < text.length) spans += MdSpan(text.substring(i + 1), code = true)
          return spans
        }
      } else if (text.startsWith("**", i)) {
        val close = text.indexOf("**", i + 2)
        if (close > i + 2) {
          flushPlain()
          spans += MdSpan(text.substring(i + 2, close), bold = true)
          i = close + 2
          continue
        } else if (partial && close == -1) {
          // streaming: an unclosed ** opens bold for the rest of the text
          flushPlain()
          if (i + 2 < text.length) spans += MdSpan(text.substring(i + 2), bold = true)
          return spans
        } else {
          plain.append("**")
          i += 2
          continue
        }
      } else if (text[i] == '*' && i + 1 < text.length && text[i + 1] != ' ') {
        var close = text.indexOf('*', i + 1)
        while (close != -1 && text.startsWith("**", close)) {
          close = text.indexOf('*', close + 2)
        }
        if (close > i + 1) {
          flushPlain()
          spans += MdSpan(text.substring(i + 1, close), italic = true)
          i = close + 1
          continue
        }
        // streaming: an unclosed * at a word start (not "2*3") opens italic
        if (partial && close == -1 && (i == 0 || !text[i - 1].isLetterOrDigit())) {
          flushPlain()
          spans += MdSpan(text.substring(i + 1), italic = true)
          return spans
        }
      } else if (partial && text[i] == '*' && i == text.length - 1 && (i == 0 || text[i - 1] != ' ')) {
        // streaming: a lone trailing * may be the start of ** — hide it
        break
      }
      plain.append(text[i])
      i++
    }
    flushPlain()
    return spans
  }

  private fun formatMath(text: String): String {
    fun isMath(c: String, isDouble: Boolean): Boolean =
      c.isNotEmpty() &&
        // an operator right before the closing $ is two prices ("$5+$10"), not one formula
        (isDouble || (!c.startsWith(' ') && !c.endsWith(' ') && c.last() !in "=^+_×÷/*")) &&
        (MATH_CMD.containsMatchIn(c) || c.any { it in "=^+_×÷" } || DIGIT_OP.containsMatchIn(c))

    fun cleanMath(expr: String): String =
      MATH_REPLACEMENTS.fold(expr) { acc, (r, rep) -> r.replace(acc, rep) }

    val out = StringBuilder()
    var i = 0
    while (i < text.length) {
      if (text[i] == '`') {
        val close = text.indexOf('`', i + 1)
        if (close != -1) {
          out.append(text, i, close + 1)
          i = close + 1
          continue
        }
      } else if (text.startsWith("$$", i)) {
        val close = text.indexOf("$$", i + 2)
        if (close != -1) {
          val inner = text.substring(i + 2, close)
          if (isMath(inner, isDouble = true)) {
            out.append(cleanMath(inner))
            i = close + 2
            continue
          }
        }
      } else if (text[i] == '$') {
        var close = -1
        var k = i + 1
        while (k < text.length) {
          if (text[k] == '$') {
            if (k + 1 < text.length && text[k + 1] == '$') {
              k += 2
              continue
            }
            close = k
            break
          }
          k++
        }
        if (close != -1) {
          val inner = text.substring(i + 1, close)
          if (isMath(inner, isDouble = false)) {
            out.append(cleanMath(inner))
            i = close + 1
            continue
          }
        }
      }
      out.append(text[i])
      i++
    }
    return out.toString()
  }
}
