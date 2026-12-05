package dev.vernal.vkplayer.playback

import dev.vernal.vkplayer.video.NativeVideoResolver
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import dev.vernal.vkplayer.playerServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

@UnstableApi
class VkMediaSourceFactory(private val context: Context) : MediaSource.Factory {
	private val local = DefaultMediaSourceFactory(context)
	private var drmProvider: DrmSessionManagerProvider? = null
	private var errorPolicy: LoadErrorHandlingPolicy? = null

	override fun createMediaSource(mediaItem: MediaItem): MediaSource {
		if (mediaItem.mediaId.startsWith("vk-audio:")) return ResolvingMediaSource(mediaItem) {
			val services = context.playerServices
			val parts = mediaItem.mediaId.split(':')
			if (parts.size != 3 || services.library.value.account != parts[1]) throw IOException("Войдите в нужный аккаунт VK.")
			services.downloads.offlineSource(mediaItem) ?: run {
				val track = withContext(Dispatchers.IO) { services.store.track(parts[1], parts[2]) }
					?: throw IOException("Трек отсутствует в медиатеке. Обновите список.")
				val stream = services.music.resolveStream(track).forTrack(track)
				val item = mediaItem.buildUpon().setUri(stream.url).setMimeType(stream.mimeType).build()
				streamSource(item, stream)
			}
		}
		if (mediaItem.mediaId.startsWith("vk-video:") && mediaItem.localConfiguration?.uri?.scheme == "vkplayer") {
			return ResolvingMediaSource(mediaItem) {
				val extras = mediaItem.mediaMetadata.extras
				val page = extras?.getString(VIDEO_PAGE) ?: throw IOException("Нет страницы видео.")
				if (extras.getString(PLAYBACK_ACCOUNT) != context.playerServices.session.value.account?.id) {
					throw IOException("Войдите в нужный аккаунт VK.")
				}
				val stream = NativeVideoResolver(context).resolve(page)
				WebStreamRegistry.remember(mediaItem.mediaId, stream)
				streamSource(mediaItem.buildUpon().setUri(stream.url).setMimeType(stream.mimeType).build(), stream)
			}
		}
		val stream = WebStreamRegistry.get(mediaItem.mediaId) ?: return local.createMediaSource(mediaItem)
		return streamSource(mediaItem, stream)
	}

	private fun streamSource(item: MediaItem, stream: dev.vernal.vkplayer.web.WebStream): MediaSource {
		val factory = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, VkNetwork.factory(stream)))
		drmProvider?.let(factory::setDrmSessionManagerProvider)
		errorPolicy?.let(factory::setLoadErrorHandlingPolicy)
		return factory.createMediaSource(item)
	}
	override fun getSupportedTypes(): IntArray = local.supportedTypes
	override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = apply {
		drmProvider = provider; local.setDrmSessionManagerProvider(provider)
	}
	override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
		errorPolicy = policy; local.setLoadErrorHandlingPolicy(policy)
	}
}
