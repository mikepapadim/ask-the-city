// Asks the running demo the questions in questions.txt and compares the filters. node tools/questions.mjs [file]
// In the file: "?" allows a part to be missing, "~" allows hours to differ by three, and the side counts only where the question asks for one.
import {readFileSync} from 'node:fs';
const port = 8098, file = process.argv[2] ?? 'questions.txt', plain = s => String(s).toLowerCase().replace(/^the /, '').replace(/ airport$/, '').replace(/[^a-z0-9.]/g, '');
const lines = readFileSync(new URL(file, import.meta.url), 'utf8').split('\n').filter(l => l && !l.startsWith('#'));
let right = 0, millis = 0;
for (const line of lines) {
  const [question, want = ''] = line.split(' | '), start = performance.now();
  const r = await fetch(`http://localhost:${port}/api/understand?q=${encodeURIComponent(question)}`), text = await r.text(); millis += performance.now() - start;
  let got = {}; try { got = JSON.parse(JSON.parse(text).json); } catch { console.log(`BROKEN  ${question}`); continue; }
  const wrong = [], wanted = Object.fromEntries(want.trim().split(' ').map(p => p.split(/=(.*)/).slice(0, 2)));
  for (const key of ['from', 'to', 'hours', 'days', 'months', 'dates', 'miles', 'minutes', 'fare', 'tip', 'tipPercent', 'people', 'paid', 'show', 'side']) {
    let w = wanted[key], g = got[key]; const loose = /~$/.test(w ?? ''), optional = /\?$/.test(w ?? ''); w = w?.replace(/[~?]$/, ''); if (Array.isArray(g) && !g.some(v => v !== null)) g = undefined;
    if (key === 'show') { if ((g ?? 'trips') !== (w ?? 'trips')) wrong.push(`show ${g}`); continue; }
    if (key === 'side') { if ((g ?? 'from') !== (w ?? 'from') && !loose && /^where|end/i.test(question)) wrong.push(`side ${g}`); continue; }
    if (w === undefined) { if (g !== undefined && g !== null) wrong.push(`${key} ${JSON.stringify(g)} was not asked`); continue; }
    if (g === undefined || g === null) { if (!optional) wrong.push(`${key} is missing`); continue; }
    let same;
    if (['from', 'to', 'days', 'months', 'dates'].includes(key)) { if (key === 'days' && g.length === 5) g = ['weekdays']; same = [g].flat().map(plain).sort().join() === w.replaceAll('_', ' ').split(',').map(plain).sort().join(); }
    else if (key === 'paid') same = plain(g) === w;
    else { const [a, b] = w.split('-'), slack = loose ? 3 : 0, near = (x, y) => y === '' ? x === null || x === undefined || x === 0 : Math.abs(x - y) <= slack; same = near(g[0], a) && near(g[1], b ?? ''); }
    if (!same) wrong.push(`${key} ${JSON.stringify(g)}, not ${w}`);
  }
  if (wrong.length) console.log(`WRONG   ${question}\n          ${wrong.join('; ')}`); else right++;
}
console.log(`${right} of ${lines.length} right, ${Math.round(millis / lines.length)} ms each`);
