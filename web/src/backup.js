// The app's encrypted copy (AccountModel.kt, Snapshot.kt, Vault.kt).
import { DEFAULTS, query } from './relays.js';

const D = 'mimamori-backup';
const newest = (events) => events.reduce((a, b) => (!a || b.created_at > a.created_at ? b : a), null);

/** The latest copy, null if there is none, or undefined without network. */
export async function find(pubkey) {
  const lists = await query(DEFAULTS, { kinds: [10002], authors: [pubkey] });
  if (!lists) return undefined;
  const list = newest(lists.filter((e) => e.pubkey === pubkey && e.kind === 10002));
  const outbox = (list?.tags ?? []).filter((t) => t[0] === 'r' && t[2] !== 'read' && /^wss:\/\//.test(t[1])).map((t) => t[1].replace(/\/+$/, '')).slice(0, 5);
  const copies = await query([...outbox, ...DEFAULTS], { kinds: [30078], authors: [pubkey], '#d': [D] });
  if (!copies) return undefined;
  return newest(copies.filter((e) => e.pubkey === pubkey && e.kind === 30078 && e.tags.some((t) => t[0] === 'd' && t[1] === D)));
}

const bytes = (base64) => Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));

export const isLocked = (text) => 'lock' in JSON.parse(text);

/** Null if the password is wrong. */
export async function unlock(text, password) {
  const { rounds, salt, iv, data } = JSON.parse(text).lock;
  if (!(rounds >= 1 && rounds <= 5_000_000)) return null;
  const base = await crypto.subtle.importKey('raw', new TextEncoder().encode(password), 'PBKDF2', false, ['deriveKey']);
  const key = await crypto.subtle.deriveKey(
    { name: 'PBKDF2', hash: 'SHA-256', salt: bytes(salt), iterations: rounds }, base, { name: 'AES-GCM', length: 256 }, false, ['decrypt'],
  );
  try {
    return new TextDecoder().decode(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: bytes(iv) }, key, bytes(data)));
  } catch {
    return null;
  }
}

/** The cameras of an open copy, and how the app looks. */
export function read(text) {
  const json = JSON.parse(text);
  return {
    theme: json.theme,
    accent: json.accent,
    cameras: json.cameras.filter((c) => /^[0-9a-f]{64}$/.test(c.pubkey)).map((c) => ({ pubkey: c.pubkey, name: String(c.name).slice(0, 40) })),
  };
}
