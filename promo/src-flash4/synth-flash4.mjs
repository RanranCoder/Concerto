// 协奏篇 III 配乐：120 BPM（每拍 0.5s，与镜头切点对齐），Am–F–C–G，180 秒
// 纯代码合成：弦乐群 / 钢琴 / 竖琴 / 圆号 / 定音鼓 / 钟琴 / 弦乐断奏 + 鼓组 + 26 处定格强调音
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = path.dirname(fileURLToPath(import.meta.url));
const SR = 44100, DUR = 180.7, N = Math.floor(SR * DUR);
const L = new Float32Array(N), R = new Float32Array(N);
const SL = new Float32Array(N), SR_ = new Float32Array(N);
const AL = new Float32Array(N), AR = new Float32Array(N);   // 强调音总线（不参与定格压低）
const ASL = new Float32Array(N), ASR = new Float32Array(N);

const BPM = 120, BEAT = 60 / BPM, BAR = BEAT * 4, EIGHTH = BEAT / 2, SIXTEENTH = BEAT / 4;
const mtof = (m) => 440 * Math.pow(2, (m - 69) / 12);
const TAU = Math.PI * 2;

function add(i, l, r, send) {
  if (i < 0 || i >= N) return;
  L[i] += l; R[i] += r;
  if (send) { SL[i] += l * send; SR_[i] += r * send; }
}
function addA(i, l, r, send) {
  if (i < 0 || i >= N) return;
  AL[i] += l; AR[i] += r;
  if (send) { ASL[i] += l * send; ASR[i] += r * send; }
}
const panLR = (p) => { const a = (p + 1) * Math.PI / 4; return [Math.cos(a), Math.sin(a)]; };

let seed = 20261205;
const rnd = () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 4294967296 * 2 - 1; };

/* ---------- 波表 ---------- */
const TBL = 2048;
const mkTbl = (harm, gain) => {
  const t = new Float32Array(TBL + 1);
  for (let i = 0; i <= TBL; i++) { let s = 0; for (let h = 1; h <= harm; h++) s += Math.sin(TAU * h * i / TBL) / h; t[i] = s * gain; }
  return t;
};
const SAW8 = mkTbl(8, 0.5), SAW14 = mkTbl(14, 0.42);
const tbl = (T, ph) => {
  let x = (ph / TAU) % 1; if (x < 0) x += 1;
  const p = x * TBL, i = p | 0;
  return T[i] + (T[i + 1] - T[i]) * (p - i);
};

/* ---------- 乐器 ---------- */
// 弦乐群：三把微失谐的锯齿波 + 慢起音 + 揉弦
function strings(t0, dur, midi, amp, pan, att = 0.22, rel = 0.45) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor((dur + rel) * SR);
  const d = [1, 1.0042, 0.9961];
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = t < att ? Math.pow(t / att, 1.35) : (t < dur ? 1 : Math.max(0, 1 - (t - dur) / rel));
    const vib = 1 + 0.0034 * Math.sin(TAU * 5.1 * t) * Math.min(1, t / 0.45);
    const ph = TAU * f * vib * t;
    const s = tbl(SAW8, ph) + tbl(SAW8, ph * d[1] + 1.1) + tbl(SAW8, ph * d[2] + 2.3);
    const v = s * 0.34 * env * amp;
    add(i0 + k, v * pl, v * pr, 0.55);
  }
}
// 弦乐断奏（跳弓）
function stac(t0, midi, amp, pan, dec = 0.11) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor((dec * 5) * SR);
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = Math.min(1, t / 0.006) * Math.exp(-t / dec);
    const ph = TAU * f * t;
    const s = tbl(SAW8, ph) + tbl(SAW8, ph * 1.004 + 0.7);
    const v = s * 0.5 * env * amp;
    add(i0 + k, v * pl, v * pr, 0.4);
  }
}
// 圆号：带包络低通的锯齿波 + 起音滑音
function horn(t0, midi, dur, amp, pan) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor((dur + 0.3) * SR);
  let lp = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const env = Math.min(1, t / 0.07) * (t < dur ? 1 : Math.max(0, 1 - (t - dur) / 0.3));
    const scoop = 1 - 0.012 * Math.exp(-t * 28);
    const ph = TAU * f * scoop * t;
    const raw = tbl(SAW14, ph) + 0.6 * tbl(SAW14, ph * 1.003 + 0.4);
    const cut = 0.05 + 0.22 * env * env;
    lp += cut * (raw - lp);
    const v = lp * env * amp * 1.5;
    add(i0 + k, v * pl, v * pr, 0.5);
  }
}
// 钢琴 / 竖琴：Karplus-Strong 拨弦
function ks(t0, midi, amp, pan, o = {}) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const P = Math.max(2, Math.round(SR / f));
  const buf = new Float32Array(P);
  const bright = o.bright ?? 0.55;
  let lp = 0;
  for (let i = 0; i < P; i++) { const n = rnd(); lp += bright * (n - lp); buf[i] = lp; }
  const dec = o.dec ?? 0.9965, tail = o.tail ?? 1.6;
  const i0 = Math.floor(t0 * SR), len = Math.floor(tail * SR);
  let idx = 0;
  for (let k = 0; k < len; k++) {
    const y = buf[idx], nx = buf[(idx + 1) % P];
    buf[idx] = (y + nx) * 0.5 * dec;
    idx = (idx + 1) % P;
    const env = Math.min(1, k / (0.0015 * SR)) * Math.exp(-k / (SR * (o.env ?? 1.1)));
    const v = y * env * amp * 1.7;
    add(i0 + k, v * pl, v * pr, o.send ?? 0.38);
  }
}
const piano = (t0, m, amp, pan) => ks(t0, m, amp, pan, { bright: 0.75, dec: 0.9962, tail: 1.8, env: 1.25, send: 0.42 });
const harp = (t0, m, amp, pan) => ks(t0, m, amp, pan, { bright: 0.5, dec: 0.9972, tail: 2.2, env: 1.7, send: 0.5 });
// 钟琴：非谐波泛音的短促金属声
function glock(t0, midi, amp, pan, bus) {
  const f = mtof(midi), [pl, pr] = panLR(pan);
  const i0 = Math.floor(t0 * SR), len = Math.floor(1.5 * SR);
  const put = bus === 'A' ? addA : add;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const s = Math.sin(TAU * f * t) * Math.exp(-t * 4.2)
            + 0.55 * Math.sin(TAU * f * 2.76 * t) * Math.exp(-t * 7)
            + 0.3 * Math.sin(TAU * f * 5.4 * t) * Math.exp(-t * 12);
    const v = s * Math.min(1, t / 0.002) * amp;
    put(i0 + k, v * pl, v * pr, 0.7);
  }
}
// 定音鼓
function timp(t0, midi, amp) {
  const f = mtof(midi);
  const i0 = Math.floor(t0 * SR), len = Math.floor(1.0 * SR);
  let ph = 0, lp = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const ff = f * (1 + 0.25 * Math.exp(-t * 40));
    ph += TAU * ff / SR;
    lp += 0.12 * (rnd() - lp);
    const v = (Math.sin(ph) * Math.exp(-t * 5.5) + lp * 1.6 * Math.exp(-t * 18)) * amp;
    add(i0 + k, v, v, 0.45);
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
    const v = (Math.sin(ph) + rnd() * Math.exp(-t * 220) * 0.25) * env * amp;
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
  const i0 = Math.floor(t0 * SR), len = Math.floor(1.2 * SR);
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
function click(t0, amp, bus) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.14 * SR);
  const put = bus === 'A' ? addA : add;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const v = (Math.sin(TAU * 1900 * t) * Math.exp(-t * 90) + 0.6 * Math.sin(TAU * 950 * t) * Math.exp(-t * 55)) * amp;
    put(i0 + k, v * 0.9, v, 0.25);
  }
}
function keytap(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.05 * SR);
  let lp = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    lp += 0.4 * (rnd() - lp);
    const v = (lp * Math.exp(-t * 90) * 0.8 + Math.sin(TAU * 1500 * t) * Math.exp(-t * 140) * 0.35) * amp;
    addA(i0 + k, v * 0.85, v, 0.15);
  }
}
// 定格前的轻微吸入感
function whoosh(t0, dur, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(dur * SR);
  let lp = 0;
  for (let k = 0; k < len; k++) {
    const p = k / len;
    lp += (0.03 + 0.4 * p * p) * (rnd() - lp);
    const v = lp * Math.sin(Math.PI * Math.pow(p, 1.6)) * amp;
    addA(i0 + k, v * 0.8, v, 0.3);
  }
}
// 定格时的低频“咚”
function thump(t0, amp) {
  const i0 = Math.floor(t0 * SR), len = Math.floor(0.34 * SR);
  let ph = 0;
  for (let k = 0; k < len; k++) {
    const t = k / SR;
    const f = 52 + 70 * Math.exp(-t * 26);
    ph += TAU * f / SR;
    const v = Math.sin(ph) * Math.min(1, t / 0.004) * Math.exp(-t * 11) * amp;
    addA(i0 + k, v, v, 0.2);
  }
}

/* ---------- 和声与结构 ---------- */
const CH = [
  { bass: 33, tones: [57, 60, 64, 67] },   // Am7
  { bass: 29, tones: [57, 60, 65, 67] },   // Fadd9
  { bass: 36, tones: [55, 60, 64, 67] },   // C
  { bass: 31, tones: [55, 59, 62, 67] }    // G
];
const LAST = [CH[1], CH[3], CH[2], CH[2]];
const chordOfBar = (b) => (b >= 86 ? LAST[b - 86] : CH[b % 4]);

const secOfT = (t) => {
  if (t < 5) return 'A';      // 序：品牌
  if (t < 13) return 'B';     // 痛点 + 登录
  if (t < 32) return 'C';     // 第一乐章：工作台与活动
  if (t < 64) return 'D';     // 第二乐章：活动全流程
  if (t < 84) return 'E';     // 第三乐章：排班考勤
  if (t < 114) return 'F';    // 第四乐章：组织与资料
  if (t < 132) return 'G';    // 第五乐章：权限治理
  if (t < 164) return 'H';    // 第六乐章：Concerto Agent
  return 'I';                 // 移动端 / 技术 / 尾声
};

const THEME = [
  [76, 0, 1], [81, 1, 1], [79, 2, 2],
  [77, 4, 1], [79, 5, 1], [74, 6, 2],
  [72, 8, 1], [76, 9, 1], [79, 10, 1], [81, 11, 1],
  [79, 12, 3.5]
];
const THEME_HI = THEME.map(([m, b, l]) => [m + 12, b, l]);
const MARCH = [
  [69, 0, 2], [72, 2, 2], [71, 4, 2], [67, 6, 2],
  [69, 8, 2], [72, 10, 2], [74, 12, 3]
];

const BARS = 90;
for (let b = 0; b < BARS; b++) {
  const t0 = b * BAR;
  const ch = chordOfBar(b);
  const sec = secOfT(t0 + 0.01);
  const full = ['D', 'F', 'H', 'I'].includes(sec);

  /* 弦乐铺底 */
  const padAmp = { A: 0.05, B: 0.04, C: 0.05, D: 0.055, E: 0.038, F: 0.062, G: 0.06, H: 0.062, I: 0.07 }[sec];
  ch.tones.forEach((m, i) => strings(t0, BAR, m, padAmp, (i - 1.5) * 0.42));
  if (sec === 'B') strings(t0, BAR, 45, 0.06, 0);            // 痛点段的低音持续
  if (['F', 'G', 'H', 'I'].includes(sec)) strings(t0, BAR, ch.bass + 12, 0.05, 0);

  /* 低音 */
  if (full) {
    for (let e = 0; e < 8; e++) {
      const oct = (e === 3 || e === 7) ? 12 : 0;
      bass(t0 + e * EIGHTH, ch.bass + oct, e % 2 === 0 ? 0.2 : 0.13, EIGHTH * 0.92);
    }
  } else if (sec === 'C' || sec === 'G') {
    for (let e = 0; e < 4; e++) bass(t0 + e * BEAT, ch.bass, e === 0 ? 0.2 : 0.13, BEAT * 0.9);
  } else if (sec === 'E') {
    bass(t0, ch.bass, 0.19, BEAT * 0.9);
    bass(t0 + BEAT * 2, ch.bass + 7, 0.14, BEAT * 0.9);
  } else {
    bass(t0, ch.bass, 0.2, BEAT * 1.9);
    bass(t0 + BEAT * 2, ch.bass, 0.14, BEAT * 1.6);
  }

  /* 分解和弦 */
  const pat = [0, 1, 2, 3, 2, 1, 3, 2, 0, 2, 1, 3, 2, 3, 1, 2];
  if (sec === 'A' || sec === 'B') {
    for (let s = 0; s < 16; s += 4) harp(t0 + s * SIXTEENTH, ch.tones[pat[s]] + 12, 0.055, s % 8 === 0 ? -0.4 : 0.4);
  } else if (sec === 'C') {
    for (let s = 0; s < 16; s += 2) piano(t0 + s * SIXTEENTH, ch.tones[pat[s]] + 12, 0.06, s % 4 === 0 ? -0.45 : 0.45);
  } else if (sec === 'E') {
    for (let s = 0; s < 16; s++) harp(t0 + s * SIXTEENTH, ch.tones[pat[s]] + 12 + (s % 8 === 7 ? 12 : 0), 0.052, s % 2 === 0 ? -0.5 : 0.5);
  } else {
    for (let s = 0; s < 16; s++) piano(t0 + s * SIXTEENTH, ch.tones[pat[s]] + 12 + (s % 8 === 7 ? 12 : 0), full ? 0.056 : 0.05, s % 2 === 0 ? -0.5 : 0.5);
  }

  /* 弦乐断奏 */
  if (sec === 'D' || sec === 'H' || sec === 'I') {
    for (let e = 0; e < 8; e++) stac(t0 + e * EIGHTH, ch.tones[[0, 2, 1, 3, 2, 1, 3, 2][e]] + 12, e % 2 === 0 ? 0.085 : 0.06, e % 2 === 0 ? -0.55 : 0.55);
  } else if (sec === 'G') {
    for (let q = 0; q < 4; q++) stac(t0 + q * BEAT, ch.tones[[0, 1, 2, 1][q]] + 12, 0.08, q % 2 === 0 ? -0.5 : 0.5, 0.16);
  } else if (sec === 'F') {
    for (let e = 0; e < 8; e += 2) stac(t0 + e * EIGHTH, ch.tones[[0, 2, 1, 3][e / 2]] + 12, 0.07, e % 4 === 0 ? -0.5 : 0.5, 0.14);
  }

  /* 鼓 */
  if (full) {
    for (let q = 0; q < 4; q++) kick(t0 + q * BEAT, 0.34);
    clap(t0 + BEAT, 0.16); clap(t0 + BEAT * 3, 0.18);
    for (let s = 0; s < 16; s++) {
      if (s % 4 === 2) hat(t0 + s * SIXTEENTH, 0.05, s % 8 === 2 ? -0.3 : 0.3, 55);
      else if (sec !== 'C') hat(t0 + s * SIXTEENTH, 0.022, s % 2 ? 0.4 : -0.4, 110);
    }
  } else if (sec === 'C' || sec === 'G') {
    for (let q = 0; q < 4; q++) kick(t0 + q * BEAT, sec === 'G' ? 0.3 : 0.27);
    if (sec === 'G') clap(t0 + BEAT * 2, 0.15);
    for (let s = 2; s < 16; s += 4) hat(t0 + s * SIXTEENTH, 0.035, s % 8 === 2 ? -0.3 : 0.3, 60);
  } else if (sec === 'E') {
    kick(t0, 0.26); kick(t0 + BEAT * 2, 0.2);
    for (let s = 2; s < 16; s += 4) hat(t0 + s * SIXTEENTH, 0.03, s % 8 === 2 ? -0.35 : 0.35, 70);
  } else if (sec === 'A' || sec === 'B') {
    kick(t0, 0.26);
    if (sec === 'B') for (let e = 0; e < 8; e++) hat(t0 + e * EIGHTH, 0.018, e % 2 ? 0.3 : -0.3, 90);
  }

  /* 定音鼓：乐章与治理段 */
  if (sec === 'G') { timp(t0, ch.bass + 12, 0.2); timp(t0 + BEAT * 2, ch.bass + 12, 0.12); }
  if (sec === 'I' && b < 88) timp(t0, ch.bass + 12, 0.16);
}

/* ---------- 旋律 ---------- */
const playTheme = (t0, notes, fn) => notes.forEach(([m, beat, len]) => fn(t0 + beat * BEAT, m, len * BEAT * 0.92));
const mel = (fn) => (t0, m, d) => fn(t0, m, d);

for (let p = 0; p < 2; p++) playTheme(14 + p * 8, THEME, mel((t, m, d) => piano(t, m, 0.1, 0.12)));            // 第一乐章：钢琴
for (let p = 0; p < 4; p++) playTheme(32 + p * 8, THEME, mel((t, m, d) => piano(t, m, 0.1, 0.12)));             // 第二乐章：钢琴
for (let p = 0; p < 2; p++) playTheme(64 + p * 8, THEME_HI, mel((t, m, d) => glock(t, m, 0.055, 0.2)));          // 第三乐章：钟琴
for (let p = 0; p < 3; p++) playTheme(84 + p * 8, THEME, mel((t, m, d) => horn(t, m, d, 0.085, -0.2)));          // 第四乐章：圆号
playTheme(114, MARCH, mel((t, m, d) => horn(t, m, d, 0.09, -0.2)));                                              // 第五乐章：圆号
playTheme(122, MARCH, mel((t, m, d) => horn(t, m, d, 0.09, -0.2)));
for (let p = 0; p < 4; p++) {                                                                                    // 第六乐章：钢琴 + 钟琴
  playTheme(132 + p * 8, THEME, mel((t, m, d) => piano(t, m, 0.1, 0.12)));
  playTheme(132 + p * 8, THEME_HI, mel((t, m, d) => glock(t, m, 0.04, 0.25)));
}
for (let p = 0; p < 1; p++) {                                                                                    // 尾声：全奏
  playTheme(164 + p * 8, THEME, mel((t, m, d) => horn(t, m, d, 0.09, -0.2)));
  playTheme(164 + p * 8, THEME_HI, mel((t, m, d) => glock(t, m, 0.045, 0.25)));
  playTheme(164 + p * 8, THEME, mel((t, m, d) => piano(t, m, 0.09, 0.12)));
}
// 结尾终止式：F–G–C
[[77, 0, 2], [79, 2, 2], [74, 4, 2], [79, 6, 2]].forEach(([m, beat, len]) => horn(172 + beat * BEAT, m, len * BEAT * 0.95, 0.085, -0.2));
[72, 76, 79, 84].forEach((m, i) => piano(176 + i * SIXTEENTH, m, 0.11, 0));
[84, 88, 91, 96].forEach((m, i) => glock(176 + i * SIXTEENTH, m, 0.06, (i - 1.5) * 0.4));
strings(176, 3.6, 48, 0.08, 0); strings(176, 3.6, 55, 0.07, -0.4); strings(176, 3.6, 60, 0.07, 0.4); strings(176, 3.6, 64, 0.07, -0.2);
timp(176, 48, 0.24); impact(176, 0.3);

/* ---------- 卡点与强调 ---------- */
const cutsFile = path.join(dir, 'cuts-flash4.json');
const holdsFile = path.join(dir, 'holds-flash4.json');
const CUTS = fs.existsSync(cutsFile) ? JSON.parse(fs.readFileSync(cutsFile, 'utf8')).map(c => c.t0) : [];
const EV = fs.existsSync(holdsFile) ? JSON.parse(fs.readFileSync(holdsFile, 'utf8')) : { holds: [], clicks: [], types: [] };

CUTS.forEach((t) => { if (t > 0.05) tick(t, 0.07); });

const MOVES = [13, 32, 64, 84, 114, 132, 164];
MOVES.forEach((t) => { impact(t, 0.3); riser(t - 0.9, 0.9, 0.12); });
[8.5, 15, 24, 34, 41, 48, 54, 59, 66, 71, 76, 86, 91, 96, 102, 108, 116, 126, 134, 142, 152, 158, 169, 173].forEach((t) => impact(t, 0.16));

glock(0.03, 69, 0.09, 0);
MOVES.forEach((t, i) => glock(t + 0.04, [72, 76, 79, 81, 84, 86, 88][i], 0.075, 0.2));

// 打字声
EV.types.forEach((ty) => {
  const n = Math.max(4, Math.min(34, [...(ty.text || '')].length));
  for (let i = 0; i < n; i++) keytap(ty.T + (i / n) * ty.d * 0.92, 0.075);
});
// 非定格的点击
const holdSet = new Set(EV.holds.map(h => h.T));
EV.clicks.filter(c => !holdSet.has(c.T)).forEach((c) => click(c.T, 0.12, 'A'));

// 定格强调：吸入 + 点击 + 低频 + 钟琴（随和弦取音）
const duck = new Float32Array(N).fill(1);
EV.holds.forEach((h, i) => {
  const T = h.T, d = h.d || 0.6;
  const ch = chordOfBar(Math.floor(T / BAR));
  whoosh(T - 0.2, 0.2, 0.06);
  click(T, 0.2, 'A');
  thump(T, 0.3);
  const base = ch.tones[1] + 24;
  glock(T + 0.03, base, 0.085, 0.25, 'A');
  glock(T + 0.11, base + 7, 0.055, -0.25, 'A');
  if (i % 3 === 0) glock(T + 0.19, base + 12, 0.04, 0, 'A');
  const a = Math.floor((T - 0.05) * SR), b = Math.floor((T + d + 0.25) * SR);
  for (let k = a; k < b; k++) {
    if (k < 0 || k >= N) continue;
    const t = k / SR;
    let g = 1;
    if (t < T) g = 1 - 0.3 * ((t - (T - 0.05)) / 0.05);
    else if (t < T + d) g = 0.7;
    else g = 0.7 + 0.3 * ((t - (T + d)) / 0.25);
    duck[k] = Math.min(duck[k], g);
  }
});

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
const [awl, awr] = reverb(ASL, ASR);
for (let i = 0; i < N; i++) {
  const g = duck[i];
  L[i] = (L[i] + wl[i] * 0.45) * g + AL[i] + awl[i] * 0.5;
  R[i] = (R[i] + wr[i] * 0.45) * g + AR[i] + awr[i] * 0.5;
}
for (let i = 0; i < N; i++) { L[i] = Math.tanh(L[i] * 1.12); R[i] = Math.tanh(R[i] * 1.12); }
let peak = 0;
for (let i = 0; i < N; i++) peak = Math.max(peak, Math.abs(L[i]), Math.abs(R[i]));
const gain = 0.89 / peak;
const fadeIn = 0.08 * SR, fadeOut = 2.0 * SR;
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
const file = path.join(dir, 'bgm-flash4.wav');
fs.writeFileSync(file, out);
console.log(file, (out.length / 1048576).toFixed(1) + ' MB', 'peak=' + peak.toFixed(3), 'cuts=' + CUTS.length, 'holds=' + EV.holds.length);
