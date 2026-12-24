// Play listing pictures from shots.mjs's raw screens: a caption over each, and the 1024 x 500 banner.
//   node tool/store/compose.mjs <raw dir> <out dir>   -> phoneScreenshots/ tenInchScreenshots/ featureGraphic.png
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import fs from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
const { chromium } = createRequire(import.meta.url)('playwright');
const [raw, out] = process.argv.slice(2).map((d) => path.resolve(d)), root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const CAPTIONS = [
	['main', 'Use your Bluetooth receiver’s position in your map apps', 1],
	['map', 'See where the receiver puts you', 1],
	['sats', 'Every satellite and its signal', 1],
	['live', 'Tap a line: see what it changed', 1],
	['share', 'Share your screen live. It asks first, every time', 1],
	['light', 'Dark or light look', 0],
];
const img = (f) => `data:image/png;base64,${fs.readFileSync(f).toString('base64')}`;
const BASE = `*{box-sizing:border-box;margin:0}body{background:linear-gradient(160deg,#17345a,#0a1424 70%);color:#fff;font-family:Inter,"IBM Plex Sans",Roboto,"Noto Sans",sans-serif;overflow:hidden}`;
const b = await chromium.launch(), page = await b.newPage();
const draw = async (w, h, html, file) => {
	await page.setViewportSize({ width: w, height: h });
	await page.setContent(`<style>${BASE}</style>${html}`);
	await page.evaluate(async () => { await Promise.all([...document.images].map((i) => i.decode())); });
	await page.screenshot({ path: file });
};
for (const [dir, size, w, h, shot, fs1, pad] of [['phoneScreenshots', 'phone', 1080, 1920, 900, 60, 56], ['tenInchScreenshots', 'tablet', 1920, 1200, 1640, 54, 40]]) {
	fs.mkdirSync(path.join(out, dir), { recursive: true });
	let n = 0;
	for (const [name, words, both] of CAPTIONS)
		if (both || size === 'phone')
			await draw(w, h, `<div style="text-align:center;padding:${pad}px 60px 0"><div style="font-size:${fs1}px;font-weight:700;line-height:1.18;text-wrap:balance">${words}</div>
				<div style="font-size:26px;color:#a9c3dc;margin:12px 0 26px">Example data</div><img src="${img(path.join(raw, `${size}_${name}.png`))}" style="width:${shot}px;border-radius:40px;border:6px solid #2b4a6f;box-shadow:0 24px 70px #0009"></div>`,
			path.join(out, dir, `0${++n}_${name}.png`));
}
await draw(1024, 500, `<img src="${img(path.join(root, 'fastlane/metadata/android/en-US/images/icon.png'))}" style="position:absolute;left:56px;top:60px;width:128px;border-radius:28px">
	<div style="position:absolute;left:56px;top:216px;width:560px"><div style="font-size:62px;font-weight:800;letter-spacing:-1px">Bluetooth GNSS</div>
	<div style="font-size:29px;line-height:1.35;color:#cfe0f0;margin-top:12px">Your GPS / GNSS receiver’s position in your Android map apps</div></div>
	<img src="${img(path.join(raw, 'phone_main.png'))}" style="position:absolute;right:56px;top:44px;width:300px;border-radius:26px;border:5px solid #2b4a6f;box-shadow:0 18px 60px #000a;transform:rotate(4deg)">`, path.join(out, 'featureGraphic.png'));
await b.close();
