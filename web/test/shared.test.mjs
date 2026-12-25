// The same values are in the app's tests: both sides have to agree.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { generateSecretKey, getPublicKey, verifyEvent } from 'nostr-tools/pure';

globalThis.location = { hostname: 'test', search: '' };
const pairing = await import('../src/pairing.js');
const backup = await import('../src/backup.js');

test('the number to compare', () => {
  assert.equal(pairing.code('79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798', 'c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5', '000102030405060708090a0b0c0d0e0f'), '9610');
});

test('messages only open for who they are for', () => {
  const [a, b, c] = [1, 2, 3].map(() => generateSecretKey());
  const event = pairing.seal(a, getPublicKey(b), { type: 'live_start', nonce: '00', name: 'x', data: 'y' });
  assert.ok(verifyEvent(event));
  assert.deepEqual(pairing.open(event, b), { type: 'live_start', nonce: '00', name: 'x', data: 'y' });
  assert.equal(pairing.open(event, c), null);
});

test('the password opens the copy', async () => {
  const locked = '{"v":1,"lock":{"kdf":"pbkdf2-sha256","rounds":1000,"salt":"BwcHBwcHBwcHBwcHBwcHBw==","iv":"CQkJCQkJCQkJCQkJ","data":"3eVlJ9SBPEZPg1kgReF0bcpqhZzS/v1eOQ=="}}';
  assert.ok(backup.isLocked(locked));
  assert.equal(await backup.unlock(locked, 'contraseña larga'), 'vínculos');
  assert.equal(await backup.unlock(locked, 'otra'), null);
});

test('reads the cameras of a copy', () => {
  const pubkey = 'ab'.repeat(32);
  const text = JSON.stringify({ v: 1, theme: 'DARK', accent: 'GREEN', cameras: [{ pubkey, name: 'Salón', relay: 'ws://x', settings: {}, people: [] }, { pubkey: 'bad', name: '' }] });
  assert.deepEqual(backup.read(text), { theme: 'DARK', accent: 'GREEN', cameras: [{ pubkey, name: 'Salón' }] });
});
