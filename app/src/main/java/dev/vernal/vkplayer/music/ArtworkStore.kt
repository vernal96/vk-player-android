package dev.vernal.vkplayer.music

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Completed downloads keep their artwork outside Android's evictable cache. */
class ArtworkStore(context: Context) {
	private val directory = File(context.filesDir, "music-artwork")
	private val mutex = Mutex()
	private val client = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build()
	private fun file(track: VkTrack): File {
		require(track.accountId.matches(Regex("[1-9][0-9]*")) && track.id.matches(Regex("-?[0-9]+_[0-9]+")))
		return File(directory, "${track.accountId}_${track.id}.img")
	}
	fun uri(track: VkTrack): String? = file(track).takeIf { it.isFile }?.let { Uri.fromFile(it).toString() } ?: track.artwork
	fun remove(track: VkTrack) { file(track).delete() }
	val sizeBytes: Long get() = directory.listFiles()?.sumOf { it.length() } ?: 0
	suspend fun clear() = withContext(Dispatchers.IO) {
		mutex.withLock {
			directory.listFiles()?.forEach { if (!it.delete() && it.exists()) throw IOException("Не удалось удалить обложку.") }
		}
	}

	suspend fun cache(track: VkTrack) = withContext(Dispatchers.IO) {
		mutex.withLock {
			val target = file(track)
			if (target.isFile) return@withLock
			val url = track.artwork?.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return@withLock
			val temporary = File(directory, target.name + ".part")
			try {
				client.newCall(Request.Builder().url(url).build()).execute().use { response ->
					if (!response.isSuccessful) return@use
					val body = response.body ?: return@use
					if (body.contentLength() > 8 * 1024 * 1024) return@use
					val data = body.byteStream().use { input ->
						val output = java.io.ByteArrayOutputStream()
						val buffer = ByteArray(8192)
						while (output.size() <= 8 * 1024 * 1024) {
							val read = input.read(buffer)
							if (read < 0) break
							output.write(buffer, 0, read)
						}
						output.toByteArray()
					}
					if (data.size > 8 * 1024 * 1024) return@use
					val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
					BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
					if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use
					directory.mkdirs()
					temporary.writeBytes(data)
					if (!temporary.renameTo(target)) temporary.delete()
				}
			} catch (_: IOException) { /* Missing artwork never fails an audio download. */ }
			finally { temporary.delete() }
		}
	}
}
