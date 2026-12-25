// Ways to enter. The private key stays in the extension, in Amber or in the bunker.
import { generateSecretKey, getPublicKey } from 'nostr-tools/pure';
import { BunkerSigner, createNostrConnectURI, parseBunkerInput } from 'nostr-tools/nip46';
import { DEFAULTS } from './relays.js';
import { randomHex } from './pairing.js';

const PERMISSIONS = ['get_public_key', 'nip44_decrypt'];
const app = { name: 'Mimamori', url: 'https://oluengo.github.io/mimamori/live/' };

export const hasExtension = () => !!window.nostr;

export async function extension() {
  const pubkey = await window.nostr.getPublicKey();
  if (!window.nostr.nip44) throw new Error('nip44');
  return { pubkey, decrypt: (text) => window.nostr.nip44.decrypt(pubkey, text), close() {} };
}

async function remote(signer) {
  const pubkey = await signer.getPublicKey();
  return { pubkey, decrypt: (text) => signer.nip44Decrypt(pubkey, text), close: () => signer.close() };
}

export async function bunker(address, onApproval) {
  const pointer = await parseBunkerInput(address.trim());
  if (!pointer) throw new Error('address');
  const signer = BunkerSigner.fromBunker(generateSecretKey(), pointer, { onauth: onApproval, timeout: 90_000 });
  await signer.connect(app, PERMISSIONS);
  return remote(signer);
}

/** A code for Amber: [wait] gives the signer once it has been scanned. */
export function connectCode() {
  const secret = generateSecretKey();
  const uri = createNostrConnectURI({ clientPubkey: getPublicKey(secret), relays: DEFAULTS, secret: randomHex(12), perms: PERMISSIONS, ...app });
  return { uri, wait: async (signal) => remote(await BunkerSigner.fromURI(secret, uri, { timeout: 90_000 }, signal)) };
}
