// Browser checks: serves web/dist and drives the page by role and name at phone and laptop widths.
// Set SHOTS=<dir> to save screenshots.
import { chromium } from 'playwright';
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { readFileSync } from 'node:fs';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../dist', import.meta.url));
const recorded = JSON.parse(readFileSync(join(root, 'recorded.json'), 'utf8')).runs;
const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json' };
const server = createServer(async (q, r) => {
  const p = normalize(decodeURIComponent(new URL(q.url, 'http://x').pathname)).replace(/^(\.\.[/\\])+/, '');
  try {
    const f = join(root, p.endsWith('/') ? `${p}index.html` : p);
    const b = await readFile(f);
    r.writeHead(200, { 'content-type': types[extname(f)] ?? 'application/octet-stream' });
    r.end(b);
  } catch {
    r.writeHead(404);
    r.end();
  }
}).listen(0);
const url = `http://127.0.0.1:${server.address().port}/`;
const browser = await chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
let failed = 0;
const check = (ok, what) => {
  if (!ok) failed++;
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${what}`);
};

const puzzles = [
  { label: 'N-queens', name: 'queens-8' },
  { label: 'Sudoku, easy', name: 'sudoku-easy' },
  { label: 'Sudoku, hard', name: 'sudoku-hard' },
  { label: 'Six-job schedule', name: 'schedule' },
];
const levels = ['value', 'bounds', 'domain'];

for (const [width, fonts] of [[375, 'default'], [375, 'verdana'], [1024, 'default']]) {
  const page = await browser.newPage({ viewport: { width, height: 900 } });
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.goto(url);
  if (fonts === 'verdana') await page.addStyleTag({ content: '*{font-family: Verdana, sans-serif !important}' });
  const label = `${width}px ${fonts}`;
  const puzzle = page.getByRole('combobox', { name: 'Puzzle' });
  const level = page.getByRole('combobox', { name: 'alldifferent level' });
  const verdict = page.getByRole('status');
  const domains = page.getByRole('img', { name: /Chessboard|Sudoku grid|Domains of/ });
  const tree = page.getByRole('img', { name: /Search tree/ });
  const matching = page.getByRole('img', { name: /Matching graph/ });
  const counter = async (id) => Number(await page.locator(`#${id}`).textContent());
  await verdict.filter({ hasText: /Java run/ }).waitFor();

  for (const p of puzzles) {
    await puzzle.selectOption({ label: p.label });
    for (const lv of levels) {
      await level.selectOption(lv);
      const rec = recorded.find((r) => r.puzzle === p.name && r.level === lv);
      const got = [await counter('c-solutions'), await counter('c-nodes'), await counter('c-fails')];
      check(got.join() === [rec.solutions, rec.nodes, rec.fails].join(), `${label}: ${p.name} ${lv} counters ${got.join('/')} are the recorded ones`);
      check(/^Matches the Java run/.test(await verdict.textContent()), `${label}: ${p.name} ${lv} says it matches the Java run`);
      check((await counter('c-props')) > 0, `${label}: ${p.name} ${lv} counts propagations`);
    }
    // the drawings contain shapes
    check((await domains.locator('rect').count()) > 0, `${label}: ${p.name} domains drawn`);
    check((await tree.locator('circle').count()) > 0, `${label}: ${p.name} search tree drawn`);
    check((await matching.locator('line').count()) > 0, `${label}: ${p.name} matching graph drawn`);
  }

  // stepping: the first step removes values, Run reaches the first solution, Reset goes back
  await puzzle.selectOption({ label: 'N-queens' });
  await page.getByRole('combobox', { name: 'Board size' }).selectOption('6');
  await level.selectOption('value');
  check((await counter('c-solutions')) === 4, `${label}: 6 queens has 4 solutions`);
  check(/No Java run|Matches/.test(await verdict.textContent()), `${label}: 6 queens verdict`);
  const status = page.locator('#step-status');
  check(/^Step 0 of/.test(await status.textContent()), `${label}: replay starts at step 0`);
  await page.getByRole('button', { name: 'Step', exact: true }).click();
  await page.getByRole('button', { name: 'Step', exact: true }).click();
  check(/^Step 2 of \d+/.test(await status.textContent()), `${label}: stepping reports progress`);
  check((await domains.locator('g.cell.gone').count()) > 0, `${label}: a step removes values`);
  await page.getByRole('button', { name: 'Run' }).click();
  await page.waitForFunction(() => /First solution/.test(document.getElementById('step-status').textContent), null, { timeout: 15000 });
  check((await domains.locator('g.cell.fixed').count()) === 6, `${label}: the first solution places six queens`);
  check((await tree.locator('circle.node.fail').count()) > 0 && (await tree.locator('circle.node.solution').count()) === 4, `${label}: tree shows failures and the four solutions`);
  await page.getByRole('button', { name: 'Reset' }).click();
  check(/^Step 0 of/.test(await status.textContent()), `${label}: reset returns to step 0`);

  // the matching graph shows removable edges before propagation on a Hall set
  await page.getByRole('combobox', { name: 'Constraint' }).selectOption({ label: 'alldifferent(u)' });
  check((await matching.locator('line.matched').count()) === 6, `${label}: a maximum matching covers all six variables`);

  // 10 queens, the largest board, matches its recorded Java run too
  await page.getByRole('combobox', { name: 'Board size' }).selectOption('10');
  check((await counter('c-solutions')) === 724, `${label}: 10 queens has 724 solutions`);
  check(/^Matches the Java run/.test(await verdict.textContent()), `${label}: 10 queens matches the Java run`);
  check((await tree.locator('circle').count()) > 300, `${label}: a large tree is drawn up to its cap`);

  // the schedule draws its Gantt chart
  await puzzle.selectOption({ label: 'Six-job schedule' });
  const gantt = page.getByRole('img', { name: /Gantt chart/ });
  check((await gantt.locator('rect.job').count()) === 6, `${label}: Gantt shows six jobs`);
  await page.getByRole('combobox', { name: 'Solution' }).selectOption({ index: 3 });
  check(/schedule 4/.test(await gantt.getAttribute('aria-label')), `${label}: another solution can be shown`);
  await page.getByRole('button', { name: 'Step', exact: true }).click();
  await page.getByRole('button', { name: 'Step', exact: true }).click();

  const layout = await page.evaluate(() => {
    const over = document.documentElement.scrollWidth - document.documentElement.clientWidth;
    const outside = [];
    for (const c of document.querySelectorAll('button, select, input')) {
      const r = c.getBoundingClientRect(), p = c.closest('.course').getBoundingClientRect();
      if (r.width > 0 && (r.left < p.left - 1 || r.right > p.right + 1)) outside.push(c.id);
    }
    const svgs = [...document.querySelectorAll('svg[role=img]')].map((s) => [s.id, s.getBoundingClientRect().width, s.querySelectorAll('rect, circle, line, path').length]);
    return { over, outside, svgs };
  });
  check(layout.over <= 0, `${label}: no sideways overflow (${layout.over}px)`);
  check(layout.outside.length === 0, `${label}: controls inside their courses ${layout.outside.join(',')}`);
  check(layout.svgs.every(([, w, n]) => w > 250 && n > 0), `${label}: every drawing has shapes (${layout.svgs.map(([id, w, n]) => `${id} ${Math.round(w)}px ${n}`).join(', ')})`);
  if (process.env.SHOTS) {
    await page.screenshot({ path: join(process.env.SHOTS, `page-${width}-${fonts}-schedule.png`), fullPage: true });
    await puzzle.selectOption({ label: 'Sudoku, hard' });
    await level.selectOption('bounds');
    for (let i = 0; i < 12; i++) await page.getByRole('button', { name: 'Step', exact: true }).click();
    await page.screenshot({ path: join(process.env.SHOTS, `page-${width}-${fonts}-sudoku.png`), fullPage: true });
    await puzzle.selectOption({ label: 'N-queens' });
    await page.getByRole('combobox', { name: 'Board size' }).selectOption('8');
    for (let i = 0; i < 9; i++) await page.getByRole('button', { name: 'Step', exact: true }).click();
    await page.screenshot({ path: join(process.env.SHOTS, `page-${width}-${fonts}-queens.png`), fullPage: true });
  }
  check(errors.length === 0, `${label}: no page errors ${errors.join('; ')}`);
  await page.close();
}
await browser.close();
server.close();
console.log(failed ? `${failed} browser checks failed` : 'all browser checks passed');
process.exit(failed ? 1 : 0);
