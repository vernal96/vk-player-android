package dev.vernal.vkplayer.playback

import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException

/** Resolve only items ExoPlayer prepares (current/next), including while screen is off. */
@UnstableApi
class ResolvingMusicSource(private val item: MediaItem, private val resolve: suspend () -> MediaSource) : CompositeMediaSource<Unit>() {
	private var child: MediaSource? = null
	private var failure: IOException? = null
	private var job: Job? = null
	private var released = false
	private var generation = 0
	private lateinit var sourceHandler: Handler

	override fun getMediaItem(): MediaItem = item
	override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
		super.prepareSourceInternal(mediaTransferListener)
		released = false
		val requestGeneration = ++generation
		failure = null
		sourceHandler = Handler(requireNotNull(Looper.myLooper()))
		job = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
			try {
				val source = resolve()
				sourceHandler.post {
					if (!released && generation == requestGeneration) { child = source; prepareChildSource(Unit, source) }
				}
			} catch (e: Exception) {
				if (e is CancellationException) return@launch

				sourceHandler.post { if (!released && generation == requestGeneration) failure = IOException("Не удалось открыть выбранный трек. Проверьте вход в VK и сеть.", e) }
			}
		}
	}

	override fun maybeThrowSourceInfoRefreshError() {
		failure?.let { throw it }
		super.maybeThrowSourceInfoRefreshError()
	}
	override fun onChildSourceInfoRefreshed(id: Unit, mediaSource: MediaSource, newTimeline: Timeline) = refreshSourceInfo(newTimeline)
	override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
		requireNotNull(child).createPeriod(id, allocator, startPositionUs)
	override fun releasePeriod(mediaPeriod: MediaPeriod) { child?.releasePeriod(mediaPeriod) }
	override fun releaseSourceInternal() {
		released = true
		generation++
		job?.cancel()
		job = null
		super.releaseSourceInternal()
		child = null
	}
}
