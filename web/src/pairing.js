// The same encrypted messages the app uses (Pairing.kt).
import { finalizeEvent } from 'nostr-tools/pure';
import * as nip44 from 'nostr-tools/nip44';
import { sha256 } from '@noble/hashes/sha2.js';
import { bytesToHex, concatBytes, hexToBytes } from '@noble/hashes/utils.js';

export const KIND = 25050;
const MAX_AGE = 600;

export const now = () => Math.floor(Date.now() / 1000);
export const randomHex = (bytes) => bytesToHex(crypto.getRandomValues(new Uint8Array(bytes)));

/** The four digits both sides show. */
export function code(camera, viewer, nonce) {
  const hash = sha256(concatBytes(hexToBytes(camera), hexToBytes(viewer), hexToBytes(nonce)));
  const number = ((hash[0] << 24) | (hash[1] << 16) | (hash[2] << 8) | hash[3]) >>> 0;
  return String(number % 10000).padStart(4, '0');
}

export function seal(secret, to, { type, nonce, name = '', data = '' }) {
  const text = JSON.stringify({ v: 1, t: type, n: nonce, name, d: data });
  const content = nip44.encrypt(text, nip44.getConversationKey(secret, to));
  return finalizeEvent({ kind: KIND, created_at: now(), tags: [['p', to]], content }, secret);
}

/** Null if it is old or is not for us. The relay code has already checked the signature. */
export function open(event, secret) {
  try {
    if (event.kind !== KIND || Math.abs(now() - event.created_at) > MAX_AGE) return null;
    const json = JSON.parse(nip44.decrypt(event.content, nip44.getConversationKey(secret, event.pubkey)));
    return { type: json.t, nonce: json.n, name: String(json.name ?? '').slice(0, 40), data: json.d ?? '' };
  } catch {
    return null;
  }
}
