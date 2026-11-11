package dev.vernal.vkplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vk.id.VKID
import com.vk.id.AccessToken
import com.vk.id.auth.VKIDAuthCallback
import com.vk.id.auth.VKIDAuthFail
import dev.vernal.vkplayer.ui.PlayerApp
import dev.vernal.vkplayer.ui.theme.VkPlayerTheme

class MainActivity : ComponentActivity() {
    private var token by mutableStateOf<String?>(null)
    private var authError by mutableStateOf<String?>(null)

    private val callback = object : VKIDAuthCallback {
        override fun onAuth(accessToken: AccessToken) {
            token = accessToken.token
            authError = null
        }
        override fun onFail(fail: VKIDAuthFail) {
            authError = "Не удалось выполнить вход VK. Проверьте настройки VK ID и соединение."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VkPlayerTheme {
                PlayerApp(
                    accessToken = token,
                    authError = authError,
                    onLogin = ::login,
                    onLogout = {
                        token = null
                        authError = null
                    },
                )
            }
        }
    }

    private fun login() {
        if (!BuildConfig.VK_AUTH_CONFIGURED) {
            authError = "VK ID не настроен. Добавьте VKIDClientID и VKIDClientSecret в local.properties."
            return
        }
        VKID.instance.authorize(this, callback)
    }
}
