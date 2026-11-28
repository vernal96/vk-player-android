package dev.vernal.vkplayer.auth

import android.content.Context
import android.graphics.BitmapFactory
import android.util.AtomicFile
import dev.vernal.vkplayer.web.awaitResponse
import dev.vernal.vkplayer.web.readByteArrayBounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Offline profile photos are separate from downloadable music. */
internal class AvatarStore(context: Context) {
	private val directory = File(context.filesDir, "account-avatars")
	private val client = OkHttpClient.Builder().followSslRedirects(false).callTimeout(10, TimeUnit.SECONDS).build()
	private fun file(id: String) = File(directory, "${VkAccount(id).id}.img")
	fun model(account: VkAccount): Any? = file(account.id).takeIf(File::isFile) ?: account.avatar

	suspend fun refresh(account: VkAccount, previousUrl: String?, removed: Boolean): String? = withContext(Dispatchers.IO) {
		val file = file(account.id)
		if (removed) {
			AtomicFile(file).delete()
			return@withContext null
		}
		val avatar = account.avatar ?: return@withContext previousUrl
		if (avatar == previousUrl && file.isFile) return@withContext avatar
		try {
			client.newCall(Request.Builder().url(avatar.toHttpUrl()).build()).awaitResponse().use { response ->
				val body = response.body
				if (!response.isSuccessful || body == null) return@withContext previousUrl
				val bytes = body.source().readByteArrayBounded(4L * 1024 * 1024)
				val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
				BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
				if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return@withContext previousUrl
				directory.mkdirs()
				val target = AtomicFile(file)
				val stream = target.startWrite()
				try {
					stream.write(bytes)
					target.finishWrite(stream)
				} catch (e: IOException) {
					target.failWrite(stream)
					throw e
				}
			}
			avatar
		} catch (_: IOException) {
			previousUrl
		}
	}
}
