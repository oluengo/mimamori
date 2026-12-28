import { generateSecretKey, getPublicKey } from 'nostr-tools/pure';
import { bytesToHex, hexToBytes } from '@noble/hashes/utils.js';
import { renderSVG } from 'uqr';
import * as backup from './backup.js';
import { Camera } from './camera.js';
import { KIND, now } from './pairing.js';
import { DEFAULTS, Relays } from './relays.js';
import * as signers from './signers.js';
import { language, t } from './strings.js';

const ICONS = {
  live: 'M2 12s3.500-6 10-6 10 6 10 6-3.500 6-10 6S2 12 2 12zM12 14.500a2.500 2.500 0 1 0 0-5 2.500 2.500 0 0 0 0 5z',
  clips: 'M4 5h16v14H4zM10 9l5 3-5 3z',
  watch: 'M12 3l8 3v6c0 5-3.500 8-8 9-4.500-1-8-4-8-9V6z',
  record: 'M12 20a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4z',
  flash: 'M13 2L5 13h6l-1 9 8-11h-6z',
  capture: 'M3 7h18v13H3zM8 7l2-3h4l2 3M12 16a3 3 0 1 0 0-6 3 3 0 0 0 0 6z',
  warning: 'M12 3L2 20h20zM12 10v4M12 17h.01',
  full: 'M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5',
  refresh: 'M20 11a8 8 0 1 0-2.300 6.300M20 5v6h-6',
  leave: 'M14 4h6v16h-6M10 8l-4 4 4 4M6 12h10',
};

/** An element. Text always goes in as text, never as HTML. */
function h(tag, props = {}, ...children) {
  const [name, ...classes] = tag.split('.');
  const element = document.createElement(name || 'div');
  if (classes.length) element.className = classes.join(' ');
  for (const [key, value] of Object.entries(props)) {
    if (key.startsWith('on')) element.addEventListener(key.slice(2), value);
    else if (key.startsWith('aria') || key === 'role') element.setAttribute(key.replace('aria', 'aria-').toLowerCase().replace('--', '-'), value);
    else element[key] = value;
  }
  element.append(...children.filter((c) => c != null));
  return element;
}

function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  path.setAttribute('d', ICONS[name]);
  svg.append(path);
  return svg;
}

const root = document.getElementById('app');
const show = (...children) => root.replaceChildren(...children);
const card = (...children) => show(h('main.center', {}, h('div.card', {}, ...children)));
const button = (text, onclick, kind = '') => h('button' + kind, { type: 'button', onclick }, text);
const note = (text) => h('p', {}, text);
const failure = (text) => h('p.error', { role: 'alert' }, text ?? '');

document.documentElement.lang = language;

// What this browser remembers

const SLOT = 'mimamori';
/** The keys the cameras have accepted, by account, after signing out without forgetting them. */
const KEPT = 'mimamori-kept';
const get = (place, slot) => { try { return JSON.parse(place().getItem(slot)); } catch { return null; } };
const put = (place, slot, value) => { try { if (value == null) place().removeItem(slot); else place().setItem(slot, JSON.stringify(value)); } catch { /* only for this visit */ } };
const always = () => localStorage;
const thisTab = () => sessionStorage;

let saved = get(thisTab, SLOT);
/** Without it, everything goes when the tab is closed. */
let remembers = !saved;
saved ??= get(always, SLOT);
const save = () => put(remembers ? always : thisTab, SLOT, saved);

function look() {
  document.documentElement.dataset.theme = { LIGHT: 'light', DARK: 'dark' }[saved?.theme] ?? 'auto';
  document.documentElement.dataset.accent = String(saved?.accent ?? 'BLUE').toLowerCase();
}

function browserName() {
  const ua = navigator.userAgent;
  const browser = /Firefox/.test(ua) ? 'Firefox' : /Edg\//.test(ua) ? 'Edge' : /Chrome/.test(ua) ? 'Chrome' : /Safari/.test(ua) ? 'Safari' : 'Web';
  const system = /Android/.test(ua) ? 'Android' : /iPhone|iPad/.test(ua) ? 'iOS' : /Windows/.test(ua) ? 'Windows' : /Mac/.test(ua) ? 'macOS' : /Linux/.test(ua) ? 'Linux' : '';
  return [browser, system].filter(Boolean).join(' · ');
}

// Entering

function enter(message) {
  look();
  const error = failure(message);
  const busy = async (how) => {
    card(h('h1', {}, 'Mimamori'), note(t('wait')));
    try {
      await openCopy(await how());
    } catch (e) {
      console.warn('Mimamori: cannot enter', e);
      enter(t(e.message === 'nip44' ? 'no_nip44' : 'enter_failed'));
    }
  };
  const address = h('input', { type: 'text', placeholder: 'bunker://…', autocomplete: 'off', spellcheck: false, ariaLabel: 'bunker' });
  const withBunker = h('form.stack', { onsubmit: (e) => { e.preventDefault(); if (address.value.trim()) busy(() => signers.bunker(address.value, askApproval)); } }, address, h('button', { type: 'submit' }, t('bunker')));
  const extension = button(t('extension'), () => busy(signers.extension), '.main');
  extension.hidden = !signers.hasExtension();
  // Extensions may arrive a little later than the page.
  if (extension.hidden) setTimeout(() => { extension.hidden = !signers.hasExtension(); }, 700);
  card(h('h1', {}, 'Mimamori'), note(t('intro')), ...remembering(), extension, button(t('amber'), enterWithAmber), withBunker, error, ...(saved ? [button(t('back'), () => start(false))] : []), note(t('key_note')));
}

/** Whether to stay inside after closing the tab. Not while reading a newer copy: it was already chosen. */
function remembering() {
  if (saved) return [];
  const text = note('');
  const options = [true, false].map((on) => button(t(on ? 'yes' : 'no'), () => { remembers = on; draw(); }));
  const draw = () => {
    options.forEach((o, i) => o.setAttribute('aria-pressed', remembers === !i));
    text.textContent = t(remembers ? 'remember_yes' : 'remember_no');
  };
  draw();
  return [h('b', { id: 'remember' }, t('remember')), h('div.seg', { role: 'group', ariaLabelledby: 'remember' }, ...options), text];
}

function askApproval(url) {
  if (!/^https:\/\//.test(url)) return;
  card(h('h1', {}, 'Mimamori'), note(t('approve')), h('a.button.main', { href: url, target: '_blank', rel: 'noopener noreferrer' }, t('open_page')));
}

function enterWithAmber() {
  const { uri, wait } = signers.connectCode();
  const stop = new AbortController();
  const picture = h('img.qr', { alt: 'QR', src: 'data:image/svg+xml,' + encodeURIComponent(renderSVG(uri, { border: 2 })) });
  const copy = button(t('copy_code'), async () => { await navigator.clipboard.writeText(uri); copy.textContent = t('copied'); });
  card(h('h1', {}, t('amber')), note(t('amber_note')), picture, h('a.button.main', { href: uri }, t('open_amber')), copy, button(t('back'), () => { stop.abort(); enter(); }));
  wait(stop.signal).then(async (signer) => {
    card(h('h1', {}, 'Mimamori'), note(t('wait')));
    await openCopy(signer);
  }).catch((e) => { if (!stop.signal.aborted) { console.warn('Mimamori: Amber', e); enter(t('enter_failed')); } });
}

async function openCopy(signer) {
  try {
    const copy = await backup.find(signer.pubkey);
    if (copy === undefined) return enter(t('no_network'));
    if (copy === null) return enter(t('no_copy'));
    const text = await signer.decrypt(copy.content);
    if (backup.isLocked(text)) askPassword(text, copy, signer.pubkey);
    else begin(text, copy, signer.pubkey);
  } finally {
    // Only needed for this.
    signer.close();
  }
}

function askPassword(text, copy, account) {
  const field = h('input', { type: 'password', autocomplete: 'off', id: 'password' });
  const error = failure();
  const go = h('button.main', { type: 'submit' }, t('open'));
  const form = h('form.stack', {
    onsubmit: async (e) => {
      e.preventDefault();
      go.disabled = true;
      error.textContent = '';
      const opened = await backup.unlock(text, field.value);
      go.disabled = false;
      if (opened) begin(opened, copy, account);
      else error.textContent = t('wrong');
    },
  }, h('label', { htmlFor: 'password' }, t('password')), field, error, go);
  card(h('h1', {}, t('password_title')), note(t('password_note')), form, button(t('back'), () => enter()));
  field.focus();
}

function begin(text, copy, account) {
  const { cameras: list, theme, accent } = backup.read(text);
  const before = saved?.account === account ? saved : null;
  const kept = remembers ? get(always, KEPT)?.[account] : null;
  saved = { secret: before?.secret ?? kept ?? bytesToHex(generateSecretKey()), account, copyAt: copy.created_at, cameras: list, theme, accent };
  save();
  // After reading it again, only new cameras have to accept this browser.
  start(!before || list.some((c) => !before.cameras.some((b) => b.pubkey === c.pubkey)));
}

// The cameras

let cameras = [];
let relays = null;
let ticker = null;
/** 'live' or 'clips', and the public key of one camera, or null for all. */
let section = 'live';
let chosen = null;
let view = null;

function start(isNew) {
  pause();
  look();
  const secret = hexToBytes(saved.secret);
  const me = { secret, pubkey: getPublicKey(secret), name: browserName() };
  cameras = saved.cameras.map((c) => new Camera(c, me, (event) => relays.publish(event)));
  relays = new Relays(DEFAULTS, () => ({ kinds: [KIND], '#p': [me.pubkey], since: now() - 60 }), {
    onEvent: (event) => cameras.find((c) => c.pubkey === event.pubkey)?.receive(event),
    onUp: () => cameras.forEach((c) => c.heard()),
  });
  for (const camera of cameras) {
    camera.addEventListener('change', () => {
      const known = saved?.cameras.find((c) => c.pubkey === camera.pubkey);
      if (known && known.name !== camera.name) { known.name = camera.name; save(); }
      view?.update();
    });
    camera.start();
  }
  ticker = setInterval(() => cameras.forEach((c) => c.tick()), 1000);
  if (isNew) permit(); else main();
}

function pause() {
  if (!relays) return;
  clearInterval(ticker);
  cameras.forEach((c) => c.stop());
  setTimeout((old) => old.close(), 500, relays);
  relays = null;
  cameras = [];
  view = null;
}

function leave() {
  const go = (forget) => {
    dialog.close();
    pause();
    const kept = get(always, KEPT) ?? {};
    if (forget) delete kept[saved.account];
    else kept[saved.account] = saved.secret;
    if (remembers) put(always, KEPT, Object.keys(kept).length ? kept : null);
    saved = null;
    save();
    remembers = true;
    enter();
  };
  // Without remembering, there is nothing to keep.
  const dialog = h('dialog.ask', { ariaLabel: t('leave_title') },
    h('h2', {}, t('leave_title')),
    note(t(remembers ? 'leave_note' : 'leave_note_tab')),
    ...(remembers ? [button(t('leave'), () => go(false), '.main'), button(t('leave_forget'), () => go(true))] : [button(t('leave'), () => go(true), '.main')]),
    button(t('cancel'), () => dialog.close()));
  dialog.addEventListener('close', () => dialog.remove());
  document.body.append(dialog);
  dialog.showModal();
}

/** Reads the copy again, for cameras added since. The key of this browser stays. */
async function refresh(say) {
  say(t('wait'));
  const copy = await backup.find(saved.account);
  if (!copy) return say(t(copy === null ? 'no_copy' : 'no_network'));
  if (copy.created_at <= saved.copyAt) return say(t('up_to_date'));
  // To open it, the account is needed again: at once with an extension, or entering.
  const signer = signers.hasExtension() ? await signers.extension().catch(() => null) : null;
  pause();
  if (signer?.pubkey === saved.account) {
    card(h('h1', {}, 'Mimamori'), note(t('wait')));
    try {
      const text = await signer.decrypt(copy.content);
      return backup.isLocked(text) ? askPassword(text, copy, saved.account) : begin(text, copy, saved.account);
    } catch (e) { console.warn('Mimamori: cannot open the copy', e); }
  }
  enter(t('enter_again'));
}

/** Until each camera has accepted this browser. */
function permit() {
  const rows = cameras.map((camera) => {
    const state = h('span.muted');
    const number = h('strong.number');
    return { camera, state, number, asked: false, element: h('li', {}, h('div', {}, h('b', {}, camera.name), state), number) };
  });
  const go = button(t('continue'), main, '.main');
  view = {
    update() {
      for (const row of rows) {
        const { camera } = row;
        if (camera.state === 'denied' && !camera.request && !row.asked) {
          row.asked = true;
          return camera.askPermission();
        }
        row.number.textContent = camera.request?.code ?? '';
        row.state.textContent = camera.request ? t('wait') : problem(camera) ?? t('ready');
      }
      go.disabled = !cameras.some((c) => c.state === 'live');
      if (cameras.length && cameras.every((c) => c.state === 'live')) main();
    },
  };
  card(h('h1', {}, t('permit_title')), note(t('permit_note')), h('ul.rows', {}, ...rows.map((r) => r.element)), go, button(t('leave'), leave));
  view.update();
}

/** Why a camera is not seen, or null. */
function problem(camera) {
  if (camera.state === 'denied') return t('denied');
  if (camera.state === 'absent') return t(camera.answer ? 'no_video' : 'no_answer');
  if (camera.state === 'connecting') return t('connecting');
  return null;
}

const stateOf = ({ state, status }) => (state !== 'live' || !status ? 'offline' : status.rec !== 'NONE' ? 'recording' : status.armed ? 'armed' : 'paused');

/** A camera's picture, with what goes over it. The same element serves alone and among others. */
function tile(camera) {
  const name = h('span.label.name');
  const facts = h('span.label.facts');
  const box = h('div.motion', { hidden: true });
  const low = h('span.label.low', { hidden: true }, icon('warning'), t('low_space_short'));
  const text = h('p');
  const ask = button(t('ask'), () => { camera.askPermission(); permit(); });
  const cover = h('div.cover', {}, text, ask);
  const see = h('button.see', { type: 'button', onclick: () => go('live', camera.pubkey) });
  const flash = h('button.flash', { type: 'button', onclick: () => camera.torch(!camera.status.torch) }, icon('flash'));
  const element = h('section.tile', {}, camera.video, box, cover, see, name, facts, low, flash);

  function place() {
    const { videoWidth: w, videoHeight: height, clientWidth, clientHeight } = camera.video;
    // Alone on a phone, the frame is as the picture: without black on the sides.
    if (w) element.style.setProperty('--ratio', w / height);
    box.hidden = !camera.motion || !w || camera.state !== 'live';
    if (box.hidden) return;
    const scale = Math.min(clientWidth / w, clientHeight / height);
    const [left, top, right, bottom] = camera.motion;
    const x = (clientWidth - w * scale) / 2;
    const y = (clientHeight - height * scale) / 2;
    Object.assign(box.style, { left: `${x + left * w * scale}px`, top: `${y + top * height * scale}px`, width: `${(right - left) * w * scale}px`, height: `${(bottom - top) * height * scale}px` });
  }

  new ResizeObserver(place).observe(camera.video);
  camera.video.addEventListener('resize', place);

  return {
    camera, element,
    update(alone) {
      const { status } = camera;
      const live = camera.state === 'live';
      const state = stateOf(camera);
      element.dataset.state = state;
      element.classList.toggle('alone', alone);
      name.textContent = alone ? t(state) : camera.name;
      see.setAttribute('aria-label', `${t('see')} ${camera.name}`);
      see.hidden = alone;
      const why = problem(camera);
      cover.hidden = live;
      text.textContent = why ?? '';
      ask.hidden = camera.state !== 'denied';
      facts.hidden = !live || !status || !(alone || status.nightNow);
      facts.textContent = [status?.nightNow ? t('low_light') : null, alone && status ? `${status.lines}p` : null, alone && camera.delay != null ? `${camera.delay} ms` : null].filter(Boolean).join(' · ');
      low.hidden = !live || !(status?.low >= 0);
      flash.hidden = alone || !live || !status?.hasTorch || !camera.can('NIGHT');
      flash.setAttribute('aria-pressed', !!status?.torch);
      flash.setAttribute('aria-label', `${t('flash')}, ${camera.name}`);
      place();
    },
  };
}

/** The buttons of the camera that is seen alone. */
function controls() {
  const make = (name, act) => {
    const label = h('span');
    const element = h('button', { type: 'button', onclick: () => act(cameras.find((c) => c.pubkey === chosen)) }, icon(name), label);
    return { element, set(text, visible, on, enabled = true) { label.textContent = text; element.hidden = !visible; element.disabled = !enabled; element.setAttribute('aria-pressed', !!on); } };
  };
  const watch = make('watch', (c) => c.set('armed', !c.status.armed));
  const record = make('record', (c) => c.record(!c.status.hand));
  const flash = make('flash', (c) => c.torch(!c.status.torch));
  const capture = make('capture', takePicture);
  const full = make('full', (c) => (c.video.requestFullscreen ? c.video.requestFullscreen() : c.video.webkitEnterFullscreen?.()));
  return {
    element: h('div.controls', {}, ...[watch, record, flash, capture, full].map((b) => b.element)),
    update(camera) {
      const { status } = camera;
      const live = camera.state === 'live' && !!status;
      // It says how it is, like the others with their color.
      watch.set(t(status?.armed ? 'armed' : 'paused'), camera.can('WATCH'), status?.armed, live);
      watch.element.title = t(status?.armed ? 'pause' : 'watch');
      record.set(t(status?.hand ? 'stop' : 'record'), camera.can('FULL'), status?.hand, live);
      flash.set(t('flash'), !!status?.hasTorch && camera.can('NIGHT'), status?.torch, live);
      capture.set(t('capture'), true, false, live);
      full.set(t('full'), true, false, live);
    },
  };
}

const stamp = (date) => new Date(date - new Date(date).getTimezoneOffset() * 60_000).toISOString().slice(0, 19).replace('T', ' ').replaceAll(':', '.');

function download(url, name) {
  h('a', { href: url, download: name }).click();
}

function takePicture({ video, name }) {
  const canvas = h('canvas', { width: video.videoWidth, height: video.videoHeight });
  canvas.getContext('2d').drawImage(video, 0, 0);
  canvas.toBlob((blob) => {
    const url = URL.createObjectURL(blob);
    download(url, `${name} ${stamp(Date.now())}.jpg`);
    setTimeout(() => URL.revokeObjectURL(url), 10_000);
  }, 'image/jpeg', 0.92);
}

const size = (bytes) => new Intl.NumberFormat(language, { maximumFractionDigits: 1 }).format(bytes / 1e9) + ' GB';
const duration = (ms) => `${Math.floor(ms / 60_000)}:${String(Math.floor((ms / 1000) % 60)).padStart(2, '0')}`;
const day = new Intl.DateTimeFormat(language, { weekday: 'long', day: 'numeric', month: 'long' });
const hour = new Intl.DateTimeFormat(language, { hour: '2-digit', minute: '2-digit' });
const relative = new Intl.RelativeTimeFormat(language, { numeric: 'auto' });

function dayName(time) {
  const midnight = (d) => new Date(d).setHours(0, 0, 0, 0);
  const days = Math.round((midnight(time) - midnight(Date.now())) / 86_400_000);
  const text = days >= -1 ? relative.format(days, 'day') : day.format(time);
  return text[0].toUpperCase() + text.slice(1);
}

/** The clips of one camera or of all, by day. Only drawn again when the list changes. */
function clipList() {
  const warnings = h('div.warnings');
  const days = h('div.clips');
  const element = h('div.clips', {}, warnings, days);
  let warned = '';
  const pictures = new Map();
  let drawn = '';
  const seen = new IntersectionObserver((entries) => entries.forEach((e) => { if (e.isIntersecting) e.target.wanted(); }), { rootMargin: '200px' });
  return {
    element,
    update(shown) {
      const texts = shown.filter((c) => c.status).flatMap(({ name, status }) => [
        status.low >= 0 && [t('low_space'), t('low_space_left').replace('{}', name).replace('{}', size(status.low))],
        status.waiting > 0 && [`${name}: ${t(status.waiting === 1 ? 'waiting_one' : 'waiting').replace('{}', status.waiting)}`, t('waiting_note')],
      ].filter(Boolean));
      if (JSON.stringify(texts) !== warned) {
        warned = JSON.stringify(texts);
        warnings.replaceChildren(...texts.map(([title, text]) => h('div.warning', {}, icon('warning'), h('div', {}, h('b', {}, title), h('span', {}, text)))));
      }
      const list = shown.filter((c) => c.can('CLIPS')).flatMap((camera) => (camera.clips ?? []).map((clip) => ({ camera, clip }))).sort((a, b) => b.clip.start - a.clip.start);
      const key = shown.length + list.map(({ camera, clip }) => camera.pubkey.slice(0, 8) + camera.name + clip.id).join();
      if (key !== drawn || !days.childElementCount) {
        drawn = key;
        seen.disconnect();
        pictures.clear();
        const byDay = Map.groupBy ? Map.groupBy(list, ({ clip }) => dayName(clip.start)) : list.reduce((m, x) => { const d = dayName(x.clip.start); return m.set(d, [...(m.get(d) ?? []), x]); }, new Map());
        days.replaceChildren(...(list.length ? [...byDay].map(([title, items]) => h('section', {}, h('h3', {}, title), h('div.grid', {}, ...items.map(({ camera, clip }) => {
          const picture = h('img', { alt: '', hidden: true });
          picture.wanted = () => camera.thumb(clip.id);
          pictures.set(picture, { camera, clip });
          const frame = h('span.frame', {}, picture, h('span.label', {}, duration(clip.ms)));
          frame.wanted = picture.wanted;
          seen.observe(frame);
          return h('button.clip', { type: 'button', onclick: () => player(camera, clip) }, frame,
            h('b', {}, hour.format(clip.start)), h('span.muted', {}, (shown.length > 1 ? camera.name + ' · ' : '') + t(clip.hand ? 'by_hand' : 'motion')));
        })))) : [note(t('no_clips'))]));
      }
      for (const [picture, { camera, clip }] of pictures) {
        const data = camera.thumbs.get(clip.id);
        if (data && picture.hidden) Object.assign(picture, { src: data, hidden: false });
      }
    },
  };
}

function player(camera, clip) {
  const video = h('video', { controls: true, autoplay: true, playsInline: true, hidden: true });
  const progress = h('progress', { max: clip.size, value: 0 });
  const error = failure();
  const keep = button(t('save'), () => download(camera.download.url, `${camera.name} ${stamp(clip.start)}.mp4`));
  const remove = button(t('remove'), () => { if (confirm(t('remove_question'))) { camera.remove(clip); dialog.close(); } }, '.danger');
  const close = button(t('close'), () => dialog.close());
  const dialog = h('dialog', { ariaLabel: `${camera.name}, ${hour.format(clip.start)}` },
    h('div.stage', {}, video, progress, error),
    h('div.bar', {}, h('span', {}, h('b', {}, `${dayName(clip.start)}, ${hour.format(clip.start)}`), h('span.muted', {}, camera.name)), remove, keep, close));
  const update = () => {
    const d = camera.download;
    if (d?.clip.id !== clip.id) return;
    progress.value = d.received;
    progress.hidden = !!d.url || d.failed;
    error.textContent = d.failed && !d.url ? t('clip_failed') : '';
    if (d.url && video.hidden) { video.src = d.url; video.hidden = false; }
    keep.disabled = !d.url;
    remove.hidden = !camera.can('FULL');
  };
  camera.addEventListener('change', update);
  dialog.addEventListener('close', () => { camera.removeEventListener('change', update); video.pause(); camera.closeClip(); dialog.remove(); });
  root.append(dialog);
  dialog.showModal();
  camera.open(clip);
  update();
}

function go(nextSection, nextCamera) {
  section = nextSection;
  chosen = nextCamera;
  view.update();
  document.querySelector('.content')?.scrollTo(0, 0);
}

function main() {
  const item = (onclick, ...children) => h('button.item', { type: 'button', onclick }, ...children);
  const live = item(() => go('live', chosen), icon('live'), t('live'));
  const clips = item(() => go('clips', chosen), icon('clips'), t('clips'));
  const all = item(() => go(section, null), h('span.dot.none'), h('span.grow', {}, t('all')));
  const side = cameras.map((camera) => {
    const name = h('span.grow');
    // To the eye, the color of the dot is enough.
    const state = h('span.spoken');
    return { camera, name, state, element: item(() => go(section, camera.pubkey), h('span.dot'), name, state) };
  });
  all.hidden = cameras.length < 2;
  const said = h('p.said.muted', { role: 'status' });
  const again = item(async () => {
    again.disabled = true;
    await refresh((text) => { said.textContent = text; });
    again.disabled = false;
  }, icon('refresh'), t('refresh'));
  again.classList.add('refresh');
  const title = h('h2');
  const tiles = cameras.map(tile);
  const grid = h('div.tiles', {}, ...tiles.map((x) => x.element));
  /** One or two are shown as large as they fit: side by side, or one over the other. */
  const fit = () => {
    const few = tiles.filter((x) => !x.element.hidden).length;
    const room = grid.parentElement;
    const wide = matchMedia('(min-width: 761px)').matches;
    if (!room || !wide || few > 2 || grid.classList.contains('alone')) return void (grid.style.gridTemplateColumns = '');
    const space = getComputedStyle(room);
    const width = room.clientWidth - parseFloat(space.paddingLeft) - parseFloat(space.paddingRight);
    const height = room.clientHeight - (grid.offsetTop - room.offsetTop) - parseFloat(space.paddingBottom);
    const over = Math.min(width, ((height - 16) / 2) * (16 / 9));
    grid.style.gridTemplateColumns = over > (width - 16) / 2 ? `${over}px` : '1fr 1fr';
  };
  const bar = controls();
  const list = clipList();
  const only = cameras.length === 1 ? cameras[0].pubkey : null;

  view = {
    update() {
      const one = only ?? (cameras.some((c) => c.pubkey === chosen) ? chosen : null);
      if (only) chosen = only;
      const shown = cameras.filter((c) => !one || c.pubkey === one);
      const isLive = section === 'live';
      live.setAttribute('aria-current', isLive ? 'page' : 'false');
      clips.setAttribute('aria-current', isLive ? 'false' : 'page');
      all.setAttribute('aria-pressed', !one);
      for (const s of side) {
        s.name.textContent = s.camera.name;
        s.element.dataset.state = stateOf(s.camera);
        s.state.textContent = `, ${t(stateOf(s.camera))}`;
        s.element.title = `${s.camera.name}: ${t(stateOf(s.camera))}`;
        s.element.setAttribute('aria-pressed', s.camera.pubkey === one);
      }
      title.textContent = one ? shown[0].name : t(isLive ? 'all_cameras' : 'all_clips');
      grid.hidden = !isLive;
      grid.classList.toggle('alone', !!one);
      list.element.hidden = isLive;
      bar.element.hidden = !isLive || !one;
      const visible = (x) => isLive && shown.includes(x.camera);
      // First all of them, because the size of each one depends on the others.
      for (const x of tiles) {
        x.element.hidden = !visible(x);
        x.camera.show(visible(x) && !document.hidden);
      }
      if (isLive) fit();
      for (const x of tiles) if (visible(x)) x.update(!!one);
      if (isLive && one) bar.update(shown[0]);
      if (!isLive) list.update(shown);
    },
  };
  show(h('div.app', {},
    h('aside', {},
      h('h1', {}, 'Mimamori'),
      h('nav', { ariaLabel: t('sections') }, live, clips),
      h('h2.small', {}, t('cameras')),
      h('div.cameras', {}, all, ...side.map((s) => s.element)),
      again, said,
      h('button.item.leave', { type: 'button', onclick: leave }, icon('leave'), h('span', {}, t('leave')))),
    h('main.content', {}, title, grid, bar.element, list.element)));
  view.update();
}

// Nobody is looking: first without video, and after a minute without connection.
let resting = null;
document.addEventListener('visibilitychange', () => {
  clearTimeout(resting);
  if (document.hidden) resting = setTimeout(() => cameras.forEach((c) => c.stop()), 60_000);
  else cameras.forEach((c) => c.start());
  view?.update();
});
addEventListener('pagehide', () => cameras.forEach((c) => c.stop()));
addEventListener('pageshow', (e) => { if (e.persisted) cameras.forEach((c) => c.start()); });
addEventListener('resize', () => view?.update());

if (saved?.secret && saved.cameras?.length) start(false); else enter();
