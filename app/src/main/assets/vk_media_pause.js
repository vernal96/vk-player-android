(function () {
	function pause(win) {
		try {
			function visit(root) {
				root.querySelectorAll('video,audio').forEach(function (m) { m.pause(); });
				root.querySelectorAll('*').forEach(function (node) {
					if (node.shadowRoot) visit(node.shadowRoot);
				});
			}
			visit(win.document);
			if (win.__vkPlayerObserved && win.__vkPlayerObserved.media) win.__vkPlayerObserved.media.pause();
			win.document.querySelectorAll('iframe').forEach(function (f) { pause(f.contentWindow); });
		} catch (_) {}
	}
	pause(window);
})();
