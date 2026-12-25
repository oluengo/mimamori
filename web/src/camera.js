// One camera: pairing, live view, controls and clips. The counterpart of LiveModel and RemoteCamera.
import * as pairing from './pairing.js';

const QUIET = 7000;
const ATTEMPT = 20_000;

export class Camera extends EventTarget {
  status = null;
  clips = null;
  motion = null;
  thumbs = new Map();
  /** connecting, live, denied or absent */
  state = 'connecting';
  /** While it asks to be accepted: { code, answered } */
  request = null;
  delay = null;
  download = null;
  video = document.createElement('video');
  #nonce = '';
  #pc = null;
  #channel = null;
  #heard = 0;
  #asked = 0;
  #attempt = 0;
  #since = 0;
  #running = false;
  #showing = true;
  #wanted = new Set();
  #number = 0;
  #urls = new Map();

  constructor({ pubkey, name }, me, send) {
    super();
    this.pubkey = pubkey;
    this.name = name;
    this.me = me;
    this.sendEvent = send;
    Object.assign(this.video, { muted: true, autoplay: true, playsInline: true });
  }

  get can() {
    return this.status ? (what) => this.status.can.includes(what) || this.status.can.includes('FULL') : () => false;
  }

  start() {
    if (this.#running) return;
    this.#running = true;
    this.#since = Date.now();
    this.state = 'connecting';
    this.#again();
    this.#changed();
  }

  stop() {
    if (!this.#running) return;
    this.#running = false;
    this.#say('live_stop');
    this.#hangUp();
    this.state = 'connecting';
    this.#changed();
  }

  /** Off screen the camera only sends its state. */
  show(on) {
    if (on === this.#showing) return;
    this.#showing = on;
    this.#order({ t: 'video', on });
  }

  /** A relay has just connected: what was said before was lost. */
  heard() {
    if (this.request) this.#request();
    else if (this.#running && !this.#pc && this.state !== 'denied') this.#ask();
  }

  /** Once a second, from the app. */
  tick() {
    if (this.request) {
      if (Date.now() - this.#asked > 4000) this.#request();
      return;
    }
    if (!this.#running || this.state === 'denied') return;
    const now = Date.now();
    const live = now - this.#heard < QUIET;
    if (live) {
      this.#since = now;
      if (this.state !== 'live') this.#to('live');
      this.#measure();
    } else {
      if (this.state === 'live') {
        this.#say('live_stop');
        this.#again();
        this.#to('connecting');
      } else if (now - this.#attempt > ATTEMPT) {
        this.#say('live_stop');
        this.#again();
      } else if (now - this.#asked > 4000) this.#ask();
      if (now - this.#since > 12_000 && this.state === 'connecting') this.#to('absent');
    }
  }

  receive(event) {
    const message = pairing.open(event, this.me.secret);
    if (!message) return;
    if (this.request && message.nonce === this.request.nonce) {
      if (message.type === 'pair_accept') {
        this.request = null;
        this.name = message.name || this.name;
        this.#running = false;
        this.start();
      } else if (message.type === 'pair_reject') {
        this.request = null;
        this.#to('denied');
      }
      return this.#changed();
    }
    if (message.nonce !== this.#nonce) return;
    if (message.type === 'live_offer') this.#accept(message.data);
    if (message.type === 'live_denied') {
      this.#hangUp();
      this.#to('denied');
    }
  }

  /** Asks to be accepted; whoever has the camera phone compares the number. */
  askPermission() {
    const nonce = pairing.randomHex(16);
    this.request = { nonce, code: pairing.code(this.pubkey, this.me.pubkey, nonce) };
    this.#request();
    this.#changed();
  }

  #request() {
    this.#asked = Date.now();
    this.#say('pair_request', '', this.request.nonce);
  }

  cancelPermission() {
    if (!this.request) return;
    this.#say('pair_cancel', '', this.request.nonce);
    this.request = null;
    this.#changed();
  }

  // Controls

  set(key, value) { this.#order({ t: 'set', [key]: value }); }
  record(on) { this.#order({ t: 'rec', on }); }
  torch(on) { this.#order({ t: 'torch', on }); }
  remove(clip) { this.#order({ t: 'del', id: clip.id }); }

  thumb(id) {
    if (this.#wanted.has(id)) return;
    this.#wanted.add(id);
    this.#order({ t: 'thumb', id });
  }

  /** Brings a clip; [download] says how it goes. */
  open(clip) {
    this.closeClip();
    const known = this.#urls.get(clip.id);
    this.download = { clip, parts: [], received: 0, url: known ?? null, failed: false };
    if (!known) this.#order({ t: 'get', id: clip.id, n: ++this.#number });
    this.#changed();
  }

  closeClip() {
    if (!this.download) return;
    if (!this.download.url) this.#order({ t: 'stop' });
    this.#number++;
    this.download = null;
    this.#changed();
  }

  // Connection

  #to(state) {
    this.state = state;
    this.#changed();
  }

  #changed() { this.dispatchEvent(new Event('change')); }

  #say(type, data = '', nonce = this.#nonce) {
    this.sendEvent(pairing.seal(this.me.secret, this.pubkey, { type, nonce, name: this.me.name, data }));
  }

  #ask() {
    this.#asked = Date.now();
    this.#say('live_start');
  }

  #again() {
    this.#hangUp();
    this.#nonce = pairing.randomHex(16);
    this.#attempt = Date.now();
    this.#ask();
  }

  #hangUp() {
    this.#channel = null;
    this.#pc?.close();
    this.#pc = null;
    this.answer = null;
    this.#heard = 0;
    this.motion = null;
    this.delay = null;
    this.#wanted.clear();
    if (this.download && !this.download.url) this.download.failed = true;
  }

  async #accept(offer) {
    if (this.#pc) {
      // The camera did not get the answer.
      if (this.answer) this.#say('live_answer', this.answer);
      return;
    }
    // No STUN or TURN: straight to the camera, over Tailscale or the local network.
    const pc = this.#pc = new RTCPeerConnection({ iceServers: [] });
    pc.ontrack = ({ track }) => {
      this.video.srcObject = new MediaStream([track]);
      this.video.play().catch(() => {});
    };
    pc.ondatachannel = ({ channel }) => {
      if (pc !== this.#pc) return;
      channel.binaryType = 'arraybuffer';
      this.#channel = channel;
      channel.onmessage = ({ data }) => {
        if (pc !== this.#pc) return;
        if (typeof data === 'string') this.#hear(data);
        else this.#piece(data);
      };
      channel.onopen = () => { if (!this.#showing) this.#order({ t: 'video', on: false }); };
    };
    try {
      await pc.setRemoteDescription({ type: 'offer', sdp: offer });
      await pc.setLocalDescription();
      if (pc.iceGatheringState !== 'complete') {
        await new Promise((done) => {
          pc.addEventListener('icegatheringstatechange', () => pc.iceGatheringState === 'complete' && done());
          setTimeout(done, 3000);
        });
      }
      if (pc !== this.#pc) return;
      this.answer = pc.localDescription.sdp;
      this.#say('live_answer', this.answer);
    } catch (error) {
      console.warn('Mimamori: cannot answer', error);
    }
  }

  #order(order) {
    if (this.#channel?.readyState === 'open') this.#channel.send(JSON.stringify(order));
  }

  #hear(text) {
    this.#heard = Date.now();
    const message = JSON.parse(text);
    switch (message.t) {
      case 'status':
        this.status = { ...message, can: String(message.can ?? 'FULL').split(/[^A-Z]+/).filter(Boolean), since: Date.now() - message.recMs };
        this.name = message.name;
        break;
      case 'clips': this.clips = message.list; break;
      case 'motion': this.motion = message.box; break;
      case 'thumb': this.thumbs.set(message.id, 'data:image/jpeg;base64,' + message.jpg); break;
      case 'gone': if (message.n === this.#number && this.download) this.download.failed = true; break;
      default: return;
    }
    if (this.state !== 'live') this.state = 'live';
    this.#changed();
  }

  /** Part of a clip: the number of the request in four bytes, and then the video. */
  #piece(buffer) {
    const download = this.download;
    if (!download || download.url || new DataView(buffer).getInt32(0) !== this.#number) return;
    this.#heard = Date.now();
    download.parts.push(new Uint8Array(buffer, 4));
    download.received += buffer.byteLength - 4;
    if (download.received >= download.clip.size) {
      download.url = URL.createObjectURL(new Blob(download.parts, { type: 'video/mp4' }));
      download.parts = [];
      this.#urls.set(download.clip.id, download.url);
      // Only a few are kept here; they stay on the camera.
      if (this.#urls.size > 10) {
        const [oldest, url] = this.#urls.entries().next().value;
        URL.revokeObjectURL(url);
        this.#urls.delete(oldest);
      }
    }
    this.#changed();
  }

  async #measure() {
    const stats = await this.#pc?.getStats();
    for (const s of stats?.values() ?? []) {
      if (s.type === 'candidate-pair' && s.nominated && s.currentRoundTripTime != null) this.delay = Math.round(s.currentRoundTripTime * 1000);
    }
  }
}
