// 从 flash4.html 导出镜头切点与定格点，供配乐卡点与强调音使用
import { chromium } from 'playwright-core';
import path from 'node:path';
import fs from 'node:fs';
import { fileURLToPath, pathToFileURL } from 'node:url';

const dir = path.dirname(fileURLToPath(import.meta.url));
const CHROME = process.env.CHROME || 'C:/Users/zhara/AppData/Local/ms-playwright/chromium-1247/chrome-win64/chrome.exe';
const HTML = process.env.HTML || 'flash4.html';
const url = pathToFileURL(path.join(dir, HTML)).href;

const browser = await chromium.launch({ executablePath: CHROME });
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
await page.goto(url);
await page.evaluate(() => window.ready);
const cuts = await page.evaluate(() => window.CUTS);
const holds = await page.evaluate(() => window.HOLDS);
const clicks = await page.evaluate(() => window.CLICKS);
const types = await page.evaluate(() => window.TYPES);
await browser.close();
fs.writeFileSync(path.join(dir, 'cuts-flash4.json'), JSON.stringify(cuts, null, 1));
fs.writeFileSync(path.join(dir, 'holds-flash4.json'), JSON.stringify({ holds, clicks, types }, null, 1));
console.log('shots', cuts.length, 'dur', cuts[cuts.length - 1].t1, 'holds', holds.length, 'clicks', clicks.length, 'types', types.length);
console.log(cuts.map(c => c.t0).join(' '));
console.log(holds.map(h => h.T + ':' + h.label).join(' | '));
console.log(clicks.map(c => c.T).join(' '));
console.log(types.map(t => t.T + '+' + t.d + ':' + t.target).join(' | '));
