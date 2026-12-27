// PadLink web version: the user interface, the same pages as the Android app (Mouse, Keys, Media,
// Discord, Slides, Screen, Apps, Power, Clipboard, Settings). core.js has the connection.
'use strict';

// ================================================================= icons (Material Symbols paths)

const ICONS = {
  mouse: 'M13 1.07V9h7c0-4.08-3.05-7.44-7-7.93zM4 15c0 4.42 3.58 8 8 8s8-3.58 8-8v-4H4v4zm7-13.93C7.05 1.56 4 4.92 4 9h7V1.07z',
  keyboard: 'M20 5H4c-1.1 0-1.99.9-1.99 2L2 17c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm-9 3h2v2h-2V8zm0 3h2v2h-2v-2zM8 8h2v2H8V8zm0 3h2v2H8v-2zm-1 2H5v-2h2v2zm0-3H5V8h2v2zm9 7H8v-2h8v2zm0-4h-2v-2h2v2zm0-3h-2V8h2v2zm3 3h-2v-2h2v2zm0-3h-2V8h2v2z',
  keyboard_hide: 'M20 3H4c-1.1 0-1.99.9-1.99 2L2 15c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-9 3h2v2h-2V6zm0 3h2v2h-2V9zM8 6h2v2H8V6zm0 3h2v2H8V9zm-1 2H5V9h2v2zm0-3H5V6h2v2zm9 7H8v-2h8v2zm0-4h-2V9h2v2zm0-3h-2V6h2v2zm3 3h-2V9h2v2zm0-3h-2V6h2v2zm-7 15l4-4H8l4 4z',
  music: 'M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z',
  slides: 'M10 8v8l5-4-5-4zm9-5H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm0 16H5V5h14v14z',
  power: 'M13 3h-2v10h2V3zm4.83 2.17l-1.42 1.42C17.99 7.86 19 9.81 19 12c0 3.87-3.13 7-7 7s-7-3.13-7-7c0-2.19 1.01-4.14 2.58-5.42L6.17 5.17C4.23 6.82 3 9.26 3 12c0 4.97 4.03 9 9 9s9-4.03 9-9c0-2.74-1.23-5.18-3.17-6.83z',
  play: 'M8 5v14l11-7z',
  pause: 'M6 19h4V5H6v14zm8-14v14h4V5h-4z',
  next: 'M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z',
  previous: 'M6 6h2v12H6zm3.5 6l8.5 6V6z',
  replay: 'M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 3.58 8 8 8s8-3.58 8-8-3.58-8-8-8z',
  forward: 'M12 5V1l5 5-5 5V7c-3.31 0-6 2.69-6 6s2.69 6 6 6 6-2.69 6-6h2c0 4.42-3.58 8-8 8s-8-3.58-8-8 3.58-8 8-8z',
  volume_up: 'M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z',
  volume_off: 'M16.5 12c0-1.77-1.02-3.29-2.5-4.03v2.21l2.45 2.45c.03-.2.05-.41.05-.63zm2.5 0c0 .94-.2 1.82-.54 2.64l1.51 1.51C20.63 14.91 21 13.5 21 12c0-4.28-2.99-7.86-7-8.77v2.06c2.89.86 5 3.54 5 6.71zM4.27 3L3 4.27 7.73 9H3v6h4l5 5v-6.73l4.25 4.25c-.67.52-1.42.93-2.25 1.18v2.06c1.38-.31 2.63-.95 3.69-1.81L19.73 21 21 19.73l-9-9L4.27 3zM12 4L9.91 6.09 12 8.18V4z',
  add: 'M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z',
  remove: 'M19 13H5v-2h14v2z',
  lock: 'M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z',
  sleep: 'M12.34 2.02C6.59 1.82 2 6.42 2 12c0 5.52 4.48 10 10 10 3.71 0 6.93-2.02 8.66-5.02-7.51-.25-12.09-8.43-8.32-14.96z',
  monitor: 'M21 2H3c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h7v2H8v2h8v-2h-2v-2h7c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm0 14H3V4h18v12z',
  logout: 'M17 7l-1.41 1.41L18.17 11H8v2h10.17l-2.58 2.58L17 17l5-5zM4 5h8V3H4c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h8v-2H4V5z',
  restart: 'M12 5V2L8 6l4 4V7c3.31 0 6 2.69 6 6 0 2.97-2.17 5.43-5 5.91v2.02c3.95-.49 7-3.85 7-7.93 0-4.42-3.58-8-8-8zm-6 8c0-1.65.67-3.15 1.76-4.24L6.34 7.34C4.9 8.79 4 10.79 4 13c0 4.08 3.05 7.44 7 7.93v-2.02c-2.83-.48-5-2.94-5-5.91z',
  settings: 'M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z',
  clipboard: 'M19 2h-4.18C14.4.84 13.3 0 12 0c-1.3 0-2.4.84-2.82 2H5c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-7 0c.55 0 1 .45 1 1s-.45 1-1 1-1-.45-1-1 .45-1 1-1zm7 18H5V4h2v3h10V4h2v16z',
  apps: 'M4 8h4V4H4v4zm6 12h4v-4h-4v4zm-6 0h4v-4H4v4zm0-6h4v-4H4v4zm6 0h4v-4h-4v4zm6-10v4h4V4h-4zm-6 4h4V4h-4v4zm6 6h4v-4h-4v4zm0 6h4v-4h-4v4z',
  close: 'M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z',
  minimize: 'M6 19h12v2H6z',
  refresh: 'M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z',
  arrow_back: 'M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z',
  arrow_forward: 'M12 4l-1.41 1.41L16.17 11H4v2h12.17l-5.58 5.59L12 20l8-8z',
  expand_less: 'M12 8l-6 6 1.41 1.41L12 10.83l4.59 4.58L18 14z',
  expand_more: 'M16.59 8.59L12 13.17 7.41 8.59 6 10l6 6 6-6z',
  chevron_left: 'M15.41 7.41L14 6l-6 6 6 6 1.41-1.41L10.83 12z',
  chevron_right: 'M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z',
  lyrics: 'M14 17H4v2h10v-2zm6-8H4v2h16V9zM4 15h16v-2H4v2zM4 5v2h16V5H4z',
  speaker: 'M17 2H7c-1.1 0-2 .9-2 2v16c0 1.1.9 1.99 2 1.99L17 22c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-5 2c1.1 0 2 .9 2 2s-.9 2-2 2c-1.11 0-2-.9-2-2s.89-2 2-2zm0 16c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5zm0-8c-1.66 0-3 1.34-3 3s1.34 3 3 3 3-1.34 3-3-1.34-3-3-3z',
  mic_off: 'M19 11h-1.7c0 .74-.16 1.43-.43 2.05l1.23 1.23c.56-.98.9-2.09.9-3.28zm-4.02.17c0-.06.02-.11.02-.17V5c0-1.66-1.34-3-3-3S9 3.34 9 5v.18l5.98 5.99zM4.27 3L3 4.27l6.01 6.01V11c0 1.66 1.33 3 2.99 3 .22 0 .44-.03.65-.08l1.66 1.66c-.71.33-1.5.52-2.31.52-2.76 0-5.3-2.1-5.3-5.1H5c0 3.41 2.72 6.23 6 6.72V21h2v-3.28c.91-.13 1.77-.45 2.54-.9L19.73 21 21 19.73 4.27 3z',
  headset_off: 'M12 4c3.87 0 7 3.13 7 7v2h-2.92L21 17.92V11c0-4.97-4.03-9-9-9-1.95 0-3.76.62-5.23 1.68l1.44 1.44C9.3 4.41 10.6 4 12 4zM2.27 1.72L1 3l3.33 3.32C3.49 7.68 3 9.29 3 11v7c0 1.66 1.34 3 3 3h3v-8H5v-2c0-1.17.29-2.26.79-3.22L15 17v4h3c.3 0 .59-.06.86-.14L21 23l1.27-1.27L2.27 1.72z',
  headset_mic: 'M12 1c-4.97 0-9 4.03-9 9v7c0 1.66 1.34 3 3 3h3v-8H5v-2c0-3.87 3.13-7 7-7s7 3.13 7 7v2h-4v8h4v1h-7v2h6c1.66 0 3-1.34 3-3V10c0-4.97-4.03-9-9-9z',
  call_end: 'M12 9c-1.6 0-3.15.25-4.6.72v3.1c0 .39-.23.74-.56.9-.98.49-1.87 1.12-2.66 1.85-.18.18-.43.28-.7.28-.28 0-.53-.11-.71-.29L.29 13.08c-.18-.17-.29-.42-.29-.7 0-.28.11-.53.29-.71C3.34 8.78 7.46 7 12 7s8.66 1.78 11.71 4.67c.18.18.29.43.29.71 0 .28-.11.53-.29.71l-2.48 2.48c-.18.18-.43.29-.71.29-.27 0-.52-.11-.7-.28-.79-.74-1.69-1.36-2.67-1.85-.33-.16-.56-.5-.56-.9v-3.1C15.15 9.25 13.6 9 12 9z',
  open_in_new: 'M19 19H5V5h7V3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2v-7h-2v7zM14 3v2h3.59l-9.83 9.83 1.41 1.41L19 6.41V10h2V3h-7z',
  upload: 'M9 16h6v-6h4l-7-7-7 7h4zM5 18h14v2H5z',
  download: 'M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z',
  discord: 'M20.317 4.3698a19.7913 19.7913 0 0 0-4.8851-1.5152.0741.0741 0 0 0-.0785.0371c-.211.3753-.4447.8648-.6083 1.2495-1.8447-.2762-3.68-.2762-5.4868 0-.1636-.3933-.4058-.8742-.6177-1.2495a.077.077 0 0 0-.0785-.037 19.7363 19.7363 0 0 0-4.8852 1.515.0699.0699 0 0 0-.0321.0277C.5334 9.0458-.319 13.5799.0992 18.0578a.0824.0824 0 0 0 .0312.0561c2.0528 1.5076 4.0413 2.4228 5.9929 3.0294a.0777.0777 0 0 0 .0842-.0276c.4616-.6304.8731-1.2952 1.226-1.9942a.076.076 0 0 0-.0416-.1057c-.6528-.2476-1.2743-.5495-1.8722-.8923a.077.077 0 0 1-.0076-.1277c.1258-.0943.2517-.1923.3718-.2914a.0743.0743 0 0 1 .0776-.0105c3.9278 1.7933 8.18 1.7933 12.0614 0a.0739.0739 0 0 1 .0785.0095c.1202.099.246.1981.3728.2924a.077.077 0 0 1-.0066.1276 12.2986 12.2986 0 0 1-1.873.8914.0766.0766 0 0 0-.0407.1067c.3604.698.7719 1.3628 1.225 1.9932a.076.076 0 0 0 .0842.0286c1.961-.6067 3.9495-1.5219 6.0023-3.0294a.077.077 0 0 0 .0313-.0552c.5004-5.177-.8382-9.6739-3.5485-13.6604a.061.061 0 0 0-.0312-.0286zM8.02 15.3312c-1.1825 0-2.1569-1.0857-2.1569-2.419 0-1.3332.9555-2.4189 2.157-2.4189 1.2108 0 2.1757 1.0952 2.1568 2.419 0 1.3332-.9555 2.4189-2.1569 2.4189zm7.9748 0c-1.1825 0-2.1569-1.0857-2.1569-2.419 0-1.3332.9554-2.4189 2.1569-2.4189 1.2108 0 2.1757 1.0952 2.1568 2.419 0 1.3332-.946 2.4189-2.1568 2.4189Z',
};

function setIcon(el, name) {
  const path = ICONS[name];
  if (!path) return;
  let svg = el.querySelector(':scope > svg.icon');
  if (!svg) {
    svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('class', 'icon');
    svg.setAttribute('aria-hidden', 'true');
    svg.appendChild(document.createElementNS('http://www.w3.org/2000/svg', 'path'));
    el.prepend(svg);
  }
  svg.firstChild.setAttribute('d', path);
}
document.querySelectorAll('[data-icon]').forEach((el) => setIcon(el, el.dataset.icon));

// ================================================================= settings

const SETTINGS = 'padlink.web.settings';
const DEFAULT_SENSITIVITY = 1.4;

const settings = (() => {
  let saved = {};
  try { saved = JSON.parse(localStorage.getItem(SETTINGS)) || {}; } catch { /* fresh */ }
  // Before 1.6.1 the speeds were absolute; now they're multipliers, as in the app (40–250 %).
  if (saved.speed !== undefined && saved.pointerSpeed === undefined) saved.pointerSpeed = saved.speed / DEFAULT_SENSITIVITY;
  if (saved.scroll !== undefined && saved.scrollSpeed === undefined) saved.scrollSpeed = saved.scroll;
  return Object.assign({
    pointerSpeed: 1, scrollSpeed: 1, natural: true, leftHanded: false, dragToSeek: true, vibrate: true,
    tabOrder: null, tabHidden: [], discordChannels: [],
  }, saved);
})();
const clampSpeed = (v) => Math.min(2.5, Math.max(0.4, Number(v) || 1));
settings.pointerSpeed = clampSpeed(settings.pointerSpeed);
settings.scrollSpeed = clampSpeed(settings.scrollSpeed);
const saveSettings = () => localStorage.setItem(SETTINGS, JSON.stringify(settings));

// ================================================================= what the PC told us

const status = {
  volume: null, muted: false,
  nowPlaying: null,           // for PC apps older than 1.4
  players: null,              // null until the PC sends a list
  art: new Map(),             // cover key -> data: URL (last 12)
  windows: null, appIcons: new Map(),
  discordRunning: false,
  slidesOpen: null,           // null: the PC never said (older than 1.6), so the tab stays
  audioDevices: null,
  notice: null,
};

/** A NowPlaying-like object from a `now_playing` message or a `media_players` entry. */
function nowPlayingFrom(m, receivedAt) {
  return {
    title: String(m.title || '').slice(0, 200), artist: String(m.artist || '').slice(0, 200),
    app: String(m.app || '').slice(0, 60), album: String(m.album || '').slice(0, 200),
    playing: !!m.playing, positionMs: Number.isFinite(m.positionMs) ? m.positionMs : -1,
    durationMs: Number.isFinite(m.durationMs) ? m.durationMs : -1, receivedAt,
  };
}

/** Where the player is now: the PC's estimate moved on by the time since it arrived. */
function positionAt(np, now) {
  if (np.positionMs < 0) return -1;
  if (!np.playing) return np.positionMs;
  const p = np.positionMs + (now - np.receivedAt);
  return np.durationMs > 0 ? Math.min(p, np.durationMs) : p;
}

// ================================================================= app state and screens

let session = null;
let pairing = null;
let reconnectTimer = 0;
let retryDelay = 1000;
let stayDisconnected = false;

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
  if (session || pairing || stayDisconnected) return;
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
    keepScreenOn();
    if (currentPage === 'screen') peekScreen(-1);
  } catch (e) {
    if (session === s) session = null;
    s.onClose = null;
    s.close();
    if (e instanceof NotPairedError) {
      forgetPairing();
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

function forgetPairing() {
  delete store.key;
  saveStore(store);
  audioLink.stop();
}

document.addEventListener('visibilitychange', () => {
  if (document.hidden) {
    gestures.reset();
    clearTimeout(reconnectTimer);
  } else {
    if (!session) { retryDelay = 1000; connect(); }
    keepScreenOn();
  }
});

// The screen stays on while the phone is used as a remote (where the browser allows it).
let wakeLock = null;
async function keepScreenOn() {
  if (wakeLock || document.hidden || !navigator.wakeLock) return;
  try {
    wakeLock = await navigator.wakeLock.request('screen');
    wakeLock.addEventListener('release', () => { wakeLock = null; });
  } catch { /* not allowed now */ }
}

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
    stayDisconnected = false;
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
  stayDisconnected = false;
  showStart('Connecting…');
  connect();
};

// ================================================================= messages from the PC

function onPcMessage(m) {
  const now = Date.now();
  switch (m.type) {
    case 'volume':
      status.volume = m.available ? Math.max(0, Math.min(100, m.level | 0)) : null;
      status.muted = !!(m.available && m.muted);
      renderVolume();
      break;
    case 'now_playing': {
      const np = nowPlayingFrom(m, now);
      status.nowPlaying = np.title || np.playing ? np : null;
      renderMedia();
      break;
    }
    case 'media_players':
      status.players = (Array.isArray(m.players) ? m.players : []).slice(0, 10).filter((p) => p && 'id' in p).map((p) => ({
        id: String(p.id).slice(0, 400), info: nowPlayingFrom(p, now), current: !!p.current,
        canPrevious: p.canPrevious !== false, canNext: p.canNext !== false, canSeek: !!p.canSeek,
        art: String(p.art || '').slice(0, 40),
      }));
      renderMedia();
      break;
    case 'media_art': {
      const key = String(m.key || '').slice(0, 40);
      if (!key || !m.image || m.image.length > 400000) break;
      status.art.delete(key);
      status.art.set(key, `data:image/jpeg;base64,${m.image}`);
      while (status.art.size > 12) status.art.delete(status.art.keys().next().value);
      renderMedia();
      break;
    }
    case 'active_window':
      break; // the app shows no PC bar any more
    case 'windows':
      status.windows = (Array.isArray(m.items) ? m.items : []).slice(0, 60).filter((w) => w && w.id).map((w) => ({
        id: w.id, title: String(w.title || '').slice(0, 200), app: String(w.app || '').slice(0, 80),
        icon: String(w.icon || '').slice(0, 40), active: !!w.active, minimized: !!w.minimized,
      }));
      renderWindows();
      break;
    case 'app_icon':
      if (m.key && m.icon && m.icon.length < 64000 && status.appIcons.size < 200) {
        status.appIcons.set(String(m.key).slice(0, 40), `data:image/png;base64,${m.icon}`);
      }
      break;
    case 'discord_status':
      status.discordRunning = !!m.running;
      renderTabs();
      break;
    case 'slides_status':
      status.slidesOpen = !!m.open;
      renderTabs();
      break;
    case 'audio_devices':
      status.audioDevices = { outputs: devicesFrom(m.outputs), inputs: devicesFrom(m.inputs) };
      renderDevices();
      renderDiscord();
      break;
    case 'shutdown_timer_status':
      timerEndsAt = Number.isInteger(m.secondsLeft) && m.secondsLeft >= 0 ? performance.now() + m.secondsLeft * 1000 : null;
      renderShutdownTimer();
      break;
    case 'power_refused':
      setNotice('Power controls are turned off on the PC. Turn them on from PadLink\'s tray icon menu.');
      break;
    case 'discord_result':
      if (m.message) setNotice(String(m.message).slice(0, 300));
      break;
    case 'clip_part': clipReceive(m); break;
    case 'clip_empty': clipSay("The PC's clipboard is empty (or holds files, which aren't sent)."); break;
    case 'clip_saved': clipSay(m.kind === 'image' ? "Picture is on the PC's clipboard." : "Text is on the PC's clipboard."); break;
    case 'share_done': toast(m.action === 'opened' ? 'Opened in the PC\'s browser.' : 'Copied to the PC\'s clipboard.'); break;
    case 'file_start': case 'file_part': case 'file_end': case 'file_cancel': fileReceive(m); break;
    case 'file_saved': fileSent(m.id, true, m.name); break;
    case 'file_failed': fileSent(m.id, false, m.message); break;
    case 'screen_shot': screenReceive(m); break;
    case 'screen_denied': screenDenied(String(m.message || 'The PC said no.')); break;
    case 'ring': ring(); break;
    default:
      break; // pong and anything newer
  }
}

function devicesFrom(list) {
  return (Array.isArray(list) ? list : []).slice(0, 40).filter((d) => d && d.id)
    .map((d) => ({ id: String(d.id).slice(0, 400), name: String(d.name || '').slice(0, 120), isDefault: !!d.default }));
}

function setNotice(text) {
  status.notice = text;
  for (const n of document.querySelectorAll('.notice')) {
    n.hidden = !text;
    n.querySelector('span').textContent = text || '';
  }
  if (text && !['discord', 'power'].includes(currentPage)) toast(text);
}
for (const n of document.querySelectorAll('.notice button')) n.onclick = () => setNotice(null);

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

function buzz(ms = 12) { if (settings.vibrate) navigator.vibrate?.(ms); }

const output = {
  move(dx, dy) { pendingMove[0] += dx; pendingMove[1] += dy; queueFlush(); },
  scroll(dx, dy) { pendingScroll[0] += dx; pendingScroll[1] += dy; queueFlush(); },
  click(button) { buzz(); send({ type: 'click', button }); },
  button(button, down) { if (down) buzz(25); send({ type: 'button', button, down }); },
};

// ================================================================= trackpad gestures
// A port of TrackpadGestures.kt: same rules and numbers. Coordinates are CSS pixels (≈ dp).

const SLOP = 6, TAP_MS = 250, HOLD_MS = 500, TWO_FINGER_TAP_MS = 350, TAP_DRAG_WINDOW_MS = 300, TAP_DRAG_RADIUS = 40;
const ACCELERATION = 1.2, MAX_ACCEL_SPEED = 2.5, WHEEL_PER_DP = 3;

const gestures = {
  active: false, prev: new Map(), maxPointers: 0, travel: 0, moved: false, tapDrag: false, dragging: false, held: false,
  pendingX: 0, pendingY: 0, startTime: 0, lastTime: 0,
  lastTapUp: -1e9, lastTapX: 0, lastTapY: 0, remX: 0, remY: 0, remSX: 0, remSY: 0,

  frame(t, pointers) {
    if (!this.active) { if (pointers.size) this.start(t, pointers); return; }
    if (!pointers.size) { this.end(t); return; }
    this.maxPointers = Math.max(this.maxPointers, pointers.size);
    const common = [...pointers].filter(([id]) => this.prev.has(id));
    if (common.length && !this.held) {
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

  /** A finger held still for HOLD_MS right-clicks. Not after a tap (that finger may be about to drag). */
  hold(t) {
    if (!this.active || this.held || this.moved || this.tapDrag || this.maxPointers !== 1) return;
    if (t - this.startTime < HOLD_MS) return;
    this.held = true;
    output.click('right');
  },

  start(t, pointers) {
    Object.assign(this, { active: true, startTime: t, lastTime: t, maxPointers: pointers.size, travel: 0,
      moved: false, dragging: false, held: false, pendingX: 0, pendingY: 0 });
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
    } else if (!this.moved && !this.held) {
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
    const gain = DEFAULT_SENSITIVITY * settings.pointerSpeed * (1 + ACCELERATION * Math.min(speed, MAX_ACCEL_SPEED));
    const fx = dx * gain + this.remX, fy = dy * gain + this.remY;
    const ix = Math.trunc(fx), iy = Math.trunc(fy);
    this.remX = fx - ix; this.remY = fy - iy;
    if (ix || iy) output.move(ix, iy);
  },

  scroll(dx, dy) {
    const dir = settings.natural ? 1 : -1;
    let fy = dir * dy * WHEEL_PER_DP * settings.scrollSpeed + this.remSY;
    let fx = -dir * dx * WHEEL_PER_DP * settings.scrollSpeed + this.remSX;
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
  }
  if (e.type === 'pointerup' || e.type === 'pointercancel') pads.delete(e.pointerId);
  else if (e.type === 'pointerdown' || pads.has(e.pointerId)) pads.set(e.pointerId, { x: e.clientX, y: e.clientY });
  gestures.frame(e.timeStamp, pads);
}
for (const type of ['pointerdown', 'pointermove', 'pointerup', 'pointercancel']) pad.addEventListener(type, padEvent);
pad.addEventListener('contextmenu', (e) => e.preventDefault());
// A still finger sends no events: check for a hold every 50 ms.
setInterval(() => { if (gestures.active) gestures.hold(performance.now()); }, 50);

// Scroll strip: slide along it to scroll, or tap its top / bottom for one step.
(() => {
  const strip = $('strip');
  let id = null, lastY = 0, travel = 0, rem = 0;
  strip.addEventListener('pointerdown', (e) => {
    e.preventDefault();
    if (id !== null) return;
    id = e.pointerId; lastY = e.clientY; travel = 0; rem = 0;
    try { strip.setPointerCapture(id); } catch { /* gone */ }
  });
  strip.addEventListener('pointermove', (e) => {
    if (e.pointerId !== id) return;
    const dy = e.clientY - lastY;
    lastY = e.clientY;
    travel += Math.abs(dy);
    if (travel < 8) return;
    const units = dy * WHEEL_PER_DP * settings.scrollSpeed * (settings.natural ? 1 : -1) + rem;
    const whole = Math.round(units);
    rem = units - whole;
    if (whole) output.scroll(0, whole);
  });
  const up = (e) => {
    if (e.pointerId !== id) return;
    id = null;
    if (e.type === 'pointerup' && travel < 8) {
      const r = strip.getBoundingClientRect();
      const y = (e.clientY - r.top) / r.height;
      if (y < 0.4) output.scroll(0, 120); else if (y > 0.6) output.scroll(0, -120);
    }
  };
  strip.addEventListener('pointerup', up);
  strip.addEventListener('pointercancel', up);
})();

// Left / middle / right: held while pressed, so they can drag too.
for (const b of document.querySelectorAll('#mouse-buttons button')) {
  b.addEventListener('pointerdown', (e) => {
    e.preventDefault();
    try { b.setPointerCapture(e.pointerId); } catch { /* pointer already gone */ }
    b.classList.add('held');
    output.button(b.dataset.button, true);
  });
  const up = (e) => {
    if (!b.classList.contains('held')) return;
    e.preventDefault();
    b.classList.remove('held');
    output.button(b.dataset.button, false);
  };
  b.addEventListener('pointerup', up);
  b.addEventListener('pointercancel', up);
  b.addEventListener('contextmenu', (e) => e.preventDefault());
}

function applyHandedness() {
  $('mouse-area').classList.toggle('left-handed', settings.leftHanded);
  $('mouse-buttons').classList.toggle('left-handed', settings.leftHanded);
}

// ================================================================= keyboard

const kbd = $('kbd');
const mods = new Set();
// One invisible character stays in front of the cursor, so Backspace always has something to delete.
const SENTINEL = '​';
let lastValue = SENTINEL;
let composing = false;
let typing = false;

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
kbd.addEventListener('blur', () => { if (typing) setTyping(false, true); });

/**
 * The compact typing view: while the phone keyboard is open there are no page icons or mouse
 * buttons, just the trackpad and the special-keys bar right above the keyboard.
 */
function setTyping(open, fromBlur = false) {
  typing = open;
  document.body.classList.toggle('typing', open);
  $('keybar').hidden = !open;
  if (open) {
    if (currentPage !== 'mouse') selectPage('mouse');
    resetCapture();
    kbd.focus();
    lowest = Infinity;
  } else {
    if (!fromBlur) kbd.blur();
    takeMods();
  }
  renderTabs();
}
$('kbd-close').addEventListener('pointerdown', (e) => { e.preventDefault(); setTyping(false); });

// Keybar buttons act on pointerdown and keep the focus, so the phone keyboard stays open.
function keepFocus(el, action) {
  el.addEventListener('pointerdown', (e) => { e.preventDefault(); action(); });
  el.addEventListener('click', (e) => e.preventDefault());
}
for (const b of document.querySelectorAll('[data-mod]')) {
  keepFocus(b, () => {
    const m = b.dataset.mod;
    if (mods.has(m)) mods.delete(m); else mods.add(m);
    b.classList.toggle('on', mods.has(m));
  });
}

const k = (label, key, ...keyMods) => ({ label, key, mods: keyMods });
const KEY_GROUPS = {
  keys: [k('Esc', 'escape'), k('Tab', 'tab'), k('Enter', 'enter'), k('⌫', 'backspace'), k('Del', 'delete'), k('Ins', 'insert'),
    k('Home', 'home'), k('End', 'end'), k('PgUp', 'pageup'), k('PgDn', 'pagedown'), k('Start', 'win'), k('PrtSc', 'printscreen')],
  arrows: [k('←', 'left'), k('↑', 'up'), k('↓', 'down'), k('→', 'right'), k('Home', 'home'), k('End', 'end'), k('PgUp', 'pageup'), k('PgDn', 'pagedown')],
  fkeys: Array.from({ length: 12 }, (_, i) => k(`F${i + 1}`, `f${i + 1}`)),
  shortcuts: [k('Copy', 'c', 'ctrl'), k('Paste', 'v', 'ctrl'), k('Cut', 'x', 'ctrl'), k('Undo', 'z', 'ctrl'), k('Save', 's', 'ctrl'),
    k('Select all', 'a', 'ctrl'), k('Switch app', 'tab', 'alt'), k('Task view', 'tab', 'win'), k('Desktop', 'd', 'win'), k('Close', 'f4', 'alt')],
};

function showKeyGroup(name) {
  const row = $('keys');
  row.replaceChildren(...KEY_GROUPS[name].map((key) => {
    const b = document.createElement('button');
    b.textContent = key.label;
    if (key.label.length === 1) b.classList.add('one');
    if (key.mods.length) b.classList.add('shortcut');
    keepFocus(b, () => { buzz(); sendKey(key.key, key.mods); });
    return b;
  }));
  row.scrollLeft = 0;
  document.querySelectorAll('[data-group]').forEach((g) => g.classList.toggle('on', g.dataset.group === name));
}
for (const g of document.querySelectorAll('[data-group]')) keepFocus(g, () => showKeyGroup(g.dataset.group));
showKeyGroup('keys');

// The keyboard closed with the phone's own button (the page grows back): leave the typing view.
let lowest = Infinity; // the page's height with the keyboard up
window.visualViewport?.addEventListener('resize', () => {
  if (!typing) return;
  const h = window.visualViewport.height;
  lowest = Math.min(lowest, h);
  if (h > lowest + 150) setTyping(false);
});

// ================================================================= bottom bar and pages

const NAV = [
  { id: 'mouse', label: 'Mouse', icon: 'mouse' },
  { id: 'keys', label: 'Keys', icon: 'keyboard' },
  { id: 'media', label: 'Media', icon: 'music' },
  { id: 'discord', label: 'Discord', icon: 'discord' },
  { id: 'slides', label: 'Slides', icon: 'slides' },
  { id: 'screen', label: 'Screen', icon: 'monitor' },
  { id: 'apps', label: 'Apps', icon: 'apps' },
  { id: 'power', label: 'Power', icon: 'power' },
  { id: 'clipboard', label: 'Clipboard', icon: 'clipboard' },
  { id: 'settings', label: 'Settings', icon: 'settings' },
];
const ALWAYS = ['mouse', 'settings'];

function tabOrder() {
  const byId = new Map(NAV.map((n) => [n.id, n]));
  const saved = (settings.tabOrder || []).filter((id) => byId.has(id));
  return [...new Set([...saved, ...NAV.map((n) => n.id)])].map((id) => byId.get(id));
}
const shownNav = () => tabOrder().filter((n) => ALWAYS.includes(n.id) || !settings.tabHidden.includes(n.id));
const pages = () => shownNav().filter((n) =>
  (n.id !== 'discord' || status.discordRunning) && (n.id !== 'slides' || status.slidesOpen !== false));

let currentPage = 'mouse';

function renderTabs() {
  const items = pages();
  // A page that was just hidden (or Discord / the presentation closed): back to the mouse.
  if (!items.some((n) => n.id === currentPage)) selectPage('mouse');
  const nav = $('tabs');
  nav.replaceChildren(...items.map((n) => {
    const b = document.createElement('button');
    b.dataset.tab = n.id;
    const i = document.createElement('i');
    setIcon(i, n.icon);
    b.append(i, document.createTextNode(n.label));
    b.classList.toggle('active', n.id === currentPage && !typing);
    b.onclick = () => pick(n.id);
    return b;
  }));
  // Every item keeps its width, so labels never wrap: with more than fit, swipe the bar.
  nav.style.setProperty('--item', `max(64px, ${100 / Math.max(1, items.length)}%)`);
}

function pick(id) {
  switch (id) {
    case 'keys': setTyping(true); break; // not a page: the phone keyboard over the trackpad
    case 'clipboard': openSheet('clipboard'); break;
    case 'settings': openSettings(); break;
    default: selectPage(id);
  }
}

function selectPage(id) {
  const leaving = currentPage;
  currentPage = id;
  document.querySelectorAll('.pane').forEach((p) => { p.hidden = p.dataset.pane !== id; });
  document.querySelectorAll('#tabs button').forEach((b) => b.classList.toggle('active', b.dataset.tab === id));
  if (leaving === 'mouse' && id !== 'mouse' && typing) setTyping(false);
  if (id === 'screen' && leaving !== 'screen') peekScreen(-1);
  if (id === 'apps') startWindowsList(); else stopWindowsList();
  if (id === 'media') renderMedia();
}

// The phone's Back gesture returns to the trackpad (and closes a sheet first).
history.replaceState({ padlink: 'home' }, '');
window.addEventListener('popstate', () => {
  const open = [...document.querySelectorAll('.backdrop')].find((b) => !b.hidden);
  if (open) { open.hidden = true; history.pushState({ padlink: 'away' }, ''); return; }
  if (currentPage !== 'mouse') { selectPage('mouse'); history.pushState({ padlink: 'away' }, ''); }
});
history.pushState({ padlink: 'away' }, '');

// ================================================================= sheets and dialogs

function openSheet(name) {
  $(`sheet-${name}`).hidden = false;
  if (name === 'clipboard') { $('clip-message').textContent = ''; }
}
for (const b of document.querySelectorAll('.backdrop')) {
  b.addEventListener('click', (e) => { if (e.target === b && b.id !== 'dialog') b.hidden = true; });
}

/** A confirm dialog; resolves true for OK. */
function ask(title, text, okLabel) {
  return new Promise((resolve) => {
    $('dialog-title').textContent = title;
    $('dialog-text').textContent = text;
    $('dialog-ok').textContent = okLabel;
    $('dialog-cancel').hidden = false;
    $('dialog').hidden = false;
    const done = (v) => { $('dialog').hidden = true; $('dialog-ok').onclick = null; $('dialog-cancel').onclick = null; resolve(v); };
    $('dialog-ok').onclick = () => done(true);
    $('dialog-cancel').onclick = () => done(false);
  });
}

// ================================================================= media

let chosenPlayer = null;   // the player the user picked, while it's there
let skipped = null;        // { target, at }: where the last skip went, until the player catches up

const pickPlayer = (players) =>
  players.find((p) => p.id === chosenPlayer) || players.find((p) => p.current && p.info.playing) ||
  players.find((p) => p.info.playing) || players.find((p) => p.current) || players[0] || null;

const shownPlayer = () => (status.players ? pickPlayer(status.players) : null);
function shownNowPlaying() {
  const p = shownPlayer();
  return status.players ? (p ? p.info : null) : status.nowPlaying;
}

const SKIP_MS = 10000, SKIP_FROM_MS = 10 * 60000;

/** Now playing, with a recent skip counted (players like Chrome report the old position for a while). */
function effectiveNp() {
  const np = shownNowPlaying();
  if (!np) return null;
  if (skipped) {
    const now = Date.now();
    const expected = { ...np, positionMs: skipped.target, receivedAt: skipped.at };
    if (now - skipped.at > 15000 || Math.abs(positionAt(np, now) - positionAt(expected, now)) < 2500 || skipped.player !== shownPlayer()?.id) {
      skipped = null;
    } else {
      return expected;
    }
  }
  return np;
}

function control(action) {
  buzz();
  const p = shownPlayer();
  if (p) send({ type: 'media_control', player: p.id, action });
  else send({ type: 'media', action });
}

function canSkip(np, p) { return !!(p && p.canSeek && np.durationMs >= SKIP_FROM_MS && np.positionMs >= 0); }

function skip(delta) {
  const p = shownPlayer();
  const np = effectiveNp();
  if (!p || !np) return;
  const target = Math.max(0, Math.min(np.durationMs, positionAt(np, Date.now()) + delta));
  send({ type: 'media_seek', player: p.id, positionMs: Math.round(target) });
  skipped = { target, at: Date.now(), player: p.id };
  renderProgress();
}

const clock = (ms) => {
  const s = Math.max(0, Math.floor(ms / 1000));
  const two = (n) => String(n).padStart(2, '0');
  return s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}` : `${Math.floor(s / 60)}:${two(s % 60)}`;
};

function renderMedia() {
  const np = effectiveNp();
  const p = shownPlayer();
  const cover = p?.art ? status.art.get(p.art) : null;

  $('media-backdrop').style.backgroundImage = cover ? `url("${cover}")` : '';
  $('media-backdrop').classList.toggle('on', !!cover);
  $('np-empty').hidden = !!np;
  $('np').hidden = !np;
  if (np) {
    $('cover-art').style.backgroundImage = cover ? `url("${cover}")` : '';
    $('cover-art').classList.toggle('has-art', !!cover);
    $('np-title').textContent = np.title || 'Untitled';
    $('np-artist').textContent = np.artist;
    $('np-state').textContent = `${np.app || 'Player'} · ${np.playing ? 'Playing' : 'Paused'}`;
    setIcon($('play-button'), np.playing ? 'pause' : 'play');
    $('play-button').setAttribute('aria-label', np.playing ? 'Pause' : 'Play');
    const skips = canSkip(np, p);
    $('back10').hidden = !skips;
    $('fwd10').hidden = !skips;
    // Streams often can't skip tracks: leave the greyed-out buttons away then.
    const trackButtons = !p || p.canPrevious || p.canNext;
    $('prev-button').hidden = !trackButtons;
    $('next-button').hidden = !trackButtons;
    $('prev-button').disabled = p ? !p.canPrevious : false;
    $('next-button').disabled = p ? !p.canNext : false;
  }
  renderProgress();

  // The PC's other players: each with its own play / pause; tap one to control it.
  const others = (status.players || []).filter((o) => o.id !== p?.id);
  const list = $('others');
  list.replaceChildren();
  if (others.length) {
    const h = document.createElement('div');
    h.className = 'section-title';
    h.textContent = 'Also on the PC';
    list.append(h);
    for (const o of others) {
      const row = document.createElement('div');
      row.className = 'other-player';
      const text = document.createElement('div');
      text.className = 'other-text';
      const t = document.createElement('div');
      t.className = 'other-title';
      t.textContent = o.info.title || 'Untitled';
      const sub = document.createElement('div');
      sub.className = 'hint ellipsis';
      sub.textContent = [o.info.app, o.info.artist, o.info.playing ? 'Playing' : 'Paused'].filter(Boolean).join(' · ');
      text.append(t, sub);
      const b = document.createElement('button');
      b.className = 'round small tonal';
      setIcon(b, o.info.playing ? 'pause' : 'play');
      b.setAttribute('aria-label', `${o.info.playing ? 'Pause' : 'Play'} ${o.info.app}`);
      b.onclick = (e) => { e.stopPropagation(); buzz(); send({ type: 'media_control', player: o.id, action: 'playpause' }); };
      row.append(text, b);
      row.onclick = () => { chosenPlayer = o.id; skipped = null; renderMedia(); };
      list.append(row);
    }
  }
  if ($('sheet-lyrics').hidden === false) renderLyricsFor(np);
}

let seekDragging = false;
let seekMoves = 0;
function renderProgress() {
  const np = effectiveNp();
  const show = !!np && np.durationMs > 0 && np.positionMs >= 0;
  $('progress').hidden = !show;
  if (!show) return;
  const p = shownPlayer();
  const seek = $('seek');
  seek.disabled = !p?.canSeek;
  seek.max = String(np.durationMs);
  const position = seekDragging ? Number(seek.value) : positionAt(np, Date.now());
  if (!seekDragging) seek.value = String(position);
  seek.style.setProperty('--fill', `${(100 * position / np.durationMs).toFixed(2)}%`);
  $('pos').textContent = clock(position);
  $('dur').textContent = clock(np.durationMs);
}
setInterval(() => { if (currentPage === 'media') renderProgress(); }, 500);

// A tap on the bar gives one or two changes; a drag gives many. With "drag to seek", taps do nothing.
$('seek').addEventListener('pointerdown', () => { seekDragging = true; seekMoves = 0; });
$('seek').addEventListener('input', () => { seekDragging = true; seekMoves++; renderProgress(); });
$('seek').addEventListener('change', () => {
  const p = shownPlayer();
  if (p && (!settings.dragToSeek || seekMoves >= 3)) {
    send({ type: 'media_seek', player: p.id, positionMs: Math.round(Number($('seek').value)) });
    skipped = null;
  }
  seekDragging = false;
  seekMoves = 0;
  renderProgress();
});
$('seek').addEventListener('pointercancel', () => { seekDragging = false; renderProgress(); });

for (const b of document.querySelectorAll('[data-np]')) b.onclick = () => control(b.dataset.np);
$('back10').onclick = () => { buzz(); skip(-SKIP_MS); };
$('fwd10').onclick = () => { buzz(); skip(SKIP_MS); };

// Double-tap the cover's left or right half: 10 s back / ahead, or the previous / next track.
(() => {
  const cover = $('cover');
  let lastTap = 0, lastX = 0, flashTimer = 0;
  cover.addEventListener('pointerup', (e) => {
    const now = e.timeStamp;
    if (now - lastTap < 300 && Math.abs(e.clientX - lastX) < 60) {
      lastTap = 0;
      const r = cover.getBoundingClientRect();
      const forward = e.clientX - r.left > r.width / 2;
      const np = effectiveNp();
      const skips = np && canSkip(np, shownPlayer());
      if (skips) { buzz(); skip(forward ? SKIP_MS : -SKIP_MS); } else control(forward ? 'next' : 'previous');
      const flash = $('cover-flash');
      flash.classList.toggle('right', forward);
      setIcon(flash.querySelector('i'), skips ? (forward ? 'forward' : 'replay') : (forward ? 'next' : 'previous'));
      flash.querySelector('b').textContent = skips ? (forward ? '+10 s' : '−10 s') : '';
      flash.hidden = false;
      clearTimeout(flashTimer);
      flashTimer = setTimeout(() => { flash.hidden = true; }, 600);
    } else {
      lastTap = now;
      lastX = e.clientX;
    }
  });
})();

// Volume: while dragging, show the finger's value rather than the (slightly delayed) PC value.
let volumeDragging = false;
let volumeTimer = 0;
const volume = $('volume');
volume.addEventListener('pointerdown', () => { volumeDragging = true; });
volume.addEventListener('pointerup', () => { volumeDragging = false; });
volume.addEventListener('input', () => {
  $('volume-value').textContent = `${volume.value}%`;
  clearTimeout(volumeTimer); // only the latest level matters
  volumeTimer = setTimeout(() => send({ type: 'volume_set', level: Number(volume.value) }), 40);
});
for (const b of document.querySelectorAll('[data-media]')) b.onclick = () => { buzz(); send({ type: 'media', action: b.dataset.media }); };

function renderVolume() {
  const known = status.volume !== null;
  volume.disabled = !known;
  if (known && !volumeDragging) volume.value = status.volume;
  $('volume-value').textContent = !known ? '–' : status.muted ? 'Muted' : `${status.volume}%`;
  setIcon($('mute-button'), status.muted ? 'volume_off' : 'volume_up');
  $('mute-button').setAttribute('aria-label', status.muted ? 'Unmute' : 'Mute');
}

$('tool-lyrics').onclick = () => { openSheet('lyrics'); renderLyricsFor(shownNowPlaying(), true); };
$('tool-devices').onclick = () => { openSheet('devices'); renderDevices(); };
$('tool-audio').onclick = () => { openSheet('audio'); renderAudio(); };

// ================================================================= lyrics (from LRCLIB, as in the app)

const lyricsCache = new Map();
let lyricsKey = null;
let lyricsLines = null;

function parseLrc(lrc) {
  const lines = [];
  const time = /\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]/g;
  for (const raw of lrc.split(/\r?\n/)) {
    const stamps = [...raw.matchAll(time)];
    if (!stamps.length) continue;
    const last = stamps[stamps.length - 1];
    const text = raw.slice(last.index + last[0].length).trim();
    for (const [, min, sec, frac = ''] of stamps) {
      const fracMs = frac.length === 0 ? 0 : frac.length === 1 ? +frac * 100 : frac.length === 2 ? +frac * 10 : +frac.slice(0, 3);
      lines.push({ timeMs: +min * 60000 + +sec * 1000 + fracMs, text });
    }
  }
  return lines.sort((a, b) => a.timeMs - b.timeMs);
}

const simplifyTitle = (t) => t
  .replace(/\s*[([](feat\.?|ft\.?|with|from|official|remaster|live|lyrics?|explicit|clean|radio edit|\d{4} remaster)[^)\]]*[)\]]/gi, '')
  .replace(/\s+-\s+.*(remaster|version|edit|live|mix|mono|stereo).*$/i, '')
  .trim();

async function lrclib(path) {
  const r = await fetch(`https://lrclib.net/api/${path}`);
  if (r.status === 404) return null;
  if (!r.ok) throw new Error('lrclib');
  return r.json();
}

function toLyrics(o) {
  if (!o) return null;
  if (o.instrumental) return { kind: 'instrumental' };
  if (o.syncedLyrics) { const lines = parseLrc(o.syncedLyrics); if (lines.length) return { kind: 'synced', lines }; }
  if (o.plainLyrics) return { kind: 'plain', text: o.plainLyrics.trim() };
  return null;
}

async function fetchLyrics(np) {
  const key = `${np.title}\u0000${np.artist}`;
  if (lyricsCache.has(key)) return lyricsCache.get(key);
  const seconds = np.durationMs > 0 ? Math.floor(np.durationMs / 1000) : -1;
  const enc = encodeURIComponent;
  const search = async (title) => {
    const items = await lrclib(`search?track_name=${enc(title)}${np.artist ? `&artist_name=${enc(np.artist)}` : ''}`);
    // Same song, near enough the same length (different versions differ by more).
    const candidates = (items || []).filter((it) => seconds <= 0 || !(it.duration > 0) || Math.abs(it.duration - seconds) <= 4);
    return toLyrics(candidates.find((c) => c.syncedLyrics) || candidates.find((c) => c.plainLyrics || c.instrumental));
  };
  let result = null;
  if (np.artist) {
    result = toLyrics(await lrclib(`get?track_name=${enc(np.title)}&artist_name=${enc(np.artist)}${np.album ? `&album_name=${enc(np.album)}` : ''}${seconds > 0 ? `&duration=${seconds}` : ''}`));
  }
  result = result || await search(np.title);
  const simple = simplifyTitle(np.title);
  if (!result && simple && simple !== np.title) result = await search(simple);
  result = result || { kind: 'none' };
  lyricsCache.set(key, result);
  return result;
}

async function renderLyricsFor(np, fresh = false) {
  const body = $('lyrics-body');
  if (!np || !np.title) {
    $('lyrics-title').textContent = 'Lyrics';
    $('lyrics-artist').textContent = '';
    body.innerHTML = '<p class="hint">Nothing is playing on the PC.</p>';
    lyricsKey = null;
    return;
  }
  const key = `${np.title}\u0000${np.artist}`;
  if (key === lyricsKey && !fresh) return;
  lyricsKey = key;
  lyricsLines = null;
  $('lyrics-title').textContent = np.title;
  $('lyrics-artist').textContent = np.artist;
  body.innerHTML = '<div class="spinner"></div>';
  let lyrics;
  try {
    lyrics = await fetchLyrics(np);
  } catch {
    if (lyricsKey !== key) return;
    body.innerHTML = '<p class="center">Couldn\'t reach the lyrics service. Check the phone\'s internet connection.</p>';
    const b = document.createElement('button');
    b.className = 'text-button';
    b.textContent = 'Try again';
    b.onclick = () => { lyricsKey = null; renderLyricsFor(shownNowPlaying(), true); };
    body.append(b);
    return;
  }
  if (lyricsKey !== key) return;
  body.replaceChildren();
  const note = (t) => { const p = document.createElement('p'); p.className = 'hint'; p.textContent = t; body.append(p); };
  if (lyrics.kind === 'synced') {
    const p = shownPlayer();
    if (np.positionMs < 0) note("The player doesn't say where it is in the song, so the lines can't follow along.");
    if (p?.canSeek) note('Tap a line to jump there.');
    lyricsLines = lyrics.lines.map((line) => {
      const el = document.createElement('div');
      el.className = 'lyric';
      el.textContent = line.text || '♪';
      if (p?.canSeek) el.onclick = () => { send({ type: 'media_seek', player: p.id, positionMs: line.timeMs }); skipped = null; };
      body.append(el);
      return { ...line, el };
    });
    const pad = document.createElement('div');
    pad.style.height = '200px';
    body.append(pad);
    followLyrics();
  } else if (lyrics.kind === 'plain') {
    const el = document.createElement('div');
    el.className = 'plain-lyrics';
    el.textContent = lyrics.text;
    body.append(el);
  } else {
    note(lyrics.kind === 'instrumental' ? 'Instrumental: no lyrics.' : 'No lyrics found for this one.');
  }
}

let lyricCurrent = -1;
function followLyrics() {
  if (!lyricsLines || $('sheet-lyrics').hidden) return;
  const np = effectiveNp();
  const pos = np ? positionAt(np, Date.now()) : -1;
  let current = -1;
  for (let i = 0; i < lyricsLines.length && pos >= 0; i++) if (lyricsLines[i].timeMs <= pos) current = i;
  if (current === lyricCurrent) return;
  lyricCurrent = current;
  lyricsLines.forEach((l, i) => {
    l.el.classList.toggle('now', i === current);
    l.el.classList.toggle('past', i < current);
  });
  // Keep the line being sung a little below the top.
  const target = lyricsLines[Math.max(0, current - 2)]?.el;
  if (current >= 0 && target) $('lyrics-body').scrollTo({ top: target.offsetTop - $('lyrics-body').offsetTop, behavior: 'smooth' });
}
setInterval(followLyrics, 200);

// ================================================================= PC sound devices

function renderDevices() {
  const body = $('devices-body');
  const d = status.audioDevices;
  if (!d) { body.innerHTML = '<p class="hint">Waiting for the PC…</p>'; return; }
  body.replaceChildren();
  const section = (title, items, empty) => {
    const h = document.createElement('div');
    h.className = 'section-title';
    h.textContent = title;
    body.append(h);
    if (!items.length) { const p = document.createElement('p'); p.className = 'hint'; p.textContent = empty; body.append(p); }
    for (const dev of items) {
      const row = document.createElement('label');
      row.className = 'radio-row';
      const r = document.createElement('input');
      r.type = 'radio';
      r.name = title;
      r.checked = dev.isDefault;
      r.onchange = () => { if (!dev.isDefault) send({ type: 'audio_device_set', id: dev.id }); };
      const span = document.createElement('span');
      span.textContent = dev.name;
      row.append(r, span);
      body.append(row);
    }
  };
  section('Play sound on', d.outputs, 'No speakers or headphones found.');
  section('Microphone', d.inputs, 'No microphones found.');
}

// ================================================================= phone as mic / speaker

audioLink.onChange = () => { renderAudio(); renderDiscord(); };

function renderAudio() {
  const s = audioLink.state;
  $('audio-mic').checked = s.mic;
  $('audio-speaker').checked = s.speaker;
  $('tool-audio').classList.toggle('on', audioLink.active);

  const mic = $('audio-mic-status');
  mic.replaceChildren();
  if (s.mic) {
    const card = document.createElement('div');
    if (s.micState === 'on') {
      card.className = 'card tonal';
      card.innerHTML = '<b>Microphone is on.</b><div></div>';
      card.lastChild.textContent = s.micDefault
        ? "It's now the PC's default microphone, so Discord uses it by itself. Your usual mic comes back when you turn this off. If Discord still hears the old mic: Settings → Voice & Video → Input Device → Default."
        : `In Discord: Settings → Voice & Video → Input Device → “${s.micDevice || 'CABLE Output'}”.`;
    } else if (s.micState === 'no_cable') {
      card.className = 'card error-card';
      const title = document.createElement('b');
      title.textContent = 'One-time setup on the PC';
      const text = document.createElement('div');
      card.append(title, text);
      if (s.cableSetup === 'installing') text.textContent = 'Installing VB-CABLE on the PC… Click Yes if Windows asks for permission there.';
      else if (s.cableSetup === 'restart') text.textContent = 'VB-CABLE is installed. Restart the PC to finish, then turn this on again.';
      else {
        text.textContent = 'Windows needs a free driver, VB-CABLE, to add a microphone. Tap below, then click Yes on the PC: PadLink downloads it from VB-Audio and installs it. The mic turns on by itself when it\'s done.';
        if (s.cableSetup === 'failed' && s.cableError) {
          const err = document.createElement('div');
          err.className = 'error';
          err.textContent = s.cableError;
          card.append(err);
        }
        const b = document.createElement('button');
        b.className = 'tonal';
        b.textContent = 'Set up on the PC';
        b.onclick = () => audioLink.requestCableSetup();
        card.append(b);
      }
    } else if (s.micState === 'error') {
      card.className = 'error';
      card.textContent = `The PC couldn't start the microphone${s.error ? `: ${s.error}` : '.'}`;
    } else {
      card.className = 'hint';
      card.textContent = 'Connecting…';
    }
    mic.append(card);
  }

  $('audio-speaker-status').hidden = !s.speaker;
  $('audio-speaker-status').textContent = s.speakerState === 'on'
    ? `Playing what ${s.speakerDevice || "the PC's speakers"} plays. Turn the PC's own speakers down if you only want it here.`
    : s.speakerState === 'error' ? `The PC couldn't capture its sound${s.error ? `: ${s.error}` : '.'}` : 'Connecting…';
  const showError = audioLink.active && !s.connected && s.error || (!audioLink.active && s.error);
  $('audio-error').hidden = !showError;
  $('audio-error').textContent = showError ? s.error : '';
  $('audio-tip').hidden = !(s.mic && s.speaker);
}

$('audio-mic').onchange = (e) => audioLink.set(e.target.checked, audioLink.state.speaker);
$('audio-speaker').onchange = (e) => audioLink.set(audioLink.state.mic, e.target.checked);

// ================================================================= Discord

function renderDiscord() {
  const d = status.audioDevices;
  $('discord-mic').textContent = d?.inputs.find((x) => x.isDefault)?.name || '—';
  $('discord-sound').textContent = d?.outputs.find((x) => x.isDefault)?.name || '—';
  $('discord-audio').textContent = audioLink.state.mic ? 'Phone mic: on' : 'Use this phone';
  $('discord-hint').textContent = 'These are the PC\'s own mic and speakers. Discord follows them while its Input and Output device are set to Default.' +
    (audioLink.state.mic ? ' The phone mic shows up here as CABLE Output while it\'s on.' : '');

  const recent = $('discord-recent');
  recent.replaceChildren(...settings.discordChannels.map((name) => {
    const chip = document.createElement('span');
    chip.className = 'chip';
    const label = document.createElement('button');
    label.textContent = name;
    label.onclick = () => joinDiscord(name);
    const x = document.createElement('button');
    x.className = 'chip-x';
    x.setAttribute('aria-label', `Forget ${name}`);
    setIcon(x, 'close');
    x.onclick = () => {
      settings.discordChannels = settings.discordChannels.filter((c) => c !== name);
      saveSettings();
      renderDiscord();
    };
    chip.append(label, x);
    return chip;
  }));
}

function joinDiscord(name) {
  const n = name.trim().slice(0, 80);
  if (!n) return;
  buzz();
  send({ type: 'discord', action: 'join', channel: n });
  settings.discordChannels = [n, ...settings.discordChannels.filter((c) => c.toLowerCase() !== n.toLowerCase())].slice(0, 6);
  saveSettings();
  $('discord-channel').value = '';
  $('discord-join').disabled = true;
  renderDiscord();
}

$('discord-channel').oninput = () => { $('discord-join').disabled = !$('discord-channel').value.trim(); };
$('discord-form').onsubmit = (e) => { e.preventDefault(); joinDiscord($('discord-channel').value); $('discord-channel').blur(); };
for (const b of document.querySelectorAll('[data-discord]')) b.onclick = () => { buzz(); send({ type: 'discord', action: b.dataset.discord }); };
$('discord-devices').onclick = () => { openSheet('devices'); renderDevices(); };
$('discord-audio').onclick = () => { openSheet('audio'); renderAudio(); };

// ================================================================= Slides

let talkStarted = 0;
function slideKey(key, keyMods = []) { buzz(); send(keyMods.length ? { type: 'key', key, mods: keyMods } : { type: 'key', key }); }
const startTalk = () => { if (!talkStarted) talkStarted = Date.now(); renderTimer(); };
const SLIDE_ACTIONS = {
  start: () => { slideKey('f5'); startTalk(); },
  here: () => { slideKey('f5', ['shift']); startTalk(); },
  black: () => slideKey('b'),
  end: () => { slideKey('escape'); talkStarted = 0; renderTimer(); },
  next: () => slideKey('pagedown'),
  back: () => slideKey('pageup'),
};
for (const b of document.querySelectorAll('[data-slide]')) b.onclick = SLIDE_ACTIONS[b.dataset.slide];
// Talk timer: starts with the slideshow; tap it to reset.
function renderTimer() {
  const t = $('talk-timer');
  t.classList.toggle('running', !!talkStarted);
  t.textContent = talkStarted ? clock(Date.now() - talkStarted) : 'Timer starts with the slideshow';
}
$('talk-timer').onclick = () => { talkStarted = 0; renderTimer(); };
setInterval(() => { if (talkStarted && currentPage === 'slides') renderTimer(); }, 500);

// ================================================================= Screen

const screen = { parts: [], id: null, monitor: -1, monitors: 1, takenAt: 0, loading: false, url: null };

function peekScreen(monitor) {
  if (!session?.open) return;
  screen.loading = true;
  screen.parts = [];
  screen.id = null;
  $('screen-problem').hidden = true;
  renderScreen();
  send({ type: 'screen_peek', monitor });
  clearTimeout(screen.timeout);
  screen.timeout = setTimeout(() => { if (screen.loading) screenDenied('The PC didn\'t send a picture. Try again.'); }, 20000);
}

function screenReceive(m) {
  if (m.id !== screen.id) { screen.id = m.id; screen.parts = []; }
  if (!(m.parts > 0 && m.parts < 400) || !(m.part >= 0 && m.part < m.parts)) return;
  screen.parts[m.part] = m.data;
  if (screen.parts.filter((x) => x !== undefined).length < m.parts) return;
  const data = screen.parts.join('');
  screen.parts = [];
  screen.loading = false;
  clearTimeout(screen.timeout);
  screen.monitor = m.monitor;
  screen.monitors = Math.max(1, Math.min(8, m.monitors | 0));
  screen.takenAt = Date.now();
  screen.url = `data:image/jpeg;base64,${data}`;
  resetZoom();
  renderScreen();
}

function screenDenied(message) {
  screen.loading = false;
  clearTimeout(screen.timeout);
  $('screen-problem').textContent = message;
  $('screen-problem').hidden = false;
  renderScreen();
}

const ago = (ms) => {
  const s = Math.max(0, Math.floor(ms / 1000));
  return s < 5 ? 'just now' : s < 60 ? `${s} s ago` : s < 3600 ? `${Math.floor(s / 60)} min ago` : `${Math.floor(s / 3600)} h ago`;
};

function renderScreen() {
  const img = $('screen-img');
  if (screen.url && img.src !== screen.url) img.src = screen.url;
  img.hidden = !screen.url;
  $('screen-empty').hidden = !!screen.url || screen.loading;
  $('screen-loading').hidden = !screen.loading;
  $('screen-refresh').disabled = screen.loading;
  $('screen-taken').textContent = screen.url ? `Taken ${ago(Date.now() - screen.takenAt)} · pinch to zoom` : 'Pinch to zoom once it\'s here.';
  const chips = $('screen-monitors');
  chips.replaceChildren(...(screen.monitors > 1 ? Array.from({ length: screen.monitors }, (_, i) => {
    const b = document.createElement('button');
    b.className = `chip-button${screen.url && screen.monitor === i ? ' on' : ''}`;
    b.textContent = `Screen ${i + 1}`;
    b.onclick = () => peekScreen(i);
    return b;
  }) : []));
}
$('screen-refresh').onclick = () => peekScreen(screen.url ? screen.monitor : -1);
setInterval(() => { if (currentPage === 'screen' && screen.url) renderScreen(); }, 1000);

// Pinch to zoom (1–6×) and pan; double-tap to reset.
const zoom = { scale: 1, x: 0, y: 0, pointers: new Map(), startDist: 0, startScale: 1, lastTap: 0 };
function resetZoom() { zoom.scale = 1; zoom.x = 0; zoom.y = 0; applyZoom(); }
function applyZoom() { $('screen-img').style.transform = `translate(${zoom.x}px, ${zoom.y}px) scale(${zoom.scale})`; }
(() => {
  const box = $('screen-box');
  const mid = () => { const p = [...zoom.pointers.values()]; return { x: (p[0].x + p[1].x) / 2, y: (p[0].y + p[1].y) / 2 }; };
  const dist = () => { const p = [...zoom.pointers.values()]; return Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y); };
  box.addEventListener('pointerdown', (e) => {
    try { box.setPointerCapture(e.pointerId); } catch { /* gone */ }
    zoom.pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (zoom.pointers.size === 2) { zoom.startDist = dist(); zoom.startScale = zoom.scale; zoom.last = mid(); }
    if (zoom.pointers.size === 1) {
      if (e.timeStamp - zoom.lastTap < 300) { resetZoom(); zoom.lastTap = 0; } else zoom.lastTap = e.timeStamp;
      zoom.last = { x: e.clientX, y: e.clientY };
    }
  });
  box.addEventListener('pointermove', (e) => {
    if (!zoom.pointers.has(e.pointerId)) return;
    zoom.pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (zoom.pointers.size === 2) {
      zoom.scale = Math.min(6, Math.max(1, zoom.startScale * dist() / zoom.startDist));
      const m = mid();
      zoom.x += m.x - zoom.last.x; zoom.y += m.y - zoom.last.y;
      zoom.last = m;
    } else if (zoom.scale > 1) {
      zoom.x += e.clientX - zoom.last.x; zoom.y += e.clientY - zoom.last.y;
      zoom.last = { x: e.clientX, y: e.clientY };
    }
    if (zoom.scale === 1) { zoom.x = 0; zoom.y = 0; }
    applyZoom();
  });
  const up = (e) => {
    zoom.pointers.delete(e.pointerId);
    if (zoom.pointers.size === 1) zoom.last = [...zoom.pointers.values()][0];
  };
  box.addEventListener('pointerup', up);
  box.addEventListener('pointercancel', up);
})();

// ================================================================= Apps

let windowsTimer = 0;
let browserMode = false;
function startWindowsList() {
  stopWindowsList();
  if (browserMode) return;
  const ask = () => send({ type: 'windows_list' });
  ask();
  windowsTimer = setInterval(ask, 2000); // fresh while it's on screen
}
function stopWindowsList() { clearInterval(windowsTimer); windowsTimer = 0; }

function renderWindows() {
  const list = $('windows-list');
  if (!status.windows) return;
  if (!status.windows.length) { list.innerHTML = '<p class="hint center">No open windows on the PC.</p>'; return; }
  // A stable order (by app, then title): the PC's front-to-back order changes every time a
  // window is brought forward, which would move rows under your finger.
  const cmp = (a, b) => a.localeCompare(b, undefined, { sensitivity: 'base' });
  const sorted = [...status.windows].sort((a, b) => cmp(a.app, b.app) || cmp(a.title, b.title) || a.id - b.id);
  list.replaceChildren(...sorted.map((w) => {
    const row = document.createElement('div');
    row.className = `window-row${w.active ? ' active' : ''}`;
    const icon = status.appIcons.get(w.icon);
    let pic;
    if (icon) { pic = document.createElement('img'); pic.src = icon; pic.alt = ''; } else { pic = document.createElement('i'); setIcon(pic, 'monitor'); }
    pic.className = 'window-icon';
    const text = document.createElement('div');
    text.className = 'window-text';
    const t = document.createElement('div');
    t.className = 'ellipsis strong';
    t.textContent = w.title;
    const sub = document.createElement('div');
    sub.className = 'hint ellipsis';
    sub.textContent = w.app + (w.active ? ' · in front' : '') + (w.minimized ? ' · minimised' : '');
    text.append(t, sub);
    const action = (name, icon2, label) => {
      const b = document.createElement('button');
      b.className = 'icon-button';
      setIcon(b, icon2);
      b.setAttribute('aria-label', `${label} ${w.title}`);
      b.onclick = (e) => { e.stopPropagation(); buzz(); send({ type: 'window_action', id: w.id, action: name }); };
      return b;
    };
    row.append(pic, text, action('minimize', 'minimize', 'Minimise'), action('close', 'close', 'Close'));
    row.onclick = () => { buzz(); send({ type: 'window_action', id: w.id, action: 'focus' }); };
    return row;
  }));
}

function setAppsMode(browser) {
  browserMode = browser;
  $('apps-windows').classList.toggle('on', !browser);
  $('apps-browser').classList.toggle('on', browser);
  $('windows-list').hidden = browser;
  $('browser-remote').hidden = !browser;
  if (currentPage === 'apps') startWindowsList();
}
$('apps-windows').onclick = () => setAppsMode(false);
$('apps-browser').onclick = () => setAppsMode(true);

/** What was typed in the address box as an http(s) address: "example.com", or a web search. */
function webAddressFor(typed) {
  const text = typed.trim();
  if (!text) return null;
  const lower = text.toLowerCase();
  if (lower.startsWith('http://') || lower.startsWith('https://')) return text;
  const looksLikeAddress = !text.includes(' ') && text.includes('.') && !text.startsWith('.') && !text.endsWith('.') &&
    !text.split('/')[0].includes(':'); // "javascript:…", "file:…" become searches
  return looksLikeAddress ? `https://${text}` : `https://www.google.com/search?q=${encodeURIComponent(text)}`;
}
$('url-input').oninput = () => { $('url-open').disabled = !$('url-input').value.trim(); };
$('url-form').onsubmit = (e) => {
  e.preventDefault();
  const url = webAddressFor($('url-input').value);
  if (!url) return;
  buzz();
  send({ type: 'open_url', url: url.slice(0, 2000) });
  $('url-input').value = '';
  $('url-open').disabled = true;
  $('url-input').blur();
};

const WEB_KEYS = [
  [['Back', 'arrow_back', 'left', ['alt']], ['Forward', 'arrow_forward', 'right', ['alt']], ['Reload', 'refresh', 'f5', []]],
  [['New tab', null, 't', ['ctrl']], ['Close tab', null, 'w', ['ctrl']], ['Reopen tab', null, 't', ['ctrl', 'shift']]],
  [['‹ Tab', null, 'tab', ['ctrl', 'shift']], ['Tab ›', null, 'tab', ['ctrl']], ['Address bar', null, 'l', ['ctrl']]],
  [['Zoom −', null, '-', ['ctrl']], ['Zoom 100%', null, '0', ['ctrl']], ['Zoom +', null, '=', ['ctrl']]],
  [['Top', null, 'home', []], ['Page up', null, 'pageup', []], ['Page down', null, 'pagedown', []]],
  [['Find', null, 'f', ['ctrl']], ['Full screen', null, 'f11', []], ['Bottom', null, 'end', []]],
];
$('web-keys').replaceChildren(...WEB_KEYS.flat().map(([label, icon, key, keyMods]) => {
  const b = document.createElement('button');
  b.className = 'tonal';
  if (icon) { const i = document.createElement('i'); setIcon(i, icon); b.append(i); }
  b.append(document.createTextNode(label));
  b.onclick = () => slideKey(key, keyMods);
  return b;
}));

// ================================================================= Power

const POWER = [
  { action: 'lock', label: 'Lock', icon: 'lock' },
  { action: 'sleep', label: 'Sleep', icon: 'sleep' },
  { action: 'screenoff', label: 'Screen off', icon: 'monitor' },
  { action: 'signout', label: 'Sign out', icon: 'logout', confirm: 'Signs you out of Windows. Open apps are closed, and unsaved work is lost.' },
  { action: 'restart', label: 'Restart', icon: 'restart', confirm: 'Restarts the PC straight away. Open apps are closed, and unsaved work is lost.' },
  { action: 'shutdown', label: 'Shut down', icon: 'power', confirm: 'Shuts the PC down straight away. Open apps are closed, and unsaved work is lost.' },
];
$('power-grid').replaceChildren(...POWER.map((p) => {
  const b = document.createElement('button');
  b.className = p.confirm ? 'power-tile danger-tile' : 'power-tile';
  const i = document.createElement('i');
  setIcon(i, p.icon);
  b.append(i, document.createTextNode(p.label));
  b.onclick = async () => {
    // Lock / sleep / screen off are easy to undo; the rest ask first.
    if (p.confirm && !await ask(`${p.label} ${store.pcName || 'the PC'}?`, p.confirm, p.label)) return;
    buzz();
    send({ type: 'power', action: p.action });
  };
  return b;
}));

// The shutdown timer. The PC keeps the time, so it goes on when this page closes.
let timerEndsAt = null; // performance.now() clock
/** Total minutes from the two boxes (empty counts as 0), or null if it isn't 1 minute to 24 hours. */
function timerMinutes() {
  const total = Number($('timer-hours').value) * 60 + Number($('timer-minutes').value);
  return Number.isInteger(total) && $('timer-hours').value >= 0 && $('timer-minutes').value >= 0 && total >= 1 && total <= 1440 ? total : null;
}

function renderShutdownTimer() {
  const on = timerEndsAt !== null;
  $('timer-open').hidden = on;
  $('timer-card').hidden = !on;
  if (!on) return;
  const s = Math.max(0, Math.ceil((timerEndsAt - performance.now()) / 1000));
  const two = (n) => String(n).padStart(2, '0');
  $('timer-left').textContent = s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}` : `${Math.floor(s / 60)}:${two(s % 60)}`;
}
setInterval(() => { if (timerEndsAt !== null) renderShutdownTimer(); }, 500);

function renderTimerChoice() {
  const now = timerMinutes();
  for (const b of $('timer-chips').children) b.classList.toggle('on', Number(b.dataset.minutes) === now);
  $('timer-start').disabled = now === null;
  $('timer-at').textContent = now === null ? 'Pick between 1 minute and 24 hours.'
    : `Shuts down at ${new Date(Date.now() + now * 60000).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.`;
}
$('timer-chips').replaceChildren(...[[15, '15 min'], [30, '30 min'], [45, '45 min'], [60, '1 hour'], [90, '1½ h'], [120, '2 hours']].map(([minutes, label]) => {
  const b = document.createElement('button');
  b.className = 'chip-button';
  b.dataset.minutes = minutes;
  b.textContent = label;
  b.onclick = () => { $('timer-hours').value = Math.floor(minutes / 60); $('timer-minutes').value = minutes % 60; renderTimerChoice(); };
  return b;
}));
for (const id of ['timer-hours', 'timer-minutes']) $(id).oninput = renderTimerChoice;
for (const id of ['timer-open', 'timer-change']) $(id).onclick = () => { renderTimerChoice(); openSheet('timer'); };
$('timer-start').onclick = () => {
  send({ type: 'shutdown_timer', minutes: timerMinutes() });
  $('sheet-timer').hidden = true;
};
$('timer-cancel').onclick = () => send({ type: 'shutdown_timer', minutes: 0 });

// ================================================================= clipboard, links and files

let clipIn = { id: null, kind: null, parts: [], count: 0 };
let lastFromPc = null;

function clipSay(text) {
  $('clip-message').textContent = text;
  if ($('sheet-clipboard').hidden) toast(text);
}

async function clipReceive(m) {
  const count = m.count | 0, index = m.index ?? -1;
  if (!['text', 'image'].includes(m.kind) || !(count >= 1 && count <= 20001) || !(index >= 0 && index < count)) return;
  if (m.id !== clipIn.id || count !== clipIn.count || m.kind !== clipIn.kind) clipIn = { id: m.id, kind: m.kind, parts: new Array(count), count };
  clipIn.parts[index] = String(m.data || '');
  if (clipIn.parts.some((p) => p === undefined)) return;
  const data = clipIn.parts.join('');
  const kind = clipIn.kind;
  clipIn = { id: null, kind: null, parts: [], count: 0 };
  lastFromPc = { kind, data };
  renderClipPreview();
  try {
    if (kind === 'text') {
      await navigator.clipboard.writeText(data);
    } else {
      const blob = new Blob([unb64(data)], { type: 'image/png' });
      await navigator.clipboard.write([new ClipboardItem({ 'image/png': blob })]);
    }
    clipSay(kind === 'image' ? 'Picture copied from the PC.' : 'Text copied from the PC.');
  } catch {
    clipSay(`Got the PC's ${kind === 'image' ? 'picture' : 'text'}: the browser didn't let PadLink put it on the clipboard. Tap Copy below.`);
  }
}

function renderClipPreview() {
  const box = $('clip-preview');
  box.hidden = !lastFromPc;
  if (!lastFromPc) return;
  box.replaceChildren();
  const label = document.createElement('div');
  label.className = 'hint';
  label.textContent = 'Last from the PC';
  box.append(label);
  if (lastFromPc.kind === 'text') {
    const t = document.createElement('div');
    t.className = 'clip-text';
    t.textContent = lastFromPc.data;
    box.append(t);
  } else {
    const img = document.createElement('img');
    img.src = `data:image/png;base64,${lastFromPc.data}`;
    img.alt = 'Picture from the PC';
    img.className = 'clip-image';
    box.append(img);
  }
  const copy = document.createElement('button');
  copy.className = 'text-button';
  copy.textContent = 'Copy';
  copy.onclick = async () => {
    try {
      if (lastFromPc.kind === 'text') await navigator.clipboard.writeText(lastFromPc.data);
      else await navigator.clipboard.write([new ClipboardItem({ 'image/png': new Blob([unb64(lastFromPc.data)], { type: 'image/png' }) })]);
      clipSay('Copied to this phone\'s clipboard.');
    } catch { clipSay('The browser didn\'t allow copying.'); }
  };
  box.append(copy);
}

/** Sends a clip in pieces that fit a frame: 8 000 text characters or 40 000 Base64 characters. */
function sendClip(kind, data, paste) {
  const size = kind === 'text' ? 8000 : 40000;
  const chunks = [];
  for (let i = 0; i < data.length; i += size) chunks.push(data.slice(i, i + size));
  if (!chunks.length) chunks.push('');
  const id = Date.now();
  chunks.forEach((chunk, index) => send({ type: 'clip_part', id, kind, index, count: chunks.length, data: chunk, paste }));
}

async function sendPhoneClipboard(paste) {
  try {
    if (navigator.clipboard.read) {
      for (const item of await navigator.clipboard.read()) {
        if (item.types.includes('image/png')) {
          const bytes = new Uint8Array(await (await item.getType('image/png')).arrayBuffer());
          if (bytes.length > 15e6) { clipSay('That picture is too big to send.'); return; }
          sendClip('image', b64(bytes), paste);
          clipSay('Sending picture…');
          return;
        }
      }
    }
    const text = (await navigator.clipboard.readText()).slice(0, 1000000);
    if (!text) { clipSay("The phone's clipboard is empty (or holds something other than text or a picture)."); return; }
    sendClip('text', text, paste);
    clipSay('Sending text…');
  } catch {
    clipSay('The browser didn\'t let PadLink read the clipboard. Allow it for this page, or paste into "Send to the PC" below.');
  }
}
$('clip-copy').onclick = () => sendPhoneClipboard(false);
$('clip-paste').onclick = () => sendPhoneClipboard(true);
$('clip-get').onclick = () => { send({ type: 'clip_get' }); clipSay('Asking the PC…'); };

$('share-input').oninput = () => { $('share-send').disabled = !$('share-input').value.trim(); };
$('share-form').onsubmit = (e) => {
  e.preventDefault();
  const text = $('share-input').value.trim();
  if (!text) return;
  send({ type: 'share_text', text });
  $('share-input').value = '';
  $('share-send').disabled = true;
};

// Files both ways, shown in a strip at the top while they go.
const transfers = new Map(); // id -> { name, size, done, el, out, parts?, url? }
const PART_BYTES = 36000;

function transferRow(id, name, outgoing) {
  const el = document.createElement('div');
  el.className = 'transfer';
  el.innerHTML = '<i></i><div class="transfer-text"><div class="ellipsis strong"></div><div class="hint"></div></div><progress max="1" value="0"></progress><button class="icon-button" aria-label="Dismiss"></button>';
  setIcon(el.querySelector('i'), outgoing ? 'upload' : 'download');
  setIcon(el.querySelector('button'), 'close');
  el.querySelector('.strong').textContent = name;
  el.querySelector('button').onclick = () => {
    const t = transfers.get(id);
    if (t && !t.done && t.out) { t.cancelled = true; send({ type: 'file_cancel', id }); }
    if (t?.url) URL.revokeObjectURL(t.url);
    transfers.delete(id);
    el.remove();
  };
  $('transfers').append(el);
  return el;
}
function transferStatus(t, text, fraction) {
  t.el.querySelector('.hint').textContent = text;
  const bar = t.el.querySelector('progress');
  bar.hidden = fraction === null;
  if (fraction !== null) bar.value = fraction;
}

$('file-input').onchange = async (e) => {
  const files = [...e.target.files];
  e.target.value = '';
  $('sheet-clipboard').hidden = true;
  for (const file of files) await sendFile(file);
};

async function sendFile(file) {
  const id = crypto.randomUUID().replaceAll('-', '');
  const t = { name: file.name, size: file.size, out: true, done: false };
  t.el = transferRow(id, file.name, true);
  transfers.set(id, t);
  send({ type: 'file_start', id, name: file.name, size: file.size });
  let index = 0;
  for (let at = 0; at < file.size || (at === 0 && index === 0); at += PART_BYTES) {
    if (t.cancelled || !session?.open) { transferStatus(t, 'Stopped', null); return; }
    const bytes = new Uint8Array(await file.slice(at, at + PART_BYTES).arrayBuffer());
    send({ type: 'file_part', id, index: index++, data: b64(bytes) });
    transferStatus(t, 'Sending…', file.size ? Math.min(1, (at + bytes.length) / file.size) : 1);
    // Don't pile megabytes up in the browser: wait while the connection is busy.
    while (session?.open && session.buffered > 1 << 20) await new Promise((r) => setTimeout(r, 50));
    if (!file.size) break;
  }
  send({ type: 'file_end', id });
  transferStatus(t, 'Waiting for the PC…', 1);
}

function fileSent(id, ok, detail) {
  const t = transfers.get(id);
  if (!t || !t.out) return;
  t.done = true;
  transferStatus(t, ok ? `Saved on the PC${detail ? ` as ${detail}` : ''}` : `Not sent: ${detail || 'the PC refused it'}`, null);
}

function fileReceive(m) {
  const id = String(m.id || '').slice(0, 64);
  if (!id) return;
  if (m.type === 'file_start') {
    const name = String(m.name || 'file').replace(/[\\/:*?"<>|]/g, '_').slice(0, 200);
    const t = { name, size: Number(m.size) || 0, out: false, done: false, parts: [], got: 0 };
    t.el = transferRow(id, name, false);
    transfers.set(id, t);
    transferStatus(t, 'Receiving…', 0);
    return;
  }
  const t = transfers.get(id);
  if (!t || t.out || t.done) return;
  if (m.type === 'file_part') {
    const bytes = unb64(String(m.data || ''));
    t.parts.push(bytes);
    t.got += bytes.length;
    transferStatus(t, 'Receiving…', t.size ? Math.min(1, t.got / t.size) : null);
  } else if (m.type === 'file_cancel') {
    t.done = true;
    t.parts = [];
    transferStatus(t, 'Stopped by the PC', null);
  } else if (m.type === 'file_end') {
    t.done = true;
    t.url = URL.createObjectURL(new Blob(t.parts));
    t.parts = [];
    send({ type: 'file_saved', id, name: t.name });
    const save = () => { const a = document.createElement('a'); a.href = t.url; a.download = t.name; a.click(); };
    transferStatus(t, 'From the PC · tap to save', null);
    t.el.querySelector('.transfer-text').onclick = save;
    save();
  }
}

// ================================================================= ring my phone

let ringing = null;
function ring() {
  if (ringing) return;
  let ctx;
  try { ctx = new AudioContext(); ctx.resume(); } catch { toast('The PC is ringing this phone.'); return; }
  const beep = () => {
    for (const at of [0, 0.25]) {
      const o = ctx.createOscillator();
      const g = ctx.createGain();
      o.frequency.value = 1320;
      g.gain.setValueAtTime(0.5, ctx.currentTime + at);
      g.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + at + 0.2);
      o.connect(g).connect(ctx.destination);
      o.start(ctx.currentTime + at);
      o.stop(ctx.currentTime + at + 0.2);
    }
    navigator.vibrate?.([200, 100, 200]);
  };
  beep();
  const timer = setInterval(beep, 1000);
  const stop = () => { clearInterval(timer); ctx.close(); ringing = null; $('dialog').hidden = true; };
  ringing = setTimeout(stop, 30000);
  $('dialog-title').textContent = 'Found it?';
  $('dialog-text').textContent = `${store.pcName || 'The PC'} is ringing this phone.`;
  $('dialog-ok').textContent = 'Stop';
  $('dialog-cancel').hidden = true;
  $('dialog').hidden = false;
  $('dialog-ok').onclick = () => { clearTimeout(ringing); stop(); };
}

// ================================================================= settings sheet

function openSettings() {
  $('set-speed').value = settings.pointerSpeed;
  $('set-scroll').value = settings.scrollSpeed;
  $('set-natural').checked = settings.natural;
  $('set-left').checked = settings.leftHanded;
  $('set-drag-seek').checked = settings.dragToSeek;
  $('set-vibrate').checked = settings.vibrate;
  renderSpeeds();
  renderTabLayout();
  $('latency').textContent = `Encrypted${session?.latencyMs != null ? ` · ${session.latencyMs} ms` : ''}`;
  openSheet('settings');
}
function renderSpeeds() {
  $('speed-value').textContent = `${Math.round(settings.pointerSpeed * 100)}%`;
  $('scroll-value').textContent = `${Math.round(settings.scrollSpeed * 100)}%`;
}
$('set-speed').oninput = (e) => { settings.pointerSpeed = clampSpeed(e.target.value); saveSettings(); renderSpeeds(); };
$('set-scroll').oninput = (e) => { settings.scrollSpeed = clampSpeed(e.target.value); saveSettings(); renderSpeeds(); };
$('set-natural').onchange = (e) => { settings.natural = e.target.checked; saveSettings(); };
$('set-left').onchange = (e) => { settings.leftHanded = e.target.checked; saveSettings(); applyHandedness(); };
$('set-drag-seek').onchange = (e) => { settings.dragToSeek = e.target.checked; saveSettings(); };
$('set-vibrate').onchange = (e) => { settings.vibrate = e.target.checked; saveSettings(); };
$('reset-speeds').onclick = () => {
  Object.assign(settings, { pointerSpeed: 1, scrollSpeed: 1, natural: true });
  saveSettings();
  openSettings();
};

function renderTabLayout() {
  const order = tabOrder();
  $('tab-layout').replaceChildren(...order.map((n, i) => {
    const row = document.createElement('div');
    row.className = 'layout-row';
    const icon = document.createElement('i');
    setIcon(icon, n.icon);
    const label = document.createElement('span');
    label.textContent = n.label;
    const move = (by, iconName, word) => {
      const b = document.createElement('button');
      b.className = 'icon-button';
      setIcon(b, iconName);
      b.setAttribute('aria-label', `Move ${n.label} ${word}`);
      b.disabled = i + by < 0 || i + by >= order.length;
      b.onclick = () => {
        const ids = order.map((x) => x.id);
        ids.splice(i + by, 0, ids.splice(i, 1)[0]);
        settings.tabOrder = ids;
        saveSettings();
        renderTabLayout();
        renderTabs();
      };
      return b;
    };
    let toggle;
    if (ALWAYS.includes(n.id)) {
      toggle = document.createElement('small');
      toggle.textContent = 'Always';
      toggle.className = 'hint always';
    } else {
      toggle = document.createElement('input');
      toggle.type = 'checkbox';
      toggle.checked = !settings.tabHidden.includes(n.id);
      toggle.setAttribute('aria-label', `Show ${n.label}`);
      toggle.onchange = () => {
        settings.tabHidden = toggle.checked ? settings.tabHidden.filter((x) => x !== n.id) : [...settings.tabHidden, n.id];
        saveSettings();
        renderTabs();
      };
    }
    row.append(icon, label, move(-1, 'expand_less', 'up'), move(1, 'expand_more', 'down'), toggle);
    return row;
  }));
}
$('reset-tabs').onclick = () => { settings.tabOrder = null; settings.tabHidden = []; saveSettings(); renderTabLayout(); renderTabs(); };

$('disconnect-button').onclick = () => {
  $('sheet-settings').hidden = true;
  stayDisconnected = true;
  audioLink.stop();
  const s = session;
  session = null;
  s?.close(true);
  showStart(`Disconnected from ${store.pcName || 'the PC'}.`, { retry: true });
};

$('unpair-button').onclick = async () => {
  if (!await ask('Unpair this browser?', `You'll need to pair again (with a new code) to use ${store.pcName || 'the PC'} from here. You can forget it on the PC too, from the tray menu.`, 'Unpair')) return;
  $('sheet-settings').hidden = true;
  forgetPairing();
  const s = session;
  session = null;
  s?.close(true);
  showStart('Unpaired.', { intro: true });
};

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

applyHandedness();
renderTabs();
renderVolume();
renderMedia();
renderDiscord();
renderAudio();
if (!window.isSecureContext || !crypto.subtle) {
  showStart('This page needs HTTPS. Open it with the https:// address the PC shows.');
} else {
  window.addEventListener('pagehide', () => { audioLink.stop(); session?.close(true); });
  connect();
}
