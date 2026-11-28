package dev.vernal.vkplayer.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.Modifier
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.media3.common.util.UnstableApi
import dev.vernal.vkplayer.playerServices

private val darkScheme = darkColorScheme(
	primary = Color(0xFF72A8FF), onPrimary = Color(0xFF08152A),
	background = Color(0xFF10121A), onBackground = Color(0xFFF2F3FA), surface = Color(0xFF171A25),
	surfaceVariant = Color(0xFF222637), onSurface = Color(0xFFF2F3FA), onSurfaceVariant = Color(0xFFACB2C6),
	surfaceContainerLowest = Color(0xFF0D0F16), surfaceContainerLow = Color(0xFF141721),
	surfaceContainer = Color(0xFF171A25), surfaceContainerHigh = Color(0xFF202536), surfaceContainerHighest = Color(0xFF282E41),
	surfaceTint = Color(0xFF72A8FF),
	secondaryContainer = Color(0xFF242E43), onSecondaryContainer = Color(0xFF8DBAFF),
	outline = Color(0xFF8490A7), outlineVariant = Color(0xFF303748),
)
private val lightScheme = lightColorScheme(
	primary = Color(0xFF2260BD), onPrimary = Color.White,
	background = Color(0xFFF7F9FF), onBackground = Color(0xFF191C24), surface = Color(0xFFFCFCFF),
	surfaceVariant = Color(0xFFE6EAF4), onSurface = Color(0xFF191C24), onSurfaceVariant = Color(0xFF50596B),
	surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F8FE),
	surfaceContainer = Color(0xFFFCFCFF), surfaceContainerHigh = Color(0xFFEDF1F9), surfaceContainerHighest = Color(0xFFE4EAF6),
	surfaceTint = Color(0xFF2260BD),
	secondaryContainer = Color(0xFFDFE9FB), onSecondaryContainer = Color(0xFF1D56AA),
	outline = Color(0xFF6F7A91), outlineVariant = Color(0xFFD8DFED),
)
private val playerShapes = Shapes(
	extraSmall = RoundedCornerShape(8.dp),
	small = RoundedCornerShape(12.dp),
	medium = RoundedCornerShape(16.dp),
	large = RoundedCornerShape(20.dp),
	extraLarge = RoundedCornerShape(24.dp),
)

private tailrec fun Context.activity(): Activity? = when (this) {
	is Activity -> this
	is ContextWrapper -> baseContext.activity()
	else -> null
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VkPlayerTheme(content: @Composable () -> Unit) {
	val mode by LocalContext.current.playerServices.settings.theme.collectAsState()
	val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
	val colors = if (dark) darkScheme else lightScheme
	val view = LocalView.current
	val activity = LocalContext.current.activity()
	SideEffect {
		if (android.os.Build.VERSION.SDK_INT >= 29) view.isForceDarkAllowed = false
		activity?.window?.let { window ->
			@Suppress("DEPRECATION")
			window.statusBarColor = colors.background.toArgb()
			@Suppress("DEPRECATION")
			window.navigationBarColor = colors.background.toArgb()
			WindowCompat.getInsetsController(window, view).apply {
				isAppearanceLightStatusBars = !dark
				isAppearanceLightNavigationBars = !dark
			}
		}
	}
	MaterialTheme(colorScheme = colors, shapes = playerShapes) {
		Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground, content = content)
	}
}
