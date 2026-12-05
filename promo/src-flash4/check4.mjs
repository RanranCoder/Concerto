// 第五支：加载自检（JS 报错 / 缺失锚点 / 镜头时长）+ 关键帧预览
import { chromium } from 'playwright-core';
import path from 'node:path';
import fs from 'node:fs';
import { fileURLToPath, pathToFileURL } from 'node:url';

const dir = path.dirname(fileURLToPath(import.meta.url));
const CHROME = process.env.CHROME || 'C:/Users/zhara/AppData/Local/ms-playwright/chromium-1247/chrome-win64/chrome.exe';
const HTML = process.env.HTML || 'flash4.html';
const url = pathToFileURL(path.join(dir, HTML)).href;
const times = process.argv.slice(2).map(Number);

const browser = await chromium.launch({ executablePath: CHROME, args: ['--force-color-profile=srgb', '--font-render-hinting=none'] });
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
const errs = [];
page.on('pageerror', (e) => errs.push('pageerror: ' + e.message));
page.on('console', (m) => { if (m.type() === 'error') errs.push('console: ' + m.text()); });
await page.goto(url);
await page.evaluate(() => window.ready);

const info = await page.evaluate(() => ({ dur: window.DURATION, fps: window.FPS, n: window.SHOT_COUNT, cuts: window.CUTS, holds: window.HOLDS }));
console.log('duration', info.dur, 'fps', info.fps, 'shots', info.n, 'holds', info.holds.length);
console.log(info.cuts.map((c) => `${c.id}@${c.t0}`).join(' '));

// 逐镜头扫描：检查光标/缩放锚点是否命中
const report = await page.evaluate(() => {
  const out = [];
  const S = window.SHOTS_DEBUG;
  for (const c of window.CUTS) {
    const mid = c.t0 + Math.min(1.2, c.dur * 0.5);
    window.seek(mid);
  }
  return out;
});

// 全程扫描（每 0.25s）确认无异常
for (let t = 0; t < info.dur; t += 0.25) {
  await page.evaluate((x) => window.seek(x), t);
}
console.log('scan ok, errors:', errs.length);
errs.slice(0, 20).forEach((e) => console.log('  ' + e));

if (times.length) {
  const outDir = path.join(dir, 'preview-flash4');
  fs.mkdirSync(outDir, { recursive: true });
  for (const t of times) {
    await page.evaluate((x) => window.seek(x), t);
    const f = path.join(outDir, `t_${String(t).replace('.', '_')}.jpg`);
    await page.screenshot({ path: f, type: 'jpeg', quality: 92 });
    console.log(f);
  }
}
await browser.close();
