(function () {
	'use strict';
	// Resolver WebViews must never request Android audio focus. Remember the
	// website's own selected transport without starting a second audio player.
	HTMLMediaElement.prototype.play = function () {
		this.muted = true;
		window.__vkNativeTransport = { media: this, url: this.src,
			serial: (window.__vkNativeTransport ? window.__vkNativeTransport.serial : 0) + 1 };
		return Promise.resolve();
	};
})();
