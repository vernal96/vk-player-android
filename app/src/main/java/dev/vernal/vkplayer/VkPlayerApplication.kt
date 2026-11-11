package dev.vernal.vkplayer

import android.app.Application
import com.vk.id.VKID

class VkPlayerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.VK_AUTH_CONFIGURED) VKID.init(this)
    }
}
