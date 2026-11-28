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
    if (!/^(?:www\.|m\.)?(?:vk\.com|vk\.ru|vkvideo\.ru)$/.test(target.hostname)) continue;
    if (/^\/search\/clip-?\d+_\d+$/.test(target.pathname)) target.pathname = target.pathname.replace('/search/', '/');
    const path = target.pathname;
    if (!/^\/(?:video|clip)-?\d+_\d+/.test(path) &&
        !(path === '/video' && /^(?:video|clip)-?\d+_\d+/.test(target.searchParams.get('z') || ''))) continue;
    if (seen.has(target.href)) continue;
    seen.add(target.href);
    const card = link.closest('[data-testid="video_card_layout"], [data-testid="clip_container_link"], [data-testid="clip_card"], [class*="VideoCard"], [class*="video_card"], article, li') ||
      link.parentElement || link;
    const img = card.querySelector('img') || link.querySelector('img');
    const labelElement = card.querySelector('[data-testid="video_card_title"], [data-testid*="title"], [class*="title"], h2, h3');
    const rawTitle = (link.getAttribute('aria-label') || link.getAttribute('title') ||
      (labelElement && labelElement.textContent) || (img && img.getAttribute('alt')) ||
      link.textContent || '').trim().replace(/\s+/g, ' ');
    const thumb = img ? (img.currentSrc || img.getAttribute('data-src') || img.getAttribute('src') || '') : '';
    const timeElement = card.querySelector('[data-testid*="duration"], [class*="duration"], [class*="Duration"]');
    const duration = timeElement ? (timeElement.textContent || '').trim() : '';
    const additional = card.querySelector('[data-testid="video_card_additional_info"]');
    const date = card.querySelector('time[datetime], [data-testid*="publication"], [data-testid*="date"]');
    const info = additional ? (additional.textContent || '').trim() : '';
    const publication = date ? (date.textContent || '').trim() :
      (info.includes('·') ? info.split('·').pop().trim() : (/просмотр|view/i.test(info) ? '' : info));
    const kind = /^\/clip/.test(path) || /^clip/.test(target.searchParams.get('z') || '') ||
      !!card.querySelector('[data-testid="clip_card"], [data-testid="clipcontainer-center"]') ? 'clip' : 'video';
    results.push({
      url: target.href,
      title: (kind === 'clip' && !labelElement && !(img && img.getAttribute('alt')) ? 'Клип VK' : rawTitle).slice(0, 180),
      thumbnail: thumb,
      duration: duration.slice(0, 18), publication: publication.slice(0, 120), kind: kind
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
    ,sort: new URL(location.href).searchParams.get('sort') || ''
  });
})()
