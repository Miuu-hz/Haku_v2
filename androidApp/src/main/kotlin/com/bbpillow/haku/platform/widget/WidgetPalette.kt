package com.bbpillow.haku.platform.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.RemoteViews
import com.bbpillow.haku.R
import com.bbpillow.haku.surface.widget.WidgetBackground
import com.bbpillow.haku.surface.widget.WidgetConfigRecord

/** DESIGN.md colours for a widget: fixed palette (never the system's dynamic colours), per widget background setting. */
internal class WidgetPalette(
  val day: Colors,
  val night: Colors,
) {
  internal class Colors(
    val bg: Int,
    val text: Int,
    val muted: Int,
    val buttonBg: Int,
    val buttonText: Int,
    val red: Int,
    val blue: Int,
  )

  fun textColor(views: RemoteViews, id: Int, pick: (Colors) -> Int) {
    views.setColorInt(id, "setTextColor", pick(day), pick(night))
  }

  fun tint(views: RemoteViews, id: Int, pick: (Colors) -> Int) {
    views.setColorStateList(id, "setBackgroundTintList", ColorStateList.valueOf(pick(day)), ColorStateList.valueOf(pick(night)))
  }

  /** Tints the white background shape and sets the text colours of [texts] / [mutes]. */
  fun paint(views: RemoteViews, texts: List<Int>, mutes: List<Int> = emptyList()) {
    tint(views, R.id.widget_root) { it.bg }
    texts.forEach { textColor(views, it) { c -> c.text } }
    mutes.forEach { textColor(views, it) { c -> c.muted } }
  }

  fun button(views: RemoteViews, id: Int) {
    tint(views, id) { it.buttonBg }
    textColor(views, id) { it.buttonText }
  }

  fun chip(views: RemoteViews, id: Int, on: Boolean) {
    tint(views, id) { if (on) it.buttonBg else Color.TRANSPARENT }
    textColor(views, id) { if (on) it.buttonText else it.text }
  }

  companion object {
    private const val INK = 0xFF1F1F1C.toInt()
    private const val MUTED = 0xFF6B6B66.toInt()
    private const val RED = 0xFFC2362B.toInt()
    private const val BLUE = 0xFF2F6BD8.toInt()
    // approved dark app palette
    private const val DARK_SURFACE = 0xFF1C1C1A.toInt()
    private const val DARK_INK = 0xFFEDEDE9.toInt()
    private const val DARK_MUTED = 0xFFA3A39C.toInt()
    private const val DARK_RED = 0xFFEF6F62.toInt()
    private const val DARK_BLUE = 0xFF6E9EF2.toInt()
    // lighter reds/blues keep the contrast on translucent dark glass
    private const val MUTED_ON_GLASS = 0xFFB9B9B3.toInt()
    private const val RED_ON_GLASS = 0xFFF28B82.toInt()
    private const val BLUE_ON_GLASS = 0xFF8AB4F8.toInt()

    private val LIGHT_COLORS = Colors(Color.WHITE, INK, MUTED, INK, Color.WHITE, RED, BLUE)
    private val DARK_COLORS = Colors(DARK_SURFACE, DARK_INK, DARK_MUTED, DARK_INK, DARK_SURFACE, DARK_RED, DARK_BLUE)

    fun of(config: WidgetConfigRecord): WidgetPalette = when (config.background) {
      WidgetBackground.SYSTEM -> WidgetPalette(LIGHT_COLORS, DARK_COLORS)
      WidgetBackground.LIGHT -> WidgetPalette(LIGHT_COLORS, LIGHT_COLORS)
      WidgetBackground.DARK -> WidgetPalette(DARK_COLORS, DARK_COLORS)
      // glass: the ink colour at the chosen opacity, light text
      WidgetBackground.TRANSPARENT -> {
        val alpha = (config.opacityPct * 255 / 100).coerceIn(0, 255)
        val glass = Colors((alpha shl 24) or (INK and 0xFFFFFF), Color.WHITE, MUTED_ON_GLASS, Color.WHITE, INK, RED_ON_GLASS, BLUE_ON_GLASS)
        WidgetPalette(glass, glass)
      }
    }
  }
}

internal fun activityIntent(context: Context, code: Int, intent: Intent): PendingIntent =
  PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
