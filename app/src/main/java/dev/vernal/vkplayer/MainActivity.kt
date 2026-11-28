package dev.vernal.vkplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import dev.vernal.vkplayer.ui.PlayerApp
import dev.vernal.vkplayer.ui.theme.VkPlayerTheme
import dev.vernal.vkplayer.ui.video.VideoSearchViewModel

class MainActivity : ComponentActivity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		WindowCompat.setDecorFitsSystemWindows(window, false)
		val video = ViewModelProvider(this)[VideoSearchViewModel::class.java].state
		setContent {
			VkPlayerTheme { PlayerApp(video) }
		}
	}
}
