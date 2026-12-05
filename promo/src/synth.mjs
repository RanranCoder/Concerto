// 原创配乐合成：96 BPM，C 大调，pad + 琶音 + bass + 轻鼓，纯代码生成，无版权素材
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = path.dirname(fileURLToPath(import.meta.url));
const SR = 44100, DUR = 62.5, N = Math.floor(SR * DUR);
const L = new Float32Array(N), R = new Float32Array(N);
const SL = new Float32Array(N), SR_ = new Float32Array(N);

const BPM = 96, BEAT = 60 / BPM, BAR = BEAT * 4, EIGHTH = BEAT / 2;
const mtof = (m) => 440 * Math.pow(2, (m - 69) / 12);
const TAU = Math.PI * 2;

function add(i, l, r, send) {
  if (i < 0 || i >= N) return;
  L[i] += l; R[i] += r;
  if (send) { SL[i] += l * send; SR_[i] += r * send; }
}
const panLR = (p) => { const a = (p + 1) * Math.PI / 4; return [Math.cos(a), Math.sin(a)]; };

// 和弦：Cadd9 → Gadd9 → Am7 → Fadd9
const CHORDS = [
  { bass: 36 + 12, pad: [60, 64, 67, 74] },   // C: C4 E4 G4 D5
  { bass: 43,      pad: [59, 62, 67, 69] },   // G: B3 D4 G4 A4
  { bass: 45,      pad: [60, 64, 67, 69] },   // Am7
  { bass: 41,      pad: [53, 60, 65, 67] }    // Fadd9
];

// ---------- pad ----------
function pad(t0, dur, midi, amp, pan) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const att = 0.55, rel = 1.0;
  const i0 = Math.floor(t0 * SR), len = Math.floor((dur + rel) * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = t < att ? t / att : (t < dur ? 1 : Math.max(0, 1 - (t - dur) / rel));
    const e2 = env * env * (3 - 2 * env);
    const ph = TAU * f * t;
    const s = (Math.sin(ph) + 0.32 * Math.sin(2 * ph + 0.3) + 0.1 * Math.sin(3 * ph)) * 0.5
            + (Math.sin(ph * 1.004) + 0.3 * Math.sin(2 * ph * 1.004)) * 0.5;
    const v = s * e2 * amp;
    add(i0 + k, v * pl, v * pr, 0.55);
  }
}

// ---------- 琶音 pluck ----------
function pluck(t0, midi, amp, pan) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.9 * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = Math.min(1, t / 0.004) * Math.exp(-t * 5.5);
    const ph = TAU * f * t;
    const s = Math.sin(ph) + 0.45 * Math.sin(2 * ph) * Math.exp(-t * 9) + 0.18 * Math.sin(3 * ph) * Math.exp(-t * 14);
    const v = s * env * amp;
    add(i0 + k, v * pl, v * pr, 0.4);
  }
}

// ---------- bass ----------
function bass(t0, midi, amp, dur) {
  const f = mtof(midi);
  const i0 = Math.floor(t0 * SR), len = Math.floor(dur * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = Math.min(1, t / 0.012) * Math.exp(-t * 1.9) * (t > dur - 0.08 ? Math.max(0, (dur - t) / 0.08) : 1);
    const ph = TAU * f * t;
    const s = Math.sin(ph) + 0.25 * Math.sin(2 * ph);
    const v = s * env * amp;
    add(i0 + k, v, v, 0.05);
  }
}

// ---------- kick ----------
function kick(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.32 * SR);
  let ph = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const f = 46 + 78 * Math.exp(-t * 26);
    ph += TAU * f / SR;
    const env = Math.min(1, t / 0.003) * Math.exp(-t * 11);
    const v = Math.sin(ph) * env * amp;
    add(i0 + k, v, v, 0.02);
  }
}

// ---------- hat ----------
let seed = 12345;
const rnd = () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 4294967296 * 2 - 1; };
function hat(t0, amp, pan) {
  const [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.06 * SR);
  let prev = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const n = rnd();
    const hp = n - prev; prev = n;
    const v = hp * Math.exp(-t * 70) * amp;
    add(i0 + k, v * pl, v * pr, 0.15);
  }
}

// ---------- whoosh ----------
function whoosh(t0, amp, dur = 0.55) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(dur * SR);
  let lp = 0;
  for (let k = 0; k < len; k++) {
    const p = k / len;
    const env = Math.sin(Math.PI * p) ** 2;
    const a = 0.02 + 0.25 * p;
    lp += a * (rnd() - lp);
    const v = lp * env * amp;
    add(i0 + k, v * (1 - p * 0.6), v * (0.4 + p * 0.6), 0.5);
  }
}

// ---------- click ----------
function click(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.12 * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const v = (Math.sin(TAU * 1750 * t) * Math.exp(-t * 95) + 0.6 * Math.sin(TAU * 880 * t) * Math.exp(-t * 60)) * amp;
    add(i0 + k, v, v, 0.25);
  }
}

// ---------- ding ----------
function ding(t0, midi, amp) {
  const f = mtof(midi);
  const i0 = Math.floor(t0 * SR), len = Math.floor(1.6 * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const s = Math.sin(TAU * f * t) * Math.exp(-t * 3.2)
            + 0.5 * Math.sin(TAU * f * 2.0 * t) * Math.exp(-t * 5)
            + 0.25 * Math.sin(TAU * f * 3.01 * t) * Math.exp(-t * 8);
    const v = s * Math.min(1, t / 0.003) * amp;
    add(i0 + k, v * 0.9, v, 0.7);
  }
}

// ---------- 编曲 ----------
const BARS = 24;
for (let b = 0; b < BARS; b++) {
  const t0 = b * BAR;
  const ch = CHORDS[b % 4];
  const sec = b < 2 ? 0 : (b < 8 ? 1 : (b < 16 ? 2 : (b < 20 ? 3 : 4)));
  // pad
  ch.pad.forEach((m, i) => pad(t0 - 0.05, BAR, m, sec === 0 ? 0.05 : 0.062, (i - 1.5) * 0.35));
  // bass
  if (sec >= 1) {
    bass(t0, ch.bass, 0.2, BEAT * 1.9);
    bass(t0 + BEAT * 2, ch.bass, 0.15, BEAT * 1.6);
    if (sec >= 2) bass(t0 + BEAT * 3.5, ch.bass + 12, 0.1, BEAT * 0.5);
  }
  // 琶音
  const pat = [0, 1, 2, 3, 2, 1, 2, 3];
  for (let e = 0; e < 8; e++) {
    if (sec === 0 && e % 2 === 1) continue;
    const m = ch.pad[pat[e]] + 12;
    pluck(t0 + e * EIGHTH, m, sec === 0 ? 0.055 : (sec === 4 ? 0.06 : 0.075), (e % 2 === 0 ? -0.45 : 0.45));
  }
  // 鼓
  if (sec === 2 || sec === 3) {
    kick(t0, 0.3); kick(t0 + BEAT * 2, 0.26);
    for (let e = 0; e < 8; e++) if (e % 2 === 1) hat(t0 + e * EIGHTH, 0.035, e % 4 === 1 ? -0.3 : 0.3);
  } else if (sec === 1) {
    for (let e = 0; e < 8; e++) if (e % 2 === 1) hat(t0 + e * EIGHTH, 0.022, 0.2);
  }
}

// 转场与交互音效
[4.7, 11.7, 20.3, 30.5, 38.3, 41.7, 48.5, 55.5].forEach((t) => whoosh(t - 0.28, 0.05));
click(18.25, 0.16);
click(34.7, 0.18);
ding(39.0, 79, 0.085);
ding(39.12, 84, 0.06);

// ---------- 混响（Schroeder） ----------
function reverb(inL, inR) {
  const outL = new Float32Array(N), outR = new Float32Array(N);
  const combs = [1557, 1617, 1491, 1422, 1277, 1356];
  const fb = 0.86, damp = 0.28;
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
for (let i = 0; i < N; i++) { L[i] += wl[i] * 0.55; R[i] += wr[i] * 0.55; }

// ---------- 母带：归一化 + 淡入淡出 ----------
let peak = 0;
for (let i = 0; i < N; i++) peak = Math.max(peak, Math.abs(L[i]), Math.abs(R[i]));
const gain = 0.86 / peak;
const fadeIn = 0.35 * SR, fadeOut = 3.2 * SR;
const out = Buffer.alloc(44 + N * 4);
out.write('RIFF', 0); out.writeUInt32LE(36 + N * 4, 4); out.write('WAVE', 8);
out.write('fmt ', 12); out.writeUInt32LE(16, 16); out.writeUInt16LE(1, 20); out.writeUInt16LE(2, 22);
out.writeUInt32LE(SR, 24); out.writeUInt32LE(SR * 4, 28); out.writeUInt16LE(4, 32); out.writeUInt16LE(16, 34);
out.write('data', 36); out.writeUInt32LE(N * 4, 40);
for (let i = 0; i < N; i++) {
  let g = gain;
  if (i < fadeIn) g *= i / fadeIn;
  if (i > N - fadeOut) g *= Math.max(0, (N - i) / fadeOut) ** 1.6;
  const l = Math.max(-1, Math.min(1, L[i] * g)), r = Math.max(-1, Math.min(1, R[i] * g));
  out.writeInt16LE(Math.round(l * 32767), 44 + i * 4);
  out.writeInt16LE(Math.round(r * 32767), 46 + i * 4);
}
const file = path.join(dir, 'bgm.wav');
fs.writeFileSync(file, out);
console.log(file, (out.length / 1048576).toFixed(1) + ' MB', 'peak=' + peak.toFixed(3));
