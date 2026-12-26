import test from 'node:test';
import assert from 'node:assert/strict';
import { bindPullToRefresh } from '../src/ui/pull-refresh.js';

class ElementMock extends EventTarget {
  constructor() {
    super();
    this.scrollTop = 0;
    this.style = {};
    this.attributes = {};
    this.classes = new Set();
  }
  setAttribute(key, value) { this.attributes[key] = value; }
  get classList() {
    return {
      add: (...names) => names.forEach((name) => this.classes.add(name)),
      remove: (...names) => names.forEach((name) => this.classes.delete(name)),
    };
  }
}
function touch(type, y, cancelable = false) {
  const event = new Event(type, { cancelable });
  Object.defineProperty(event, 'touches', { value: type === 'touchend' ? [] : [{ clientY: y }] });
  return event;
}

test('pull gesture below the threshold does not refresh', () => {
  const element = new ElementMock();
  const indicator = new ElementMock();
  const label = { textContent: '' };
  let refreshes = 0;
  bindPullToRefresh({ element, indicator, label, onRefresh: () => refreshes++ });
  element.dispatchEvent(touch('touchstart', 10));
  const move = touch('touchmove', 70, true);
  element.dispatchEvent(move);
  element.dispatchEvent(touch('touchend', 70));

  assert.equal(move.defaultPrevented, true);
  assert.equal(refreshes, 0);
  assert.equal(indicator.attributes['aria-hidden'], 'true');
});

test('pull gesture at the top refreshes after crossing the threshold', async () => {
  const element = new ElementMock();
  const indicator = new ElementMock();
  const label = { textContent: '' };
  let refreshes = 0;
  bindPullToRefresh({ element, indicator, label, onRefresh: () => { refreshes++; } });
  element.dispatchEvent(touch('touchstart', 10));
  element.dispatchEvent(touch('touchmove', 150, true));
  element.dispatchEvent(touch('touchend', 150));
  await Promise.resolve();

  assert.equal(refreshes, 1);
  assert.equal(label.textContent, 'Refreshing Sonora…');
  assert.equal(indicator.classes.has('pull-refreshing'), true);
});

test('gesture is ignored when the content pane is not at the top', () => {
  const element = new ElementMock();
  element.scrollTop = 14;
  const indicator = new ElementMock();
  const label = { textContent: '' };
  let refreshes = 0;
  bindPullToRefresh({ element, indicator, label, onRefresh: () => refreshes++ });
  element.dispatchEvent(touch('touchstart', 10));
  element.dispatchEvent(touch('touchmove', 180, true));
  element.dispatchEvent(touch('touchend', 180));

  assert.equal(refreshes, 0);
  assert.equal(indicator.attributes['aria-hidden'], undefined);
});
