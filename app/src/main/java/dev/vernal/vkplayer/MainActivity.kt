package dev.vernal.vkplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vk.id.AccessToken
import com.vk.id.VKID
import com.vk.id.VKIDAuthFail
import com.vk.id.auth.VKIDAuthCallback
import com.vk.id.logout.VKIDLogoutCallback
import com.vk.id.logout.VKIDLogoutFail
import com.vk.id.refresh.VKIDRefreshTokenCallback
import com.vk.id.refresh.VKIDRefreshTokenFail
import dev.vernal.vkplayer.ui.PlayerApp
import dev.vernal.vkplayer.ui.theme.VkPlayerTheme

class MainActivity : ComponentActivity() {
    // VK ID SDK owns its persisted session; the Activity only holds presentation state.
    private var token by mutableStateOf<String?>(null)
    private var accountName by mutableStateOf<String?>(null)
    private var authError by mutableStateOf<String?>(null)
    private var authBusy by mutableStateOf(false)

    private val authCallback = object : VKIDAuthCallback {
        override fun onAuth(accessToken: AccessToken) {
            updateSession(accessToken)
            authBusy = false
        }

        override fun onFail(fail: VKIDAuthFail) {
            authBusy = false
            if (fail !is VKIDAuthFail.Canceled) {
                authError = "Не удалось выполнить вход. Проверьте параметры приложения VK ID."
            }
        }
    }

    private val refreshCallback = object : VKIDRefreshTokenCallback {
        override fun onSuccess(token: AccessToken) {
            updateSession(token)
            authBusy = false
        }

        override fun onFail(fail: VKIDRefreshTokenFail) {
            authBusy = false
            when (fail) {
                is VKIDRefreshTokenFail.RefreshTokenExpired,
                is VKIDRefreshTokenFail.NotAuthenticated -> {
                    token = null
                    accountName = null
                    authError = "Сессия VK истекла. Войдите заново."
                }
                else -> {
                    authError = "Не удалось обновить сессию VK. Проверьте сеть и попробуйте ещё раз."
                }
            }
        }
    }

    private val logoutCallback = object : VKIDLogoutCallback {
        override fun onSuccess() {
            clearSession()
        }

        override fun onFail(fail: VKIDLogoutFail) {
            authBusy = false
            authError = "Не удалось завершить сеанс VK. Повторите попытку."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.VK_AUTH_CONFIGURED) {
            VKID.instance.accessToken?.let { stored ->
                updateSession(stored)
                // Validate and refresh the SDK-owned session; never store the token ourselves.
                refreshSession()
            }
        }
        setContent {
            VkPlayerTheme {
                PlayerApp(
                    accessToken = token,
                    accountName = accountName,
                    authError = authError,
                    authBusy = authBusy,
                    onLogin = ::login,
                    onRefreshSession = ::refreshSession,
                    onLogout = ::logout,
                )
            }
        }
    }

    private fun updateSession(accessToken: AccessToken) {
        token = accessToken.token
        accountName = listOf(
            accessToken.userData.firstName, accessToken.userData.lastName
        ).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
        authError = null
    }

    private fun clearSession() {
        token = null
        accountName = null
        authError = null
        authBusy = false
    }

    private fun login() {
        if (!BuildConfig.VK_AUTH_CONFIGURED) {
            authError = "VK ID не настроен. Добавьте VKIDClientID и VKIDClientSecret в local.properties."
            return
        }
        if (authBusy) return
        authError = null
        authBusy = true
        VKID.instance.authorize(this, authCallback)
    }

    private fun refreshSession() {
        if (!BuildConfig.VK_AUTH_CONFIGURED || authBusy) return
        authError = null
        authBusy = true
        VKID.instance.refreshToken(lifecycleOwner = this, callback = refreshCallback)
    }

    private fun logout() {
        if (!BuildConfig.VK_AUTH_CONFIGURED || authBusy) return
        authError = null
        authBusy = true
        VKID.instance.logout(lifecycleOwner = this, callback = logoutCallback)
    }
}
