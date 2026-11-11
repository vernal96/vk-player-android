(function (expected) {
  // Correct the visible web search field if VK turns real Cyrillic into
  // encoded legacy bytes such as "%EF%F3%F7". No private APIs are used.
  const inputs = Array.from(document.querySelectorAll(
    'input[type="search"], input[name="q"], input[placeholder]'
  ));
  const field = inputs.find(input =>
    input.type === 'search' || input.name === 'q' ||
    /поиск|найти|search/i.test(input.placeholder || '')
  );
  if (!field) return 'no-field';
  if ((field.value || '').trim().toLocaleLowerCase() ===
      expected.trim().toLocaleLowerCase()) return 'already-correct';

  // We own the original user's Unicode query; do not guess conversions
  // between Windows-1251 and UTF-8 for arbitrary web content.
  if (!expected.trim()) return 'empty-query';
  const descriptor = Object.getOwnPropertyDescriptor(
    HTMLInputElement.prototype, 'value'
  );
  if (!descriptor || !descriptor.set) return 'no-setter';
  field.focus();
  descriptor.set.call(field, expected);
  field.dispatchEvent(new InputEvent('input', {
    bubbles: true, composed: true, data: expected, inputType: 'insertText'
  }));
  field.dispatchEvent(new Event('change', { bubbles: true }));

  // The old implementation sent synthetic Enter key events. Most sites do
  // not treat those as a real submission. Use the page's actual search form.
  const form = field.form || field.closest('form');
  if (form) {
    if (typeof form.requestSubmit === 'function') {
      const submitButton = form.querySelector('button[type="submit"], input[type="submit"]');
      if (submitButton) form.requestSubmit(submitButton);
      else form.requestSubmit();
      return 'form-submitted';
    }
    const submitButton = form.querySelector('button[type="submit"], input[type="submit"]');
    if (submitButton) {
      submitButton.click();
      return 'button-clicked';
    }
    form.submit();
    return 'form-submitted';
  }
  const parent = field.closest('[role="search"], [class*="Search"], [class*="search"], header');
  const button = parent && Array.from(parent.querySelectorAll('button')).find(node =>
    /поиск|найти|search/i.test(
      [node.getAttribute('aria-label'), node.getAttribute('title'), node.textContent]
        .filter(Boolean).join(' ')
    )
  );
  if (button) {
    button.click();
    return 'button-clicked';
  }
  // Site-specific live search may react to input events alone.
  return 'field-updated';
})(__EXPECTED_QUERY_JSON__)