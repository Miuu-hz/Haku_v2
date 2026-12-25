package com.bbpillow.haku

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import com.bbpillow.haku.platform.BiometricLock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.bbpillow.haku.platform.widget.HakuWidget
import com.bbpillow.haku.platform.widget.TasksWidget
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuTheme
import com.bbpillow.haku.surface.widget.WidgetBackground
import com.bbpillow.haku.surface.widget.WidgetConfigRecord
import com.bbpillow.haku.surface.widget.WidgetLockRule
import com.bbpillow.haku.surface.widget.WidgetText
import com.bbpillow.haku.task.TaskQuadrant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/**
 * "ตั้งค่าวิดเจ็ต": shown by the launcher when a Haku widget is placed (and again on reconfigure). Saves one row of
 * [com.bbpillow.haku.surface.widget.WidgetConfigStore] per widget id. Holds no personal data. Backing out = no widget.
 */
class WidgetConfigActivity : FragmentActivity() {
  private var promptPassed = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
    if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
    val isTasks = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className == TasksWidget::class.java.name
    val graph = (application as HakuApplication).graph
    lifecycleScope.launch {
      val (saved, lockEnabled) = try {
        graph.io { widgetConfigs.get(id) to profile.load().lockEnabled }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("WidgetConfig", "load failed: ${e::class.simpleName}")
        WidgetConfigRecord(id) to true
      }
      setContent {
        HakuTheme {
          Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            ConfigScreen(
              saved = saved,
              showFields = isTasks,
              onEnableShowWhenLocked = { onDone ->
                if (!WidgetLockRule.needsPromptToEnable(lockEnabled, BiometricLock.available(this@WidgetConfigActivity))) {
                  onDone(true)
                } else {
                  BiometricLock.prompt(this@WidgetConfigActivity, "ปลดล็อก Haku") { ok ->
                    if (ok) promptPassed = true
                    onDone(ok)
                  }
                }
              },
            ) { record ->
              lifecycleScope.launch {
                val safeShowWhenLocked = WidgetLockRule.resolveShowWhenLockedOnSave(
                  initialShowWhenLocked = saved.showWhenLocked,
                  requestedShowWhenLocked = record.showWhenLocked,
                  lockEnabled = lockEnabled,
                  biometricAvailable = BiometricLock.available(this@WidgetConfigActivity),
                  promptPassed = promptPassed,
                )
                try {
                  graph.io { widgetConfigs.put(record.copy(showWhenLocked = safeShowWhenLocked)) }
                  HakuWidget.update(applicationContext)
                  setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                } catch (e: CancellationException) {
                  throw e
                } catch (e: Exception) {
                  Log.e("WidgetConfig", "save failed: ${e::class.simpleName}")
                }
                finish()
              }
            }
          }
        }
      }
    }
  }
}

private val FIELD_CHOICES = listOf(
  WidgetText.ALL_FIELDS to "ทั้งสี่",
  TaskQuadrant.IMPORTANT_URGENT.name to "ด่วนสำคัญ",
  TaskQuadrant.IMPORTANT.name to "สำคัญ",
)
private val BACKGROUND_CHOICES = listOf(
  WidgetBackground.SYSTEM to "ตามเครื่อง",
  WidgetBackground.LIGHT to "สว่าง",
  WidgetBackground.DARK to "มืด",
  WidgetBackground.TRANSPARENT to "โปร่ง",
)

@Composable
private fun ConfigScreen(
  saved: WidgetConfigRecord,
  showFields: Boolean,
  onEnableShowWhenLocked: ((Boolean) -> Unit) -> Unit,
  onPlace: (WidgetConfigRecord) -> Unit,
) {
  var fields by remember { mutableStateOf(if (WidgetText.taskChoice(saved.fields) == com.bbpillow.haku.surface.widget.TaskWidgetChoice.All) WidgetText.ALL_FIELDS else saved.fields) }
  var background by remember { mutableStateOf(saved.background) }
  var opacity by remember { mutableStateOf(saved.opacityPct.toFloat()) }
  var showWhenLocked by remember { mutableStateOf(saved.showWhenLocked) }
  var prompting by remember { mutableStateOf(false) }
  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Text("ตั้งค่าวิดเจ็ต")
    if (showFields) Section("แสดงช่อง") { Choices(FIELD_CHOICES, fields) { fields = it } }
    Section("พื้นหลัง") { Choices(BACKGROUND_CHOICES, background) { background = it } }
    Section("ความโปร่ง ${opacity.toInt()}%") {
      Slider(opacity, { opacity = it }, valueRange = 0f..100f)
      Text("ใช้กับพื้นหลังแบบโปร่ง")
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text("แสดงเนื้อหาตอนล็อกแอป")
        Text("ปิด = ขึ้นแค่ “Haku” และปุ่มจดเร็ว")
      }
      Switch(
        checked = showWhenLocked,
        onCheckedChange = { checked ->
          if (!checked) {
            showWhenLocked = false
          } else if (!prompting) {
            prompting = true
            onEnableShowWhenLocked { ok ->
              prompting = false
              if (ok) showWhenLocked = true
            }
          }
        },
      )
    }
    Button(
      onClick = { onPlace(WidgetConfigRecord(saved.widgetId, fields, background, opacity.toInt(), showWhenLocked)) },
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
      shape = RoundedCornerShape(8.dp),
      colors = ButtonDefaults.buttonColors(),
    ) { Text("วางวิดเจ็ต") }
  }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title)
    content()
  }
}

/** A row (or 2-column grid when >3) of 8dp-radius buttons, 48dp high; the chosen one is filled ("✓"). */
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
  val rows = if (options.size > 3) options.chunked(2) else listOf(options)
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    rows.forEach { row ->
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        row.forEach { (value, label) ->
          val on = value == selected
          val modifier = Modifier.weight(1f).heightIn(min = 48.dp)
          if (on) {
            Button({ onSelect(value) }, modifier, shape = RoundedCornerShape(8.dp)) { Text("✓ $label", maxLines = 1) }
          } else {
            OutlinedButton({ onSelect(value) }, modifier, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, HakuColors.Line)) { Text(label, maxLines = 1) }
          }
        }
      }
    }
  }
}
