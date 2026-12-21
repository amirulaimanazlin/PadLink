// PadLink web version: the connection. Served by the PadLink app on the PC; talks to it over a
// WebSocket with the same pairing and encrypted-session protocol as the Android app
// (docs/PROTOCOL.md), one frame per WebSocket message. Every crypto formula here must match
// CryptoUtil.cs byte for byte. app.js (loaded after this) is the user interface.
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
function b64(bytes) {
  // In slices: String.fromCharCode(...big) overflows the stack.
  let s = '';
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(s);
}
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

function loadStore() {
  try { return JSON.parse(localStorage.getItem(STORE)) || {}; } catch { return {}; }
}
function saveStore(s) { localStorage.setItem(STORE, JSON.stringify(s)); }

const store = loadStore();
if (!store.deviceId) {
  store.deviceId = 'web-' + hex(random(16));
  saveStore(store);
}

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

/**
 * An encrypted session with the PC. `channel: 'audio'` makes it the separate sound connection
 * (phone as mic / speaker), whose frames are sound (first byte 1 or 2) as well as JSON.
 */
class Session {
  constructor(onMessage, onClose, { channel = null, onBinary = null } = {}) {
    this.onMessage = onMessage;
    this.onClose = onClose;
    this.onBinary = onBinary;
    this.channel = channel;
    this.sendChain = Promise.resolve();
    this.recvChain = Promise.resolve();
    this.sendCounter = 0;
    this.recvCounter = 0;
    this.lastHeard = Date.now();
    this.open = false;
    this.latencyMs = null;
  }

  async start() {
    const pairKey = unb64(store.key);
    const link = this.link = await Link.open(wsUrl());
    const nP = random(16);
    link.sendJson({ type: 'hello', v: 1, deviceId: store.deviceId, nonce: b64(nP), ...(this.channel ? { channel: this.channel } : {}) });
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

    const ready = JSON.parse(dec.decode(await this.decrypt(await link.read())));
    if (ready.type !== 'ready') throw new Error('Unexpected answer from the PC.');
    if (!this.channel) {
      store.pcName = ready.pcName;
      saveStore(store);
    }

    this.open = true;
    link.ws.onmessage = (e) => {
      const frame = new Uint8Array(e.data);
      this.recvChain = this.recvChain
        .then(() => this.decrypt(frame))
        .then((plain) => {
          this.lastHeard = Date.now();
          if (plain[0] === 0x7b) { // '{'
            const m = JSON.parse(dec.decode(plain));
            if (m.type === 'pong' && m.id === this.pingId) this.latencyMs = Date.now() - this.pingAt;
            this.onMessage(m);
          } else {
            this.onBinary?.(plain);
          }
        })
        .catch(() => this.close());
    };
    link.onclose = () => this.close();

    this.pingId = 0;
    this.pinger = setInterval(() => {
      if (Date.now() - this.lastHeard > 6000) { this.close(); return; }
      this.pingAt = Date.now();
      this.send({ type: 'ping', id: ++this.pingId });
    }, 2000);
  }

  async decrypt(frame) {
    return new Uint8Array(await subtle.decrypt({ name: 'AES-GCM', iv: gcmNonce(this.recvCounter++), tagLength: 128 }, this.recvKey, frame));
  }

  send(msg) { this.sendBytes(utf8(JSON.stringify(msg))); }

  /** Encrypts and sends in order; the counter is the nonce, so order matters. */
  sendBytes(data) {
    if (!this.open) return;
    const counter = this.sendCounter++;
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

// ================================================================= phone as mic / speaker

const MIC_FRAME = 1;
const SPEAKER_FRAME = 2;

/**
 * The browser as the PC's microphone and/or speaker, over its own encrypted connection, like the
 * app's AudioLink.kt. Sound is played and recorded by audio-worklet.js. Works while this page is
 * open; browsers stop it when the page is closed or put away for long.
 */
const audioLink = {
  state: { mic: false, speaker: false, connected: false, micState: 'off', speakerState: 'off', micDevice: '', speakerDevice: '', error: null, cableSetup: '', cableError: '' },
  onChange: () => {},
  session: null,
  context: null,
  player: null,
  recorder: null,
  stream: null,
  retry: 0,

  get active() { return this.state.mic || this.state.speaker; },

  update(changes) {
    Object.assign(this.state, changes);
    this.onChange(this.state);
  },

  /** Turns the mic / speaker on or off. Call from a tap: browsers only start sound after one. */
  async set(mic, speaker) {
    // As in the app: like a speakerphone call, with the browser's echo cancelling and noise
    // suppression (the level is evened out by audio-worklet.js).
    if (mic && !this.stream) {
      this.stopMic();
      try {
        this.stream = await navigator.mediaDevices.getUserMedia({
          audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: false, channelCount: 1 },
        });
      } catch {
        this.update({ error: 'The browser didn\'t allow the microphone. Allow it for this page and try again.' });
        mic = false;
      }
    }
    if (!mic) this.stopMic();
    this.update({ mic, speaker, micState: mic ? 'waiting' : 'off', speakerState: speaker ? 'waiting' : 'off', error: mic || speaker ? this.state.error : null });
    await this.restart();
  },

  async ensureContext() {
    if (!this.context) {
      this.context = new AudioContext({ sampleRate: 48000, latencyHint: 'interactive' });
      await this.context.audioWorklet.addModule('/audio-worklet.js');
    }
    if (this.context.state === 'suspended') await this.context.resume();
    return this.context;
  },

  async restart() {
    clearTimeout(this.retryTimer);
    this.stopSession();
    if (!this.active || !store.key) { this.stopSound(); return; }
    const ctx = await this.ensureContext();

    if (this.state.speaker && !this.player) {
      this.player = new AudioWorkletNode(ctx, 'padlink-player', { outputChannelCount: [2] });
      this.player.connect(ctx.destination);
    } else if (!this.state.speaker && this.player) {
      this.player.disconnect();
      this.player = null;
    }
    if (this.state.mic && this.stream && !this.recorder) {
      this.recorder = new AudioWorkletNode(ctx, 'padlink-mic', { numberOfOutputs: 0 });
      this.micSource = ctx.createMediaStreamSource(this.stream);
      this.micSource.connect(this.recorder);
      this.recorder.port.onmessage = (e) => {
        const pcm = new Uint8Array(e.data);
        const frame = new Uint8Array(pcm.length + 1);
        frame[0] = MIC_FRAME;
        frame.set(pcm, 1);
        this.session?.sendBytes(frame);
      };
    } else if (!this.state.mic && this.recorder) {
      this.micSource?.disconnect();
      this.recorder.disconnect();
      this.recorder = null;
      this.micSource = null;
    }

    const s = new Session((m) => this.onJson(m), () => {
      if (this.session !== s) return;
      this.session = null;
      this.update({ connected: false, error: `Reconnecting to ${store.pcName || 'the PC'}…` });
      this.retryTimer = setTimeout(() => this.restart(), Math.min(1000 * 2 ** this.retry++, 8000));
    }, {
      channel: 'audio',
      onBinary: (frame) => {
        if (frame[0] === SPEAKER_FRAME && this.player) {
          // The 16-bit samples, copied out (the worklet takes the buffer).
          const pcm = frame.slice(1, 1 + ((frame.length - 1) & ~3)).buffer;
          this.player.port.postMessage(pcm, [pcm]);
        }
      },
    });
    this.session = s;
    try {
      await s.start();
      if (this.session !== s) return;
      this.retry = 0;
      s.send({ type: 'audio_start', mic: this.state.mic, speaker: this.state.speaker });
      this.update({ connected: true, error: null });
    } catch {
      if (this.session === s) {
        s.onClose = null;
        s.close();
        this.session = null;
        this.update({ connected: false, error: `Reconnecting to ${store.pcName || 'the PC'}…` });
        this.retryTimer = setTimeout(() => this.restart(), Math.min(1000 * 2 ** this.retry++, 8000));
      }
    }
  },

  onJson(m) {
    if (m.type !== 'audio_status') return;
    const side = (s) => (['on', 'no_cable', 'error'].includes(s) ? s : 'off');
    this.update({
      micState: side(m.mic), speakerState: side(m.speaker),
      micDevice: String(m.micDevice || '').slice(0, 120), micDefault: !!m.micDefault, speakerDevice: String(m.speakerDevice || '').slice(0, 120),
      error: String(m.error || '').slice(0, 200) || null,
      cableSetup: String(m.cableSetup || '').slice(0, 20), cableError: String(m.cableError || '').slice(0, 300),
    });
  },

  /** Closes the microphone and its recorder (a new one is made by restart()). */
  stopMic() {
    this.micSource?.disconnect();
    this.recorder?.disconnect();
    this.recorder = null;
    this.micSource = null;
    this.stream?.getTracks().forEach((t) => t.stop());
    this.stream = null;
  },

  requestCableSetup() { this.session?.send({ type: 'audio_setup' }); },

  stopSession() {
    const s = this.session;
    this.session = null;
    if (s) { s.onClose = null; s.close(true); }
  },

  stopSound() {
    this.player?.disconnect();
    this.player = null;
    this.micSource?.disconnect();
    this.recorder?.disconnect();
    this.recorder = null;
    this.micSource = null;
    this.stream?.getTracks().forEach((t) => t.stop());
    this.stream = null;
    if (this.context) { this.context.close(); this.context = null; }
  },

  /** Turns everything off (unpaired, or the page is going away). */
  stop() {
    clearTimeout(this.retryTimer);
    this.stopSession();
    this.stopSound();
    this.update({ mic: false, speaker: false, connected: false, micState: 'off', speakerState: 'off', error: null });
  },
};
