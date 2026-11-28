(function () {
	'use strict';
	if (window.__vkPlayerObserverInstalled) return;
	window.__vkPlayerObserverInstalled = true;
	var state = { media: null, src: '', urls: [], masters: [], types: {}, since: performance.now(), generation: 0 };
	window.__vkPlayerObserved = state;
	function changed(event) {
		var media = event.target;
		if (!(media instanceof HTMLMediaElement)) return;
		var src = media.currentSrc || media.src || '';
		if (state.media !== media || state.src !== src || event.type === 'emptied') {
			state.media = media;
			state.src = src;
			state.urls = [];
			state.masters = [];
			state.types = {};
			state.since = performance.now();
			state.generation++;
		}
	}
	function listen(root) {
		['loadstart', 'emptied', 'play'].forEach(function (name) {
			root.addEventListener(name, changed, true);
		});
	}
	listen(document);
	// Current VK embeds keep their video in an open shadow root. Media events
	// do not cross that boundary, so observe the root when the site creates it.
	var originalAttachShadow = Element.prototype.attachShadow;
	Element.prototype.attachShadow = function () {
		var root = originalAttachShadow.apply(this, arguments);
		if (root.mode === 'open') listen(root);
		return root;
	};
	Array.from(document.querySelectorAll('*')).forEach(function (node) {
		if (node.shadowRoot) listen(node.shadowRoot);
	});
	// Audio players may keep an Audio element outside the DOM.
	var originalPlay = HTMLMediaElement.prototype.play;
	HTMLMediaElement.prototype.play = function () {
		changed({ target: this, type: 'play' });
		return originalPlay.apply(this, arguments);
	};
	function videoResponseUrl(value) {
		try {
			var url = new URL(value, location.href);
			return ['api.vk.com', 'api.vk.ru', 'api.vkvideo.ru'].indexOf(url.hostname) >= 0 &&
				['/method/video.getEmbed', '/method/video.getVideoDiscover'].indexOf(url.pathname) >= 0;
		} catch (_) { return false; }
	}
	function recordVideo(text) {
		if (typeof text !== 'string' || text.length > 2000000) return;
		try {
			var response = JSON.parse(text).response;
			if (response && response.error_code) return;
			var video = response && (response.video || response.current_video);
			if (!video || !video.files || !video.id || !video.owner_id) return;
			var files = video.files;
			var options = [
				[files.hls, 'application/x-mpegURL'], [files.hls_fmp4, 'application/x-mpegURL'],
				[files.dash_sep, 'application/dash+xml'], [files.mp4_720, 'video/mp4'],
				[files.mp4_480, 'video/mp4'], [files.mp4_360, 'video/mp4']
			].filter(function (entry) { return typeof entry[0] === 'string' && /^https:\/\//i.test(entry[0]); });
			var variants = Object.keys(files).filter(function (key) { return /^mp4_\d+$/.test(key); }).map(function (key) {
				return { url: files[key], mime: 'video/mp4', height: Number(key.split('_')[1]) };
			}).filter(function (v) { return typeof v.url === 'string' && /^https:\/\//.test(v.url); });
			options.filter(function (entry) { return entry[1] !== 'video/mp4'; }).forEach(function (entry) {
				variants.unshift({ url: entry[0], mime: entry[1], height: null });
			});
			var adaptive = options.find(function (entry) { return entry[1] !== 'video/mp4'; });
			var fixed = variants.filter(function (v) { return v.height; }).sort(function (a, b) { return a.height - b.height; });
			var selected = adaptive || (fixed.filter(function (v) { return v.height <= 720; }).pop() || fixed[0]);
			if (!selected) return;
			// Retain only media fields for the current video, never the API body,
			// request headers, tokens, recommendations, or tracking fields.
			window.__vkPlayerVideo = {
				id: String(video.owner_id) + '_' + String(video.id),
				url: adaptive ? selected[0] : selected.url, mime: adaptive ? selected[1] : selected.mime,
				variants: variants, title: video.title || '', drm: !!video.drm
			};
		} catch (_) {}
	}
	function manifestType(type) {
		if (/application\/(?:vnd\.apple\.mpegurl|x-mpegurl)/i.test(type)) return 'application/x-mpegURL';
		if (/application\/dash\+xml/i.test(type)) return 'application/dash+xml';
		return '';
	}
	function manifestUrl(value, type) {
		try {
			var url = new URL(value, location.href);
			return url.protocol === 'https:' && (manifestType(type || '') || /\.(m3u8|mpd)$/i.test(url.pathname)) ? url.href : null;
		} catch (_) { return null; }
	}
	function record(url, text, generation, type) {
		if (!state.media || state.generation !== generation || typeof text !== 'string' || text.length > 500000) return;
		if (text.indexOf('#EXTM3U') !== 0 && !/<MPD[\s>]/.test(text)) return;
		state.types[url] = manifestType(type) || (/<MPD[\s>]/.test(text) ? 'application/dash+xml' : 'application/x-mpegURL');
		if (state.urls.indexOf(url) === -1 && state.urls.length < 16) state.urls.push(url);
		if (/#EXT-X-STREAM-INF:/.test(text) && state.masters.indexOf(url) === -1 && state.masters.length < 16) state.masters.push(url);
	}
	// Observe responses the website itself requested. Only manifest text is read;
	// headers, cookies, API bodies and audio/video bytes are never inspected.
	var originalFetch = window.fetch;
	if (originalFetch) window.fetch = function () {
		var generation = state.generation;
		return originalFetch.apply(this, arguments).then(function (response) {
			var type = response.headers.get('Content-Type') || '';
			var url = manifestUrl(response.url, type);
			if (videoResponseUrl(response.url) && response.ok) response.clone().text().then(recordVideo).catch(function () {});
			if (url && response.ok) response.clone().text().then(function (text) {
				record(url, text, generation, type);
			}).catch(function () {});
			return response;
		});
	};
	var originalSend = XMLHttpRequest.prototype.send;
	XMLHttpRequest.prototype.send = function () {
		var request = this, generation = state.generation;
		request.addEventListener('load', function () {
			var type = request.getResponseHeader('Content-Type') || '';
			var url = manifestUrl(request.responseURL, type);
			if (videoResponseUrl(request.responseURL)) {
				try {
					if (request.responseType === 'json') recordVideo(JSON.stringify(request.response));
					else if (!request.responseType || request.responseType === 'text') recordVideo(request.responseText);
				} catch (_) {}
			}
			if (!url || (request.responseType && request.responseType !== 'text')) return;
			try { record(url, request.responseText, generation, type); } catch (_) {}
		}, { once: true });
		return originalSend.apply(this, arguments);
	};
	try {
		new PerformanceObserver(function (list) {
			list.getEntries().forEach(function (entry) {
				if (!state.media || entry.startTime < state.since || state.urls.length >= 16) return;
				var url = manifestUrl(entry.name);
				if (url && state.urls.indexOf(url) === -1) state.urls.push(url);
			});
		}).observe({ entryTypes: ['resource'] });
	} catch (_) {}
})();
