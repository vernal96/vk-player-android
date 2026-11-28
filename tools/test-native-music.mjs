import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import test from 'node:test';
const asset = name => readFileSync(new URL('../app/src/main/assets/' + name, import.meta.url), 'utf8');
function fixture(count = 123) {
	let focusRequests = 0, selected = false, current = null;
	class Media { play() { focusRequests++; return Promise.resolve(); } pause() {} }
	const media = new Media();
	const rows = Array.from({ length: count }, (_, i) => [i + 1, -9, 'audio_api_unavailable', 'Track ' + i, 'Artist', 120]);
	const queue = { list: rows, get length() { return this.list.length; }, isPending: false,
		fetchAudios: async ids => rows.filter(row => ids.includes('-9_' + row[0]) && row[0] !== 20) };
	const play = row => { current = row; media.src = `https://test.vkuseraudio.ru/${row[0]}.mp3`; media.play(); };
	let source = null, defined = false, definedId;
	const player = { getPlaylistQueue: () => queue, getCurrentAudio: () => current, pause() {},
		setCurrentAudio: row => { current = row; queue.list = [row]; },
		getCurrentAudioData: () => ({ id: '-9_' + current[0], url: `https://test.vkuseraudio.ru/${current[0]}.mp3` }),
		// Match the actual site: missing raw id and reuse when ids are equal.
		__private_99__ensureCorePlayerAudio: data => ({ id: undefined, sources: [{ url: data.url }] }),
		_impl: { define: async core => { if (defined && core.id === definedId) return;
			defined = true; definedId = core.id; source = core.sources[0]; }, getSource: () => source },
		playAudio: row => { if (current !== row) play(row); queue.list = [row]; } };
	const document = { createElement: () => ({ set innerHTML(value) { this.value = value; } }),
		querySelector: selector => selector.includes('Tab_all') ? { click() { selected = true; } } :
			(selected ? { textContent: count ? '' : 'У вас пока нет музыки', querySelector: () => count ? ({ getAttribute: () => '-9_1', querySelector: () => ({ click() { queue.list = rows; play(rows[0]); } }) }) : null } : null) };
	const scope = vm.createContext({ document, HTMLMediaElement: Media, vk: { id: 42 },
		location: { pathname: '/audios0', origin: 'https://vk.com' }, getAudioPlayer: () => player,
		setTimeout: callback => queueMicrotask(callback) });
	scope.window = scope;
	vm.runInContext(asset('vk_media_silent.js') + asset('vk_native_music.js'), scope);
	return { api: scope.__vkNativeMusic, scope, focusRequests: () => focusRequests, selected: () => selected, queue, rows };
}
test('selects own library and paginates complete snapshot even after queue changes', async () => {
	const f = fixture();
	let page = await f.api.library(null), tracks = [...page.tracks];
	assert.equal(f.selected(), true);
	assert.equal(page.total, 123);
	await f.api.resolve('42', page.tracks[1].id);
	assert.equal(f.queue.length, 1);
	while (page.next !== null) { page = await f.api.library(page.next); tracks.push(...page.tracks); }
	assert.equal(tracks.length, 123);
	assert.equal(new Set(tracks.map(x => x.id)).size, 123);
	assert.equal(tracks[19].id, '-9_20'); // unavailable metadata must retain its position
	assert.equal(tracks[122].id, '-9_123');
	assert.ok(tracks.every(x => !Object.hasOwn(x, 'url')));
});
test('prepares the first track without requesting audio focus', async () => {
	const f = fixture(); const page = await f.api.library(null);
	const stream = await f.api.resolve('42', page.tracks[0].id);
	assert.equal(stream.url, 'https://test.vkuseraudio.ru/1.mp3');
	assert.equal(f.focusRequests(), 0);
});
test('next track gets its own transport and preserves silence', async () => {
	const f = fixture(); const page = await f.api.library(null);
	await f.api.resolve('42', page.tracks[0].id);
	const stream = await f.api.resolve('42', page.tracks[1].id);
	assert.equal(stream.url, 'https://test.vkuseraudio.ru/2.mp3');
	assert.equal(stream.accountId, '42');
	assert.equal(stream.trackId, page.tracks[1].id);
	assert.equal((await f.api.resolve('42', page.tracks[2].id)).url, 'https://test.vkuseraudio.ru/3.mp3');
	assert.equal((await f.api.resolve('42', page.tracks[0].id)).url, 'https://test.vkuseraudio.ru/1.mp3');
	assert.equal(f.focusRequests(), 0);
});

test('resolves successive tracks when VK exposes the core player through its accessor', async () => {
	const f = fixture();
	const player = f.scope.getAudioPlayer();
	const core = player._impl;
	delete player._impl;
	player.__private_417__requireCorePlayer = () => core;

	assert.equal((await f.api.resolve('42', '-9_1')).url, 'https://test.vkuseraudio.ru/1.mp3');
	assert.equal((await f.api.resolve('42', '-9_2')).url, 'https://test.vkuseraudio.ru/2.mp3');
	assert.equal(f.focusRequests(), 0);
});

test('selects the largest provided artwork, ignoring empty trailing variants', async () => {
	const f = fixture(); f.rows[0][14] = 'https://img.userapi.com/small.jpg,https://img.userapi.com/large.jpg,';
	const page = await f.api.library(null);
	assert.equal(page.tracks[0].artwork, 'https://img.userapi.com/large.jpg');
	assert.equal(page.tracks[1].artwork, null);
});
test('refuses another account, missing track, and malformed cursor', async () => {
	const f = fixture(); await f.api.library(null);
	await assert.rejects(f.api.resolve('43', '-9_1'), /ACCOUNT_CHANGED/);
	await assert.rejects(f.api.resolve('42', '-9_20'), /TRACK_UNAVAILABLE/);
	await assert.rejects(f.api.library('-1'), /BAD_CURSOR/);
});

test('does not select an unrelated advert transport', async () => {
	const f = fixture(); const page = await f.api.library(null);
	f.scope.__vkNativeTransport = { url: 'https://advert.test/ad.mp3', serial: 99 };
	assert.equal((await f.api.resolve('42', page.tracks[2].id)).url, 'https://test.vkuseraudio.ru/3.mp3');
	assert.equal(f.focusRequests(), 0);
});

test('an explicit empty own-library state is a successful empty snapshot', async () => {
	const f = fixture(0); const page = await f.api.library(null);
	assert.equal(page.total, 0); assert.equal(page.next, null); assert.equal(page.tracks.length, 0);
});

test('own and saved playlists keep the signed-in account separate from the owner and paginate', async () => {
	const f = fixture(); const requests = [];
	f.scope.ajax = { post(path, args, callbacks) {
		requests.push({ path, ...args });
		callbacks.onDone(args.offset === 0 ? [
			{ owner_id: 42, id: 7, title: 'Mine', size: 1, thumb: 'https://img.test/a.jpg' },
			{ owner_id: -88, id: 9, title: 'Saved', size: 3, access_hash: 'private-access' }
		] : [{ owner_id: 15, id: 4, title: 'Another saved playlist', size: 0 }], 3);
	} };
	const first = await f.api.playlists(null);
	assert.equal(first.next, '2');
	assert.deepEqual(Array.from(first.playlists, p => [p.accountId, p.ownerId, p.id]), [['42', '42', '7'], ['42', '-88', '9']]);
	assert.equal(first.playlists[1].accessKey, 'private-access');
	assert.equal((await f.api.playlists(first.next)).next, null);
	assert.equal(requests[0].owner_id, '42');
	assert.equal(requests[1].offset, 2);
	assert.ok(requests.every(r => r.path === 'al_audio.php?act=owner_playlists' && r.is_attach === 0));
});

test('empty playlist catalog is accepted, incomplete and cross-account responses are rejected', async () => {
	const f = fixture();
	f.scope.ajax = { post(path, args, cb) { cb.onDone([], 0); } };
	assert.equal((await f.api.playlists(null)).total, 0);
	f.scope.ajax.post = (path, args, cb) => cb.onDone([], 4);
	await assert.rejects(f.api.playlists(null), /PLAYLISTS_INCOMPLETE/);
	f.scope.ajax.post = (path, args, cb) => { f.scope.vk.id = 43; cb.onDone([], 0); };
	await assert.rejects(f.api.playlists(null), /ACCOUNT_CHANGED/);
});

test('playlist tracks are a complete independent snapshot and retain access keys', async () => {
	const f = fixture(123); const player = f.scope.getAudioPlayer(); let loads = 0;
	f.rows[1][24] = 'track-access';
	player.getPlaylist = (type, owner, id, access) => {
		assert.equal(type, 'playlist'); assert.equal(owner, -88); assert.equal(id, 7); assert.equal(access, 'list-access');
		return { setForceReload(value) { assert.equal(value, true); },
			loadAll(cb) { loads++; cb({ hasMore: () => false, getAudiosList: () => f.rows }); } };
	};
	let page = await f.api.playlistTracks('42', '-88', '7', 'list-access', null);
	const tracks = [...page.tracks];
	assert.equal(tracks[1].accessKey, 'track-access');
	await f.api.resolve('42', tracks[0].id);
	while (page.next !== null) {
		page = await f.api.playlistTracks('42', '-88', '7', 'list-access', page.next);
		tracks.push(...page.tracks);
	}
	assert.equal(loads, 1); assert.equal(tracks.length, 123); assert.equal(page.total, 123);
	assert.equal(f.queue.length, 1); assert.equal(f.focusRequests(), 0);
	await assert.rejects(f.api.playlistTracks('43', '-88', '7', 'list-access', null), /ACCOUNT_CHANGED/);
});

test('a saved track can resolve from its durable access key after the web snapshot is lost', async () => {
	const f = fixture(); let requested;
	f.queue.fetchAudios = async ids => { requested = Array.from(ids); return [f.rows[1]]; };
	const stream = await f.api.resolve('42', '-9_2', 'durable-access');
	assert.deepEqual(requested, ['-9_2_durable-access']);
	assert.equal(stream.url, 'https://test.vkuseraudio.ru/2.mp3');
});

test('playlist load errors and incomplete compositions cannot overwrite a saved snapshot', async () => {
	const f = fixture(); const player = f.scope.getAudioPlayer();
	player.getPlaylist = () => ({ setForceReload() {}, loadAll(cb) { cb(null, 'deleted'); } });
	await assert.rejects(f.api.playlistTracks('42', '-88', '7', '', null), /PLAYLIST_INCOMPLETE/);
	player.getPlaylist = () => ({ setForceReload() {}, loadAll(cb) { cb({ hasMore: () => true }); } });
	await assert.rejects(f.api.playlistTracks('42', '-88', '7', '', null), /PLAYLIST_INCOMPLETE/);
	player.getPlaylist = () => ({ setForceReload() {}, loadAll(cb) { cb({ hasMore: () => false, getAudiosList: () => [] }); } });
	assert.equal((await f.api.playlistTracks('42', '-88', '7', '', null)).total, 0);
});
