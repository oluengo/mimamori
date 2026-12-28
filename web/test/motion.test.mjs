import assert from 'node:assert/strict';
import { test } from 'node:test';
import { open } from './page.mjs';

/** Where the box is and where it should be, for a movement in the middle of the picture. */
const box = (page) => page.evaluate(() => {
  const tile = [...document.querySelectorAll('.tile')].find((x) => !x.hidden);
  const { left, top, width, height } = tile.getBoundingClientRect();
  const b = tile.querySelector('.motion').getBoundingClientRect();
  return { x: Math.abs(b.left + b.width / 2 - left - width / 2) < 2, y: Math.abs(b.top + b.height / 2 - top - height / 2) < 2, hidden: tile.querySelector('.motion').hidden };
});

test('the box of a movement is in its place', async (t) => {
  const { page, close } = await open(['A', 'B', 'C']);
  t.after(close);
  await page.evaluate(() => window.fakes.forEach((c) => c.change({ motion: [0.4, 0.4, 0.6, 0.6] })));
  assert.deepEqual(await box(page), { x: true, y: true, hidden: false });
  // From all to one, without anything else happening.
  for (const name of ['B', 'C', 'A']) {
    await page.evaluate((n) => [...document.querySelectorAll('.cameras .item')].find((x) => x.querySelector('.grow').textContent === n).click(), name);
    assert.deepEqual(await box(page), { x: true, y: true, hidden: false }, name);
    await page.evaluate(() => document.querySelector('.cameras .item').click());
    assert.deepEqual(await box(page), { x: true, y: true, hidden: false }, 'all');
  }
  // The picture changes size without the window doing so.
  await page.evaluate(() => { document.querySelector('aside').style.width = '600px'; });
  await page.evaluate(() => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))));
  assert.deepEqual(await box(page), { x: true, y: true, hidden: false }, 'another size');
});
