// 协奏篇 II 配乐：120 BPM（每拍 0.5s，与镜头切点对齐），Am–F–C–G，纯代码合成，120 秒
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = path.dirname(fileURLToPath(import.meta.url));
const SR = 44100, DUR = 120.4, N = Math.floor(SR * DUR);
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

let seed = 20261205;
const rnd = () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 4294967296 * 2 - 1; };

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
// 0 序章 / 1 第一乐章 / 2 第二乐章 / 3 第三乐章 / 4 第四乐章 / 5 第五乐章 / 6 第六乐章 / 7 幕后 / 8 尾声
const secOfBar = (b) => {
  if (b < 4) return 0;
  if (b < 12) return 1;
  if (b < 24) return 2;
  if (b < 34) return 3;
  if (b < 43) return 4;
  if (b < 51) return 5;
  if (b < 55) return 6;
  if (b < 57) return 7;
  return 8;
};

const BARS = 60;
for (let b = 0; b < BARS; b++) {
  const t0 = b * BAR;
  const ch = CHORDS[b % 4];
  const sec = secOfBar(b);
  const full = [2, 3, 4, 5, 6].includes(sec);

  ch.pad.forEach((m, i) => pad(t0, BAR, m, sec === 8 ? 0.055 : 0.05, (i - 1.5) * 0.4));

  // bass
  if (full) {
    for (let e = 0; e < 8; e++) {
      const oct = (e === 3 || e === 7) ? 12 : 0;
      bass(t0 + e * EIGHTH, ch.bass + oct, e % 2 === 0 ? 0.2 : 0.13, EIGHTH * 0.92);
    }
  } else if (sec === 1 || sec === 7) {
    for (let e = 0; e < 4; e++) bass(t0 + e * BEAT, ch.bass, e === 0 ? 0.2 : 0.13, BEAT * 0.9);
  } else {
    bass(t0, ch.bass, 0.2, BEAT * 1.9);
    bass(t0 + BEAT * 2, ch.bass, 0.14, BEAT * 1.6);
  }

  // 琶音
  const pat = [0, 1, 2, 3, 2, 1, 3, 2, 0, 2, 1, 3, 2, 3, 1, 2];
  for (let s = 0; s < 16; s++) {
    if ((sec === 0 || sec === 8) && s % 2 === 1) continue;
    if ((sec === 1 || sec === 7) && s % 2 === 1) continue;
    const m = ch.pad[pat[s]] + 12 + (s % 8 === 7 ? 12 : 0);
    pluck(t0 + s * SIXTEENTH, m, full ? 0.062 : 0.05, (s % 2 === 0 ? -0.5 : 0.5), 9);
  }

  // 鼓
  if (full) {
    for (let q = 0; q < 4; q++) kick(t0 + q * BEAT, 0.34);
    clap(t0 + BEAT, 0.16); clap(t0 + BEAT * 3, 0.18);
    for (let s = 0; s < 16; s++) {
      if (s % 4 === 2) hat(t0 + s * SIXTEENTH, 0.05, s % 8 === 2 ? -0.3 : 0.3, 55);
      else if (sec >= 2) hat(t0 + s * SIXTEENTH, 0.022, s % 2 ? 0.4 : -0.4, 110);
    }
  } else if (sec === 1 || sec === 7) {
    for (let q = 0; q < 4; q++) kick(t0 + q * BEAT, 0.28);
    for (let s = 2; s < 16; s += 4) hat(t0 + s * SIXTEENTH, 0.035, s % 8 === 2 ? -0.3 : 0.3, 60);
  } else if (sec === 0 || sec === 8) {
    kick(t0, 0.3); kick(t0 + BEAT * 2, 0.24);
  }
}

// 主旋律：第四乐章（68–86）与第六乐章（102–110）
const MEL_A = [[76, 0, 1], [79, 1, 1], [76, 2, 1], [72, 3, 1], [74, 4, 1], [77, 5, 1], [76, 6, 2]];
const MEL_B = [[79, 0, 1], [84, 1, 1], [83, 2, 1], [79, 3, 1], [74, 4, 1], [79, 5, 1], [83, 6, 2]];
const MEL_C = [[76, 0, 1], [79, 1, 1], [84, 2, 1], [88, 3, 1], [86, 4, 2], [84, 6, 2]];
MEL_A.forEach(([m, beat, len]) => lead(68 + beat * BEAT, m, len * BEAT * 0.9, 0.075, 0.15));
MEL_B.forEach(([m, beat, len]) => lead(76 + beat * BEAT, m, len * BEAT * 0.9, 0.075, 0.15));
MEL_A.forEach(([m, beat, len]) => lead(84 + beat * BEAT, m, len * BEAT * 0.9, 0.07, 0.15));
MEL_B.forEach(([m, beat, len]) => lead(102 + beat * BEAT, m, len * BEAT * 0.9, 0.08, 0.15));
MEL_C.forEach(([m, beat, len]) => lead(106 + beat * BEAT, m, len * BEAT * 0.9, 0.08, 0.15));

/* ---------- 音效与卡点 ---------- */
const cutsFile = path.join(dir, 'cuts-flash3.json');
const CUTS = fs.existsSync(cutsFile) ? JSON.parse(fs.readFileSync(cutsFile, 'utf8')).map(c => c.t0) : [];
CUTS.forEach((t) => { if (t > 0.05) tick(t, 0.075); });

const MOVES = [8, 24, 48, 68, 86, 102, 110, 114];
MOVES.forEach((t) => impact(t, 0.3));
MOVES.forEach((t) => riser(t - 0.9, 0.9, 0.12));
[14, 20.5, 33, 40.5, 69.5, 87.5, 103.5, 111.5].forEach((t) => impact(t, 0.18));

ding(0.02, 69, 0.1);
[24, 48, 68, 86, 102, 110, 114].forEach((t, i) => ding(t + 0.05, [72, 76, 79, 81, 84, 86, 88][i], 0.08));
[72, 74, 76, 79, 81, 84].forEach((m, i) => ding(57 + i, m, 0.075));       // 六位专家依次登场
ding(71.55, 79, 0.09); ding(71.67, 84, 0.07);                            // 权限治理
ding(79.55, 76, 0.08); ding(79.67, 84, 0.1);                             // Agent 三层防护
ding(118.05, 76, 0.08); ding(118.17, 84, 0.1);                           // 结尾 GitHub 卡片

// 输入框打字（87.9–89.6）与发送
for (let i = 0; i < 20; i++) click(87.9 + i * 0.085, 0.06);
click(89.78, 0.2);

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

for (let i = 0; i < N; i++) { L[i] = Math.tanh(L[i] * 1.15); R[i] = Math.tanh(R[i] * 1.15); }
let peak = 0;
for (let i = 0; i < N; i++) peak = Math.max(peak, Math.abs(L[i]), Math.abs(R[i]));
const gain = 0.88 / peak;
const fadeIn = 0.08 * SR, fadeOut = 1.6 * SR;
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
const file = path.join(dir, 'bgm-flash3.wav');
fs.writeFileSync(file, out);
console.log(file, (out.length / 1048576).toFixed(1) + ' MB', 'peak=' + peak.toFixed(3), 'cuts=' + CUTS.length);
