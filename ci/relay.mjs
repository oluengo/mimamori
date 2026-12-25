// Tiny in-memory Nostr relay, only for the on-device tests.
import { WebSocketServer } from 'ws';

const kept = [];
const matches = (f, e) =>
  (!f.kinds || f.kinds.includes(e.kind)) &&
  (!f.authors || f.authors.includes(e.pubkey)) &&
  Object.entries(f).every(([k, values]) => k[0] !== '#' || e.tags.some(([t, v]) => t === k.slice(1) && values.includes(v)));

const server = new WebSocketServer({ port: Number(process.argv[2] ?? 4869) });
server.on('connection', (socket) => {
  socket.subs = new Map();
  socket.on('message', (data) => {
    const [type, first, filter] = JSON.parse(data);
    if (type === 'REQ') {
      socket.subs.set(first, filter);
      for (const event of kept) if (matches(filter, event)) socket.send(JSON.stringify(['EVENT', first, event]));
      socket.send(JSON.stringify(['EOSE', first]));
    } else if (type === 'EVENT') {
      if (first.kind < 20000 || first.kind >= 30000) kept.push(first);
      socket.send(JSON.stringify(['OK', first.id, true, '']));
      for (const other of server.clients) {
        for (const [id, f] of other.subs) if (matches(f, first)) other.send(JSON.stringify(['EVENT', id, first]));
      }
    }
  });
});
console.log('relay ready');
