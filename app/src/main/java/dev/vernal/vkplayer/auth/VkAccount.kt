package dev.vernal.vkplayer.auth

fun cleanAccountName(name: String): String = name.trim().removeSuffix(" | ВКонтакте")
	.replace(Regex("\\s*Подтвержд[её]нный аккаунт\\s*$", RegexOption.IGNORE_CASE), "")
	.trim()

data class VkAccount(val id: String, val name: String = "", val avatar: String? = null) {
	init { require(id.matches(Regex("[1-9][0-9]*"))) }
	val profileUrl: String get() = "https://vk.com/id$id"
}

enum class SessionStatus { CHECKING, SIGNED_OUT, AUTHENTICATED, OFFLINE, EXPIRED }
data class VkSessionState(val status: SessionStatus = SessionStatus.CHECKING, val account: VkAccount? = null) {
	val canUseLibrary: Boolean get() = account != null
}
