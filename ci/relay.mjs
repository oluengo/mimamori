// Tiny in-memory Nostr relay, only for the on-device tests.
import { WebSocketServer } from 'ws';

const server = new WebSocketServer({ port: 4869 });
server.on('connection', (socket) => {
  socket.subs = new Map();
  socket.on('message', (data) => {
    const [type, first, filter] = JSON.parse(data);
    if (type === 'REQ') {
      socket.subs.set(first, filter);
      socket.send(JSON.stringify(['EOSE', first]));
    } else if (type === 'EVENT') {
      socket.send(JSON.stringify(['OK', first.id, true, '']));
      for (const other of server.clients) {
        for (const [id, f] of other.subs) {
          if (f.kinds.includes(first.kind) && first.tags.some(([k, v]) => k === 'p' && f['#p'].includes(v))) {
            other.send(JSON.stringify(['EVENT', id, first]));
          }
        }
      }
    }
  });
});
console.log('relay ready');
