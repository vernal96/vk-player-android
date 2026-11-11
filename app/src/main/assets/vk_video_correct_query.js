(function (expected) {
  // VK may rewrite a Cyrillic query through legacy page encoding. A WebView
  // query is always originally constructed as UTF-8; restore the actual
  // Unicode value in the *visible search field* when the page mangles it.
  const search = Array.from(document.querySelectorAll('input')).find(input =>
    input.type === 'search' || input.name === 'q' ||
    /поиск|search/i.test(input.placeholder || '')
  );
  if (!search || !search.value || search.value.trim() === expected) return false;
  const value = search.value.trim();
  if (value.toLowerCase() === expected.toLowerCase()) return false;
  const isEscaped = /%[0-9a-f]{2}/i.test(value);
  const isMojibake = /[\u00c0-\u00ff]{2}/.test(value) && /[\u0400-\u04ff]/.test(expected);
  if (!isEscaped && !isMojibake) return false;
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
  setter.call(search, expected);
  search.dispatchEvent(new Event('input', { bubbles: true }));
  search.dispatchEvent(new Event('change', { bubbles: true }));
  // Submit through the site's own interaction, rather than hand-building
  // an undocumented URL or attempting to decode the original percent escapes.
  search.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter',
    keyCode: 13, which: 13, bubbles: true }));
  search.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter',
    keyCode: 13, which: 13, bubbles: true }));
  return true;
})(__EXPECTED_QUERY_JSON__)