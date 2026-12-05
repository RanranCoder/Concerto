// 从 flash3.html 导出镜头切点，供配乐卡点使用
import { chromium } from 'playwright-core';
import path from 'node:path';
import fs from 'node:fs';
import { fileURLToPath, pathToFileURL } from 'node:url';

const dir = path.dirname(fileURLToPath(import.meta.url));
const CHROME = process.env.CHROME || 'C:/Users/zhara/AppData/Local/ms-playwright/chromium-1247/chrome-win64/chrome.exe';
const HTML = process.env.HTML || 'flash3.html';
const url = pathToFileURL(path.join(dir, HTML)).href;

const browser = await chromium.launch({ executablePath: CHROME });
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
await page.goto(url);
await page.evaluate(() => window.ready);
const cuts = await page.evaluate(() => window.CUTS);
await browser.close();
fs.writeFileSync(path.join(dir, 'cuts-flash3.json'), JSON.stringify(cuts, null, 1));
console.log('shots', cuts.length, 'dur', cuts[cuts.length - 1].t1);
console.log(cuts.map(c => c.t0).join(' '));
