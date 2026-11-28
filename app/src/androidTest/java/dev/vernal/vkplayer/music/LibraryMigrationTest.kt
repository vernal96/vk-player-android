package dev.vernal.vkplayer.music

import androidx.test.platform.app.InstrumentationRegistry
import dev.vernal.vkplayer.auth.VkAccount
import org.junit.Assert.*
import org.junit.Test

class LibraryMigrationTest {
	@Test fun upgradeKeepsTracksAndSupportsAccountWithoutMusic() {
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val name = "migration-fixture.db"
		context.deleteDatabase(name)
		try {
			context.openOrCreateDatabase(name, 0, null).use { db ->
				db.execSQL("CREATE TABLE tracks (account TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, duration INTEGER NOT NULL, artwork TEXT, position INTEGER NOT NULL, PRIMARY KEY(account, id))")
				db.execSQL("CREATE TABLE settings (name TEXT PRIMARY KEY, value TEXT NOT NULL)")
				db.execSQL("INSERT INTO tracks VALUES ('42','-9_2','Song','Artist',120,'https://img.test/cover.jpg',0)")
				db.execSQL("INSERT INTO settings VALUES ('account','42')")
				db.version = 1
			}
			MusicLibraryStore(context, name).use { store ->
				assertEquals("42", store.account()?.id)
				assertEquals("Song", store.tracks("42").single().title)
				store.saveAccount(VkAccount("43", "Empty account"))
				assertTrue(store.tracks("43").isEmpty())
				assertEquals("43", store.account()?.id)
				assertEquals(1, store.tracks("42").size)
				store.forgetAccount()
				assertNull(store.account())
				assertEquals(1, store.tracks("42").size)
			}
		} finally { context.deleteDatabase(name) }
	}
	@Test fun versionTwoUpgradePreservesMembershipAndPlaylistOnlyTracks() {
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val name = "migration-v2-fixture.db"
		context.deleteDatabase(name)
		try {
			context.openOrCreateDatabase(name, 0, null).use { db ->
				db.execSQL("CREATE TABLE tracks (account TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, duration INTEGER NOT NULL, artwork TEXT, position INTEGER NOT NULL, PRIMARY KEY(account, id))")
				db.execSQL("CREATE TABLE settings (name TEXT PRIMARY KEY, value TEXT NOT NULL)")
				db.execSQL("CREATE TABLE accounts (id TEXT PRIMARY KEY, name TEXT NOT NULL, avatar TEXT)")
				db.execSQL("INSERT INTO tracks VALUES ('42','-9_1','Song','Artist',120,NULL,0)")
				db.execSQL("INSERT INTO tracks VALUES ('43','-9_2','Other','Artist',120,NULL,0)")
				db.execSQL("INSERT INTO settings VALUES ('account','42')")
				db.execSQL("INSERT INTO accounts VALUES ('42','Иван Подтверждённый аккаунт',NULL)")
				db.version = 2
			}
			MusicLibraryStore(context, name).use { store ->
				assertEquals("Иван", store.account()?.name)
				val original = store.tracks("42").single()
				val extra = original.copy(id = "-9_3", accessKey = "saved-access")
				val playlist = VkPlaylist("42", "-88", "7", "Saved", 2)
				store.replacePlaylists("42", listOf(playlist))
				store.replace("42", listOf(extra, original), playlist.key)
				assertEquals(listOf(original), store.tracks("42"))
				assertEquals(listOf(extra, original), store.tracks("42", playlist.key))
				assertTrue(store.playlistLoaded("42", playlist.key))
				store.replace("42", emptyList())
				assertEquals(extra, store.track("42", extra.id))
				assertEquals(2, store.tracks("42", playlist.key).size)
				store.replacePlaylists("42", listOf(playlist.copy(title = "Renamed")))
				assertTrue(store.playlistLoaded("42", playlist.key))
				assertEquals(1, store.tracks("43").size)
				store.enqueue(listOf(extra, extra, original))
				assertEquals(listOf(extra, original), store.queued("42"))
			}
			MusicLibraryStore(context, name).use { store ->
				assertEquals(2, store.queued("42").size)
				assertEquals("saved-access", store.queued("42").first().accessKey)
			}
		} finally { context.deleteDatabase(name) }
	}

}
