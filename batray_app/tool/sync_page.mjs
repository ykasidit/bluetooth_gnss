// The BatRay page is the app's screen: public/batray of clearevo_online_tools copied into web/ (never edited here).
// node tool/sync_page.mjs          copy    (after every change of the page)
// node tool/sync_page.mjs --check  fail when web/ is not the page as it is now
import fs from 'node:fs';
import { createHash } from 'node:crypto';
import path from 'node:path';

const here = path.resolve(import.meta.dirname, '..'), from = path.resolve(here, '../../clearevo_online_tools/public/batray'), to = path.join(here, 'web');
// what only a browser page needs: its own SQLite and the worker around it, the push worker, the Cast test film, the visit counter
const NOT = new Set(['sqlite3.js', 'history-worker.js', 'sw.js']);
const files = fs.readdirSync(from).filter((f) => /\.(js|html|css)$/.test(f) && !NOT.has(f)).sort();
const COUNTER = /<!-- Google tag[^\n]*\n(?:<script[^\n]*\n){2}/;
// a page that does not run in 12 s: on a phone whose web component is too old
const NO_START = '<b>This screen did not start.</b> The batteries are still read in the background. Update "Android System WebView" and Chrome in the Play Store, then open BatRay again.<br><b>หน้าจอนี้ไม่เริ่มทำงาน</b> แบตเตอรี่ยังถูกอ่านอยู่เบื้องหลัง อัปเดต "Android System WebView" และ Chrome ใน Play Store แล้วเปิด BatRay ใหม่';
function text(f) {
  const s = fs.readFileSync(path.join(from, f), 'utf8');
  if (f === 'app.js') { // the TV fetches the test picture from the site, where its name carries its hash
    const h = createHash('sha256').update(fs.readFileSync(path.join(from, 'test-tv.mp4'))).digest('hex').slice(0, 8), t = s.replace("'./test-tv.mp4'", `'./test-tv.${h}.mp4'`);
    if (t === s) throw new Error('no place for the test picture');
    return t;
  }
  if (f !== 'index.html') return s;
  const page = s.replace(COUNTER, '').replace(/(<div id="bootFail"[^>]*>).*(<\/div>)/, `$1${NO_START}$2`);
  if (!page.includes(NO_START)) throw new Error('no place for the text of a page that does not start');
  if (/googletag|gtag\(/.test(page)) throw new Error('the visit counter is still in the page');
  return page;
}
if (process.argv.includes('--check')) {
  const have = fs.readdirSync(to).sort(), bad = files.filter((f) => !have.includes(f) || fs.readFileSync(path.join(to, f), 'utf8') !== text(f)), extra = have.filter((f) => !files.includes(f));
  if (bad.length || extra.length) { console.error(`web/ is not the page as it is now (node tool/sync_page.mjs): ${[...bad, ...extra].join(' ')}`); process.exit(1); }
  console.log(`web/ is the page: ${files.length} files`);
} else {
  fs.rmSync(to, { recursive: true, force: true }); fs.mkdirSync(to);
  for (const f of files) fs.writeFileSync(path.join(to, f), text(f));
  console.log(`web/: ${files.length} files`);
}
