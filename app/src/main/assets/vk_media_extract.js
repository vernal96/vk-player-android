(function () {
	'use strict';
	// Read only media already exposed by the page. No private API calls, tokens,
	// decryption, or guessing URLs. This script has no Android JavaScript bridge.
	function inspect(win) {
		var doc = win.document;
		var elements = [];
		function collect(root) {
			elements = elements.concat(Array.from(root.querySelectorAll('video,audio')));
			Array.from(root.querySelectorAll('*')).slice(0, 10000).forEach(function (node) {
				if (node.shadowRoot) collect(node.shadowRoot);
			});
		}
		collect(doc);
		var observed = win.__vkPlayerObserved;
		if (observed && observed.media && elements.indexOf(observed.media) === -1) elements.push(observed.media);
		var active = elements.filter(function (m) { return !m.paused && !m.ended; });
		var media = active.length === 1 ? active[0] : (elements.length === 1 ? elements[0] : null);
		if (active.length > 1) return null;
		if (media && media.mediaKeys) return { drm: true };
		var metadata = win.navigator.mediaSession && win.navigator.mediaSession.metadata;
		var result = {
			url: '', mime: '', title: metadata && metadata.title || doc.title || 'VK',
			artist: metadata && metadata.artist || '',
			video: media ? media.tagName.toLowerCase() === 'video' : true,
			position: media && Number.isFinite(media.currentTime) ? media.currentTime : 0
		};
		var exposed = win.__vkPlayerVideo;
		var page = new URL(win.location.href);
		var selected = /\/(?:video|clip)(-?\d+_\d+)/.exec(page.pathname);
		var selectedId = selected ? selected[1] : (page.pathname === '/video_ext.php'
			? page.searchParams.get('oid') + '_' + page.searchParams.get('id') : null);
		if (exposed && exposed.id === selectedId) {
			if (exposed.drm) return { drm: true };
			result.url = exposed.url;
			result.mime = exposed.mime;
			result.variants = exposed.variants || [];
			result.title = exposed.title || result.title;
			result.video = true;
			return result;
		}
		var src = media && (media.currentSrc || media.src);
		// The standalone VK embed exposes its current video as playerParams.
		// Do not scan arbitrary scripts: they can contain recommendations/ads.
		var params = win.playerParams && win.playerParams.params;
		var p = Array.isArray(params) && params.length === 1 ? params[0] : null;
		if (p && /\/video_ext\.php$/.test(win.location.pathname)) {
			if (p.drm || p.widevine || p.license_url) return { drm: true };
			var requested = new URL(win.location.href);
			if ((p.vid && String(p.vid) !== requested.searchParams.get('id')) ||
				(p.oid && String(p.oid) !== requested.searchParams.get('oid'))) return null;
			var keys = ['hls', 'hls_ondemand', 'url720', 'url480', 'url360', 'url1080', 'url240', 'dash'];
			var variants = Object.keys(p).filter(function (key) { return /^url\d+$/.test(key) && typeof p[key] === 'string' && /^https:\/\//.test(p[key]); })
				.map(function (key) { return { url: p[key], mime: 'video/mp4', height: Number(key.slice(3)) }; });
			['hls', 'hls_ondemand', 'dash'].forEach(function (key) {
				if (typeof p[key] === 'string' && /^https:\/\//.test(p[key])) variants.unshift({ url: p[key], mime: key === 'dash' ? 'application/dash+xml' : 'application/x-mpegURL' });
			});
			result.variants = variants;
			if (!variants.some(function (v) { return !v.height; }) && variants.length) {
				var sorted = variants.slice().sort(function (a, b) { return a.height - b.height; });
				var chosen = sorted.filter(function (v) { return v.height <= 720; }).pop() || sorted[0];
				result.url = chosen.url; result.mime = chosen.mime; result.title = p.md_title || result.title;
				return result;
			}
			for (var i = 0; i < keys.length; i++) {
				var key = keys[i];
				if (typeof p[key] === 'string' && /^https:\/\//i.test(p[key])) {
					result.url = p[key];
					result.mime = key.indexOf('hls') === 0 ? 'application/x-mpegURL' :
						(key === 'dash' ? 'application/dash+xml' : 'video/mp4');
					result.title = p.md_title || result.title;
					result.artist = p.md_author || result.artist;
					return result;
				}
			}
		}
		if (src && /^https:\/\//i.test(src)) {
			result.url = src;
			return result;
		}
		// MSE uses blob: URLs. Accept a single manifest requested for the current
		// media source, recorded by the observer; never select an arbitrary CDN hit.
		if (media && src && src.indexOf('blob:') === 0 && observed && observed.media === media &&
			observed.src === src) {
			var masters = observed.masters || [];
			var candidates = masters.length ? masters : observed.urls;
			if (candidates.length !== 1) return null;
			result.url = candidates[0];
			result.mime = observed.types && observed.types[result.url] || '';
			return result;
		}
		return null;
	}
	var result = inspect(window);
	if (result) return JSON.stringify(result);
	var frames = document.querySelectorAll('iframe');
	for (var i = 0; i < Math.min(frames.length, 10); i++) {
		try {
			result = inspect(frames[i].contentWindow);
			if (result) return JSON.stringify(result);
		} catch (_) { /* Cross-origin frames remain isolated. */ }
	}
	return JSON.stringify({ url: '' });
})();
