// PadLink web version: sound, on the browser's audio thread (AudioWorklet). The same rules as the
// app's AudioLink.kt and MicGain.kt, so the browser behaves like the phone app.
'use strict';

const RATE = 48000;

/**
 * Plays the PC's sound (48 kHz stereo 16-bit) through a small buffer sized to the waits seen
 * between pieces: the longest of the last 15 s plus 30 ms (50–300 ms). Waits of 500 ms or more
 * are the PC being silent, not Wi-Fi. If more than needed was in hand for 4 s straight, the
 * surplus is skipped so the sound doesn't drift behind.
 */
class Player extends AudioWorkletProcessor {
  constructor() {
    super();
    this.queue = [];      // Int16Array pieces, stereo interleaved
    this.offset = 0;      // samples already played from queue[0]
    this.queuedFrames = 0;
    this.buffering = true;
    this.target = 50;
    this.lastArrival = 0;
    this.gaps = [];       // [time, length] in ms
    this.windowStart = 0;
    this.windowMin = Infinity;
    this.port.onmessage = (e) => this.add(new Int16Array(e.data));
  }

  queuedMs() { return this.queuedFrames * 1000 / RATE; }

  add(pcm) {
    const now = currentTime * 1000;
    const gap = now - this.lastArrival;
    if (this.lastArrival > 0 && gap >= 30 && gap < 500) this.gaps.push([now, gap]);
    while (this.gaps.length && now - this.gaps[0][0] > 15000) this.gaps.shift();
    const longest = this.gaps.reduce((m, g) => Math.max(m, g[1]), 0);
    this.target = Math.min(300, Math.max(50, longest + 30));
    this.lastArrival = now;
    this.queue.push(pcm);
    this.queuedFrames += pcm.length / 2;
  }

  process(_inputs, outputs) {
    const [left, right] = outputs[0];
    const now = currentTime * 1000;
    if (this.buffering) {
      if (this.queuedMs() < this.target) return true; // silence while it fills
      this.buffering = false;
      this.windowStart = now;
      this.windowMin = Infinity;
    }

    // Some sound was always in hand beyond a small margin: that much is pure delay.
    const inHand = this.queuedMs();
    this.windowMin = Math.min(this.windowMin, inHand);
    if (now - this.windowStart > 4000) {
      let excess = Math.min(this.windowMin - 25, inHand - this.target);
      while (excess > 0 && this.queue.length > 1) {
        const piece = this.queue.shift();
        const frames = (piece.length - this.offset) / 2;
        this.queuedFrames -= frames;
        this.offset = 0;
        excess -= frames * 1000 / RATE;
      }
      this.windowStart = now;
      this.windowMin = Infinity;
    }

    for (let i = 0; i < left.length; i++) {
      const piece = this.queue[0];
      if (!piece) {
        // Ran dry: refill to the target before playing on.
        this.buffering = true;
        break;
      }
      left[i] = piece[this.offset] / 32768;
      right[i] = piece[this.offset + 1] / 32768;
      this.offset += 2;
      this.queuedFrames--;
      if (this.offset >= piece.length) { this.queue.shift(); this.offset = 0; }
    }
    return true;
  }
}

/**
 * Records the microphone in 20 ms pieces of 48 kHz mono 16-bit, with automatic gain: quiet speech
 * is raised (up to about +22 dB) slowly, loud speech lowered quickly, silence leaves the gain alone, and
 * peaks are softly limited instead of clipping.
 */
class Mic extends AudioWorkletProcessor {
  constructor() {
    super();
    this.buffer = new Float32Array(960);
    this.filled = 0;
    this.gain = 3;
  }

  process(inputs) {
    const input = inputs[0]?.[0];
    if (!input) return true;
    let at = 0;
    while (at < input.length) {
      const n = Math.min(input.length - at, this.buffer.length - this.filled);
      this.buffer.set(input.subarray(at, at + n), this.filled);
      this.filled += n;
      at += n;
      if (this.filled === this.buffer.length) {
        const pcm = this.encode(this.buffer);
        this.port.postMessage(pcm, [pcm]);
        this.filled = 0;
      }
    }
    return true;
  }

  encode(samples) {
    let sum = 0;
    for (const s of samples) sum += s * s;
    const rms = Math.sqrt(sum / samples.length) * 32768;
    if (rms > 180) {
      const wanted = Math.min(12, Math.max(1, 3300 / rms));
      this.gain = wanted < this.gain ? Math.max(wanted, this.gain * 0.8) : Math.min(wanted, this.gain * 1.03);
    }
    const out = new Int16Array(samples.length);
    const KNEE = 24000, FULL = 32767;
    for (let i = 0; i < samples.length; i++) {
      const x = samples[i] * 32768 * this.gain;
      const a = Math.abs(x);
      const y = a <= KNEE ? a : KNEE + (FULL - KNEE) * (1 - 1 / (1 + (a - KNEE) / (FULL - KNEE)));
      out[i] = Math.max(-32768, Math.min(32767, Math.round(x < 0 ? -y : y)));
    }
    return out.buffer;
  }
}

registerProcessor('padlink-player', Player);
registerProcessor('padlink-mic', Mic);
