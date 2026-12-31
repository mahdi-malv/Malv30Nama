package wtf.mahdi.tv30nama.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import wtf.mahdi.tv30nama.R

object AppColors {
  val Background = Color(0xFF0B0D10)
  val Surface = Color(0xFF15181D)
  val SurfaceHigh = Color(0xFF20252C)
  val Accent = Color(0xFFF5B82E)
  val OnAccent = Color(0xFF17130A)
  val Text = Color(0xFFF2F4F7)
  val TextMuted = Color(0xFFA3ABB6)
  val Error = Color(0xFFFF8A80)

  // Backgrounds for text in [Background]; all of them reach a contrast of 7:1.
  val RatingLow = Color(0xFFFF9248)
  val RatingFair = Color(0xFFF4DB4E)
  val RatingGood = Color(0xFF62D084)
  val RatingGreat = Color(0xFF6CB8FF)
}

val Vazirmatn =
  FontFamily(Font(R.font.vazirmatn_regular, FontWeight.Normal), Font(R.font.vazirmatn_bold, FontWeight.Bold))

/** Content direction lets Persian strings lay out right-to-left inside the LTR interface. */
private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
  TextStyle(
    fontFamily = Vazirmatn,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    textDirection = TextDirection.Content,
  )

private val AppTypography =
  Typography(
    displayLarge = style(48, 60, FontWeight.Bold),
    displayMedium = style(40, 52, FontWeight.Bold),
    displaySmall = style(34, 44, FontWeight.Bold),
    headlineLarge = style(30, 40, FontWeight.Bold),
    headlineMedium = style(26, 36, FontWeight.Bold),
    headlineSmall = style(22, 32, FontWeight.Bold),
    titleLarge = style(20, 28, FontWeight.Bold),
    titleMedium = style(16, 24, FontWeight.Bold),
    titleSmall = style(14, 20, FontWeight.Bold),
    bodyLarge = style(16, 26),
    bodyMedium = style(14, 22),
    bodySmall = style(12, 18),
    labelLarge = style(14, 20, FontWeight.Bold),
    labelMedium = style(12, 16),
    labelSmall = style(11, 16),
  )

private val AppColorScheme =
  darkColorScheme(
    primary = AppColors.Accent,
    onPrimary = AppColors.OnAccent,
    primaryContainer = AppColors.SurfaceHigh,
    onPrimaryContainer = AppColors.Text,
    secondaryContainer = AppColors.SurfaceHigh,
    onSecondaryContainer = AppColors.Text,
    background = AppColors.Background,
    onBackground = AppColors.Text,
    surface = AppColors.Surface,
    onSurface = AppColors.Text,
    surfaceVariant = AppColors.SurfaceHigh,
    onSurfaceVariant = AppColors.TextMuted,
    inverseSurface = AppColors.Text,
    inverseOnSurface = AppColors.Background,
    border = AppColors.Accent,
    error = AppColors.Error,
  )

@Composable
fun AppTheme(content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = AppColorScheme, typography = AppTypography, content = content)
}
