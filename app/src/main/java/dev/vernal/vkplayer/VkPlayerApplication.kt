package dev.vernal.vkplayer

import android.app.Application
import android.webkit.WebView

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VkPlayerApplication : Application() {
	val services by lazy { PlayerServices(this) }

	override fun onCreate() {
		super.onCreate()
		WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
	}
}
