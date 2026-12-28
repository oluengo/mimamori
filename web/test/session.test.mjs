import assert from 'node:assert/strict';
import { test } from 'node:test';
import { open } from './page.mjs';

const account = 'aa'.repeat(32);
const camera = (n) => ({ pubkey: String(n).repeat(64), name: `Camera ${n}` });
const press = (page, text) => page.evaluate((t) => {
  const button = [...document.querySelectorAll('dialog button, button')].find((b) => b.offsetParent && b.textContent.trim() === t);
  if (!button) throw new Error(`no ${t}: ${document.body.innerText}`);
  button.click();
}, text);
const kept = (page) => page.evaluate(() => ({ always: JSON.parse(localStorage.getItem('mimamori')), tab: JSON.parse(sessionStorage.getItem('mimamori')), keys: JSON.parse(localStorage.getItem('mimamori-kept')) }));
const until = (page, text) => page.waitForFunction((t) => document.body.innerText.includes(t), { timeout: 5000 }, text);

/** The account's extension, and the copy the relays have. */
const publish = (page, cameras, at) => page.evaluate((account, content, at) => {
  window.nostr = { getPublicKey: async () => account, nip44: { decrypt: async (_, text) => text } };
  window.copies = [{ kind: 30078, pubkey: account, created_at: at, content, tags: [['d', 'mimamori-backup']] }];
}, account, JSON.stringify({ v: 1, theme: 'AUTO', accent: 'BLUE', cameras }), at);

test('signing out keeps the permission, unless it is asked to forget it', async (t) => {
  const { page, close } = await open(['Camera 1']);
  t.after(close);
  const { secret } = (await kept(page)).always;
  await publish(page, [camera(1)], 5);
  await press(page, 'Sign out');
  await press(page, 'Cancel');
  assert.equal((await kept(page)).always.secret, secret);
  await press(page, 'Sign out');
  await page.evaluate(() => [...document.querySelectorAll('dialog button')].find((b) => b.textContent === 'Sign out').click());
  assert.deepEqual(await kept(page), { always: null, tab: null, keys: { [account]: secret } });
  await press(page, 'Enter with the extension');
  await until(page, 'Watching');
  assert.equal((await kept(page)).always.secret, secret);
  await press(page, 'Sign out');
  await press(page, 'Sign out and forget this browser');
  assert.deepEqual(await kept(page), { always: null, tab: null, keys: null });
  await press(page, 'Enter with the extension');
  await until(page, 'Watching');
  assert.notEqual((await kept(page)).always.secret, secret);
});

test('without remembering, the key only lives in the tab', async (t) => {
  const { page, close } = await open(['Camera 1']);
  t.after(close);
  await publish(page, [camera(1)], 5);
  await press(page, 'Sign out');
  await press(page, 'Sign out and forget this browser');
  await press(page, 'No');
  await until(page, 'When the tab is closed');
  await press(page, 'Enter with the extension');
  await until(page, 'Watching');
  const now = await kept(page);
  assert.ok(now.tab.secret && !now.always && !now.keys);
  await page.reload();
  await until(page, 'Watching');
  const other = await page.browser().newPage();
  await other.goto(page.url());
  await until(other, 'Remember this browser');
  await press(page, 'Sign out');
  await page.evaluate(() => [...document.querySelectorAll('dialog button')].find((b) => b.textContent === 'Sign out').click());
  assert.deepEqual(await kept(page), { always: null, tab: null, keys: null });
});

test('cameras added later arrive without changing the key', async (t) => {
  const { page, close } = await open(['Camera 1']);
  t.after(close);
  const { secret } = (await kept(page)).always;
  await page.evaluate(() => { window.copies = undefined; });
  await press(page, 'Update cameras');
  await until(page, 'The relays are not answering');
  await publish(page, [camera(1)], 1);
  await press(page, 'Update cameras');
  await until(page, 'There is nothing new');
  await publish(page, [camera(1), camera(2)], 9);
  await press(page, 'Update cameras');
  await until(page, 'Camera 2');
  const now = (await kept(page)).always;
  assert.deepEqual([now.secret, now.copyAt, now.cameras.length], [secret, 9, 2]);
  assert.ok(await page.evaluate(() => window.fakes[0].stopped));

  // With Amber or a bunker it has to enter again, and may leave it for later.
  await publish(page, [camera(1), camera(2), camera(3)], 12);
  await page.evaluate(() => { window.nostr = undefined; });
  await press(page, 'Update cameras');
  await until(page, 'There is a newer copy');
  await press(page, 'Back');
  await until(page, 'Watching');
  assert.equal((await kept(page)).always.secret, secret);
});
