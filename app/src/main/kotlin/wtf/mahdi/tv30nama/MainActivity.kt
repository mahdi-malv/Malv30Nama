package wtf.mahdi.tv30nama

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import wtf.mahdi.tv30nama.ui.theme.AppColors
import wtf.mahdi.tv30nama.ui.theme.AppTheme
import wtf.mahdi.tv30nama.ui.theme.ScaledUi

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val container = (application as Tv30NamaApplication).container
    setContent {
      CompositionLocalProvider(LocalAppContainer provides container) {
        AppTheme {
          Box(Modifier.fillMaxSize().background(AppColors.Background)) {
            // Empty for the few milliseconds the settings take, so nothing is drawn at the wrong size.
            val scale by remember { container.preferences.settings.map { it.uiScale } }.collectAsStateWithLifecycle(null)
            scale?.let { ScaledUi(it) { MainNavigation() } }
          }
        }
      }
    }
  }
}
