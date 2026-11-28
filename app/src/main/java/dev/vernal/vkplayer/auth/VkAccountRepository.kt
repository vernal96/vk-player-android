package dev.vernal.vkplayer.auth

import dev.vernal.vkplayer.music.httpsImage
import dev.vernal.vkplayer.web.VkWebException
import dev.vernal.vkplayer.web.VkWebsiteApi
import org.json.JSONArray

internal data class VkProfile(val account: VkAccount, val photoRemoved: Boolean = false)

internal class VkAccountRepository(private val website: VkWebsiteApi) {
	suspend fun identity(): String? = try {
		website.identity(refresh = true)
	} catch (e: VkWebException) {
		if (e.code == "LOGIN_REQUIRED") null else throw e
	}

	suspend fun profile(id: String): VkProfile {
		val rows = website.api(id, "users.get", mapOf("user_ids" to id,
			"fields" to "photo_400_orig,photo_200,photo_100,has_photo")) as? JSONArray
		val profile = rows?.optJSONObject(0) ?: throw VkWebException("PROFILE_RESPONSE")
		if (profile.optLong("id").toString() != id) throw VkWebException("ACCOUNT_CHANGED")
		val name = cleanAccountName(listOf(profile.optString("first_name"), profile.optString("last_name"))
			.filter { it.isNotBlank() }.joinToString(" ")).take(200)
		val photoRemoved = profile.optInt("has_photo", -1) == 0 || profile.opt("has_photo") == false
		val avatar = if (photoRemoved) null else sequenceOf("photo_400_orig", "photo_200", "photo_100")
			.mapNotNull { httpsImage(profile.optString(it)) }.firstOrNull()
		return VkProfile(VkAccount(id, name, avatar), photoRemoved)
	}
}
