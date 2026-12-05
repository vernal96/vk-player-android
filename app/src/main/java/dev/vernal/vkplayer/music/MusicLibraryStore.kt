package dev.vernal.vkplayer.music

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.vernal.vkplayer.auth.VkAccount
import dev.vernal.vkplayer.auth.cleanAccountName

/** Metadata and ordered collection membership are independent of downloaded media. */
class MusicLibraryStore(context: Context, name: String = "music-library.db") : SQLiteOpenHelper(context, name, null, 3) {
	override fun onCreate(db: SQLiteDatabase) {
		db.execSQL("CREATE TABLE tracks (account TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, duration INTEGER NOT NULL, artwork TEXT, position INTEGER NOT NULL, access_key TEXT, PRIMARY KEY(account, id))")
		db.execSQL("CREATE TABLE settings (name TEXT PRIMARY KEY, value TEXT NOT NULL)")
		createAccounts(db)
		createCollections(db)
	}
	private fun createAccounts(db: SQLiteDatabase) {
		db.execSQL("CREATE TABLE IF NOT EXISTS accounts (id TEXT PRIMARY KEY, name TEXT NOT NULL, avatar TEXT)")
	}
	private fun createCollections(db: SQLiteDatabase) {
		db.execSQL("CREATE TABLE collection_tracks (account TEXT NOT NULL, collection TEXT NOT NULL, track TEXT NOT NULL, position INTEGER NOT NULL, PRIMARY KEY(account, collection, track))")
		db.execSQL("CREATE TABLE playlists (account TEXT NOT NULL, key TEXT NOT NULL, owner TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, count INTEGER NOT NULL, artwork TEXT, access_key TEXT, position INTEGER NOT NULL, loaded INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(account, key))")
		db.execSQL("CREATE TABLE download_queue (account TEXT NOT NULL, track TEXT NOT NULL, failed INTEGER NOT NULL DEFAULT 0, position INTEGER PRIMARY KEY AUTOINCREMENT, UNIQUE(account, track))")
	}
	override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
		if (oldVersion < 2) createAccounts(db)
		if (oldVersion < 3) {
			db.execSQL("ALTER TABLE tracks ADD COLUMN access_key TEXT")
			createCollections(db)
			db.execSQL("INSERT INTO collection_tracks SELECT account, 'library', id, position FROM tracks")
		}
	}

	private inline fun transaction(block: SQLiteDatabase.() -> Unit) = writableDatabase.run {
		beginTransaction()
		try { block(); setTransactionSuccessful() } finally { endTransaction() }
	}

	@Synchronized
	fun account(id: String? = activeAccount()): VkAccount? {
		id ?: return null
		return readableDatabase.query("accounts", null, "id=?", arrayOf(id), null, null, null).use {
			if (it.moveToFirst()) VkAccount(id, cleanAccountName(it.getString(it.getColumnIndexOrThrow("name"))),
				it.getString(it.getColumnIndexOrThrow("avatar"))) else VkAccount(id)
		}
	}

	@Synchronized
	fun saveAccount(account: VkAccount) = transaction {
		insertWithOnConflict("accounts", null, ContentValues().apply {
			put("id", account.id); put("name", cleanAccountName(account.name)); put("avatar", account.avatar)
		}, SQLiteDatabase.CONFLICT_REPLACE)
		insertWithOnConflict("settings", null, ContentValues().apply { put("name", "account"); put("value", account.id) }, SQLiteDatabase.CONFLICT_REPLACE)
	}

	@Synchronized
	fun activeAccount(): String? = readableDatabase.rawQuery("SELECT value FROM settings WHERE name='account'", null).use {
		if (it.moveToFirst()) it.getString(0) else null
	}

	private fun Cursor.asTrack() = VkTrack(getString(getColumnIndexOrThrow("account")), getString(getColumnIndexOrThrow("id")),
		getString(getColumnIndexOrThrow("title")), getString(getColumnIndexOrThrow("artist")),
		getInt(getColumnIndexOrThrow("duration")), getString(getColumnIndexOrThrow("artwork")), getString(getColumnIndexOrThrow("access_key")))

	@Synchronized
	fun tracks(account: String, collection: String = "library"): List<VkTrack> = readableDatabase.rawQuery(
		"SELECT t.* FROM tracks t JOIN collection_tracks c ON c.account=t.account AND c.track=t.id WHERE c.account=? AND c.collection=? ORDER BY c.position",
		arrayOf(account, collection)).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.asTrack()) } }

	@Synchronized
	fun tracksById(account: String): Map<String, VkTrack> = readableDatabase.query("tracks", null, "account=?",
		arrayOf(account), null, null, null).use { cursor ->
		buildMap { while (cursor.moveToNext()) cursor.asTrack().let { put(it.id, it) } }
	}

	@Synchronized
	fun track(account: String, id: String): VkTrack? = readableDatabase.query("tracks", null, "account=? AND id=?",
		arrayOf(account, id), null, null, null).use { if (it.moveToFirst()) it.asTrack() else null }

	private fun SQLiteDatabase.saveTrack(track: VkTrack) {
		insertWithOnConflict("tracks", null, ContentValues().apply {
			put("account", track.accountId); put("id", track.id); put("title", track.title); put("artist", track.artist)
			put("duration", track.durationSeconds); put("artwork", track.artwork); put("position", 0); put("access_key", track.accessKey)
		}, SQLiteDatabase.CONFLICT_REPLACE)
	}

	@Synchronized
	fun replace(account: String, tracks: List<VkTrack>, collection: String = "library") {
		require(tracks.all { it.accountId == account })
		transaction {
			delete("collection_tracks", "account=? AND collection=?", arrayOf(account, collection))
			tracks.distinctBy { it.id }.forEachIndexed { index, track ->
				saveTrack(track)
				insertOrThrow("collection_tracks", null, ContentValues().apply {
					put("account", account); put("collection", collection); put("track", track.id); put("position", index)
				})
			}
			if (collection == "library") {
				insertWithOnConflict("settings", null, ContentValues().apply { put("name", "account"); put("value", account) }, SQLiteDatabase.CONFLICT_REPLACE)
			} else update("playlists", ContentValues().apply { put("loaded", 1); put("count", tracks.size) }, "account=? AND key=?", arrayOf(account, collection))
		}
	}

	@Synchronized
	fun playlists(account: String): List<VkPlaylist> = readableDatabase.query("playlists", null, "account=?", arrayOf(account), null, null, "position").use { c ->
		buildList { while (c.moveToNext()) add(VkPlaylist(account, c.getString(c.getColumnIndexOrThrow("owner")), c.getString(c.getColumnIndexOrThrow("id")),
			c.getString(c.getColumnIndexOrThrow("title")), c.getInt(c.getColumnIndexOrThrow("count")),
			c.getString(c.getColumnIndexOrThrow("artwork")), c.getString(c.getColumnIndexOrThrow("access_key")))) }
	}

	@Synchronized
	fun playlistLoaded(account: String, key: String): Boolean = readableDatabase.rawQuery("SELECT loaded FROM playlists WHERE account=? AND key=?", arrayOf(account, key)).use {
		it.moveToFirst() && it.getInt(0) == 1
	}

	@Synchronized
	fun replacePlaylists(account: String, playlists: List<VkPlaylist>) {
		require(playlists.all { it.accountId == account })
		transaction {
			val loaded = playlists.filter { playlistLoaded(account, it.key) }.map { it.key }.toSet()
			delete("playlists", "account=?", arrayOf(account))
			playlists.forEachIndexed { index, p -> insertOrThrow("playlists", null, ContentValues().apply {
				put("account", account); put("key", p.key); put("owner", p.ownerId); put("id", p.id); put("title", p.title)
				put("count", p.trackCount); put("artwork", p.artwork); put("access_key", p.accessKey); put("position", index)
				put("loaded", if (p.key in loaded) 1 else 0)
			}) }
		}
	}

	@Synchronized
	fun enqueue(tracks: List<VkTrack>) = transaction {
		tracks.forEach { track ->
			saveTrack(track)
			insertWithOnConflict("download_queue", null, ContentValues().apply { put("account", track.accountId); put("track", track.id) }, SQLiteDatabase.CONFLICT_IGNORE)
			update("download_queue", ContentValues().apply { put("failed", 0) }, "account=? AND track=?", arrayOf(track.accountId, track.id))
		}
	}

	@Synchronized
	fun queued(account: String, failed: Boolean = false): List<VkTrack> = readableDatabase.rawQuery(
		"SELECT t.* FROM tracks t JOIN download_queue q ON t.account=q.account AND t.id=q.track WHERE q.account=? AND q.failed=? ORDER BY q.position",
		arrayOf(account, if (failed) "1" else "0")).use { c -> buildList { while (c.moveToNext()) add(c.asTrack()) } }

	@Synchronized
	fun finishDownload(track: VkTrack, failed: Boolean = false) {
		if (failed) writableDatabase.update("download_queue", ContentValues().apply { put("failed", 1) }, "account=? AND track=?", arrayOf(track.accountId, track.id))
		else writableDatabase.delete("download_queue", "account=? AND track=?", arrayOf(track.accountId, track.id))
	}

	@Synchronized
	fun clearQueue(account: String? = null) { writableDatabase.delete("download_queue", account?.let { "account=?" }, account?.let { arrayOf(it) }) }

	@Synchronized
	fun forgetAccount() { writableDatabase.delete("settings", "name='account'", null) }
}
