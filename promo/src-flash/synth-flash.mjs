// 快闪版配乐：120 BPM（每拍 0.5s，与镜头切点对齐），Am–F–C–G，纯代码合成
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = path.dirname(fileURLToPath(import.meta.url));
const SR = 44100, DUR = 62.4, N = Math.floor(SR * DUR);
const L = new Float32Array(N), R = new Float32Array(N);
const SL = new Float32Array(N), SR_ = new Float32Array(N);

const BPM = 120, BEAT = 60 / BPM, BAR = BEAT * 4, EIGHTH = BEAT / 2, SIXTEENTH = BEAT / 4;
const mtof = (m) => 440 * Math.pow(2, (m - 69) / 12);
const TAU = Math.PI * 2;

function add(i, l, r, send) {
  if (i < 0 || i >= N) return;
  L[i] += l; R[i] += r;
  if (send) { SL[i] += l * send; SR_[i] += r * send; }
}
const panLR = (p) => { const a = (p + 1) * Math.PI / 4; return [Math.cos(a), Math.sin(a)]; };

let seed = 987654321;
const rnd = () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 4294967296 * 2 - 1; };

// Am – F – C – G
const CHORDS = [
  { bass: 33, pad: [57, 60, 64, 67] },   // Am7
  { bass: 29, pad: [57, 60, 65, 67] },   // Fadd9
  { bass: 36, pad: [55, 60, 64, 67] },   // C
  { bass: 31, pad: [55, 59, 62, 67] }    // G
];

function pad(t0, dur, midi, amp, pan) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const att = 0.25, rel = 0.5;
  const i0 = Math.floor(t0 * SR), len = Math.floor((dur + rel) * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = t < att ? t / att : (t < dur ? 1 : Math.max(0, 1 - (t - dur) / rel));
    const ph = TAU * f * t;
    const s = (Math.sin(ph) + 0.4 * Math.sin(2 * ph) + 0.16 * Math.sin(3 * ph)) * 0.5
            + (Math.sin(ph * 1.005) + 0.3 * Math.sin(2 * ph * 1.005)) * 0.5;
    const v = s * env * amp;
    add(i0 + k, v * pl, v * pr, 0.5);
  }
}
function pluck(t0, midi, amp, pan, dec = 7) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.5 * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = Math.min(1, t / 0.003) * Math.exp(-t * dec);
    const ph = TAU * f * t;
    const s = Math.sin(ph) + 0.5 * Math.sin(2 * ph) * Math.exp(-t * 10) + 0.25 * Math.sin(3 * ph) * Math.exp(-t * 16);
    const v = s * env * amp;
    add(i0 + k, v * pl, v * pr, 0.35);
  }
}
function lead(t0, midi, dur, amp, pan) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor((dur + 0.25) * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = Math.min(1, t / 0.008) * (t < dur ? 1 : Math.max(0, 1 - (t - dur) / 0.25)) * (0.75 + 0.25 * Math.exp(-t * 6));
    const vib = 1 + 0.004 * Math.sin(TAU * 5.5 * t);
    const ph = TAU * f * vib * t;
    const s = Math.sin(ph) + 0.35 * Math.sin(2 * ph) + 0.15 * Math.sin(3 * ph);
    const v = s * env * amp;
    add(i0 + k, v * pl, v * pr, 0.45);
  }
}
function bass(t0, midi, amp, dur) {
  const f = mtof(midi);
  const i0 = Math.floor(t0 * SR), len = Math.floor(dur * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = Math.min(1, t / 0.006) * Math.exp(-t * 3.2) * (t > dur - 0.03 ? Math.max(0, (dur - t) / 0.03) : 1);
    const ph = TAU * f * t;
    const s = Math.sin(ph) + 0.45 * Math.sin(2 * ph) * Math.exp(-t * 6) + 0.2 * Math.sin(3 * ph) * Math.exp(-t * 9);
    const v = s * env * amp;
    add(i0 + k, v, v, 0.04);
  }
}
function kick(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.3 * SR);
  let ph = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const f = 48 + 95 * Math.exp(-t * 30);
    ph += TAU * f / SR;
    const env = Math.min(1, t / 0.002) * Math.exp(-t * 12);
    const click = rnd() * Math.exp(-t * 220) * 0.25;
    const v = (Math.sin(ph) + click) * env * amp;
    add(i0 + k, v, v, 0.02);
  }
}
function clap(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.22 * SR);
  let lp = 0, hp = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const n = rnd();
    lp += 0.35 * (n - lp);
    hp = lp - 0.9 * (lp - hp);
    const burst = (t < 0.012 || (t > 0.018 && t < 0.03)) ? 1 : Math.exp(-(t - 0.03) * 22);
    const env = t < 0.03 ? burst : Math.exp(-(t - 0.03) * 20);
    const v = hp * env * amp;
    add(i0 + k, v * 0.9, v, 0.3);
  }
}
function hat(t0, amp, pan, dec = 75) {
  const [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.12 * SR);
  let prev = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const n = rnd();
    const h = n - prev; prev = n;
    const v = h * Math.exp(-t * dec) * amp;
    add(i0 + k, v * pl, v * pr, 0.12);
  }
}
function impact(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(1.1 * SR);
  let ph = 0, lp = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const f = 38 + 60 * Math.exp(-t * 9);
    ph += TAU * f / SR;
    lp += 0.06 * (rnd() - lp);
    const v = (Math.sin(ph) * Math.exp(-t * 4.5) + lp * 2.2 * Math.exp(-t * 7)) * amp;
    add(i0 + k, v, v, 0.35);
  }
}
function riser(t0, dur, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(dur * SR);
  let lp = 0;
  for (let k = 0; k < len; k++) {
    const p = k / len;
    const a = 0.02 + 0.5 * p * p;
    lp += a * (rnd() - lp);
    const v = lp * Math.pow(p, 2) * amp;
    add(i0 + k, v, v, 0.4);
  }
}
function tick(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.07 * SR);
  let lp = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    lp += 0.5 * (rnd() - lp);
    const v = (lp * Math.exp(-t * 60) + Math.sin(TAU * 2400 * t) * Math.exp(-t * 120) * 0.4) * amp;
    add(i0 + k, v, v, 0.2);
  }
}
function click(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.14 * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const v = (Math.sin(TAU * 1900 * t) * Math.exp(-t * 90) + 0.6 * Math.sin(TAU * 950 * t) * Math.exp(-t * 55)) * amp;
    add(i0 + k, v, v, 0.25);
  }
}
function ding(t0, midi, amp) {
  const f = mtof(midi);
  const i0 = Math.floor(t0 * SR), len = Math.floor(1.4 * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const s = Math.sin(TAU * f * t) * Math.exp(-t * 3.5) + 0.5 * Math.sin(TAU * f * 2 * t) * Math.exp(-t * 5.5) + 0.25 * Math.sin(TAU * f * 3.01 * t) * Math.exp(-t * 9);
    const v = s * Math.min(1, t / 0.003) * amp;
    add(i0 + k, v * 0.9, v, 0.7);
  }
}

/* ---------- 编曲 ---------- */
const BARS = 31;
for (let b = 0; b < BARS; b++) {
  const t0 = b * BAR;
  const ch = CHORDS[b % 4];
  const sec = b < 3 ? 0 : (b < 11 ? 1 : (b < 15 ? 2 : (b < 20 ? 3 : (b < 25 ? 4 : (b < 28 ? 5 : 6)))));

  ch.pad.forEach((m, i) => pad(t0, BAR, m, sec === 6 ? 0.05 : 0.055, (i - 1.5) * 0.4));

  // bass：八分音符律动
  if (sec >= 1 && sec <= 5) {
    for (let e = 0; e < 8; e++) {
      const oct = (e === 3 || e === 7) ? 12 : 0;
      bass(t0 + e * EIGHTH, ch.bass + oct, e % 2 === 0 ? 0.2 : 0.13, EIGHTH * 0.92);
    }
  } else if (sec === 0 || sec === 6) {
    bass(t0, ch.bass, 0.2, BEAT * 1.9);
    bass(t0 + BEAT * 2, ch.bass, 0.14, BEAT * 1.6);
  }

  // 琶音：十六分音符
  const pat = [0, 1, 2, 3, 2, 1, 3, 2, 0, 2, 1, 3, 2, 3, 1, 2];
  for (let s = 0; s < 16; s++) {
    if (sec === 0 && s % 2 === 1) continue;
    if (sec === 6 && s % 4 !== 0) continue;
    const m = ch.pad[pat[s]] + 12 + (s % 8 === 7 ? 12 : 0);
    pluck(t0 + s * SIXTEENTH, m, sec === 0 || sec === 6 ? 0.05 : 0.062, (s % 2 === 0 ? -0.5 : 0.5), 9);
  }

  // 鼓
  if (sec >= 1 && sec <= 5) {
    for (let q = 0; q < 4; q++) kick(t0 + q * BEAT, 0.34);
    if (sec >= 2) { clap(t0 + BEAT, 0.16); clap(t0 + BEAT * 3, 0.18); }
    for (let s = 0; s < 16; s++) {
      if (s % 4 === 2) hat(t0 + s * SIXTEENTH, 0.05, s % 8 === 2 ? -0.3 : 0.3, 55);
      else if (sec >= 3) hat(t0 + s * SIXTEENTH, 0.022, s % 2 ? 0.4 : -0.4, 110);
    }
  } else if (sec === 0) {
    kick(t0, 0.3); kick(t0 + BEAT * 2, 0.26);
  } else if (sec === 6) {
    kick(t0, 0.26);
  }
}

// 主旋律（结果段）
const MEL = [
  [76, 0, 1], [79, 1, 1], [76, 2, 1], [72, 3, 1],
  [74, 4, 1], [77, 5, 1], [76, 6, 2],
  [79, 8, 1], [84, 9, 1], [83, 10, 1], [79, 11, 1],
  [74, 12, 1], [79, 13, 1], [83, 14, 2]
];
for (let rep = 0; rep < 2; rep++) {
  const base = 40 + rep * 8; // 第 21 小节起（40s）
  MEL.forEach(([m, beat, len]) => lead(base + beat * BEAT, m, len * BEAT * 0.9, 0.075, 0.15));
}

/* ---------- 音效与卡点 ---------- */
const CUTS = [0, 1.5, 3, 4.5, 5, 5.5, 6, 7.5, 8.5, 9.5, 10.5, 11.5, 13, 14.5, 15.5, 16.5, 17.5, 18, 18.5, 19.5, 21, 22,
  25, 25.5, 27, 27.5, 28, 28.5, 30, 32.5, 34, 35.5, 37.5, 38, 39.5,
  41.5, 41.8333, 42.1667, 42.5, 42.8333, 43.1667, 43.5, 45, 47, 48.5, 50, 52.5, 54, 55.5, 56.5, 59, 61];
CUTS.forEach((t) => { if (t > 0) tick(t, 0.075); });
[6, 22, 30, 39.5, 50, 56.5].forEach((t) => impact(t, 0.3));
[5.5, 21.5, 29.5, 39, 49.5, 56].forEach((t) => riser(t - 0.9, 0.9, 0.12));
click(25.12, 0.2);
click(37.6, 0.2);
ding(39.55, 79, 0.09);
ding(39.67, 84, 0.07);
ding(59.05, 76, 0.08);
ding(61.0, 84, 0.1);

/* ---------- 混响 ---------- */
function reverb(inL, inR) {
  const outL = new Float32Array(N), outR = new Float32Array(N);
  const combs = [1557, 1617, 1491, 1422, 1277, 1356];
  const fb = 0.84, damp = 0.3;
  for (const [inp, out] of [[inL, outL], [inR, outR]]) {
    const acc = new Float32Array(N);
    for (const d of combs) {
      const buf = new Float32Array(d);
      let idx = 0, store = 0;
      for (let i = 0; i < N; i++) {
        const y = buf[idx];
        store = y * (1 - damp) + store * damp;
        buf[idx] = inp[i] + store * fb;
        idx = (idx + 1) % d;
        acc[i] += y;
      }
    }
    for (const d of [225, 556]) {
      const buf = new Float32Array(d);
      let idx = 0;
      for (let i = 0; i < N; i++) {
        const bo = buf[idx];
        const x = acc[i];
        buf[idx] = x + bo * 0.5;
        acc[i] = bo - x * 0.5;
        idx = (idx + 1) % d;
      }
    }
    for (let i = 0; i < N; i++) out[i] = acc[i] / combs.length;
  }
  return [outL, outR];
}
const [wl, wr] = reverb(SL, SR_);
for (let i = 0; i < N; i++) { L[i] += wl[i] * 0.45; R[i] += wr[i] * 0.45; }

// 软限幅 + 归一化
for (let i = 0; i < N; i++) { L[i] = Math.tanh(L[i] * 1.15); R[i] = Math.tanh(R[i] * 1.15); }
let peak = 0;
for (let i = 0; i < N; i++) peak = Math.max(peak, Math.abs(L[i]), Math.abs(R[i]));
const gain = 0.88 / peak;
const fadeIn = 0.08 * SR, fadeOut = 1.2 * SR;
const out = Buffer.alloc(44 + N * 4);
out.write('RIFF', 0); out.writeUInt32LE(36 + N * 4, 4); out.write('WAVE', 8);
out.write('fmt ', 12); out.writeUInt32LE(16, 16); out.writeUInt16LE(1, 20); out.writeUInt16LE(2, 22);
out.writeUInt32LE(SR, 24); out.writeUInt32LE(SR * 4, 28); out.writeUInt16LE(4, 32); out.writeUInt16LE(16, 34);
out.write('data', 36); out.writeUInt32LE(N * 4, 40);
for (let i = 0; i < N; i++) {
  let g = gain;
  if (i < fadeIn) g *= i / fadeIn;
  if (i > N - fadeOut) g *= Math.max(0, (N - i) / fadeOut) ** 1.4;
  out.writeInt16LE(Math.round(Math.max(-1, Math.min(1, L[i] * g)) * 32767), 44 + i * 4);
  out.writeInt16LE(Math.round(Math.max(-1, Math.min(1, R[i] * g)) * 32767), 46 + i * 4);
}
const file = path.join(dir, 'bgm-flash.wav');
fs.writeFileSync(file, out);
console.log(file, (out.length / 1048576).toFixed(1) + ' MB', 'peak=' + peak.toFixed(3));
