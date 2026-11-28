(function (expected) {
  // Perform a real public website search using VK's own visible search form.
  // The Android input is already Unicode; never convert it into CP1251.
  const fields = Array.from(document.querySelectorAll('input'))
    .filter(el => el.getClientRects().length > 0);
  const search = fields.find(el => el.name === 'q' || el.type === 'search' ||
    /поиск|найти|search/i.test(el.placeholder || '') ||
    /поиск|найти|search/i.test(el.getAttribute('aria-label') || '')
  );
  if (!search) return 'no-search-field';

  let urlQuery = '';
  try { urlQuery = new URL(location.href).searchParams.get('q') || ''; }
  catch (_) {}
  const exact = value => value.trim().toLocaleLowerCase() === expected.trim().toLocaleLowerCase();
  if (exact(search.value) && exact(urlQuery)) return 'already-searching';

  if (!exact(search.value)) {
    const descriptor = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
    if (!descriptor || !descriptor.set) return 'no-setter';
    search.focus();
    descriptor.set.call(search, expected);
    search.dispatchEvent(new InputEvent('input', {
      bubbles: true, composed: true, data: expected, inputType: 'insertText'
    }));
    search.dispatchEvent(new Event('change', { bubbles: true }));
  }

  const form = search.form || search.closest('form');
  if (form) {
    form.acceptCharset = 'UTF-8';
    if (typeof form.requestSubmit === 'function') {
      const button = form.querySelector('button[type="submit"], input[type="submit"]');
      if (button) form.requestSubmit(button);
      else form.requestSubmit();
      return 'form-submitted';
    }
    const button = form.querySelector('button[type="submit"], input[type="submit"]');
    if (button) { button.click(); return 'button-clicked'; }
    form.submit();
    return 'form-submitted';
  }

  const container = search.closest('[role="search"], header, [class*="Search"], [class*="search"]') ||
    search.parentElement;
  const button = container && Array.from(container.querySelectorAll('button')).find(b =>
    /поиск|найти|search/i.test([b.textContent, b.title, b.getAttribute('aria-label')]
      .filter(Boolean).join(' ')) ||
    b.querySelector('svg')
  );
  if (button) { button.click(); return 'button-clicked'; }

  // Current VK Video uses a React search input without a form or submit
  // button. Give its state update time to commit, then use its Enter handler.
  setTimeout(function () {
    ['keydown', 'keypress', 'keyup'].forEach(function (type) {
      search.dispatchEvent(new KeyboardEvent(type, {
        key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true
      }));
    });
  }, 100);
  return 'field-updated';
})(__EXPECTED_QUERY_JSON__)