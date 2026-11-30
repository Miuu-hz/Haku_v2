package com.bbpillow.haku

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.surface.note.QuickNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * P3.5 quick note: one line in, saved as today's user note, then gone. Shown over the lock screen (showWhenLocked) so a
 * thought takes seconds, which is why it is input-only: it never reads or shows the diary and has no way into the app.
 * Own empty task affinity + excluded from recents, so finishing it never brings the app's task forward.
 */
class QuickNoteActivity : Activity() {
  private lateinit var input: EditText
  private lateinit var actions: List<Button>

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val dp = resources.displayMetrics.density
    val pad = (16 * dp).toInt()
    val ink = getColor(R.color.widget_ink)
    input = EditText(this).apply {
      hint = "คิดอะไรอยู่ จดไว้ได้เลย"
      setTextColor(ink)
      setHintTextColor(getColor(R.color.widget_muted))
      isSingleLine = true
      imeOptions = EditorInfo.IME_ACTION_DONE
      filters = arrayOf(InputFilter.LengthFilter(QuickNote.MAX_CHARS))
      setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_DONE).also { if (it) submit(asTask = false) } }
    }
    val save = button("บันทึก", filled = true) { submit(asTask = false) }
    val task = button("ทำเป็นงาน", filled = false) { submit(asTask = true) }
    actions = listOf(save, task)
    val title = TextView(this).apply {
      text = "จดเร็ว"
      textSize = 18f
      setTypeface(typeface, Typeface.BOLD)
      setTextColor(ink)
    }
    val buttons = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.END
      val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (48 * dp).toInt()).apply { marginStart = (8 * dp).toInt() } }
      addView(task, lp())
      addView(save, lp())
    }
    setContentView(
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(getColor(R.color.widget_white))
        setPadding(pad, pad, pad, pad / 2)
        addView(title)
        addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = pad / 2 })
      },
    )
    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    input.requestFocus() // the keyboard comes up with the window (windowSoftInputMode=stateAlwaysVisible)
  }

  /** DESIGN.md button: 8dp radius, 48dp high; filled ink for the main action, outlined for the other. */
  private fun button(label: String, filled: Boolean, onClick: () -> Unit) = Button(this).apply {
    val dp = resources.displayMetrics.density
    text = label
    isAllCaps = false
    minHeight = (48 * dp).toInt()
    minWidth = (88 * dp).toInt()
    setTextColor(getColor(if (filled) R.color.widget_white else R.color.widget_ink))
    background = GradientDrawable().apply {
      cornerRadius = 8 * dp
      setColor(getColor(if (filled) R.color.widget_ink else R.color.widget_white))
      setStroke((1 * dp).toInt(), getColor(if (filled) R.color.widget_ink else R.color.widget_line))
    }
    setOnClickListener { onClick() }
  }

  /**
   * Blank = just close. Otherwise stay open until it is saved, so a failed write never loses the typed line.
   * [asTask] makes the text a task (no due day, not important) instead of today's note.
   */
  private fun submit(asTask: Boolean) {
    val text = input.text.toString()
    val clean = QuickNote.clean(text) ?: return finish()
    input.isEnabled = false
    actions.forEach { it.isEnabled = false }
    val app = applicationContext
    (application as HakuApplication).graph.scope.launch {
      val ok = if (asTask) HakuWidget.saveTask(app, clean) else HakuWidget.saveNote(app, text)
      withContext(Dispatchers.Main) {
        val done = if (asTask) "เพิ่มเป็นงานแล้ว" else "จดแล้ว"
        Toast.makeText(app, if (ok) done else "จดไม่สำเร็จ ลองอีกครั้ง", Toast.LENGTH_SHORT).show()
        if (ok) {
          finish()
        } else if (!isDestroyed) {
          input.isEnabled = true
          actions.forEach { it.isEnabled = true }
        }
      }
    }
  }

  companion object {
    fun intent(context: Context): Intent =
      Intent(context, QuickNoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
  }
}
