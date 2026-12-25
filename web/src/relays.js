import { verifyEvent } from 'nostr-tools/pure';

/** The same ones the app falls back to; the camera listens there. */
const PUBLIC = ['wss://relay.damus.io', 'wss://nos.lol', 'wss://relay.primal.net'];
const testing = location.hostname === 'localhost' && new URLSearchParams(location.search).get('relay');
export const DEFAULTS = testing ? [testing] : PUBLIC;

const valid = (event) => {
  try { return verifyEvent(event); } catch { return false; }
};

/** Stays connected to every relay with one subscription, and brings each event once. */
export class Relays {
  #sockets = new Map();
  #seen = new Set();
  #closed = false;

  constructor(urls, filter, { onEvent, onUp }) {
    this.filter = filter;
    this.onEvent = onEvent;
    this.onUp = onUp;
    urls.forEach((url) => this.#open(url, 0));
  }

  get up() {
    return [...this.#sockets.values()].some((s) => s.readyState === WebSocket.OPEN);
  }

  publish(event) {
    const text = JSON.stringify(['EVENT', event]);
    for (const socket of this.#sockets.values()) if (socket.readyState === WebSocket.OPEN) socket.send(text);
  }

  close() {
    this.#closed = true;
    for (const socket of this.#sockets.values()) socket.close();
  }

  #open(url, failures) {
    if (this.#closed) return;
    const socket = new WebSocket(url);
    this.#sockets.set(url, socket);
    let tries = failures;
    socket.onopen = () => {
      tries = 0;
      socket.send(JSON.stringify(['REQ', 'mimamori', this.filter()]));
      this.onUp?.();
    };
    socket.onmessage = ({ data }) => {
      let message;
      try { message = JSON.parse(data); } catch { return; }
      const event = message[0] === 'EVENT' && message[2];
      if (!event || this.#seen.has(event.id) || !valid(event)) return;
      this.#seen.add(event.id);
      this.onEvent(event);
    };
    socket.onclose = () => setTimeout(() => this.#open(url, tries + 1), Math.min(2000 * 2 ** tries, 60_000));
  }
}

/** What the relays have now. Null if none answered. */
export async function query(urls, filter, wait = 8000) {
  const answers = await Promise.all([...new Set(urls)].map((url) => new Promise((done) => {
    const events = [];
    let socket;
    const finish = (value) => { clearTimeout(timer); socket?.close(); done(value); };
    const timer = setTimeout(() => finish(events.length ? events : null), wait);
    try { socket = new WebSocket(url); } catch { return finish(null); }
    socket.onopen = () => socket.send(JSON.stringify(['REQ', 'q', filter]));
    socket.onerror = () => finish(null);
    socket.onmessage = ({ data }) => {
      try {
        const [type, , event] = JSON.parse(data);
        if (type === 'EVENT' && valid(event)) events.push(event);
        if (type === 'EOSE') finish(events);
      } catch { /* not for us */ }
    };
  })));
  if (answers.every((a) => a === null)) return null;
  return answers.flatMap((a) => a ?? []);
}
