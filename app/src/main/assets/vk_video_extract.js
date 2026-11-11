(function () {
  // Runs only inside the currently displayed VK WebView. Does not read tokens,
  // cookies, network responses, or media URLs.
  const results = [];
  const seen = new Set();
  const links = document.querySelectorAll('a[href]');
  for (const link of links) {
    if (results.length >= 300) break;
    let target;
    try { target = new URL(link.getAttribute('href'), document.baseURI); }
    catch (_) { continue; }
    if (target.protocol !== 'https:') continue;
    if (!/^(?:www\.|m\.)?(?:vk\.com|vkvideo\.ru)$/.test(target.hostname)) continue;
    const path = target.pathname;
    if (!/^\/(?:video|clip)-?\d+_\d+/.test(path) &&
        !(path === '/video' && /^(?:video|clip)-?\d+_\d+/.test(target.searchParams.get('z') || ''))) continue;
    if (seen.has(target.href)) continue;
    seen.add(target.href);
    const card = link.closest('[data-testid*="video"], [class*="VideoCard"], [class*="video_card"], article, li') ||
      link.parentElement || link;
    const img = card.querySelector('img') || link.querySelector('img');
    const labelElement = card.querySelector('[data-testid*="title"], [class*="title"], h2, h3');
    const rawTitle = (link.getAttribute('aria-label') || link.getAttribute('title') ||
      (labelElement && labelElement.textContent) || (img && img.getAttribute('alt')) ||
      link.textContent || '').trim().replace(/\s+/g, ' ');
    const thumb = img ? (img.currentSrc || img.getAttribute('data-src') || img.getAttribute('src') || '') : '';
    const timeElement = card.querySelector('time, [class*="duration"], [class*="Duration"]');
    const duration = timeElement ? (timeElement.textContent || '').trim() : '';
    results.push({
      url: target.href,
      title: rawTitle.slice(0, 180),
      thumbnail: thumb,
      duration: duration.slice(0, 18)
    });
  }
  // Read only the visible query text and URL parameter. Do NOT touch
  // cookies, VK ID storage, authenticated requests, or video streams.
  const inputs = Array.from(document.querySelectorAll('input'))
    .filter(input => input.getClientRects().length > 0);
  const field = inputs.find(input =>
    input.name === 'q' || input.type === 'search' ||
    /поиск|найти|search/i.test(input.placeholder || '') ||
    /поиск|найти|search/i.test(input.getAttribute('aria-label') || '')
  );
  const displayed = field ? (field.value || '').trim().slice(0, 250) : '';
  let urlQuery = '';
  try {
    urlQuery = (new URL(location.href)).searchParams.get('q') || '';
  } catch (_) {}
  return JSON.stringify({
    cards: results,
    searchValue: displayed,
    urlQuery: urlQuery.slice(0, 250),
    pagePath: location.pathname.slice(0, 100),
    siteHost: location.hostname.slice(0, 70),
    searchInputFound: !!field
  });
})()