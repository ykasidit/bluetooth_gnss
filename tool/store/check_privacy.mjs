// Run before every Play submission: the privacy policy answers at the address the app opens and at the one Play Console
// holds, and says what Google asks for (2026-12-25: 2026.12.241 was rejected, the address in the Console was a 404).
//   node tool/store/check_privacy.mjs [file.html]   a built page instead of the live ones
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';

const about = fs.readFileSync(new URL('../../panels/pages/about.js', import.meta.url), 'utf8');
const inApp = /PRIVACY_URL = '(https:[^']+)'/.exec(about)?.[1];
const CONSOLE_URL = 'https://www.clearevo.com/privacy.html';
let bad = 0;
const check = (ok, what) => {
	console.log((ok ? 'ok: ' : 'FAIL: ') + what);
	bad += ok ? 0 : 1;
};
const text = (html) => html.replace(/<(script|style)[\s\S]*?<\/\1>/g, '').replace(/<[^>]+>/g, ' ').replace(/&#39;|’/g, "'").replace(/&gt;/g, '>').replace(/\s+/g, ' ');
const NEEDS = [["that the main map follows the position", /follows your position/], ["the list of apps", /list of apps on your phone/], ["what the relay stores", /stores its IP address/],
	['the app by its package', /com\.clearevo\.bluetooth_gnss/], ['the developer', /ClearEvo/], ['that it is a privacy policy', /privacy policy/i],
	['a contact address', /support@clearevo\.com/], ['a date', /Last updated: \d{1,2} \w+ 20\d\d/], ['precise position', /precise position/i],
	['the raw data of 24 hours', /last 24 hours/], ['why it is kept and what uses it', /Why we keep it:[\s\S]*What uses it today:[\s\S]*Settings > Recording/], ['the map server', /OpenFreeMap/], ['NTRIP', /NTRIP/], ['Share live and its encryption', /Share live[\s\S]*encrypted/],
	['how long data is kept', /no time limit/], ['how to delete it', /Deleting your data/]];

function page(html, where) {
	const t = text(html);
	for (const [what, re] of NEEDS)
		check(re.test(t), `${where}: names ${what}`);
}
check(inApp !== undefined, 'the About page has the policy\'s link');
if (process.argv[2])
	page(fs.readFileSync(process.argv[2], 'utf8'), process.argv[2]);
else
	for (const url of new Set([CONSOLE_URL, inApp].filter(Boolean))) {
		const out = execFileSync('curl', ['-sL', '--max-time', '30', '-w', '\n%{http_code}', url], { encoding: 'utf8' });
		const code = out.slice(out.lastIndexOf('\n') + 1);
		check(code === '200', `${url} answers ${code}`);
		if (code === '200')
			page(out, url);
	}
process.exit(bad ? 1 : 0);
