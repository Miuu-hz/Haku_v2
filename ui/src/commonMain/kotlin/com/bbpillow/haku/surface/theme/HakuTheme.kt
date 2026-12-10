package com.bbpillow.haku.surface.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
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
@Immutable
data class HakuPalette(
  // Paper, surfaces, ink, hairlines (DESIGN.md)
  val Bg: Color,
  val Surface: Color,
  val SurfaceSubtle: Color,
  val SurfaceSelected: Color,
  val Ink: Color,
  val Body: Color,
  val Muted: Color,
  val Line: Color,
  val LineStrong: Color,
  val Track: Color,
  val Shadow: Color,

  // 6 Semantic Triples — Strong / Soft / Ink
  val Red: Color,
  val RedSoft: Color,
  val RedInk: Color,

  val Blue: Color,
  val BlueSoft: Color,
  val BlueInk: Color,

  val Orange: Color,
  val OrangeSoft: Color,
  val OrangeInk: Color,

  val Green: Color,
  val GreenSoft: Color,
  val GreenInk: Color,

  val Violet: Color,
  val VioletSoft: Color,
  val VioletInk: Color,

  val Grey: Color,
  val GreySoft: Color,
  val GreyInk: Color,
)

val LightHakuPalette = HakuPalette(
  // Paper, surfaces, ink, hairlines (DESIGN.md)
  Bg = Color(0xFFFFFFFF),
  Surface = Color(0xFFFFFFFF),
  SurfaceSubtle = Color(0xFFF7F7F5),
  SurfaceSelected = Color(0xFFF1F1EF),
  Ink = Color(0xFF1F1F1C),
  Body = Color(0xFF4A4A45),
  Muted = Color(0xFF6B6B66),
  Line = Color(0xFFE8E8E4),
  LineStrong = Color(0xFFCFCFCA),
  Track = Color(0xFFEDEDEB),
  Shadow = Color(0xFF141412), // floating nav / popup only

  // 6 Semantic Triples — exact DESIGN.md hexes (Strong / Soft / Ink)
  Red = Color(0xFFC2362B),      // ด่วน · เลยกำหนด
  RedSoft = Color(0xFFFBE4E1),
  RedInk = Color(0xFF9B2C2C),

  Blue = Color(0xFF2F6BD8),     // สำคัญ · เป้า
  BlueSoft = Color(0xFFE3EDFA),
  BlueInk = Color(0xFF1D4E89),

  Orange = Color(0xFFC77700),   // รอตอบ · ต้องดู · ล้มเหลว/ติดขัด
  OrangeSoft = Color(0xFFFBEBDD),
  OrangeInk = Color(0xFF8A4A1F),

  Green = Color(0xFF2E8B57),    // รับแล้ว · กำลังเดินอยู่ · ไปได้ดี (NOT done)
  GreenSoft = Color(0xFFE3F2E9),
  GreenInk = Color(0xFF1E5A40),

  Violet = Color(0xFF7C5CF0),   // Haku พูด ร่าง เสนอ เท่านั้น
  VioletSoft = Color(0xFFF6F3FE),
  VioletInk = Color(0xFF5B3FC4),

  Grey = Color(0xFF8A8A84),     // ปกติ · ยังไม่เริ่ม · เสร็จ (default)
  GreySoft = Color(0xFFEDEDEB),
  GreyInk = Color(0xFF4A4A45),
)

val DarkHakuPalette = HakuPalette(
  Bg = Color(0xFF141413),
  Surface = Color(0xFF1C1C1A),
  SurfaceSubtle = Color(0xFF232321),
  SurfaceSelected = Color(0xFF2B2B28),
  Ink = Color(0xFFEDEDE9),
  Body = Color(0xFFC8C8C1),
  Muted = Color(0xFFA3A39C),
  Line = Color(0xFF2E2E2B),
  LineStrong = Color(0xFF46463F),
  Track = Color(0xFF2A2A27),
  Shadow = Color(0xFF000000),

  Red = Color(0xFFEF6F62),
  RedSoft = Color(0xFF3B1F1C),
  RedInk = Color(0xFFF6B0A7),

  Blue = Color(0xFF6E9EF2),
  BlueSoft = Color(0xFF1B2A43),
  BlueInk = Color(0xFFAFCBF8),

  Orange = Color(0xFFE39B3C),
  OrangeSoft = Color(0xFF3A2915),
  OrangeInk = Color(0xFFF3C88C),

  Green = Color(0xFF52B882),
  GreenSoft = Color(0xFF173022),
  GreenInk = Color(0xFF9BDAB5),

  Violet = Color(0xFFA48CF8),
  VioletSoft = Color(0xFF272040),
  VioletInk = Color(0xFFCBBEFC),

  Grey = Color(0xFF93938C),
  GreySoft = Color(0xFF2A2A27),
  GreyInk = Color(0xFFC8C8C1),
)

val LocalHakuPalette = staticCompositionLocalOf { LightHakuPalette }

object HakuColors {
  // Paper, surfaces, ink, hairlines (DESIGN.md)
  val Bg: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Bg
  val Surface: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Surface
  val SurfaceSubtle: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.SurfaceSubtle
  val SurfaceSelected: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.SurfaceSelected
  val Ink: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Ink
  val Body: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Body
  val Muted: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Muted
  val Line: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Line
  val LineStrong: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.LineStrong
  val Track: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Track
  val Shadow: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Shadow // floating nav / popup only

  // 6 Semantic Triples — exact DESIGN.md hexes (Strong / Soft / Ink)
  val Red: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Red          // ด่วน · เลยกำหนด
  val RedSoft: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.RedSoft
  val RedInk: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.RedInk

  val Blue: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Blue        // สำคัญ · เป้า
  val BlueSoft: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.BlueSoft
  val BlueInk: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.BlueInk

  val Orange: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Orange    // รอตอบ · ต้องดู · ล้มเหลว/ติดขัด
  val OrangeSoft: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.OrangeSoft
  val OrangeInk: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.OrangeInk

  val Green: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Green      // รับแล้ว · กำลังเดินอยู่ · ไปได้ดี (NOT done)
  val GreenSoft: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.GreenSoft
  val GreenInk: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.GreenInk

  val Violet: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Violet    // Haku พูด ร่าง เสนอ เท่านั้น
  val VioletSoft: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.VioletSoft
  val VioletInk: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.VioletInk

  val Grey: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.Grey        // ปกติ · ยังไม่เริ่ม · เสร็จ (default)
  val GreySoft: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.GreySoft
  val GreyInk: Color @Composable @ReadOnlyComposable get() = LocalHakuPalette.current.GreyInk
}

enum class SemanticTone {
  RED,
  BLUE,
  ORANGE,
  GREEN,
  VIOLET,
  GREY;

  val strong: Color
    @Composable @ReadOnlyComposable get() = when (this) {
      RED -> LocalHakuPalette.current.Red
      BLUE -> LocalHakuPalette.current.Blue
      ORANGE -> LocalHakuPalette.current.Orange
      GREEN -> LocalHakuPalette.current.Green
      VIOLET -> LocalHakuPalette.current.Violet
      GREY -> LocalHakuPalette.current.Grey
    }

  val soft: Color
    @Composable @ReadOnlyComposable get() = when (this) {
      RED -> LocalHakuPalette.current.RedSoft
      BLUE -> LocalHakuPalette.current.BlueSoft
      ORANGE -> LocalHakuPalette.current.OrangeSoft
      GREEN -> LocalHakuPalette.current.GreenSoft
      VIOLET -> LocalHakuPalette.current.VioletSoft
      GREY -> LocalHakuPalette.current.GreySoft
    }

  val ink: Color
    @Composable @ReadOnlyComposable get() = when (this) {
      RED -> LocalHakuPalette.current.RedInk
      BLUE -> LocalHakuPalette.current.BlueInk
      ORANGE -> LocalHakuPalette.current.OrangeInk
      GREEN -> LocalHakuPalette.current.GreenInk
      VIOLET -> LocalHakuPalette.current.VioletInk
      GREY -> LocalHakuPalette.current.GreyInk
    }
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
fun HakuTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
  val palette = if (darkTheme) DarkHakuPalette else LightHakuPalette
  val colorScheme = if (darkTheme) {
    darkColorScheme(
      primary = palette.Ink,
      onPrimary = palette.Surface,
      primaryContainer = palette.SurfaceSelected,
      onPrimaryContainer = palette.Ink,
      inversePrimary = Color(0xFF1F1F1C),
      secondary = palette.Blue,
      onSecondary = palette.Bg,
      secondaryContainer = palette.SurfaceSelected,
      onSecondaryContainer = palette.Ink,
      tertiary = palette.Violet,
      onTertiary = palette.Bg,
      tertiaryContainer = palette.VioletSoft,
      onTertiaryContainer = palette.VioletInk,
      background = palette.Bg,
      onBackground = palette.Ink,
      surface = palette.Surface,
      onSurface = palette.Ink,
      surfaceVariant = palette.SurfaceSubtle,
      onSurfaceVariant = palette.Muted,
      surfaceTint = palette.Surface,
      inverseSurface = palette.Ink,
      inverseOnSurface = palette.Surface,
      error = palette.RedInk,
      onError = palette.Bg,
      errorContainer = palette.RedSoft,
      onErrorContainer = palette.RedInk,
      // outline draws unchecked Switch/field borders: Grey keeps them at 3:1+ on dark (hairlines stay outlineVariant)
      outline = palette.Grey,
      outlineVariant = palette.Line,
      scrim = Color.Black,
      surfaceBright = palette.SurfaceSelected,
      surfaceDim = palette.Bg,
      surfaceContainerLowest = palette.Bg,
      surfaceContainerLow = palette.Surface,
      surfaceContainer = palette.SurfaceSubtle,
      surfaceContainerHigh = palette.SurfaceSubtle,
      surfaceContainerHighest = palette.SurfaceSelected,
    )
  } else {
    lightColorScheme(
      primary = palette.Ink,
      onPrimary = palette.Surface,
      secondary = palette.Blue,
      tertiary = palette.Violet,
      background = palette.Bg,
      onBackground = palette.Ink,
      surface = palette.Surface,
      surfaceVariant = palette.SurfaceSubtle,
      onSurface = palette.Ink,
      onSurfaceVariant = palette.Muted,
      // outline draws unchecked Switch/field borders: Grey keeps them at 3:1+ on white, as on dark (Line vanished)
      outline = palette.Grey,
      error = palette.RedInk,
    )
  }
  val body = anuphan()
  val typography = remember(body) { hakuTypography(body) }
  CompositionLocalProvider(LocalHakuPalette provides palette) {
    MaterialTheme(
      colorScheme = colorScheme,
      shapes = hakuShapes,
      typography = typography,
    ) {
      // Screens sit on plain Boxes, not Surface, so Text/Icon without a color would fall back to Color.Black.
      CompositionLocalProvider(LocalContentColor provides palette.Ink, content = content)
    }
  }
}
