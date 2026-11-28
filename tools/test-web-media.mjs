import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import test from 'node:test';

const script = readFileSync(new URL('../app/src/main/assets/vk_media_extract.js', import.meta.url), 'utf8');
function scan({ media = [], params, observed, path = '/video_ext.php', frames = [] } = {}) {
	const document = { title: 'VK test', querySelectorAll: selector => selector === 'iframe' ? frames : (selector === '*' ? [] : media) };
	const window = { document, navigator: {}, location: { pathname: path, href: 'https://vk.com' + path + '?oid=-1&id=2' },
		playerParams: params, __vkPlayerObserved: observed };
	return JSON.parse(vm.runInNewContext(script, { window, document, URL }));
}
const audio = overrides => ({ tagName: 'AUDIO', paused: false, ended: false, currentSrc: 'https://a.vkuseraudio.net/song.mp3',
	currentTime: 12, ...overrides });

test('selected audio preserves position and type', () => {
	assert.deepEqual(scan({ media: [audio()] }), { url: 'https://a.vkuseraudio.net/song.mp3', mime: '',
		title: 'VK test', artist: '', video: false, position: 12 });
});
test('DRM media is not transferred', () => assert.equal(scan({ media: [audio({ mediaKeys: {} })] }).drm, true));
test('two playing elements do not select an arbitrary stream', () => assert.equal(scan({ media: [audio(), audio()] }).url, ''));
test('standalone player parameters select the HLS manifest', () => {
	const data = scan({ params: { params: [{ oid: -1, vid: 2, hls: 'https://a.vkuser.net/master.m3u8', md_title: 'Название' }] } });
	assert.equal(data.url, 'https://a.vkuser.net/master.m3u8');
	assert.equal(data.title, 'Название');
});
test('parameters from another video or the main feed are ignored', () => {
	const params = { params: [{ oid: -1, vid: 3, hls: 'https://a.vkuser.net/wrong.m3u8' }] };
	assert.equal(scan({ params }).url, '');
	assert.equal(scan({ params, path: '/feed' }).url, '');
});
test('MSE transfer requires an unambiguous manifest for this media source', () => {
	const media = audio({ currentSrc: 'blob:https://vk.com/test' });
	const observed = { media, src: media.currentSrc, urls: ['https://a.vkuseraudio.net/master.m3u8'] };
	assert.equal(scan({ media: [media], observed }).url, observed.urls[0]);
	observed.urls.push('https://a.vkuseraudio.net/another.m3u8');
	assert.equal(scan({ media: [media], observed }).url, '');
	observed.urls.pop(); observed.src = 'blob:https://vk.com/old';
	assert.equal(scan({ media: [media], observed }).url, '');
});
test('cross-origin frames are not accessed through a privileged bridge', () => {
	const frame = {}; Object.defineProperty(frame, 'contentWindow', { get() { throw new Error('cross origin'); } });
	assert.equal(scan({ frames: [frame] }).url, '');
});

test('detached Audio objects used by music players can transfer', () => {
	const media = audio();
	assert.equal(scan({ observed: { media, src: media.currentSrc, urls: [] } }).url, media.currentSrc);
});
test('HLS master wins over its variant playlists', () => {
	const media = audio({ currentSrc: 'blob:https://vk.com/test' });
	const observed = { media, src: media.currentSrc, urls: ['https://a.vkuseraudio.net/master.m3u8', 'https://a.vkuseraudio.net/128.m3u8'],
		masters: ['https://a.vkuseraudio.net/master.m3u8'] };
	assert.equal(scan({ media: [media], observed }).url, observed.masters[0]);
});

const observerScript = readFileSync(new URL('../app/src/main/assets/vk_media_observe.js', import.meta.url), 'utf8');
function observedPage(response) {
	class Element { attachShadow() { return { mode: 'open', addEventListener() {} }; } }
	class Media extends Element { play() { return Promise.resolve(); } }
	class Request { send() {} }
	const document = { title: 'VK', addEventListener() {}, querySelectorAll: () => [] };
	const window = { document, navigator: {}, location: { pathname: '/video_ext.php', href: 'https://vk.com/video_ext.php?oid=-1&id=2' },
		fetch: async () => ({ url: 'https://api.vk.ru/method/video.getEmbed', ok: true,
			headers: { get: () => 'application/json' }, clone: () => ({ text: async () => JSON.stringify(response) }) }) };
	const scope = vm.createContext({ window, document, location: window.location, Element, HTMLMediaElement: Media,
		XMLHttpRequest: Request, performance: { now: () => 10 }, PerformanceObserver: class { observe() {} }, URL });
	vm.runInContext(observerScript, scope);
	return { window, scope };
}
test('observes current VK embed response and ignores recommendation items', async () => {
	const video = { owner_id: -1, id: 2, title: 'Selected', files: { hls: 'https://a.okcdn.ru/video.m3u8?sig=test' } };
	const { window, scope } = observedPage({ response: { video, items: [{ ...video, id: 99 }] } });
	await window.fetch(); await new Promise(resolve => setImmediate(resolve));
	const stream = JSON.parse(vm.runInContext(script, scope));
	assert.equal(stream.title, 'Selected');
	assert.equal(stream.url, video.files.hls);
	assert.equal(stream.mime, 'application/x-mpegURL');
	assert.deepEqual(Object.keys(window.__vkPlayerVideo).sort(), ['drm', 'id', 'mime', 'title', 'url', 'variants']);
});
test('cached video data is rejected after navigation to another ID', async () => {
	const { window, scope } = observedPage({ response: { video: { owner_id: -1, id: 3, files: { hls: 'https://a.okcdn.ru/video.m3u8' } } } });
	await window.fetch(); await new Promise(resolve => setImmediate(resolve));
	assert.equal(JSON.parse(vm.runInContext(script, scope)).url, '');
});

test('MP4-only video retains every quality and defaults to 720p', async () => {
	const { window, scope } = observedPage({ response: { video: { owner_id: -1, id: 2,
		files: { mp4_1080: 'https://a.okcdn.ru/1080.mp4', mp4_480: 'https://a.okcdn.ru/480.mp4', mp4_720: 'https://a.okcdn.ru/720.mp4' } } } });
	await window.fetch(); await new Promise(resolve => setImmediate(resolve));
	const result = JSON.parse(vm.runInContext(script, scope));
	assert.equal(result.url, 'https://a.okcdn.ru/720.mp4');
	assert.equal(result.variants.length, 3);
});
test('MP4-only fallback uses nearest lower quality, or the sole higher quality', () => {
	assert.equal(scan({ params: { params: [{ oid: -1, vid: 2, url480: 'https://a.vkuser.net/480.mp4', url1080: 'https://a.vkuser.net/1080.mp4' }] } }).url, 'https://a.vkuser.net/480.mp4');
	assert.equal(scan({ params: { params: [{ oid: -1, vid: 2, url1080: 'https://a.vkuser.net/1080.mp4' }] } }).url, 'https://a.vkuser.net/1080.mp4');
});
