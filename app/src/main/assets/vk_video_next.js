(function () {
  // Trigger VK's publicly visible lazy loading using ordinary scrolling.
  // Read neither internal API responses nor network credentials.
  let moved = false;
  const root = document.scrollingElement || document.documentElement;

  const anchors = Array.from(document.querySelectorAll('a[href]')).filter(link => {
    try {
      const url = new URL(link.getAttribute('href'), location.href);
      return url.protocol === 'https:' &&
        /^(?:www\.|m\.)?(?:vk\.com|vkvideo\.ru)$/.test(url.hostname) &&
        (/^\/(?:video|clip)-?\d+_\d+/.test(url.pathname) ||
          (url.pathname === '/video' &&
            /^(?:video|clip)-?\d+_\d+/.test(url.searchParams.get('z') || '')));
    } catch (_) { return false; }
  });
  const lastCard = anchors.length ? anchors[anchors.length - 1] : null;
  if (lastCard && typeof lastCard.scrollIntoView === 'function') {
    lastCard.scrollIntoView({ block: 'end', inline: 'nearest' });
    moved = true;
  }
  const nodes = Array.from(document.querySelectorAll(
    'main, section, div, [role="feed"], [role="main"], [class*="scroll"]'
  )).slice(0, 1800);
  const scrollables = nodes.filter(node => {
    if (node.clientHeight < 150 ||
        node.scrollHeight <= node.clientHeight + 140) return false;
    const style = getComputedStyle(node);
    return /auto|scroll/.test(style.overflowY);
  }).sort((a, b) => b.scrollHeight - a.scrollHeight);
  if (root) {
    root.scrollTop = root.scrollHeight - root.clientHeight;
    moved = true;
  }
  for (const node of scrollables.slice(0, 4)) {
    node.scrollTop = node.scrollHeight - node.clientHeight;
    node.dispatchEvent(new Event('scroll', { bubbles: true }));
    moved = true;
  }
  window.scrollTo(0, Math.max(
    document.documentElement.scrollHeight,
    document.body ? document.body.scrollHeight : 0
  ));
  window.dispatchEvent(new Event('scroll'));

  // Use only real, visible, explicit "more" / next-page controls.
  const controls = Array.from(document.querySelectorAll(
    'button, [role="button"], a[rel="next"], a[aria-label]'
  ));
  const more = controls.find(node =>
    /^(?:показать ещё|показать еще|загрузить ещё|загрузить еще|more videos)$/i
      .test((node.textContent || '').trim()) &&
    node.getBoundingClientRect().width > 0
  );
  if (more) {
    more.click();
    return 'more-clicked';
  }
  const anchor = document.querySelector(
    'a[rel="next"], a[aria-label="Следующая страница"], a[aria-label="Next page"]'
  );
  if (anchor) {
    try {
      const href = new URL(anchor.getAttribute('href'), location.href);
      if (href.protocol === 'https:' &&
          /^(?:www\.|m\.)?(?:vk\.com|vkvideo\.ru)$/.test(href.hostname) &&
          (href.pathname === '/' || /\/(?:video|search)/.test(href.pathname)) &&
          href.href !== location.href) {
        anchor.click();
        return 'next-page';
      }
    } catch (_) {}
  }
  return moved ? 'scrolled' : 'unchanged';
})()