// The page: pick a puzzle and an alldifferent level, solve it with the TypeScript port, compare the counts with the
// recorded Java run, and replay propagation, the search tree and one alldifferent's matching graph.
import { build, popcount, SCHED_BUDGET, SCHED_PENALTY, SCHED_PRECEDENCES, solve, type Built, type Puzzle, type Result } from './solve.ts';
import { matchingGraph, type Level } from './alldiff.ts';

interface Run { puzzle: string; level: string; solutions: number; nodes: number; fails: number; first: number[] | null }
const SVG = 'http://www.w3.org/2000/svg';
const LOG_LIMIT = 3000, TREE_LIMIT = 400;
const $ = <T extends Element>(id: string) => document.getElementById(id) as unknown as T;

function el(tag: string, attrs: Record<string, string | number>, parent?: Element, text?: string): SVGElement {
  const e = document.createElementNS(SVG, tag);
  for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, String(v));
  if (text !== undefined) e.textContent = text;
  parent?.appendChild(e);
  return e;
}
const clear = (e: Element) => e.replaceChildren();
/** Drawing width in user units: the figure's own pixel width, so text keeps its size on phones. */
const widthOf = (svg: SVGSVGElement, max: number) => Math.round(Math.min(max, Math.max(330, svg.getBoundingClientRect().width || max)));
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`;

let recorded: Run[] = [];
let built: Built;
let res: Result;
let at = 0;
let timer = 0;
let cells: SVGElement[][] = [];

const puzzleSel = $<HTMLSelectElement>('puzzle'), nSel = $<HTMLSelectElement>('n'), levelSel = $<HTMLSelectElement>('level');
const groupSel = $<HTMLSelectElement>('group'), solSel = $<HTMLSelectElement>('sol');
for (let n = 4; n <= 10; n++) nSel.add(new Option(String(n), String(n), n === 8, n === 8));

function current(): { p: Puzzle; name: string } {
  const v = puzzleSel.value;
  if (v === 'queens') return { p: { kind: 'queens', n: Number(nSel.value) }, name: `queens-${nSel.value}` };
  if (v === 'sudoku-easy') return { p: { kind: 'sudoku', which: 'easy' }, name: v };
  if (v === 'sudoku-hard') return { p: { kind: 'sudoku', which: 'hard' }, name: v };
  return { p: { kind: 'schedule' }, name: 'schedule' };
}

function load() {
  stop();
  const { p, name } = current();
  const level = levelSel.value as Level;
  $<HTMLElement>('n-box').hidden = p.kind !== 'queens';
  $<HTMLElement>('gantt-box').hidden = p.kind !== 'schedule';
  $('about').textContent = p.kind === 'queens'
    ? `Place ${p.n} queens so none attacks another: q[i] is the column in row i, u[i] = q[i] + i and v[i] = q[i] − i, and q, u and v are each alldifferent.`
    : p.kind === 'sudoku'
      ? 'Each of the 81 cells is a variable in 1..9; every row, column and box is an alldifferent (27 in all).'
      : 'Six jobs, six slots: alldifferent start slots, four precedences, an element constraint per penalty and a budget.';
  built = build(p, level);
  res = solve(build(p, level), { logLimit: LOG_LIMIT, treeLimit: TREE_LIMIT, keepSolutions: 100 });
  $('c-solutions').textContent = String(res.solutions);
  $('c-nodes').textContent = String(res.nodes);
  $('c-fails').textContent = String(res.fails);
  $('c-props').textContent = String(res.propagations);
  const v = $<HTMLElement>('verdict');
  const r = recorded.find((x) => x.puzzle === name && x.level === level);
  if (!r) {
    v.className = 'verdict';
    v.textContent = recorded.length ? 'No Java run was recorded for this size (the recording covers 4 to 10 queens).' : 'The recorded Java runs could not be loaded.';
  } else {
    const same = r.solutions === res.solutions && r.nodes === res.nodes && r.fails === res.fails && JSON.stringify(r.first) === JSON.stringify(res.first);
    v.className = same ? 'verdict good' : 'verdict bad';
    v.textContent = same
      ? `Matches the Java run: ${plural(r.solutions, 'solution')}, ${plural(r.nodes, 'node')}, ${plural(r.fails, 'fail')} and the same first solution.`
      : `Differs from the Java run, which found ${plural(r.solutions, 'solution')} with ${plural(r.nodes, 'node')} and ${plural(r.fails, 'fail')}.`;
  }
  groupSel.replaceChildren(...built.groups.map((g, i) => new Option(`alldifferent(${g.name})`, String(i))));
  solSel.replaceChildren(...res.kept.map((_, i) => new Option(`${i + 1} of ${res.solutions}`, String(i))));
  buildDomains();
  drawTree();
  ganttDraw();
  show(0);
}

// ---------------------------------------------------------------- domains

/** Lays out the domain cells once per puzzle; steps then only change classes so removals can fade. */
function buildDomains() {
  const svg = $<SVGSVGElement>('domains');
  clear(svg);
  cells = built.solver.vars.map(() => []);
  const { p } = current();
  if (p.kind === 'sudoku') {
    const S = 40, pad = 2;
    svg.setAttribute('viewBox', `0 0 ${9 * S + 2 * pad} ${9 * S + 2 * pad}`);
    for (let i = 0; i < 81; i++) {
      const x = pad + (i % 9) * S, y = pad + Math.floor(i / 9) * S;
      el('rect', { x, y, width: S, height: S, class: 'pit' }, svg);
      const g = el('g', { class: 'var', 'data-var': i }, svg);
      for (let d = 1; d <= 9; d++) {
        const cx = x + 2 + ((d - 1) % 3) * 12, cy = y + 2 + Math.floor((d - 1) / 3) * 12;
        const c = el('g', { class: 'cell' }, g);
        el('rect', { x: cx, y: cy, width: 12, height: 12, rx: 1.5 }, c);
        el('text', { x: cx + 6, y: cy + 9.5, 'text-anchor': 'middle' }, c, String(d));
        cells[i]![d - 1] = c;
      }
      el('text', { x: x + S / 2, y: y + S / 2 + 9, 'text-anchor': 'middle', class: 'big' }, g, '');
    }
    for (let k = 0; k <= 3; k++) {
      el('line', { x1: pad + k * 3 * S, y1: pad, x2: pad + k * 3 * S, y2: pad + 9 * S, class: 'boxline' }, svg);
      el('line', { x1: pad, y1: pad + k * 3 * S, x2: pad + 9 * S, y2: pad + k * 3 * S, class: 'boxline' }, svg);
    }
    svg.setAttribute('aria-label', 'Sudoku grid: the candidates still possible in each cell');
    return;
  }
  const rows = p.kind === 'queens' ? built.decision : built.solver.vars;
  const width = Math.max(...rows.map((x) => x.width));
  const lo = Math.min(...rows.map((x) => x.offset));
  const S = p.kind === 'queens' ? Math.min(36, Math.floor(340 / width)) : 34, L = 58;
  svg.setAttribute('viewBox', `0 0 ${L + width * S + 4} ${rows.length * S + 22}`);
  for (let k = 0; k < width; k++) el('text', { x: L + k * S + S / 2, y: 14, 'text-anchor': 'middle', class: 'axis' }, svg, String(lo + k));
  rows.forEach((x, r) => {
    const y = 20 + r * S;
    el('text', { x: L - 6, y: y + S / 2 + 4, 'text-anchor': 'end', class: 'axis' }, svg, x.name);
    const g = el('g', { class: 'var', 'data-var': x.id }, svg);
    for (let k = 0; k < x.width; k++) {
      const col = x.offset + k - lo;
      const c = el('g', { class: `cell${p.kind === 'queens' && (r + col) % 2 ? ' dark' : ''}` }, g);
      el('rect', { x: L + col * S + 1.5, y: y + 1.5, width: S - 3, height: S - 3, rx: 2 }, c);
      if (p.kind === 'queens') el('circle', { cx: L + col * S + S / 2, cy: y + S / 2, r: S * 0.22, class: 'queen' }, c);
      else el('text', { x: L + col * S + S / 2, y: y + S / 2 + 4, 'text-anchor': 'middle' }, c, String(x.offset + k));
      cells[x.id]![k] = c;
    }
  });
  svg.setAttribute('aria-label', p.kind === 'queens' ? 'Chessboard: the columns still possible for the queen of each row' : 'Domains of the start slots s and penalties pen');
}

function show(step: number) {
  at = Math.max(0, Math.min(step, res.log.length - 1));
  const e = res.log[at]!;
  const prev = at > 0 ? res.log[at - 1]!.masks : e.masks;
  const { p } = current();
  built.solver.vars.forEach((x, id) => {
    const row = cells[id]!;
    const m = e.masks[id]!, pm = prev[id]!;
    const fixed = popcount(m) === 1;
    for (let k = 0; k < row.length; k++) {
      const c = row[k];
      if (!c) continue;
      const has = (m >> k) & 1, had = (pm >> k) & 1;
      c.classList.toggle('gone', !has);
      c.classList.toggle('fresh', !has && had === 1);
      c.classList.toggle('fixed', has === 1 && fixed);
    }
    if (p.kind === 'sudoku') {
      const g = c0(id);
      g?.classList.toggle('solved', fixed);
      const big = g?.querySelector('text.big');
      if (big) big.textContent = fixed ? String(x.offset + Math.log2(m)) : '';
    }
  });
  const kind = e.kind === 'fail' ? 'Failure. ' : '';
  const capped = res.logCapped && at === res.log.length - 1 ? ` The replay stops here, after ${LOG_LIMIT} steps; the search itself went on.` : '';
  $('step-status').textContent = `Step ${at} of ${res.log.length - 1}: ${kind}${e.text}.${capped}`;
  $('step-status').className = `status ${e.kind}`;
  if (e.group >= 0 && e.group < built.groups.length) groupSel.value = String(e.group);
  drawMatching();
  markTree();
}

const c0 = (id: number) => cells[id]?.[0]?.parentElement ?? null;

function stop() {
  if (timer) clearInterval(timer);
  timer = 0;
  $('run').setAttribute('aria-pressed', 'false');
}

$('step').addEventListener('click', () => {
  stop();
  show(at + 1);
});
$('reset').addEventListener('click', () => {
  stop();
  show(0);
});
$('run').addEventListener('click', () => {
  if (timer) return stop();
  if (at >= res.log.length - 1) show(0);
  const per = Math.max(1, Math.ceil(res.log.length / 120));
  $('run').setAttribute('aria-pressed', 'true');
  timer = window.setInterval(() => {
    show(at + per);
    if (at >= res.log.length - 1) stop();
  }, 40);
});

// ---------------------------------------------------------------- search tree

let treePos: { x: number; y: number }[] = [];

function drawTree() {
  const svg = $<SVGSVGElement>('tree');
  clear(svg);
  const t = res.tree;
  const kids: number[][] = t.map(() => []);
  t.forEach((n, i) => {
    if (n.parent >= 0) kids[n.parent]!.push(i);
  });
  let leaves = 0;
  const lx: number[] = new Array<number>(t.length).fill(0);
  const visit = (i: number) => {
    if (kids[i]!.length === 0) lx[i] = leaves++;
    else {
      for (const k of kids[i]!) visit(k);
      lx[i] = (lx[kids[i]![0]!]! + lx[kids[i]![kids[i]!.length - 1]!]!) / 2;
    }
  };
  if (t.length) visit(0);
  const depth = Math.max(0, ...t.map((n) => n.depth));
  const W = widthOf(svg, 760), dx = Math.min(24, (W - 20) / Math.max(1, leaves)), dy = Math.max(12, Math.min(26, 360 / Math.max(1, depth)));
  const r = Math.max(2, Math.min(5, dx * 0.4));
  const x0 = (W - dx * (leaves - 1)) / 2;
  treePos = t.map((n, i) => ({ x: x0 + lx[i]! * dx, y: 10 + n.depth * dy }));
  svg.setAttribute('viewBox', `0 0 ${W} ${depth * dy + 20}`);
  const edges = el('g', { class: 'edges' }, svg);
  t.forEach((n, i) => {
    if (n.parent < 0) return;
    const a = treePos[n.parent]!, b = treePos[i]!;
    el('line', { x1: a.x, y1: a.y, x2: b.x, y2: b.y, class: n.label.includes('≠') ? 'right' : 'left' }, edges);
  });
  t.forEach((n, i) => {
    const c = el('circle', { cx: treePos[i]!.x, cy: treePos[i]!.y, r, class: `node ${n.state}` }, svg);
    el('title', {}, c, n.label);
  });
  el('circle', { cx: -20, cy: -20, r: r + 3, class: 'here', id: 'tree-here' }, svg);
  $('tree-note').textContent = res.treeCapped
    ? `Showing the first ${TREE_LIMIT} of ${1 + 2 * res.nodes} tree nodes.`
    : `${t.length} tree nodes: ${res.nodes} decisions, each with its refutation, plus the root.`;
  svg.setAttribute('aria-label', `Search tree with ${t.length} nodes drawn, failures in red and solutions in green`);
}

/** Marks the tree node of the current replay step: the root, or the node reached by its last decision or refutation. */
function markTree() {
  let seen = 0;
  for (let i = 1; i <= at; i++) {
    const k = res.log[i]!.kind;
    if (k === 'decide' || k === 'refute') seen++;
  }
  // tree nodes are created in the same order as decisions and refutations are logged
  const node = Math.min(seen, res.tree.length - 1);
  const h = document.getElementById('tree-here');
  const p = treePos[node];
  if (h && p) {
    h.setAttribute('cx', String(p.x));
    h.setAttribute('cy', String(p.y));
  }
}

// ---------------------------------------------------------------- matching graph

function drawMatching() {
  const svg = $<SVGSVGElement>('matching');
  clear(svg);
  const g = built.groups[Number(groupSel.value)] ?? built.groups[0]!;
  const masks = res.log[at]!.masks;
  const doms = g.vars.map((x) => {
    const out: number[] = [];
    const m = masks[x.id]!;
    for (let k = 0; k < x.width; k++) if ((m >> k) & 1) out.push(x.offset + k);
    return out;
  });
  const mg = matchingGraph(doms);
  let lo = Infinity, hi = -Infinity;
  for (const x of g.vars) {
    lo = Math.min(lo, x.offset);
    hi = Math.max(hi, x.offset + x.width - 1);
  }
  const W = widthOf(svg, 760), H = 200, n = g.vars.length, m = hi - lo + 1;
  const vx = (i: number) => 24 + ((W - 48) * (i + 0.5)) / n, ux = (v: number) => 24 + ((W - 48) * (v - lo + 0.5)) / m;
  svg.setAttribute('viewBox', `0 0 ${W} ${H}`);
  const edges = el('g', {}, svg);
  doms.forEach((d, i) => {
    for (const v of d) {
      const cls = mg.match[i] === v ? 'matched' : mg.removed.has(`${i}:${v}`) ? 'cut' : 'edge';
      el('line', { x1: vx(i), y1: 40, x2: ux(v), y2: H - 40, class: cls }, edges);
    }
  });
  const fs = Math.min(13, Math.max(8, ((W - 48) / Math.max(n, m)) * 0.42));
  g.vars.forEach((x, i) => {
    el('circle', { cx: vx(i), cy: 40, r: Math.min(11, fs), class: 'vnode' }, svg);
    el('text', { x: vx(i), y: 22, 'text-anchor': 'middle', class: 'axis', 'font-size': fs }, svg, short(x.name));
  });
  for (let v = lo; v <= hi; v++) {
    el('rect', { x: ux(v) - Math.min(9, fs), y: H - 49, width: 2 * Math.min(9, fs), height: 18, rx: 2, class: 'unode' }, svg);
    el('text', { x: ux(v), y: H - 12, 'text-anchor': 'middle', class: 'axis', 'font-size': fs }, svg, String(v));
  }
  const cut = mg.removed.size;
  $('match-note').textContent = !mg.ok
    ? 'No matching covers every variable here: this alldifferent fails.'
    : cut
      ? `${cut} edge${cut === 1 ? '' : 's'} can be removed by domain consistency at this step.`
      : 'Every remaining edge belongs to some maximum matching: this alldifferent is domain consistent here.';
  svg.setAttribute('aria-label', `Matching graph of alldifferent(${g.name}): ${n} variables, ${m} values, ${cut} removable edges`);
}

const short = (name: string) => name.replace(/^c\[(\d+)\]$/, (_, i: string) => `r${Math.floor(Number(i) / 9) + 1}c${(Number(i) % 9) + 1}`);

groupSel.addEventListener('change', drawMatching);

// ---------------------------------------------------------------- schedule

function ganttDraw() {
  const svg = $<SVGSVGElement>('gantt');
  clear(svg);
  if (current().p.kind !== 'schedule' || !res.kept.length) return;
  const s = res.kept[Number(solSel.value) || 0]!;
  const L = 52, R = 30, S = Math.min(92, Math.floor((widthOf(svg, 614) - L - 10) / 6)), W = L + 6 * S + 10;
  svg.setAttribute('viewBox', `0 0 ${W} ${6 * R + 64}`);
  for (let k = 0; k < 6; k++) {
    el('rect', { x: L + k * S, y: 20, width: S, height: 6 * R, class: k % 2 ? 'slot odd' : 'slot' }, svg);
    el('text', { x: L + k * S + S / 2, y: 14, 'text-anchor': 'middle', class: 'axis' }, svg, `slot ${k}`);
  }
  let total = 0;
  s.forEach((slot, j) => {
    const pen = SCHED_PENALTY[j]![slot]!;
    total += pen;
    const y = 20 + j * R;
    el('text', { x: L - 8, y: y + R / 2 + 4, 'text-anchor': 'end', class: 'axis' }, svg, `job ${j}`);
    el('rect', { x: L + slot * S + 4, y: y + 4, width: S - 8, height: R - 8, rx: 3, class: `job${pen ? ' paid' : ''}` }, svg);
    el('text', { x: L + slot * S + S / 2, y: y + R / 2 + 4, 'text-anchor': 'middle', class: 'joblabel' }, svg, pen ? (S < 70 ? `+${pen}` : `penalty ${pen}`) : 'free');
  });
  for (const [a, b] of SCHED_PRECEDENCES) {
    const x1 = L + s[a]! * S + S - 4, y1 = 20 + a * R + R / 2, x2 = L + s[b]! * S + 4, y2 = 20 + b * R + R / 2;
    el('path', { d: `M${x1} ${y1} C${x1 + 14} ${y1} ${x2 - 14} ${y2} ${x2} ${y2}`, class: 'prec' }, svg);
  }
  el('text', { x: L, y: 6 * R + 44, class: 'axis' }, svg, `Total penalty ${total} of at most ${SCHED_BUDGET}.`);
  svg.setAttribute('aria-label', `Gantt chart of schedule ${Number(solSel.value) + 1}: jobs in slots ${s.join(', ')}, total penalty ${total}`);
}
solSel.addEventListener('change', ganttDraw);

let resizeWait = 0;
let lastWidth = window.innerWidth;
window.addEventListener('resize', () => {
  if (window.innerWidth === lastWidth || !res) return;
  lastWidth = window.innerWidth;
  clearTimeout(resizeWait);
  resizeWait = window.setTimeout(() => {
    drawTree();
    markTree();
    drawMatching();
    ganttDraw();
  }, 150);
});

for (const s of [puzzleSel, nSel, levelSel]) s.addEventListener('change', load);

fetch('recorded.json')
  .then((r) => r.json() as Promise<{ runs: Run[] }>)
  .then((d) => {
    recorded = d.runs;
  })
  .catch(() => {})
  .finally(load);
