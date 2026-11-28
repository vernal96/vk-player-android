package dev.vernal.vkplayer.offline

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.test.platform.app.InstrumentationRegistry
import dev.vernal.vkplayer.music.*
import dev.vernal.vkplayer.web.VkWebException
import dev.vernal.vkplayer.web.WebStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

@UnstableApi
class MusicDownloadQueueTest {
	private val context = InstrumentationRegistry.getInstrumentation().targetContext
	private fun track(id: Int, account: String = "42") = VkTrack(account, "-9_$id", "Track $id", "Artist", 120)
	private class Backend : MusicDownloadBackend {
		override val statuses = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
		val added = CopyOnWriteArrayList<String>()
		var autoComplete = true
		override suspend fun awaitInitialized() {}
		override fun resumeAccount(account: String) {}
		override fun add(track: VkTrack, resolved: ResolvedMusicStream) {
			resolved.forTrack(track); added.add(track.mediaId)
			statuses.value = statuses.value + (track.mediaId to DownloadStatus(if (autoComplete) Download.STATE_COMPLETED else Download.STATE_DOWNLOADING, 0f, 12))
		}
		override fun remove(id: String) { statuses.value = statuses.value - id }
		override suspend fun clearAll() { statuses.value = emptyMap() }
	}
	private class Repository : VkMusicRepository {
		val resolved = CopyOnWriteArrayList<String>()
		var resolver: suspend (VkTrack) -> Unit = {}
		override suspend fun getLibraryPage(cursor: String?): VkMusicPage = error("Not used")
		override suspend fun getPlaylistsPage(cursor: String?): VkPlaylistPage = error("Not used")
		override suspend fun getPlaylistTracksPage(playlist: VkPlaylist, cursor: String?): VkMusicPage = error("Not used")
		override suspend fun resolveStream(track: VkTrack): ResolvedMusicStream {
			resolved.add(track.mediaId); resolver(track)
			return ResolvedMusicStream(track.accountId, track.id, WebStream("https://test.vkuseraudio.ru/${track.id}.mp3", "https://vk.com/audios42", track.title, track.artist, "audio/mpeg", false, 0, "test"))
		}
	}
	private suspend fun await(test: () -> Boolean) = withTimeout(8000) { while (!test()) delay(30) }
	private fun fixture(test: suspend CoroutineScope.(MusicLibraryStore, Backend, Repository, MusicDownloadQueue) -> Unit) = runBlocking {
		val name = "queue-fixture-${System.nanoTime()}.db"
		val store = MusicLibraryStore(context, name)
		val backend = Backend(); val repository = Repository()
		val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
		val queue = MusicDownloadQueue(context, scope, store, repository, backend, ArtworkStore(context),
			account = { "42" }, startPreparation = {}, connected = { true })
		try { test(store, backend, repository, queue) }
		finally { withContext(Dispatchers.Main) { queue.pause() }; scope.coroutineContext[Job]?.cancelAndJoin(); store.close(); context.deleteDatabase(name) }
	}

	@Test fun deduplicatesAndSkipsCompletedAndOtherAccountTracks() = fixture { store, backend, repository, queue ->
		backend.statuses.value = mapOf(track(1).mediaId to DownloadStatus(Download.STATE_COMPLETED, 100f, 100))
		withContext(Dispatchers.Main) { queue.enqueue(listOf(track(1), track(2), track(2), track(3), track(4, "43"))) }
		await { backend.added.size == 2 && !queue.state.value.running && store.queued("42").isEmpty() }
		assertEquals(listOf(track(2).mediaId, track(3).mediaId), backend.added)
		assertEquals(backend.added, repository.resolved)
		withContext(Dispatchers.Main) { queue.enqueue(listOf(track(1), track(2), track(3))) }
		delay(300); assertEquals(2, backend.added.size)
	}

	@Test fun unavailableTrackDoesNotCancelRestAndCanBeRetried() = fixture { store, backend, repository, queue ->
		repository.resolver = { if (it.id == "-9_1") throw VkWebException("TRACK_UNAVAILABLE") }
		withContext(Dispatchers.Main) { queue.enqueue(listOf(track(1), track(2))) }
		await { backend.added.size == 1 && !queue.state.value.running && store.queued("42", true).size == 1 }
		assertEquals(track(2).mediaId, backend.added.single())
		repository.resolver = {}
		withContext(Dispatchers.Main) { queue.enqueue(listOf(track(1), track(2))) }
		await { backend.added.size == 2 && !queue.state.value.running }
		assertTrue(store.queued("42", true).isEmpty())
	}

	@Test fun retriesFailedTransferAndRestoresDurableQueue() = fixture { store, backend, _, queue ->
		backend.statuses.value = mapOf(track(1).mediaId to DownloadStatus(Download.STATE_FAILED, 20f, 50))
		store.enqueue(listOf(track(2)))
		withContext(Dispatchers.Main) { queue.enqueue(listOf(track(1))) }
		await { backend.added.size == 2 && !queue.state.value.running }
		assertEquals(setOf(track(1).mediaId, track(2).mediaId), backend.added.toSet())
		assertTrue(store.queued("42").isEmpty())
	}

	@Test fun transferConcurrencyIsBoundedAndCancellationKeepsCompletedFiles() = fixture { store, backend, _, queue ->
		backend.autoComplete = false
		withContext(Dispatchers.Main) { queue.enqueue((1..5).map { track(it) }) }
		await { backend.added.size == 2 }
		delay(500); assertEquals(2, backend.added.size)
		backend.statuses.value = backend.statuses.value + (track(1).mediaId to DownloadStatus(Download.STATE_COMPLETED, 100f, 12))
		await { backend.added.size == 3 }
		withContext(Dispatchers.Main) { queue.cancelRemaining() }
		await { store.queued("42").isEmpty() && backend.statuses.value.size == 1 }
		assertTrue(backend.statuses.value[track(1).mediaId]?.complete == true)
	}

	@Test fun clearingDuringResolutionPreventsLateFilesAndClearsAllAccounts() = fixture { store, backend, repository, queue ->
		val resolving = CompletableDeferred<Unit>()
		repository.resolver = { resolving.complete(Unit); awaitCancellation() }
		store.enqueue(listOf(track(5, "43")))
		backend.statuses.value = mapOf(track(5, "43").mediaId to DownloadStatus(Download.STATE_COMPLETED, 100f, 42))
		withContext(Dispatchers.Main) { queue.enqueue(listOf(track(1), track(2))) }
		withTimeout(5000) { resolving.await() }
		withContext(Dispatchers.Main) { queue.clearAll() }
		delay(200)
		assertTrue(backend.added.isEmpty()); assertTrue(backend.statuses.value.isEmpty())
		assertTrue(store.queued("42").isEmpty()); assertTrue(store.queued("43").isEmpty())
		assertFalse(queue.state.value.clearing)
	}

	@Test fun cancelledTrackCannotBeReaddedWhenResolverCompletes() = fixture { store, backend, repository, queue ->
		val resolving = CompletableDeferred<Unit>()
		repository.resolver = { if (it.id == "-9_1") { resolving.complete(Unit); awaitCancellation() } }
		withContext(Dispatchers.Main) { queue.enqueue(listOf(track(1), track(2))) }
		withTimeout(5000) { resolving.await() }
		withContext(Dispatchers.Main) { queue.cancel(track(1)) }
		await { backend.added.size == 1 && !queue.state.value.running }
		assertEquals(track(2).mediaId, backend.added.single()); assertTrue(store.queued("42").isEmpty())
	}
}
