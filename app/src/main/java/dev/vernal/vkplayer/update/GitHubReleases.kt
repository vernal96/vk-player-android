package dev.vernal.vkplayer.update

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val Owner = "vernal96"
private const val Repository = "vk-player-android"
private const val MaxApkBytes = 200L * 1024 * 1024
private const val MaxReleaseBytes = 1024L * 1024
private val StableVersion = Regex("v?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)")
private val Sha256 = Regex("sha256:([0-9a-fA-F]{64})")
private val DownloadHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")

internal data class GitHubRelease(val version: String, val apk: HttpUrl, val size: Long, val sha256: String?)

internal class UpdateException(message: String) : IOException(message)

internal class GitHubReleases(
	private val client: OkHttpClient = OkHttpClient(),
	private val latestUrl: HttpUrl = "https://api.github.com/repos/$Owner/$Repository/releases/latest".toHttpUrl(),
) {
	private val requests = client.newBuilder().followRedirects(false).followSslRedirects(false)
		.callTimeout(3, TimeUnit.MINUTES).readTimeout(20, TimeUnit.SECONDS).build()

	fun latest(): JSONObject? {
		val request = Request.Builder().url(latestUrl)
			.header("Accept", "application/vnd.github+json")
			.header("User-Agent", "VK-Player-Android")
			.header("X-GitHub-Api-Version", "2022-11-28")
			.build()
		requests.newBuilder().callTimeout(15, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
			if (response.code == 404) return null
			if (!response.isSuccessful) throw IOException("GitHub HTTP ${response.code}")
			val body = response.peekBody(MaxReleaseBytes + 1).bytes()
			if (body.size > MaxReleaseBytes) throw IOException("GitHub response too large")
			return try {
				JSONObject(body.toString(Charsets.UTF_8))
			} catch (_: JSONException) {
				throw IOException("Invalid GitHub release")
			}
		}
	}

	fun download(release: GitHubRelease, destination: File) {
		var url = release.apk
		repeat(5) {
			val request = Request.Builder().url(url).header("User-Agent", "VK-Player-Android").build()
			requests.newCall(request).execute().use { response ->
				if (response.isRedirect) {
					url = response.header("Location")?.let(url::resolve)?.takeIf(::isGitHubDownload)
						?: throw IOException("Unexpected APK redirect")
				} else {
					val body = response.body ?: throw IOException("Empty APK response")
					if (!response.isSuccessful || body.contentLength() >= 0 && body.contentLength() != release.size) {
						throw IOException("Invalid APK response")
					}
					val hash = MessageDigest.getInstance("SHA-256")
					var downloaded = 0L
					body.byteStream().use { input ->
						destination.outputStream().buffered().use { output ->
							val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
							while (true) {
								val count = input.read(buffer)
								if (count < 0) break
								downloaded += count
								if (downloaded > release.size) throw IOException("APK too large")
								hash.update(buffer, 0, count)
								output.write(buffer, 0, count)
							}
						}
					}
					if (downloaded != release.size ||
						release.sha256?.equals(hash.digest().joinToString("") { "%02x".format(it) }, ignoreCase = true) == false) {
						throw UpdateException("Не удалось проверить целостность APK. Скачайте обновление ещё раз.")
					}
					return
				}
			}
		}
		throw IOException("Too many APK redirects")
	}
}

internal fun newerRelease(release: JSONObject, installedVersion: String): GitHubRelease? {
	if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
	val tag = release.optString("tag_name")
	val version = parseVersion(tag) ?: return null
	val installed = parseVersion(installedVersion) ?: throw IOException("Invalid installed version")
	val comparison = version.indices.firstOrNull { version[it] != installed[it] } ?: return null
	if (version[comparison] < installed[comparison]) return null

	val displayVersion = version.joinToString(".")
	val assetName = "VK-Player-$displayVersion.apk"
	val assets = release.optJSONArray("assets")
	for (index in 0 until (assets?.length() ?: 0)) {
		val asset = assets?.optJSONObject(index) ?: continue
		if (asset.optString("name") != assetName || asset.optString("state") != "uploaded") continue
		val size = asset.optLong("size")
		val url = asset.optString("browser_download_url").toHttpUrlOrNull() ?: continue
		if (size !in 1..MaxApkBytes || !isGitHubDownload(url) || url.host != "github.com" ||
			url.pathSegments != listOf(Owner, Repository, "releases", "download", tag, assetName)) continue
		val digest = asset.optString("digest").takeUnless { asset.isNull("digest") || it.isEmpty() }
		val hash = digest?.let { Sha256.matchEntire(it)?.groupValues?.get(1) }
		if (digest != null && hash == null) continue
		return GitHubRelease(displayVersion, url, size, hash)
	}
	throw UpdateException("Версия $displayVersion опубликована, но APK для обновления пока недоступен.")
}

private fun parseVersion(value: String): List<Int>? {
	val parts = StableVersion.matchEntire(value)?.groupValues?.drop(1) ?: return null
	return parts.map { it.toIntOrNull() ?: return null }
}

private fun isGitHubDownload(url: HttpUrl): Boolean =
	url.isHttps && url.host in DownloadHosts && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()
