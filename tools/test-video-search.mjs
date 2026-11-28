import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import test from 'node:test';
const script = readFileSync(new URL('../app/src/main/assets/vk_video_correct_query.js', import.meta.url), 'utf8');
test('React input submits Enter after the Unicode value update has committed', async () => {
	const events = [];
	class Input {
		get value() { return this.text || ''; }
		set value(value) { this.text = value; }
		getClientRects() { return [1]; }
		focus() {}
		getAttribute() { return ''; }
		closest() { return null; }
		dispatchEvent(event) {
			events.push(event);
			if (event.type === 'input') queueMicrotask(() => { this.committed = this.value; });
			if (event.type === 'keydown') assert.equal(this.committed, 'Природа');
		}
	}
	class Event { constructor(type, data) { this.type = type; Object.assign(this, data); } }
	const input = new Input(); input.type = 'search';
	const scope = { document: { querySelectorAll: () => [input] }, location: { href: 'https://vkvideo.ru/' },
		HTMLInputElement: Input, InputEvent: Event, Event, KeyboardEvent: Event, URL, setTimeout };
	assert.equal(vm.runInNewContext(script.replace('__EXPECTED_QUERY_JSON__', JSON.stringify('Природа')), scope), 'field-updated');
	await new Promise(resolve => setTimeout(resolve, 150));
	assert.equal(input.value, 'Природа');
	assert.equal(events.find(e => e.type === 'keydown').key, 'Enter');
	assert.equal(events.find(e => e.type === 'keydown').keyCode, 13);
});
