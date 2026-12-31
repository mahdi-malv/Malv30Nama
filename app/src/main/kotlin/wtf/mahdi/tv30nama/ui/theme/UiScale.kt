package wtf.mahdi.tv30nama.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

private val LocalUiScale = staticCompositionLocalOf { 1f }

/** Resizes everything inside, text included, by [scale]. */
@Composable
fun ScaledUi(scale: Float, content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalUiScale provides scale) { ScaledDensity(scale, content) }
}

/** For the content of a new window such as a dialog, which starts over with the device's density. */
@Composable fun ScaledWindow(content: @Composable () -> Unit) = ScaledDensity(LocalUiScale.current, content)

/** Undoes [ScaledUi] for content that has its own size setting. */
@Composable fun UnscaledUi(content: @Composable () -> Unit) = ScaledDensity(1 / LocalUiScale.current, content)

@Composable
private fun ScaledDensity(factor: Float, content: @Composable () -> Unit) {
  val outer = LocalDensity.current
  val density = remember(outer, factor) { Density(outer.density * factor, outer.fontScale) }
  CompositionLocalProvider(LocalDensity provides density, content = content)
}
