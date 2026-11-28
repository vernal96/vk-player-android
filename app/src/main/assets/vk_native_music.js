(function () {
	'use strict';
	if (window.__vkNativeMusic) return;
	var snapshot = null;
	var rowsById = new Map();
	var playlistSnapshots = new Map();
	var wait = function (ms) { return new Promise(function (resolve) { setTimeout(resolve, ms); }); };
	function account() {
		var id = window.vk && Number(vk.id);
		if (!Number.isSafeInteger(id) || id <= 0) throw Error('LOGIN_REQUIRED');
		return String(id);
	}
	function identity(row) { return String(row[1]) + '_' + String(row[0]); }
	function decode(text) {
		var textarea = document.createElement('textarea');
		textarea.innerHTML = String(text || '');
		return textarea.value;
	}
	function metadata(row, owner) {
		var artwork = typeof row[14] === 'string' ? row[14].split(',').map(function (url) { return url.trim(); })
			.filter(function (url) { return /^https:\/\//.test(url); }).pop() : null;
		return { accountId: owner, id: identity(row), title: decode(row[3]), artist: decode(row[4]),
			duration: Number(row[5]) || 0, artwork: artwork && /^https:\/\//.test(artwork) ? artwork : null,
			accessKey: typeof row[24] === 'string' ? row[24] : null };
	}
	function silence() {
		if (window.__vkNativeMuted) return;
		window.__vkNativeMuted = true;
		var play = HTMLMediaElement.prototype.play;
		HTMLMediaElement.prototype.play = function () { this.muted = true; return play.apply(this, arguments); };
	}
	async function bootstrap() {
		var owner = account();
		var expected = '/audios' + owner;
		if (location.pathname !== expected && location.pathname !== '/audios0') throw Error('WRONG_ACCOUNT_PAGE');
		// Fresh WebViews land on recommendations even when the desktop session
		// had My music selected. Select the account's own tracks explicitly.
		for (var attempt = 0; attempt < 100; attempt++) {
			var tab = document.querySelector('[data-testid="AudioCatalog_Tabs_Tab_all"]');
			if (tab) { tab.click(); break; }
			await wait(150);
		}
		for (var i = 0; i < 100; i++) {
			var section = document.querySelector('[data-testid="AudioCatalog_SectionTracks"]');
			var node = section && section.querySelector('[data-audio-id]');
			if (section && !node && /(?:у вас|здесь|пока).{0,30}нет (?:музыки|треков|аудиозаписей)|no (?:music|tracks|audio recordings) yet/i.test(section.textContent || '')) {
				snapshot = { accountId: owner, tracks: [] };
				return snapshot;
			}
			if (node && typeof getAudioPlayer === 'function') break;
			await wait(150);
		}
		if (!node) throw Error('LIBRARY_NOT_FOUND');
		var id = node.getAttribute('data-audio-id');
		if (!/^-?\d+_\d+$/.test(id)) throw Error('LIBRARY_CHANGED');
		silence();
		// Let the site's own current "My music" control obtain the complete
		// queue. No fabricated token or extraction of another user's library.
		var action = node.querySelector('[data-testid="audiorow-tappable"]');
		if (!action) throw Error('LIBRARY_CHANGED');
		action.click();
		var player = getAudioPlayer();
		for (var i = 0; i < 120; i++) {
			var current = player.getCurrentAudio();
			var queue = player.getPlaylistQueue();
			if (current && identity(current) === id && queue.length > 0 && !queue.isPending) {
				await wait(600);
				if (!queue.isPending) break;
			}
			await wait(150);
		}
		player.pause();
		if (!current || identity(current) !== id || !queue.length) throw Error('LIBRARY_NOT_READY');
		var seen = new Set();
		var tracks = queue.list.filter(function (row) {
			var key = identity(row);
			if (!/^-?\d+_\d+$/.test(key) || seen.has(key)) return false;
			seen.add(key); return true;
		});
		snapshot = { accountId: owner, tracks: tracks.slice() };
		return snapshot;
	}
	async function library(cursor) {
		var owner = account();
		if (cursor === null || !snapshot || snapshot.accountId !== owner) await bootstrap();
		if (snapshot.accountId !== owner) throw Error('ACCOUNT_CHANGED');
		var start = cursor === null ? 0 : Number(cursor);
		if (!Number.isSafeInteger(start) || start < 0 || start > snapshot.tracks.length) throw Error('BAD_CURSOR');
		var requested = snapshot.tracks.slice(start, start + 50);
		var ids = requested.map(function (row) { return identity(row) + (row[24] ? '_' + row[24] : ''); });
		var loaded = ids.length ? await getAudioPlayer().getPlaylistQueue().fetchAudios(ids) : [];
		var loadedById = new Map(loaded.map(function (row) { return [identity(row), row]; }));
		var tracks = requested.map(function (original) {
			var row = loadedById.get(identity(original)) || original;
			// Preserve unavailable entries in their queue position; don't silently
			// report a partial library as a successful complete synchronization.
			rowsById.set(identity(row), row);
			var track = metadata(row, owner);
			if (!track.title) track.title = 'Недоступный трек';
			return track;
		});
		var next = start + requested.length;
		return { accountId: owner, tracks: tracks, total: snapshot.tracks.length,
			next: next < snapshot.tracks.length ? String(next) : null };
	}
	// These are the site's own read operations (AudioPage.loadPlaylists and
	// AudioPlaylist.loadAll), using the signed-in website session.
	async function playlists(cursor) {
		var owner = account();
		var offset = cursor === null ? 0 : Number(cursor);
		if (!Number.isSafeInteger(offset) || offset < 0) throw Error('BAD_CURSOR');
		if (!window.ajax || typeof ajax.post !== 'function') throw Error('PLAYLISTS_NOT_READY');
		return new Promise(function (resolve, reject) {
			ajax.post('al_audio.php?act=owner_playlists', { owner_id: owner, group_id: 0, offset: offset, is_attach: 0 }, {
				onDone: function (rows, total) {
					try {
						if (account() !== owner) throw Error('ACCOUNT_CHANGED');
						total = Number(total);
						if (!Array.isArray(rows) || !Number.isSafeInteger(total) || total < 0 || total > 100000 ||
							(!rows.length && offset < total)) throw Error('PLAYLISTS_INCOMPLETE');
						var items = rows.map(function (p) {
							var id = String(p.id), author = String(p.owner_id);
							if (!/^[1-9]\d*$/.test(id) || !/^-?[1-9]\d*$/.test(author)) throw Error('BAD_PLAYLIST');
							return { accountId: owner, ownerId: author, id: id, title: decode(p.title),
								count: Number(p.size) || 0, artwork: typeof p.thumb === 'string' ? p.thumb : null,
								accessKey: typeof p.access_hash === 'string' ? p.access_hash : null };
						});
						var next = offset + rows.length;
						resolve({ accountId: owner, playlists: items, total: total, next: next < total ? String(next) : null });
					} catch (error) { reject(error); }
				},
				onFail: function () { reject(Error('PLAYLISTS_UNAVAILABLE')); return true; }
			});
		});
	}
	async function playlistTracks(owner, author, id, accessKey, cursor) {
		if (account() !== owner) throw Error('ACCOUNT_CHANGED');
		if (!/^-?[1-9]\d*$/.test(author) || (!/^[1-9]\d*$/.test(id) && !(author === owner && id === '-1'))) throw Error('BAD_PLAYLIST');
		var key = owner + ':' + author + '_' + id;
		if (cursor === null || !playlistSnapshots.has(key)) {
			var player = getAudioPlayer();
			var playlist = player.getPlaylist('playlist', Number(author), Number(id), accessKey || '');
			if (!playlist || typeof playlist.loadAll !== 'function') throw Error('PLAYLISTS_NOT_READY');
			playlist.setForceReload(true);
			var loaded = await new Promise(function (resolve, reject) {
				playlist.loadAll(function (result, error) {
					if (error || !result || result.hasMore()) reject(Error('PLAYLIST_INCOMPLETE'));
					else resolve(result.getAudiosList());
				});
			});
			if (account() !== owner) throw Error('ACCOUNT_CHANGED');
			if (!Array.isArray(loaded)) throw Error('PLAYLIST_INCOMPLETE');
			var seen = new Set();
			playlistSnapshots.set(key, loaded.filter(function (row) {
				var value = identity(row);
				if (!/^-?\d+_\d+$/.test(value)) throw Error('BAD_TRACK');
				if (seen.has(value)) return false;
				seen.add(value); return true;
			}).slice());
		}
		var rows = playlistSnapshots.get(key);
		var start = cursor === null ? 0 : Number(cursor);
		if (!Number.isSafeInteger(start) || start < 0 || start > rows.length) throw Error('BAD_CURSOR');
		var tracks = rows.slice(start, start + 50).map(function (row) {
			rowsById.set(identity(row), row);
			return metadata(row, owner);
		});
		var next = start + tracks.length;
		return { accountId: owner, tracks: tracks, total: rows.length, next: next < rows.length ? String(next) : null };
	}
	var ownQueueFallback = false;
	async function ownTracks(owner, cursor) {
		if (account() !== owner) throw Error('ACCOUNT_CHANGED');
		if (cursor === null) ownQueueFallback = false;
		if (!ownQueueFallback) {
			try {
				var page = await playlistTracks(owner, owner, '-1', '', cursor);
				if (cursor !== null || page.total > 0) return page;
				ownQueueFallback = true;
			}
			catch (error) {
				if (cursor !== null || account() !== owner) throw error;
				ownQueueFallback = true;
			}
		}
		return library(cursor);
	}
	async function resolve(owner, id, accessKey) {
		if (account() !== owner) throw Error('ACCOUNT_CHANGED');
		if (!/^-?\d+_\d+$/.test(id)) throw Error('BAD_TRACK');
		if (typeof getAudioPlayer !== 'function') throw Error('PLAYER_NOT_READY');
		silence();
		var player = getAudioPlayer();
		var old = rowsById.get(id);
		var hash = old && old[24] || accessKey;
		var requested = id + (hash ? '_' + hash : '');
		var result = await player.getPlaylistQueue().fetchAudios([requested]);
		var row = result.find(function (row) { return identity(row) === id; });
		if (!row) throw Error('TRACK_UNAVAILABLE');
		rowsById.set(id, row);
		// Prepare the requested track in the website's existing playback core.
		// Starting its UI player can select a separate advert as the current
		// HTMLMediaElement; that transport must never be mistaken for this song.
		var playerKeys = Object.getOwnPropertyNames(player);
		var prepareKey = playerKeys.find(function (key) {
			return key.endsWith('__ensureCorePlayerAudio') && typeof player[key] === 'function';
		});
		var requireCoreKey = playerKeys.find(function (key) {
			return key.endsWith('__requireCorePlayer') && typeof player[key] === 'function';
		});
		var corePlayer = requireCoreKey ? player[requireCoreKey]() : player._impl;
		if (!prepareKey || !corePlayer || typeof corePlayer.define !== 'function' ||
			typeof corePlayer.getSource !== 'function') throw Error('PLAYER_NOT_READY');
		player.pause();
		player.setCurrentAudio(row);
		var core = player[prepareKey](player.getCurrentAudioData());
		if (!core || !Array.isArray(core.sources) || !core.sources.length) throw Error('TRACK_UNAVAILABLE');
		if (core.drm || core.sources.some(function (source) { return source.drm || source.keySystem; })) throw Error('DRM');
		// The raw core description has no id on current VK. An undefined id
		// makes define() reuse the first song for every subsequent request.
		// Identify the source using the row fetched for this exact request.
		if (identity(row) !== id || identity(player.getCurrentAudio()) !== id) throw Error('TRACK_CHANGED');
		await corePlayer.define(Object.assign({}, core, { id: id }));
		if (account() !== owner) throw Error('ACCOUNT_CHANGED');
		if (identity(player.getCurrentAudio()) !== id) throw Error('TRACK_CHANGED');
		var source = corePlayer.getSource();
		var url = source && source.url;
		if (!url || !url.startsWith('https://') || url.includes('audio_api_unavailable')) throw Error('STREAM_UNAVAILABLE');
		if (source.drm || source.keySystem) throw Error('DRM');
		var info = metadata(row, owner);
		return { accountId: owner, trackId: id, url: url, pageUrl: location.origin + '/audios' + owner,
			title: info.title, artist: info.artist, video: false, position: 0, mime: '' };
	}
	window.__vkNativeMusic = { ownTracks: ownTracks, library: library, playlists: playlists, playlistTracks: playlistTracks, resolve: resolve };
})();
