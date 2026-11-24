package com.bbpillow.haku.surface.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bbpillow.haku.ui.res.Res
import com.bbpillow.haku.ui.res.anuphan_variable
import org.jetbrains.compose.resources.Font

/** Design tokens for the "สมุดงานเรียบ สีมีความหมาย" (quiet workspace with semantic color) system. */
object HakuColors {
  // Paper, surfaces, ink, hairlines (DESIGN.md)
  val Bg = Color(0xFFFFFFFF)
  val Surface = Color(0xFFFFFFFF)
  val SurfaceSubtle = Color(0xFFF7F7F5)
  val SurfaceSelected = Color(0xFFF1F1EF)
  val Ink = Color(0xFF1F1F1C)
  val Body = Color(0xFF4A4A45)
  val Muted = Color(0xFF6B6B66)
  val Line = Color(0xFFE8E8E4)
  val LineStrong = Color(0xFFCFCFCA)
  val Track = Color(0xFFEDEDEB)
  val Shadow = Color(0xFF141412) // floating nav / popup only

  // 6 Semantic Triples — exact DESIGN.md hexes (Strong / Soft / Ink)
  val Red = Color(0xFFC2362B)      // ด่วน · เลยกำหนด
  val RedSoft = Color(0xFFFBE4E1)
  val RedInk = Color(0xFF9B2C2C)

  val Blue = Color(0xFF2F6BD8)     // สำคัญ · เป้า
  val BlueSoft = Color(0xFFE3EDFA)
  val BlueInk = Color(0xFF1D4E89)

  val Orange = Color(0xFFC77700)   // รอตอบ · ต้องดู · ล้มเหลว/ติดขัด
  val OrangeSoft = Color(0xFFFBEBDD)
  val OrangeInk = Color(0xFF8A4A1F)

  val Green = Color(0xFF2E8B57)    // รับแล้ว · กำลังเดินอยู่ · ไปได้ดี (NOT done)
  val GreenSoft = Color(0xFFE3F2E9)
  val GreenInk = Color(0xFF1E5A40)

  val Violet = Color(0xFF7C5CF0)   // Haku พูด ร่าง เสนอ เท่านั้น
  val VioletSoft = Color(0xFFF6F3FE)
  val VioletInk = Color(0xFF5B3FC4)

  val Grey = Color(0xFF8A8A84)     // ปกติ · ยังไม่เริ่ม · เสร็จ (default)
  val GreySoft = Color(0xFFEDEDEB)
  val GreyInk = Color(0xFF4A4A45)
}

enum class SemanticTone(val strong: Color, val soft: Color, val ink: Color) {
  RED(HakuColors.Red, HakuColors.RedSoft, HakuColors.RedInk),
  BLUE(HakuColors.Blue, HakuColors.BlueSoft, HakuColors.BlueInk),
  ORANGE(HakuColors.Orange, HakuColors.OrangeSoft, HakuColors.OrangeInk),
  GREEN(HakuColors.Green, HakuColors.GreenSoft, HakuColors.GreenInk),
  VIOLET(HakuColors.Violet, HakuColors.VioletSoft, HakuColors.VioletInk),
  GREY(HakuColors.Grey, HakuColors.GreySoft, HakuColors.GreyInk),
}

object HakuRadius {
  val Bar = RoundedCornerShape(4.dp)       // stacked bar / calendar cell
  val Chip = RoundedCornerShape(6.dp)      // DESIGN.md: มุมป้าย 6
  val Button = RoundedCornerShape(8.dp)    // DESIGN.md: มุมปุ่ม 8
  val Card = RoundedCornerShape(8.dp)      // flat workspace card
  val Small = RoundedCornerShape(8.dp)     // kept name, aligned to 8dp
  val NavItem = RoundedCornerShape(14.dp)  // active nav tab pill
  val Nav = RoundedCornerShape(20.dp)      // floating nav bar
  val Pill = RoundedCornerShape(percent = 50)
}

/** 12sp exception ONLY for calendar cells, bottom tab names, and the "Haku" label (DESIGN.md). */
object HakuText {
  val micro: TextStyle
    @Composable get() = MaterialTheme.typography.labelSmall.copy(
      fontWeight = FontWeight.SemiBold,
      fontSize = 12.sp,
      lineHeight = 16.sp,
    )
}

private val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

// Anuphan (Thai + Latin) is used for every typography slot so mixed Thai/digit headings never fall back to serif.
@Composable
private fun anuphan(): FontFamily = weights.map { Font(Res.font.anuphan_variable, it) }.let { remember(it) { FontFamily(it) } }

private val hakuShapes = Shapes(small = HakuRadius.Small, medium = HakuRadius.Card, large = HakuRadius.Card)

private fun hakuTypography(body: FontFamily) = Typography(
  displayLarge = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 42.sp),
  headlineMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 44.sp),
  titleLarge = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
  titleMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 25.sp),
  titleSmall = TextStyle(fontFamily = body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp),
  bodyLarge = TextStyle(fontFamily = body, fontSize = 15.sp, lineHeight = 24.sp),
  bodyMedium = TextStyle(fontFamily = body, fontSize = 14.sp, lineHeight = 22.sp),
  bodySmall = TextStyle(fontFamily = body, fontSize = 13.sp, lineHeight = 19.sp),
  labelLarge = TextStyle(fontFamily = body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
  labelMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
  labelSmall = TextStyle(fontFamily = body, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
)

@Composable
fun HakuTheme(content: @Composable () -> Unit) {
  val body = anuphan()
  val typography = remember(body) { hakuTypography(body) }
  MaterialTheme(
    colorScheme = lightColorScheme(
      primary = HakuColors.Ink,
      onPrimary = HakuColors.Surface,
      secondary = HakuColors.Blue,
      tertiary = HakuColors.Violet,
      background = HakuColors.Bg,
      onBackground = HakuColors.Ink,
      surface = HakuColors.Surface,
      surfaceVariant = HakuColors.SurfaceSubtle,
      onSurface = HakuColors.Ink,
      onSurfaceVariant = HakuColors.Muted,
      outline = HakuColors.Line,
      error = HakuColors.RedInk,
    ),
    shapes = hakuShapes,
    typography = typography,
    content = content,
  )
}
