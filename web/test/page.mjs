// The page in a real browser, with cameras that do what the test says instead of the network.
import { build } from 'esbuild';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import puppeteer from 'puppeteer-core';

const FAKE = `
export class Camera extends EventTarget {
  state = 'live'; clips = []; motion = null; thumbs = new Map(); request = null; delay = 12; download = null; answer = null;
  status = { rec: 'NONE', armed: true, lines: 720, can: ['FULL'], hasTorch: true, low: -1, waiting: 0 };
  video = document.createElement('canvas');
  constructor({ pubkey, name }, me) {
    super();
    Object.assign(this, { pubkey, name, me, calls: [] });
    Object.assign(this.video, { width: 1280, height: 720 });
    Object.defineProperties(this.video, { videoWidth: { value: 1280 }, videoHeight: { value: 720 } });
    this.video.getContext('2d').fillRect(0, 0, 1280, 720);
    (window.fakes ??= []).push(this);
  }
  get can() { return (what) => this.status.can.includes(what) || this.status.can.includes('FULL'); }
  change(values) { Object.assign(this, values); this.dispatchEvent(new Event('change')); }
  start() {} stop() { this.stopped = true; } show() {} heard() {} tick() {} receive() {}
  askPermission() {} set(...x) { this.calls.push(x); }
}`;
const RELAYS = `
export const DEFAULTS = ['wss://test'];
export class Relays { publish() {} close() {} }
export const query = async (urls, filter) => window.copies?.filter((e) => filter.kinds.includes(e.kind)) ?? null;`;

/** A page already inside, with [names] as its cameras. */
export async function open(names, { width = 1440, height = 860, saved = {} } = {}) {
  const swap = (name, contents) => ({ name, setup: (b) => b.onLoad({ filter: new RegExp(`src/${name}\\.js$`) }, () => ({ contents, loader: 'js' })) });
  const { outputFiles } = await build({ entryPoints: [new URL('../src/app.js', import.meta.url).pathname], bundle: true, format: 'esm', target: 'es2022', write: false, plugins: [swap('camera', FAKE), swap('relays', RELAYS)] });
  const files = { '/': ['text/html', await readFile(new URL('../live/index.html', import.meta.url))], '/style.css': ['text/css', (await readFile(new URL('../live/style.css', import.meta.url), 'utf8')) + '\n.tile canvas { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: contain; }'], '/app.js': ['text/javascript', outputFiles[0].contents] };
  const server = createServer((request, response) => {
    const [type, body] = files[request.url] ?? [];
    if (body) response.writeHead(200, { 'content-type': type }).end(Buffer.from(body));
    else response.writeHead(404).end();
  });
  await new Promise((done) => server.listen(0, '127.0.0.1', done));
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME ?? '/usr/bin/google-chrome', args: ['--no-sandbox', `--lang=${process.env.PAGE_LANG ?? 'en'}`] });
  const page = await browser.newPage();
  await page.setViewport({ width, height });
  const data = { secret: '01'.repeat(32), account: 'aa'.repeat(32), copyAt: 1, cameras: names.map((name, i) => ({ pubkey: String(i + 1).repeat(64), name })), ...saved };
  await page.evaluateOnNewDocument((d) => { if (!sessionStorage.getItem('begun')) { sessionStorage.setItem('begun', '1'); localStorage.setItem('mimamori', d); } }, JSON.stringify(data));
  await page.goto(`http://127.0.0.1:${server.address().port}/`);
  await page.waitForSelector('.app');
  return { page, close: async () => { await browser.close(); server.close(); } };
}
