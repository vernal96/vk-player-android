(function () {
  // Advance the visible VK search feed without scraping internal APIs.
  let moved = false;
  const viewport = document.scrollingElement || document.documentElement;
  if (viewport) {
    viewport.scrollTop = viewport.scrollHeight;
    moved = true;
  }
  const nodes = Array.from(document.querySelectorAll('main, section, div, [role="feed"], [role="main"]'));
  const scrollables = nodes.filter(node => {
    if (node.clientHeight < 120 || node.scrollHeight <= node.clientHeight + 250) return false;
    const style = getComputedStyle(node);
    return /auto|scroll/.test(style.overflowY);
  }).sort((a, b) => b.scrollHeight - a.scrollHeight);
  for (const node of scrollables.slice(0, 3)) {
    node.scrollTop = node.scrollHeight;
    node.dispatchEvent(new Event('scroll', { bubbles: true }));
    moved = true;
  }
  window.dispatchEvent(new Event('scroll'));
  // Clicking an explicitly labeled "show more" control is a normal site
  // interaction. Never click play, subscribe, login or payment controls.
  const more = Array.from(document.querySelectorAll('button, [role="button"]')).find(node =>
    /^(?:показать ещё|показать еще|загрузить ещё|загрузить еще|more videos)$/i.test(
      (node.textContent || '').trim().toLowerCase()
    ) && node.getBoundingClientRect().width > 0
  );
  if (more) more.click();
  return moved;
})()