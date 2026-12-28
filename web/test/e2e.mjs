// The web viewer in a real browser, against the app in the emulator (WebViewerOnDeviceTest).
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname } from 'node:path';
import * as nip44 from 'nostr-tools/nip44';
import { getPublicKey } from 'nostr-tools/pure';
import puppeteer from 'puppeteer-core';
import WebSocket from 'ws';

const RELAY = 'ws://localhost:4870';
const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml' };
createServer(async (request, response) => {
  const path = new URL(request.url, 'http://x').pathname.replace(/\/$/, '/index.html');
  try {
    const body = await readFile(new URL('../dist' + path, import.meta.url));
    response.writeHead(200, { 'content-type': types[extname(path)] ?? 'text/plain' }).end(body);
  } catch { response.writeHead(404).end(); }
}).listen(8080);

const wait = (ms) => new Promise((done) => setTimeout(done, ms));
const step = (...text) => console.log(new Date().toISOString().slice(11, 19), ...text);

// The app leaves its copy once the camera is ready.
const user = new Uint8Array(32).fill(5);
const pubkey = getPublicKey(user);
await new Promise((done) => {
  const socket = new WebSocket(RELAY);
  socket.on('open', () => socket.send(JSON.stringify(['REQ', 'c', { kinds: [30078], authors: [pubkey] }])));
  socket.on('message', (data) => { if (JSON.parse(data)[0] === 'EVENT') { socket.close(); done(); } });
});
step('the copy is there');

const browser = await puppeteer.launch({
  executablePath: '/usr/bin/google-chrome',
  // The emulator can call out but not be called: the browser has to say its address.
  args: ['--no-sandbox', '--lang=en', '--disable-features=WebRtcHideLocalIpsWithMdns'],
});
try {
  const page = await browser.newPage();
  await page.setViewport({ width: 1440, height: 860 });
  page.on('console', (m) => step('page:', m.text()));
  page.on('pageerror', (e) => step('PAGE ERROR', e.message));
  page.on('dialog', (d) => d.accept());
  await page.exposeFunction('openForUser', (text) => nip44.decrypt(text, nip44.getConversationKey(user, pubkey)));
  await page.evaluateOnNewDocument((key) => {
    window.nostr = { getPublicKey: async () => key, nip44: { decrypt: (_, text) => window.openForUser(text) } };
  }, pubkey);
  const until = async (what, condition, timeout = 60_000) => {
    await page.waitForFunction(condition, { timeout, polling: 200 }).catch(async () => {
      throw new Error(`Timed out waiting for ${what}: ${await page.evaluate(() => document.body.innerText)}`);
    });
    step(what);
  };
  const click = async (text) => {
    await until(`button ${text}`, `[...document.querySelectorAll('button')].some((b) => b.offsetParent && !b.disabled && b.textContent.trim() === '${text}')`);
    await page.evaluate((t) => [...document.querySelectorAll('button')].find((b) => b.offsetParent && !b.disabled && b.textContent.trim() === t).click(), text);
  };

  await page.goto(`http://localhost:8080/live/?relay=${RELAY}`);
  await click('Enter with the extension');
  await page.waitForSelector('#password');
  await page.type('#password', 'secreto12');
  await click('Open');
  await until('the number', "document.querySelector('.number')?.textContent.length === 4");
  await until('live video', "(() => { const v = document.querySelector('.tile video'); return v?.videoWidth > 0 && v.currentTime > 1; })()", 120_000);
  await until('its state', "document.querySelector('.tile .name').textContent === 'Paused'");
  await click('Paused');
  await until('keeping watch', "document.querySelector('.tile .name').textContent === 'Watching'");
  await click('Watching');
  await until('paused', "document.querySelector('.tile .name').textContent === 'Paused'");
  await click('Record');
  await until('recording', "document.querySelector('.tile .name').textContent === 'Recording'");
  await wait(5000);
  await click('Stop');
  await click('Clips');
  await until('the clip and its picture', "document.querySelector('.clip img:not([hidden])')");
  const clips = await page.$$eval('.clip', (all) => all.length);
  await page.evaluate(() => document.querySelector('.clip').click());
  await until('the clip to play', "(() => { const v = document.querySelector('dialog video'); return v?.videoWidth > 0 && v.currentTime > 1; })()");
  await click('Delete');
  await until('the clip to go', `document.querySelectorAll('.clip').length === ${clips - 1}`);
  await page.reload();
  await until('live video after coming back', "(() => { const v = document.querySelector('.tile video'); return v?.videoWidth > 0 && v.currentTime > 1; })()");
  // The app is waiting for this last order.
  await click('Paused');
  await until('keeping watch at the end', "document.querySelector('.tile .name').textContent === 'Watching'");
  step('DONE');
} catch (error) {
  step('FAILED', error.message);
  process.exitCode = 1;
}
await browser.close();
process.exit();
