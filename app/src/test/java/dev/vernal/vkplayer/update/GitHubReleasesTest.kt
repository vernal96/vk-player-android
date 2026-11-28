package dev.vernal.vkplayer.update

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class GitHubReleasesTest {
	@get:Rule val files = TemporaryFolder()

	@Test fun comparesVersionsNumericallyAndOnlyOffersStableReleases() {
		assertEquals("0.12.10", newerRelease(release("0.12.10"), "0.12.3")?.version)
		assertNull(newerRelease(release("0.9.9"), "0.12.3"))
		assertNull(newerRelease(release("0.12.3"), "0.12.3"))
		assertNull(newerRelease(release("1.0.0").put("prerelease", true), "0.12.3"))
		assertNull(newerRelease(release("1.0.0").put("draft", true), "0.12.3"))
		assertNull(newerRelease(release("1.0.0-rc.1"), "0.12.3"))
	}

	@Test fun rejectsDebugAssetsAndDownloadUrlsOutsideTheRelease() {
		val debug = release("0.12.4")
		debug.getJSONArray("assets").getJSONObject(0).put("name", "app-debug.apk")
		assertThrows(UpdateException::class.java) { newerRelease(debug, "0.12.3") }

		val otherRepo = release("0.12.4")
		otherRepo.getJSONArray("assets").getJSONObject(0).put("browser_download_url",
			"https://github.com/test/vk-player-android/releases/download/v0.12.4/VK-Player-0.12.4.apk")
		assertThrows(UpdateException::class.java) { newerRelease(otherRepo, "0.12.3") }
	}

	@Test fun latestReturnsNoReleaseOn404AndReportsNetworkErrors() {
		MockWebServer().use { server ->
			val source = GitHubReleases(latestUrl = server.url("/releases/latest"))
			server.enqueue(MockResponse().setResponseCode(404))
			assertNull(source.latest())
			server.enqueue(MockResponse().setResponseCode(503))
			assertThrows(IOException::class.java) { source.latest() }
			server.enqueue(MockResponse().setBody(release("0.12.4").toString()))
			assertEquals("0.12.4", newerRelease(requireNotNull(source.latest()), "0.12.3")?.version)
		}
	}

	@Test fun downloadFollowsGitHubCdnAndChecksSizeAndDigest() {
		MockWebServer().use { server ->
			val source = downloadSource(server)
			val release = requireNotNull(newerRelease(release("0.12.4"), "0.12.3"))
			val file = files.newFile()
			server.enqueue(MockResponse().setResponseCode(302)
				.addHeader("Location", "https://release-assets.githubusercontent.com/signed-apk"))
			server.enqueue(MockResponse().setBody("abc"))
			source.download(release, file)
			assertEquals("abc", file.readText())

			server.enqueue(MockResponse().setBody("xyz"))
			assertThrows(UpdateException::class.java) { source.download(release, file) }
			server.enqueue(MockResponse().setBody("ab"))
			assertThrows(IOException::class.java) { source.download(release, file) }
		}
	}

	@Test fun rejectsRedirectToAnExternalHost() {
		MockWebServer().use { server ->
			val source = downloadSource(server)
			val release = requireNotNull(newerRelease(release("0.12.4"), "0.12.3"))
			server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://example.com/update.apk"))
			assertThrows(IOException::class.java) { source.download(release, files.newFile()) }
			assertEquals(1, server.requestCount)
		}
	}

	private fun downloadSource(server: MockWebServer): GitHubReleases = GitHubReleases(
		client = OkHttpClient.Builder().addInterceptor { chain ->
			val request = chain.request()
			chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
		}.build(),
	)

	private fun release(version: String): JSONObject {
		val name = "VK-Player-$version.apk"
		val asset = JSONObject().put("name", name).put("state", "uploaded").put("size", 3)
			.put("browser_download_url", "https://github.com/vernal96/vk-player-android/releases/download/v$version/$name")
			.put("digest", "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
		return JSONObject().put("tag_name", "v$version").put("assets", JSONArray().put(asset))
	}
}
