import { chromium } from 'playwright-core';
import path from 'node:path';
import fs from 'node:fs';
import { fileURLToPath, pathToFileURL } from 'node:url';

const dir = path.dirname(fileURLToPath(import.meta.url));
const CHROME = process.env.CHROME || 'C:/Users/zhara/AppData/Local/ms-playwright/chromium-1247/chrome-win64/chrome.exe';
const HTML = process.env.HTML || 'flash.html';
const OUT = process.env.OUT || 'frames-flash';
const mode = process.argv[2] || 'full';
const url = pathToFileURL(path.join(dir, HTML)).href;

const browser = await chromium.launch({ executablePath: CHROME, args: ['--force-color-profile=srgb', '--font-render-hinting=none'] });

async function newPage() {
  const page = await browser.newPage({ viewport: { width: 1920, height: 1080 }, deviceScaleFactor: 1 });
  await page.goto(url);
  await page.evaluate(() => window.ready);
  return page;
}

if (mode === 'preview') {
  const outDir = path.join(dir, 'preview-flash');
  fs.mkdirSync(outDir, { recursive: true });
  const page = await newPage();
  for (const ts of process.argv.slice(3)) {
    const t = Number(ts);
    await page.evaluate((x) => window.seek(x), t);
    const f = path.join(outDir, `t_${String(t).replace('.', '_')}.jpg`);
    await page.screenshot({ path: f, type: 'jpeg', quality: 92 });
    console.log(f);
  }
} else if (mode === 'range') {
  // 只重渲指定帧区间（闭区间），保留 OUT 目录内其余帧，用于局部修正后快速重出成片
  const outDir = path.join(dir, OUT);
  fs.mkdirSync(outDir, { recursive: true });
  const info = await (async () => { const p = await newPage(); const d = await p.evaluate(() => ({ dur: window.DURATION, fps: window.FPS, n: window.SHOT_COUNT })); await p.close(); return d; })();
  const start = Math.max(0, Number(process.argv[3] || 0));
  const end = Math.min(Math.round(info.dur * info.fps) - 1, Number(process.argv[4] || 0));
  const workers = Number(process.env.WORKERS || 6);
  const pages = await Promise.all(Array.from({ length: workers }, newPage));
  let next = start;
  const t0 = Date.now();
  await Promise.all(pages.map(async (page) => {
    for (;;) {
      const i = next++;
      if (i > end) break;
      await page.evaluate((x) => window.seek(x), i / info.fps);
      await page.screenshot({ path: path.join(outDir, `f_${String(i).padStart(5, '0')}.jpg`), type: 'jpeg', quality: 95 });
    }
  }));
  console.log(`rerendered frames ${start}-${end} in ${((Date.now() - t0) / 1000).toFixed(1)}s`);
} else {
  const outDir = path.join(dir, OUT);
  fs.rmSync(outDir, { recursive: true, force: true });
  fs.mkdirSync(outDir, { recursive: true });
  const info = await (async () => { const p = await newPage(); const d = await p.evaluate(() => ({ dur: window.DURATION, fps: window.FPS, n: window.SHOT_COUNT })); await p.close(); return d; })();
  console.log('shots:', info.n);
  const total = Math.round(info.dur * info.fps);
  const workers = Number(process.env.WORKERS || 6);
  const pages = await Promise.all(Array.from({ length: workers }, newPage));
  let next = 0;
  const t0 = Date.now();
  await Promise.all(pages.map(async (page) => {
    for (;;) {
      const i = next++;
      if (i >= total) break;
      await page.evaluate((x) => window.seek(x), i / info.fps);
      await page.screenshot({ path: path.join(outDir, `f_${String(i).padStart(5, '0')}.jpg`), type: 'jpeg', quality: 95 });
      if (i % 300 === 0) console.log(`frame ${i}/${total}  ${((Date.now() - t0) / 1000).toFixed(1)}s`);
    }
  }));
  console.log(`done ${total} frames in ${((Date.now() - t0) / 1000).toFixed(1)}s`);
}
await browser.close();
