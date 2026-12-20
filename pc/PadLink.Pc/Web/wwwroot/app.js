// PadLink web version. Served by the PadLink app on the PC; talks to it over a WebSocket with the
// same pairing and encrypted-session protocol as the Android app (docs/PROTOCOL.md), one frame per
// WebSocket message. Every crypto formula here must match CryptoUtil.cs byte for byte.
'use strict';

// ================================================================= small helpers

const $ = (id) => document.getElementById(id);
const enc = new TextEncoder();
const dec = new TextDecoder();
const subtle = crypto.subtle;

const utf8 = (s) => enc.encode(s);
const concat = (...parts) => {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
};
const random = (n) => crypto.getRandomValues(new Uint8Array(n));
const b64 = (bytes) => btoa(String.fromCharCode(...bytes));
const unb64 = (s) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
const equal = (a, b) => a.length === b.length && a.every((v, i) => v === b[i]);
const hex = (bytes) => Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');

const sha256 = async (...parts) => new Uint8Array(await subtle.digest('SHA-256', concat(...parts)));

async function hmac(key, ...parts) {
  const k = await subtle.importKey('raw', key, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return new Uint8Array(await subtle.sign('HMAC', k, concat(...parts)));
}

async function hkdf(ikm, salt, info, length) {
  const k = await subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
  return new Uint8Array(await subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt, info: utf8(info) }, k, length * 8));
}

async function pairingCode(transcript) {
  const h = await sha256(utf8('padlink-sas'), transcript);
  const v = new DataView(h.buffer).getUint32(0, false);
  return String(v % 1000000).padStart(6, '0');
}

function gcmNonce(counter) {
  const n = new Uint8Array(12);
  new DataView(n.buffer).setBigUint64(4, BigInt(counter), false);
  return n;
}

// ================================================================= stored state

const STORE = 'padlink.web';
const SETTINGS = 'padlink.web.settings';

function loadStore() {
  try { return JSON.parse(localStorage.getItem(STORE)) || {}; } catch { return {}; }
}
function saveStore(s) { localStorage.setItem(STORE, JSON.stringify(s)); }

const store = loadStore();
if (!store.deviceId) {
  store.deviceId = 'web-' + hex(random(16));
  saveStore(store);
}

const settings = Object.assign(
  { speed: 1.4, scroll: 1, natural: true, vibrate: true },
  (() => { try { return JSON.parse(localStorage.getItem(SETTINGS)) || {}; } catch { return {}; } })());
const saveSettings = () => localStorage.setItem(SETTINGS, JSON.stringify(settings));

function deviceName() {
  const ua = navigator.userAgent;
  const os = /iPhone/.test(ua) ? 'iPhone' : /iPad/.test(ua) ? 'iPad' : /Android/.test(ua) ? 'Android'
    : /Mac/.test(ua) ? 'Mac' : /Windows/.test(ua) ? 'Windows' : /Linux/.test(ua) ? 'Linux' : 'Phone';
  const browser = /SamsungBrowser/.test(ua) ? 'Samsung Internet' : /Edg\//.test(ua) ? 'Edge'
    : /Firefox|FxiOS/.test(ua) ? 'Firefox' : /CriOS|Chrome/.test(ua) ? 'Chrome' : /Safari/.test(ua) ? 'Safari' : 'Browser';
  return `${browser} on ${os}`;
}

// ================================================================= frames over the WebSocket

/** A WebSocket that hands out whole binary messages as a promise queue. */
class Link {
  constructor(ws) {
    this.ws = ws;
    this.queue = [];
    this.waiters = [];
    this.closed = false;
    ws.binaryType = 'arraybuffer';
    ws.onmessage = (e) => {
      if (!(e.data instanceof ArrayBuffer)) return;
      const frame = new Uint8Array(e.data);
      const w = this.waiters.shift();
      if (w) w.resolve(frame); else this.queue.push(frame);
    };
    ws.onclose = () => {
      this.closed = true;
      for (const w of this.waiters.splice(0)) w.reject(new Error('closed'));
      this.onclose?.();
    };
  }

  static open(url) {
    return new Promise((resolve, reject) => {
      const ws = new WebSocket(url);
      ws.onopen = () => resolve(new Link(ws));
      ws.onerror = () => reject(new Error('Could not connect'));
    });
  }

  read(timeoutMs = 10000) {
    if (this.queue.length) return Promise.resolve(this.queue.shift());
    if (this.closed) return Promise.reject(new Error('closed'));
    return new Promise((resolve, reject) => {
      const w = { resolve, reject };
      this.waiters.push(w);
      if (timeoutMs) {
        setTimeout(() => {
          const i = this.waiters.indexOf(w);
          if (i >= 0) { this.waiters.splice(i, 1); reject(new Error('timeout')); }
        }, timeoutMs);
      }
    });
  }

  async readJson(timeoutMs) { return JSON.parse(dec.decode(await this.read(timeoutMs))); }
  sendJson(msg) { this.ws.send(utf8(JSON.stringify(msg))); }
  close() { try { this.ws.close(); } catch { /* already closed */ } }
}

const wsUrl = () => `${location.protocol === 'http:' ? 'ws' : 'wss'}://${location.host}/ws`;

// ================================================================= pairing

class PairingFlow {
  async begin() {
    this.link = await Link.open(wsUrl());
    const key = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
    const phonePub = new Uint8Array(await subtle.exportKey('raw', key.publicKey));
    const phoneNonce = random(16);

    this.link.sendJson({
      type: 'pair_start', v: 1, deviceId: store.deviceId, deviceName: deviceName(),
      commit: b64(await sha256(phonePub, phoneNonce)),
    });
    const pc = await this.link.readJson();
    if (pc.type === 'pair_failed') throw new Error(pc.reason === 'busy' ? 'The PC is pairing with another phone. Try again in a moment.' : 'Pairing failed.');
    if (pc.type !== 'pair_pc_key') throw new Error('Unexpected answer from the PC.');
    const pcPub = unb64(pc.pub);
    const pcNonce = unb64(pc.nonce);
    if (pcPub.length !== 65 || pcNonce.length !== 16) throw new Error('Bad key from the PC.');

    this.link.sendJson({ type: 'pair_phone_key', pub: b64(phonePub), nonce: b64(phoneNonce) });

    const pcKey = await subtle.importKey('raw', pcPub, { name: 'ECDH', namedCurve: 'P-256' }, false, []);
    const shared = new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: pcKey }, key.privateKey, 256));
    this.transcript = await sha256(utf8('padlink-pair-v1'), phonePub, pcPub, phoneNonce, pcNonce);
    this.pairKey = await hkdf(shared, this.transcript, 'padlink pairing key', 32);
    this.code = await pairingCode(this.transcript);
    this.pcId = pc.pcId;
    this.pcName = pc.pcName;
    this.attemptsLeft = 3;
    // The PC now shows the code and waits (up to 2 minutes) for us.
    this.failed = this.link.read(0).then(
      (f) => { try { return JSON.parse(dec.decode(f)); } catch { return {}; } },
      () => ({ type: 'closed' }));
  }

  /** True when paired; false when the code was wrong but tries are left. Throws when it's over. */
  async submit(code) {
    if (code !== this.code) {
      this.attemptsLeft--;
      if (this.attemptsLeft > 0) return false;
      this.cancel();
      throw new Error("That code didn't match three times, so pairing was cancelled. Make sure you're on the right PC.");
    }
    this.link.sendJson({ type: 'pair_confirm', mac: b64(await hmac(this.pairKey, utf8('phone-confirm'), this.transcript)) });
    const ok = await Promise.race([this.failed, new Promise((r) => setTimeout(() => r({ type: 'timeout' }), 10000))]);
    if (ok.type !== 'pair_ok') throw new Error('The PC cancelled pairing.');
    const expected = await hmac(this.pairKey, utf8('pc-confirm'), this.transcript);
    if (!equal(unb64(ok.mac), expected)) throw new Error("The PC's confirmation didn't check out.");
    store.pcId = this.pcId;
    store.pcName = this.pcName;
    store.key = b64(this.pairKey);
    saveStore(store);
    this.link.close();
    return true;
  }

  cancel() {
    if (!this.link) return;
    try { this.link.sendJson({ type: 'pair_cancel' }); } catch { /* closed */ }
    this.link.close();
  }
}

// ================================================================= session

class NotPairedError extends Error {}

class Session {
  constructor(onMessage, onClose) {
    this.onMessage = onMessage;
    this.onClose = onClose;
    this.sendChain = Promise.resolve();
    this.recvChain = Promise.resolve();
    this.sendCounter = 0;
    this.recvCounter = 0;
    this.lastHeard = Date.now();
    this.open = false;
  }

  async start() {
    const pairKey = unb64(store.key);
    const link = this.link = await Link.open(wsUrl());
    const nP = random(16);
    link.sendJson({ type: 'hello', v: 1, deviceId: store.deviceId, nonce: b64(nP) });
    const ch = await link.readJson();
    if (ch.type === 'error' && ch.code === 'not_paired') throw new NotPairedError();
    if (ch.type !== 'challenge') throw new Error('Unexpected answer from the PC.');
    const nC = unb64(ch.nonce);
    if (ch.pcId !== store.pcId || !equal(unb64(ch.proof), await hmac(pairKey, utf8('pc-auth'), nP, nC))) {
      throw new NotPairedError(); // a different PC, or it forgot us and paired again
    }
    link.sendJson({ type: 'auth', proof: b64(await hmac(pairKey, utf8('phone-auth'), nP, nC)) });

    const okm = await hkdf(pairKey, concat(nP, nC), 'padlink session v1', 64);
    // The PC sends with okm[32..64] and receives with okm[0..32].
    this.sendKey = await subtle.importKey('raw', okm.slice(0, 32), 'AES-GCM', false, ['encrypt']);
    this.recvKey = await subtle.importKey('raw', okm.slice(32), 'AES-GCM', false, ['decrypt']);

    const ready = await this.decrypt(await link.read());
    if (ready.type !== 'ready') throw new Error('Unexpected answer from the PC.');
    store.pcName = ready.pcName;
    saveStore(store);

    this.open = true;
    link.ws.onmessage = (e) => {
      const frame = new Uint8Array(e.data);
      this.recvChain = this.recvChain
        .then(() => this.decrypt(frame))
        .then((m) => { this.lastHeard = Date.now(); this.onMessage(m); })
        .catch(() => this.close());
    };
    link.onclose = () => this.close();

    let pingId = 0;
    this.pinger = setInterval(() => {
      if (Date.now() - this.lastHeard > 6000) { this.close(); return; }
      this.send({ type: 'ping', id: ++pingId });
    }, 2000);
  }

  async decrypt(frame) {
    const plain = await subtle.decrypt({ name: 'AES-GCM', iv: gcmNonce(this.recvCounter++), tagLength: 128 }, this.recvKey, frame);
    return JSON.parse(dec.decode(plain));
  }

  /** Encrypts and sends in order; the counter is the nonce, so order matters. */
  send(msg) {
    if (!this.open) return;
    const counter = this.sendCounter++;
    const data = utf8(JSON.stringify(msg));
    this.sendChain = this.sendChain
      .then(() => subtle.encrypt({ name: 'AES-GCM', iv: gcmNonce(counter), tagLength: 128 }, this.sendKey, data))
      .then((ct) => { if (this.open) this.link.ws.send(ct); })
      .catch(() => this.close());
  }

  get buffered() { return this.link?.ws.bufferedAmount ?? 0; }

  close(clean = false) {
    if (clean && this.open) this.send({ type: 'bye' });
    const wasOpen = this.open || this.link;
    this.open = false;
    clearInterval(this.pinger);
    if (this.link) {
      const link = this.link;
      this.link = null;
      if (clean) this.sendChain.finally(() => link.close()); else link.close();
    }
    if (wasOpen) this.onClose?.();
  }
}

// ================================================================= app state and screens

let session = null;
let pairing = null;
let reconnectTimer = 0;
let retryDelay = 1000;

function showStart(text, { intro = false, code = false, retry = false } = {}) {
  $('main').hidden = true;
  $('start').hidden = false;
  $('start-text').textContent = text;
  $('pair-intro').hidden = !intro;
  $('code-form').hidden = !code;
  $('retry-button').hidden = !retry;
  document.querySelectorAll('.pc-name').forEach((e) => { e.textContent = store.pcName || 'this PC'; });
}

function showMain() {
  $('start').hidden = true;
  $('main').hidden = false;
  document.querySelectorAll('.pc-name').forEach((e) => { e.textContent = store.pcName || 'PC'; });
}

function setBanner(text) {
  $('banner').hidden = !text;
  $('banner').textContent = text || '';
  $('conn-dot').classList.toggle('on', !text);
}

let toastTimer = 0;
function toast(text) {
  $('toast').textContent = text;
  $('toast').hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { $('toast').hidden = true; }, 3000);
}

async function connect() {
  clearTimeout(reconnectTimer);
  if (session || pairing) return;
  if (!store.key) {
    showStart('Not paired yet.', { intro: true });
    return;
  }
  const s = new Session(onPcMessage, () => {
    if (session !== s) return;
    session = null;
    gestures.reset();
    setBanner('Reconnecting…');
    scheduleReconnect();
  });
  session = s;
  try {
    await s.start();
    retryDelay = 1000;
    showMain();
    setBanner('');
  } catch (e) {
    if (session === s) session = null;
    s.onClose = null;
    s.close();
    if (e instanceof NotPairedError) {
      delete store.key;
      saveStore(store);
      showStart(`${store.pcName || 'The PC'} doesn't know this browser any more. Pair again.`, { intro: true });
      return;
    }
    if ($('main').hidden) showStart("Can't reach PadLink on the PC. Is it running, and is this phone on the same Wi-Fi?", { retry: true });
    else setBanner('Reconnecting…');
    scheduleReconnect();
  }
}

function scheduleReconnect() {
  clearTimeout(reconnectTimer);
  if (document.hidden) return; // reconnects when the page is shown again
  reconnectTimer = setTimeout(connect, retryDelay);
  retryDelay = Math.min(retryDelay * 2, 8000);
}

document.addEventListener('visibilitychange', () => {
  if (document.hidden) {
    gestures.reset();
    clearTimeout(reconnectTimer);
  } else if (!session) {
    retryDelay = 1000;
    connect();
  }
});

// ---------------------------------------------------------------- pairing screen

$('pair-button').onclick = async () => {
  $('pair-button').disabled = true;
  showStart('Starting…', { intro: false });
  const flow = pairing = new PairingFlow();
  try {
    await flow.begin();
    // Cancelled on the PC (or timed out) while the code is being typed.
    flow.failed.then((m) => {
      if (pairing !== flow || m.type === 'pair_ok') return;
      pairing = null;
      flow.link.close();
      showStart('Pairing was cancelled on the PC, or took too long.', { intro: true });
    });
    showStart(`Pair with ${pairing.pcName}`, { code: true });
    $('code-input').value = '';
    $('code-error').hidden = true;
    $('code-submit').disabled = true;
    $('code-input').focus();
  } catch (e) {
    pairing?.cancel();
    pairing = null;
    showStart(e.message || "Couldn't start pairing.", { intro: true });
  } finally {
    $('pair-button').disabled = false;
  }
};

$('code-input').oninput = () => {
  const v = $('code-input').value.replace(/\D/g, '').slice(0, 6);
  $('code-input').value = v;
  $('code-submit').disabled = v.length !== 6;
};

$('code-form').onsubmit = async (e) => {
  e.preventDefault();
  const flow = pairing;
  if (!flow) return;
  $('code-submit').disabled = true;
  try {
    const ok = await flow.submit($('code-input').value);
    if (!ok) {
      const left = flow.attemptsLeft;
      $('code-error').textContent = `That code doesn't match. ${left} ${left === 1 ? 'try' : 'tries'} left.`;
      $('code-error').hidden = false;
      $('code-input').value = '';
      $('code-input').focus();
      return;
    }
    pairing = null;
    showStart('Paired. Connecting…');
    connect();
  } catch (err) {
    pairing = null;
    showStart(err.message, { intro: true });
  }
};

$('code-cancel').onclick = () => {
  pairing?.cancel();
  pairing = null;
  showStart('Pairing cancelled.', { intro: true });
};

$('retry-button').onclick = () => {
  retryDelay = 1000;
  showStart('Connecting…');
  connect();
};

// ================================================================= messages from the PC

function onPcMessage(m) {
  switch (m.type) {
    case 'volume':
      if (!m.available) { $('volume-value').textContent = '–'; break; }
      if (!volumeDragging) $('volume').value = m.level;
      $('volume-value').textContent = m.level;
      setIcon($('mute-button'), m.muted ? 'volume_off' : 'volume_up');
      break;
    case 'now_playing':
      $('np-title').textContent = m.title || 'Nothing playing';
      $('np-artist').textContent = [m.artist, m.app].filter(Boolean).join(' · ');
      setIcon($('play-button'), m.playing ? 'pause' : 'play');
      break;
    case 'active_window':
      $('active-app').textContent = m.app || m.title || '';
      break;
    case 'power_refused':
      toast('Power controls are turned off on the PC (tray menu).');
      break;
    default:
      break; // pong, app switcher and clipboard messages aren't used here
  }
}

// ================================================================= sending input

// Moves and scrolls waiting to go out are merged, so a slow network sends fewer, bigger steps.
let pendingMove = [0, 0];
let pendingScroll = [0, 0];
let flushQueued = false;

function flushMotion() {
  flushQueued = false;
  if (!session?.open) { pendingMove = [0, 0]; pendingScroll = [0, 0]; return; }
  if (session.buffered > 8192) { queueFlush(); return; }
  if (pendingMove[0] || pendingMove[1]) {
    session.send({ type: 'move', dx: pendingMove[0], dy: pendingMove[1] });
    pendingMove = [0, 0];
  }
  if (pendingScroll[0] || pendingScroll[1]) {
    session.send({ type: 'scroll', dx: pendingScroll[0], dy: pendingScroll[1] });
    pendingScroll = [0, 0];
  }
}
function queueFlush() {
  if (flushQueued) return;
  flushQueued = true;
  requestAnimationFrame(flushMotion);
}

function send(msg) {
  if (!session?.open) return;
  flushMotion(); // keep clicks in order with the moves before them
  session.send(msg);
}

function buzz() { if (settings.vibrate) navigator.vibrate?.(12); }

const output = {
  move(dx, dy) { pendingMove[0] += dx; pendingMove[1] += dy; queueFlush(); },
  scroll(dx, dy) { pendingScroll[0] += dx; pendingScroll[1] += dy; queueFlush(); },
  click(button) { buzz(); send({ type: 'click', button }); },
  button(button, down) { if (down) buzz(); send({ type: 'button', button, down }); },
};

// ================================================================= trackpad gestures
// A port of TrackpadGestures.kt: same rules and numbers. Coordinates are CSS pixels (≈ dp).

const SLOP = 6, TAP_MS = 250, TWO_FINGER_TAP_MS = 350, TAP_DRAG_WINDOW_MS = 300, TAP_DRAG_RADIUS = 40;
const ACCELERATION = 1.2, MAX_ACCEL_SPEED = 2.5, WHEEL_PER_DP = 3;

const gestures = {
  active: false, prev: new Map(), maxPointers: 0, travel: 0, moved: false, tapDrag: false, dragging: false,
  pendingX: 0, pendingY: 0, startTime: 0, lastTime: 0,
  lastTapUp: -1e9, lastTapX: 0, lastTapY: 0, remX: 0, remY: 0, remSX: 0, remSY: 0,

  frame(t, pointers) {
    if (!this.active) { if (pointers.size) this.start(t, pointers); return; }
    if (!pointers.size) { this.end(t); return; }
    this.maxPointers = Math.max(this.maxPointers, pointers.size);
    const common = [...pointers].filter(([id]) => this.prev.has(id));
    if (common.length) {
      let dx = 0, dy = 0;
      for (const [id, p] of common) { dx += p.x - this.prev.get(id).x; dy += p.y - this.prev.get(id).y; }
      dx /= common.length; dy /= common.length;
      const dt = Math.max(1, t - this.lastTime);
      this.travel += Math.hypot(dx, dy);
      if (this.maxPointers >= 2) {
        if (pointers.size >= 2 && (this.moved || this.travel > SLOP)) { this.moved = true; this.scroll(dx, dy); }
      } else if (this.moved) {
        this.move(dx, dy, dt);
      } else {
        this.pendingX += dx; this.pendingY += dy;
        if (this.travel > SLOP) {
          this.moved = true;
          if (this.tapDrag) { this.dragging = true; output.button('left', true); }
          this.move(this.pendingX, this.pendingY, dt);
        }
      }
    }
    this.prev = new Map([...pointers].map(([id, p]) => [id, { ...p }]));
    this.lastTime = t;
  },

  start(t, pointers) {
    Object.assign(this, { active: true, startTime: t, lastTime: t, maxPointers: pointers.size, travel: 0,
      moved: false, dragging: false, pendingX: 0, pendingY: 0 });
    this.prev = new Map([...pointers].map(([id, p]) => [id, { ...p }]));
    const p = pointers.values().next().value;
    this.tapDrag = pointers.size === 1 && t - this.lastTapUp <= TAP_DRAG_WINDOW_MS &&
      Math.hypot(p.x - this.lastTapX, p.y - this.lastTapY) <= TAP_DRAG_RADIUS;
  },

  end(t) {
    this.active = false;
    const duration = t - this.startTime;
    if (this.dragging) {
      this.dragging = false;
      output.button('left', false);
    } else if (!this.moved) {
      if (this.maxPointers >= 2 && duration <= TWO_FINGER_TAP_MS) {
        output.click('right');
      } else if (this.maxPointers === 1 && duration <= TAP_MS) {
        output.click('left');
        this.lastTapUp = this.tapDrag ? -1e9 : t; // the 2nd tap of a double tap doesn't arm a drag
        const p = this.prev.values().next().value;
        if (p) { this.lastTapX = p.x; this.lastTapY = p.y; }
      }
    }
    this.prev = new Map();
    this.remSX = 0; this.remSY = 0;
  },

  reset() {
    if (this.dragging) output.button('left', false);
    this.active = false;
    this.dragging = false;
    this.prev = new Map();
    pads.clear();
  },

  move(dx, dy, dt) {
    const speed = Math.hypot(dx, dy) / dt;
    const gain = settings.speed * (1 + ACCELERATION * Math.min(speed, MAX_ACCEL_SPEED));
    const fx = dx * gain + this.remX, fy = dy * gain + this.remY;
    const ix = Math.trunc(fx), iy = Math.trunc(fy);
    this.remX = fx - ix; this.remY = fy - iy;
    if (ix || iy) output.move(ix, iy);
  },

  scroll(dx, dy) {
    const dir = settings.natural ? 1 : -1;
    let fy = dir * dy * WHEEL_PER_DP * settings.scroll + this.remSY;
    let fx = -dir * dx * WHEEL_PER_DP * settings.scroll + this.remSX;
    if (Math.abs(fy) > Math.abs(fx) * 2) fx = 0; else if (Math.abs(fx) > Math.abs(fy) * 2) fy = 0;
    const ix = Math.round(fx), iy = Math.round(fy);
    this.remSX = fx - ix; this.remSY = fy - iy;
    if (ix || iy) output.scroll(ix, iy);
  },
};

const pad = $('pad');
const pads = new Map(); // pointerId -> {x, y}
function padEvent(e) {
  e.preventDefault();
  if (e.type === 'pointerdown') {
    try { pad.setPointerCapture(e.pointerId); } catch { /* pointer already gone */ }
    pad.classList.add('used');
  }
  if (e.type === 'pointerup' || e.type === 'pointercancel') pads.delete(e.pointerId);
  else if (e.type === 'pointerdown' || pads.has(e.pointerId)) pads.set(e.pointerId, { x: e.clientX, y: e.clientY });
  gestures.frame(e.timeStamp, pads);
}
for (const type of ['pointerdown', 'pointermove', 'pointerup', 'pointercancel']) pad.addEventListener(type, padEvent);
pad.addEventListener('contextmenu', (e) => e.preventDefault());

// Left / middle / right: held while pressed, so they can drag too.
for (const b of document.querySelectorAll('#mouse-buttons button')) {
  const button = b.dataset.button;
  b.addEventListener('pointerdown', (e) => {
    e.preventDefault();
    try { b.setPointerCapture(e.pointerId); } catch { /* pointer already gone */ }
    b.classList.add('held');
    output.button(button, true);
  });
  const up = (e) => {
    if (!b.classList.contains('held')) return;
    e.preventDefault();
    b.classList.remove('held');
    output.button(button, false);
  };
  b.addEventListener('pointerup', up);
  b.addEventListener('pointercancel', up);
  b.addEventListener('contextmenu', (e) => e.preventDefault());
}

// ================================================================= keyboard

const kbd = $('kbd');
const mods = new Set();
// One invisible character stays in front of the cursor, so Backspace always has something to delete.
const SENTINEL = '​';
let lastValue = SENTINEL;
let composing = false;

function resetCapture() {
  kbd.value = SENTINEL;
  lastValue = SENTINEL;
  kbd.setSelectionRange(1, 1);
}

function takeMods() {
  const list = [...mods];
  mods.clear();
  document.querySelectorAll('[data-mod]').forEach((b) => b.classList.remove('on'));
  return list;
}

function sendKey(key, extraMods = []) {
  const list = [...new Set([...takeMods(), ...extraMods])];
  send(list.length ? { type: 'key', key, mods: list } : { type: 'key', key });
}

function sendText(text) {
  if (!text) return;
  if (mods.size) {
    // Ctrl+C and friends: each character becomes a key press with the modifiers held.
    const list = takeMods();
    for (const ch of text) send({ type: 'key', key: ch === '\n' ? 'enter' : ch === ' ' ? 'space' : ch.toLowerCase(), mods: list });
    return;
  }
  send({ type: 'text', text });
}

// The keyboard keeps replacing the word being typed (suggestions, autocorrect, swipe, voice), so
// each change is sent as the difference: backspaces for what changed at the end, then the new text.
function onCaptureChanged() {
  const now = kbd.value;
  if (now === lastValue) return;
  let common = 0;
  const max = Math.min(now.length, lastValue.length);
  while (common < max && now[common] === lastValue[common]) common++;
  const removed = [...lastValue.slice(common)].length;
  for (let i = 0; i < removed; i++) send({ type: 'key', key: 'backspace' });
  sendText(now.slice(common).replaceAll(SENTINEL, ''));
  lastValue = now;
  if (!composing && (!now.startsWith(SENTINEL) || now.length > 300 || now.endsWith('\n'))) resetCapture();
}

kbd.addEventListener('input', onCaptureChanged);
kbd.addEventListener('compositionstart', () => { composing = true; });
kbd.addEventListener('compositionend', () => { composing = false; onCaptureChanged(); });
kbd.addEventListener('keydown', (e) => {
  // Keys that don't type anything (hardware keyboards, mostly).
  const named = { Escape: 'escape', Tab: 'tab', ArrowLeft: 'left', ArrowRight: 'right', ArrowUp: 'up', ArrowDown: 'down',
    Delete: 'delete', Home: 'home', End: 'end', PageUp: 'pageup', PageDown: 'pagedown' }[e.key];
  if (named) {
    e.preventDefault();
    sendKey(named);
  } else if (e.key === 'Backspace' && kbd.value === SENTINEL) {
    // Nothing in front of the cursor to delete; send it anyway.
    e.preventDefault();
    sendKey('backspace');
  }
});
kbd.addEventListener('blur', () => setKeyboard(false, true));

function setKeyboard(open, fromBlur = false) {
  document.body.classList.toggle('kbd-open', open);
  $('keybar').hidden = !open;
  $('kbd-close').hidden = !open;
  if (open) {
    resetCapture();
    kbd.focus();
  } else if (!fromBlur) {
    kbd.blur();
  }
  if (!open) takeMods();
}

$('kbd-close').onclick = () => setKeyboard(false);

// Keybar buttons act on pointerdown and keep the focus, so the phone keyboard stays open.
function keepFocus(el, action) {
  el.addEventListener('pointerdown', (e) => { e.preventDefault(); action(); });
  el.addEventListener('click', (e) => e.preventDefault());
}
for (const b of document.querySelectorAll('#keybar [data-key]')) keepFocus(b, () => { buzz(); sendKey(b.dataset.key); });
for (const b of document.querySelectorAll('[data-mod]')) {
  keepFocus(b, () => {
    const m = b.dataset.mod;
    if (mods.has(m)) mods.delete(m); else mods.add(m);
    b.classList.toggle('on', mods.has(m));
  });
}

// ================================================================= tabs and panels

function selectTab(name) {
  const pane = name === 'keyboard' ? 'trackpad' : name;
  document.querySelectorAll('.pane').forEach((p) => { p.hidden = p.dataset.pane !== pane; });
  document.querySelectorAll('#tabs button').forEach((b) => b.classList.toggle('active', b.dataset.tab === pane));
  if (name === 'keyboard') setKeyboard(true);
}
for (const b of document.querySelectorAll('#tabs button')) b.onclick = () => selectTab(b.dataset.tab);

for (const b of document.querySelectorAll('.pane [data-key]')) {
  b.onclick = () => { buzz(); send({ type: 'key', key: b.dataset.key, ...(b.dataset.mods ? { mods: b.dataset.mods.split(',') } : {}) }); };
}
for (const b of document.querySelectorAll('[data-media]')) b.onclick = () => { buzz(); send({ type: 'media', action: b.dataset.media }); };
for (const b of document.querySelectorAll('[data-power]')) {
  b.onclick = () => {
    if (b.dataset.confirm && !confirm(b.dataset.confirm)) return;
    buzz();
    send({ type: 'power', action: b.dataset.power });
  };
}

let volumeDragging = false;
let volumeTimer = 0;
const volume = $('volume');
volume.addEventListener('pointerdown', () => { volumeDragging = true; });
volume.addEventListener('pointerup', () => { volumeDragging = false; });
volume.addEventListener('input', () => {
  $('volume-value').textContent = volume.value;
  clearTimeout(volumeTimer); // only the latest level matters
  volumeTimer = setTimeout(() => send({ type: 'volume_set', level: Number(volume.value) }), 40);
});

// ================================================================= settings sheet

function openSettings() {
  $('set-speed').value = settings.speed;
  $('set-scroll').value = settings.scroll;
  $('set-natural').checked = settings.natural;
  $('set-vibrate').checked = settings.vibrate;
  $('sheet-backdrop').hidden = false;
}
$('menu-button').onclick = openSettings;
$('sheet-close').onclick = () => { $('sheet-backdrop').hidden = true; };
$('sheet-backdrop').onclick = (e) => { if (e.target === $('sheet-backdrop')) $('sheet-backdrop').hidden = true; };
$('set-speed').oninput = (e) => { settings.speed = Number(e.target.value); saveSettings(); };
$('set-scroll').oninput = (e) => { settings.scroll = Number(e.target.value); saveSettings(); };
$('set-natural').onchange = (e) => { settings.natural = e.target.checked; saveSettings(); };
$('set-vibrate').onchange = (e) => { settings.vibrate = e.target.checked; saveSettings(); };
$('unpair-button').onclick = () => {
  if (!confirm(`Unpair this browser from ${store.pcName || 'the PC'}? You can forget it on the PC too, from the tray menu.`)) return;
  $('sheet-backdrop').hidden = true;
  delete store.key;
  saveStore(store);
  const s = session;
  session = null;
  s?.close(true);
  showStart('Unpaired.', { intro: true });
};

// ================================================================= icons (Material Symbols paths)

const ICONS = {
  mouse: 'M13 1.07V9h7c0-4.08-3.05-7.44-7-7.93zM4 15c0 4.42 3.58 8 8 8s8-3.58 8-8v-4H4v4zm7-13.93C7.05 1.56 4 4.92 4 9h7V1.07z',
  keyboard: 'M20 5H4c-1.1 0-1.99.9-1.99 2L2 17c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm-9 3h2v2h-2V8zm0 3h2v2h-2v-2zM8 8h2v2H8V8zm0 3h2v2H8v-2zm-1 2H5v-2h2v2zm0-3H5V8h2v2zm9 7H8v-2h8v2zm0-4h-2v-2h2v2zm0-3h-2V8h2v2zm3 3h-2v-2h2v2zm0-3h-2V8h2v2z',
  keyboard_hide: 'M20 3H4c-1.1 0-1.99.9-1.99 2L2 15c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-9 3h2v2h-2V6zm0 3h2v2h-2V9zM8 6h2v2H8V6zm0 3h2v2H8V9zm-1 2H5V9h2v2zm0-3H5V6h2v2zm9 7H8v-2h8v2zm0-4h-2V9h2v2zm0-3h-2V6h2v2zm3 3h-2V9h2v2zm0-3h-2V6h2v2zm-7 15l4-4H8l4 4z',
  music: 'M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z',
  slides: 'M10 8v8l5-4-5-4zm9-5H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm0 16H5V5h14v14z',
  power: 'M13 3h-2v10h2V3zm4.83 2.17l-1.42 1.42C17.99 7.86 19 9.81 19 12c0 3.87-3.13 7-7 7s-7-3.13-7-7c0-2.19 1.01-4.14 2.58-5.42L6.17 5.17C4.23 6.82 3 9.26 3 12c0 4.97 4.03 9 9 9s9-4.03 9-9c0-2.74-1.23-5.18-3.17-6.83z',
  more: 'M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z',
  play: 'M8 5v14l11-7z',
  pause: 'M6 19h4V5H6v14zm8-14v14h4V5h-4z',
  next: 'M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z',
  previous: 'M6 6h2v12H6zm3.5 6l8.5 6V6z',
  volume_up: 'M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z',
  volume_down: 'M18.5 12c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM5 9v6h4l5 5V4L9 9H5z',
  volume_off: 'M16.5 12c0-1.77-1.02-3.29-2.5-4.03v2.21l2.45 2.45c.03-.2.05-.41.05-.63zm2.5 0c0 .94-.2 1.82-.54 2.64l1.51 1.51C20.63 14.91 21 13.5 21 12c0-4.28-2.99-7.86-7-8.77v2.06c2.89.86 5 3.54 5 6.71zM4.27 3L3 4.27 7.73 9H3v6h4l5 5v-6.73l4.25 4.25c-.67.52-1.42.93-2.25 1.18v2.06c1.38-.31 2.63-.95 3.69-1.81L19.73 21 21 19.73l-9-9L4.27 3zM12 4L9.91 6.09 12 8.18V4z',
  lock: 'M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z',
};

function setIcon(el, name) {
  const path = ICONS[name];
  if (!path) return;
  let svg = el.querySelector(':scope > svg.icon');
  if (!svg) {
    svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('class', 'icon');
    svg.appendChild(document.createElementNS('http://www.w3.org/2000/svg', 'path'));
    el.prepend(svg);
  }
  svg.firstChild.setAttribute('d', path);
}
document.querySelectorAll('[data-icon]').forEach((el) => setIcon(el, el.dataset.icon));

// ================================================================= layout

// Fit the visible area (above the phone keyboard), also where the browser doesn't resize the page.
function fitViewport() {
  const h = window.visualViewport?.height ?? window.innerHeight;
  document.documentElement.style.setProperty('--vh', `${h}px`);
  window.scrollTo(0, 0);
}
window.visualViewport?.addEventListener('resize', fitViewport);
window.addEventListener('resize', fitViewport);
fitViewport();

// ================================================================= go

if (!window.isSecureContext || !crypto.subtle) {
  showStart('This page needs HTTPS. Open it with the https:// address the PC shows.');
} else {
  window.addEventListener('pagehide', () => session?.close(true));
  connect();
}
