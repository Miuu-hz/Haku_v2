package com.bbpillow.haku.platform.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.RemoteViews
import com.bbpillow.haku.MainActivity
import com.bbpillow.haku.R
import com.bbpillow.haku.surface.widget.WidgetBackground
import com.bbpillow.haku.surface.widget.WidgetConfigRecord

internal enum class ChipTone {
  DONE,
  URGENT,
  IMPORTANT,
  DELEGATED,
  NORMAL,
  OFFER,
  ALL_DAY_BLUE,
  ALL_DAY_GREEN,
}

/** Semantic colours & adaptive drawables for every Haku home-screen widget (API 31+ day/night pairs). */
internal class WidgetPalette(
  val day: Colors,
  val night: Colors,
  val mode: WidgetBackground,
) {
  internal data class Colors(
    val bg: Int,
    val border: Int,
    val text: Int,
    val muted: Int,
    val buttonBg: Int,
    val buttonText: Int,
    val secondaryBtnBg: Int,
    val progressTrack: Int,
    val progressFill: Int,
    val progressTick: Int,
    val avatarBg: Int,
    val redAccent: Int,
    val redText: Int,
    val redTint: Int,
    val blueAccent: Int,
    val blueText: Int,
    val blueTint: Int,
    val amberAccent: Int,
    val amberText: Int,
    val amberTint: Int,
    val purpleAccent: Int,
    val purpleText: Int,
    val purpleTint: Int,
    val greenAccent: Int,
    val greenText: Int,
    val neutralAccent: Int,
    val neutralText: Int,
    val neutralTint: Int,
    val doneBg: Int,
    val doneText: Int,
  )

  fun textColor(views: RemoteViews, id: Int, pick: (Colors) -> Int) {
    views.setColorInt(id, "setTextColor", pick(day), pick(night))
  }

  fun tint(views: RemoteViews, id: Int, pick: (Colors) -> Int) {
    views.setColorStateList(id, "setBackgroundTintList", ColorStateList.valueOf(pick(day)), ColorStateList.valueOf(pick(night)))
  }

  fun iconTint(views: RemoteViews, id: Int, pick: (Colors) -> Int) {
    views.setColorStateList(id, "setImageTintList", ColorStateList.valueOf(pick(day)), ColorStateList.valueOf(pick(night)))
  }

  fun progress(views: RemoteViews, id: Int) {
    views.setColorStateList(id, "setProgressTintList", ColorStateList.valueOf(day.progressFill), ColorStateList.valueOf(night.progressFill))
    views.setColorStateList(id, "setProgressBackgroundTintList", ColorStateList.valueOf(day.progressTrack), ColorStateList.valueOf(night.progressTrack))
  }

  fun paintCard(views: RemoteViews) {
    tint(views, R.id.widget_root) { it.bg }
    tint(views, R.id.widget_border) { it.border }
  }

  fun paint(views: RemoteViews, texts: List<Int>, mutes: List<Int> = emptyList()) {
    paintCard(views)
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

  fun offerBoxRes(): Int = when (mode) {
    WidgetBackground.SYSTEM -> R.drawable.widget_offer_box
    WidgetBackground.LIGHT -> R.drawable.widget_offer_box_light
    WidgetBackground.DARK, WidgetBackground.TRANSPARENT -> R.drawable.widget_offer_box_dark
  }

  fun chipBgRes(tone: ChipTone): Int = when (tone) {
    ChipTone.ALL_DAY_BLUE -> R.drawable.widget_chip_allday_blue
    ChipTone.ALL_DAY_GREEN -> R.drawable.widget_chip_allday_green
    ChipTone.DONE -> when (mode) {
      WidgetBackground.SYSTEM -> R.drawable.widget_chip_done
      WidgetBackground.LIGHT -> R.drawable.widget_chip_done_light
      WidgetBackground.DARK, WidgetBackground.TRANSPARENT -> R.drawable.widget_chip_done_dark
    }
    ChipTone.URGENT -> when (mode) {
      WidgetBackground.SYSTEM -> R.drawable.widget_chip_urgent
      WidgetBackground.LIGHT -> R.drawable.widget_chip_urgent_light
      WidgetBackground.DARK, WidgetBackground.TRANSPARENT -> R.drawable.widget_chip_urgent_dark
    }
    ChipTone.IMPORTANT -> when (mode) {
      WidgetBackground.SYSTEM -> R.drawable.widget_chip_important
      WidgetBackground.LIGHT -> R.drawable.widget_chip_important_light
      WidgetBackground.DARK, WidgetBackground.TRANSPARENT -> R.drawable.widget_chip_important_dark
    }
    ChipTone.DELEGATED -> when (mode) {
      WidgetBackground.SYSTEM -> R.drawable.widget_chip_delegated
      WidgetBackground.LIGHT -> R.drawable.widget_chip_delegated_light
      WidgetBackground.DARK, WidgetBackground.TRANSPARENT -> R.drawable.widget_chip_delegated_dark
    }
    ChipTone.NORMAL -> when (mode) {
      WidgetBackground.SYSTEM -> R.drawable.widget_chip_normal
      WidgetBackground.LIGHT -> R.drawable.widget_chip_normal_light
      WidgetBackground.DARK, WidgetBackground.TRANSPARENT -> R.drawable.widget_chip_normal_dark
    }
    ChipTone.OFFER -> when (mode) {
      WidgetBackground.SYSTEM -> R.drawable.widget_chip_offer
      WidgetBackground.LIGHT -> R.drawable.widget_chip_offer_light
      WidgetBackground.DARK, WidgetBackground.TRANSPARENT -> R.drawable.widget_chip_offer_dark
    }
  }

  fun chipTextColor(tone: ChipTone): (Colors) -> Int = when (tone) {
    ChipTone.DONE -> { c -> c.doneText }
    ChipTone.URGENT -> { c -> c.redText }
    ChipTone.IMPORTANT, ChipTone.OFFER -> { c -> c.blueText }
    ChipTone.DELEGATED -> { c -> c.amberText }
    ChipTone.NORMAL -> { c -> c.neutralText }
    ChipTone.ALL_DAY_BLUE, ChipTone.ALL_DAY_GREEN -> { _ -> Color.WHITE }
  }

  fun lockedViews(context: Context, requestCode: Int): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_locked).apply {
      paintCard(this)
      iconTint(this, R.id.lock_icon) { it.text }
      textColor(this, R.id.lock_title) { it.text }
      textColor(this, R.id.lock_sub) { it.muted }
      setOnClickPendingIntent(R.id.widget_root, activityIntent(context, requestCode, Intent(context, MainActivity::class.java)))
    }

  companion object {
    private val LIGHT_COLORS = Colors(
      bg = Color.WHITE,
      border = 0x14141413,
      text = 0xFF141413.toInt(),
      muted = 0xFF6B6B66.toInt(),
      buttonBg = 0xFF141413.toInt(),
      buttonText = Color.WHITE,
      secondaryBtnBg = 0x12141413,
      progressTrack = 0x1A141413,
      progressFill = 0xFF141413.toInt(),
      progressTick = 0x40141413,
      avatarBg = 0x14141413,
      redAccent = 0xFFD93E36.toInt(),
      redText = 0xFFB82B23.toInt(),
      redTint = 0x1FE5534B,
      blueAccent = 0xFF2F6BD8.toInt(),
      blueText = 0xFF1E54B7.toInt(),
      blueTint = 0x1F4C8DF6,
      amberAccent = 0xFFC2780A.toInt(),
      amberText = 0xFF9A5B00.toInt(),
      amberTint = 0x24E39A2D,
      purpleAccent = 0xFF7356E8.toInt(),
      purpleText = 0xFF5B3FD1.toInt(),
      purpleTint = 0x1A7356E8,
      greenAccent = 0xFF2B925B.toInt(),
      greenText = 0xFF1F7A48.toInt(),
      neutralAccent = 0xFF8A8A84.toInt(),
      neutralText = 0xFF3E3E3B.toInt(),
      neutralTint = 0x12141413,
      doneBg = 0x0D141413,
      doneText = 0xFF7A7A74.toInt(),
    )

    private val DARK_COLORS = Colors(
      bg = 0xCC16161A.toInt(),
      border = 0x14FFFFFF,
      text = 0xFFF2F2EF.toInt(),
      muted = 0xFFA9A9A3.toInt(),
      buttonBg = 0xFFF2F2EF.toInt(),
      buttonText = 0xFF16161A.toInt(),
      secondaryBtnBg = 0x1AFFFFFF,
      progressTrack = 0x24FFFFFF,
      progressFill = 0xFFF2F2EF.toInt(),
      progressTick = 0x59FFFFFF,
      avatarBg = 0x1FFFFFFF,
      redAccent = 0xFFE5534B.toInt(),
      redText = 0xFFFFC2BC.toInt(),
      redTint = 0x3DE5534B,
      blueAccent = 0xFF4C8DF6.toInt(),
      blueText = 0xFFC4DAFF.toInt(),
      blueTint = 0x3D4C8DF6,
      amberAccent = 0xFFE39A2D.toInt(),
      amberText = 0xFFFFDCA8.toInt(),
      amberTint = 0x3DE39A2D,
      purpleAccent = 0xFF9C85FF.toInt(),
      purpleText = 0xFFD6CCFF.toInt(),
      purpleTint = 0x249C85FF,
      greenAccent = 0xFF3FAE73.toInt(),
      greenText = 0xFFB6EBCD.toInt(),
      neutralAccent = 0xFF8A8A84.toInt(),
      neutralText = 0xFFDADAD5.toInt(),
      neutralTint = 0x17FFFFFF,
      doneBg = 0x0FFFFFFF,
      doneText = 0xFFA9A9A3.toInt(),
    )

    fun of(config: WidgetConfigRecord): WidgetPalette = when (config.background) {
      WidgetBackground.SYSTEM -> WidgetPalette(LIGHT_COLORS, DARK_COLORS, WidgetBackground.SYSTEM)
      WidgetBackground.LIGHT -> WidgetPalette(LIGHT_COLORS, LIGHT_COLORS, WidgetBackground.LIGHT)
      WidgetBackground.DARK -> WidgetPalette(DARK_COLORS, DARK_COLORS, WidgetBackground.DARK)
      WidgetBackground.TRANSPARENT -> {
        val alpha = (config.opacityPct * 255 / 100).coerceIn(0, 255)
        val glass = DARK_COLORS.copy(bg = (alpha shl 24) or 0x16161A)
        WidgetPalette(glass, glass, WidgetBackground.TRANSPARENT)
      }
    }
  }
}

internal fun activityIntent(context: Context, code: Int, intent: Intent): PendingIntent =
  PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
