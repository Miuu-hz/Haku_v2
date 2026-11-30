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
  val bg: Int,
  val text: Int,
  val muted: Int,
  val buttonBg: Int,
  val buttonText: Int,
  val red: Int,
  val blue: Int,
) {
  /** Tints the white background shape and sets the text colours of [texts] / [mutes]. */
  fun paint(views: RemoteViews, texts: List<Int>, mutes: List<Int> = emptyList()) {
    views.setColorStateList(R.id.widget_root, "setBackgroundTintList", ColorStateList.valueOf(bg))
    texts.forEach { views.setTextColor(it, text) }
    mutes.forEach { views.setTextColor(it, muted) }
  }

  fun button(views: RemoteViews, id: Int) {
    views.setColorStateList(id, "setBackgroundTintList", ColorStateList.valueOf(buttonBg))
    views.setTextColor(id, buttonText)
  }

  fun chip(views: RemoteViews, id: Int, on: Boolean) {
    views.setColorStateList(id, "setBackgroundTintList", ColorStateList.valueOf(if (on) buttonBg else Color.TRANSPARENT))
    views.setTextColor(id, if (on) buttonText else text)
  }

  companion object {
    private const val INK = 0xFF1F1F1C.toInt()
    private const val MUTED = 0xFF6B6B66.toInt()
    private const val RED = 0xFFC2362B.toInt()
    private const val BLUE = 0xFF2F6BD8.toInt()
    // lighter reds/blues keep the contrast on the dark background; the word beside each still carries the meaning
    private const val MUTED_ON_DARK = 0xFFB9B9B3.toInt()
    private const val RED_ON_DARK = 0xFFF28B82.toInt()
    private const val BLUE_ON_DARK = 0xFF8AB4F8.toInt()

    fun of(config: WidgetConfigRecord): WidgetPalette = when (config.background) {
      WidgetBackground.LIGHT -> WidgetPalette(Color.WHITE, INK, MUTED, INK, Color.WHITE, RED, BLUE)
      WidgetBackground.DARK -> WidgetPalette(INK, Color.WHITE, MUTED_ON_DARK, Color.WHITE, INK, RED_ON_DARK, BLUE_ON_DARK)
      // glass: the ink colour at the chosen opacity, light text
      WidgetBackground.TRANSPARENT -> {
        val alpha = (config.opacityPct * 255 / 100).coerceIn(0, 255)
        WidgetPalette((alpha shl 24) or (INK and 0xFFFFFF), Color.WHITE, MUTED_ON_DARK, Color.WHITE, INK, RED_ON_DARK, BLUE_ON_DARK)
      }
    }
  }
}

internal fun activityIntent(context: Context, code: Int, intent: Intent): PendingIntent =
  PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
