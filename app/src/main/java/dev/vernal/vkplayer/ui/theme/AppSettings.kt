package dev.vernal.vkplayer.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val label: String) { SYSTEM("Как в системе"), DARK("Тёмная"), LIGHT("Светлая") }

class AppSettings(context: Context) {
	private val preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
	private val mutableTheme = MutableStateFlow(ThemeMode.entries.firstOrNull { it.name == preferences.getString("theme", null) } ?: ThemeMode.SYSTEM)
	val theme = mutableTheme.asStateFlow()
	fun setTheme(mode: ThemeMode) {
		preferences.edit().putString("theme", mode.name).apply()
		mutableTheme.value = mode
	}
}
