package com.bbpillow.haku.surface.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bbpillow.haku.ui.res.Res
import com.bbpillow.haku.ui.res.anuphan_variable
import com.bbpillow.haku.ui.res.outfit_variable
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

  // Compatibility aliases so every existing caller compiles after W1 alone (no gradients/pastels):
  @Deprecated("Use HakuColors.Red / RedInk") val Coral = Red
  @Deprecated("Use semantic HakuColors") val Butter = SurfaceSubtle
  @Deprecated("Use HakuColors.BlueSoft") val Sky = BlueSoft
  @Deprecated("Use HakuColors.VioletSoft") val Lilac = VioletSoft
  @Deprecated("Use HakuColors.OrangeSoft") val Peach = OrangeSoft
  @Deprecated("Use HakuColors.GreenSoft") val Mint = GreenSoft
  @Deprecated("Use HakuColors.GreySoft") val ChipNeutral = GreySoft
  @Deprecated("Use HakuColors.BlueSoft") val ChipBlue = BlueSoft
  @Deprecated("Use HakuColors.BlueInk") val ChipBlueInk = BlueInk
  @Deprecated("Use HakuColors.VioletSoft") val ChipViolet = VioletSoft
  @Deprecated("Use HakuColors.VioletInk") val ChipVioletInk = VioletInk
  @Deprecated("Use HakuColors.SurfaceSubtle") val StatSky = SurfaceSubtle
  @Deprecated("Use HakuColors.SurfaceSubtle") val StoryTint = SurfaceSubtle
  @Deprecated("Gradients removed; use solid semantic Color") val Gradient: Brush = SolidColor(Ink)
}

enum class SemanticTone(val strong: Color, val soft: Color, val ink: Color) {
  RED(HakuColors.Red, HakuColors.RedSoft, HakuColors.RedInk),
  BLUE(HakuColors.Blue, HakuColors.BlueSoft, HakuColors.BlueInk),
  ORANGE(HakuColors.Orange, HakuColors.OrangeSoft, HakuColors.OrangeInk),
  GREEN(HakuColors.Green, HakuColors.GreenSoft, HakuColors.GreenInk),
  VIOLET(HakuColors.Violet, HakuColors.VioletSoft, HakuColors.VioletInk),
  GREY(HakuColors.Grey, HakuColors.GreySoft, HakuColors.GreyInk),
}

// Kept for W1 compilation; remapped to semantic pairs, never drawn as 3D gradients.
@Deprecated("Use plain Icon or SemanticTone")
enum class HakuTone(val light: Color, val deep: Color) {
  Amber(HakuColors.OrangeSoft, HakuColors.Orange),
  Blue(HakuColors.BlueSoft, HakuColors.Blue),
  Violet(HakuColors.VioletSoft, HakuColors.Violet),
  Mint(HakuColors.GreenSoft, HakuColors.Green),
  Coral(HakuColors.RedSoft, HakuColors.Red),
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

// ponytail: Compose has no per-glyph fallback between two families, so Anuphan (Thai + Latin)
// is the body font and Outfit (Latin only) is kept for display text and numbers.
@Composable
private fun anuphan(): FontFamily = weights.map { Font(Res.font.anuphan_variable, it) }.let { remember(it) { FontFamily(it) } }

@Composable
private fun outfit(): FontFamily = weights.map { Font(Res.font.outfit_variable, it) }.let { remember(it) { FontFamily(it) } }

private val hakuShapes = Shapes(small = HakuRadius.Small, medium = HakuRadius.Card, large = HakuRadius.Card)

private fun hakuTypography(body: FontFamily, display: FontFamily) = Typography(
  displayLarge = TextStyle(fontFamily = display, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 42.sp),
  headlineMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 39.sp),
  titleLarge = TextStyle(fontFamily = display, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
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
  val display = outfit()
  val typography = remember(body, display) { hakuTypography(body, display) }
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
