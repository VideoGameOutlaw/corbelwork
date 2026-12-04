// The page's models (the same as the Java examples and recorder) and the depth-first search of Search.explore with
// smallest-domain-first, lowest index on ties, smallest value first, x = v then x != v, all solutions, no restarts.
// While searching it can log every propagator run up to the first solution and keep the top of the search tree.
import { Contradiction, Element, Linear, Solver, type IntVar, type Propagator } from './engine.ts';
import { postAllDifferent, type Level } from './alldiff.ts';

export const SUDOKU_EASY = '53..7....6..195....98....6.8...6...34..8.3..17...2...6.6....28....419..5....8..79';
export const SUDOKU_HARD = '8..........36......7..9.2...5...7.......457.....1...3...1....68..85...1..9....4..';
export const SCHED_PRECEDENCES = [[0, 2], [1, 3], [2, 4], [3, 5]] as const;
export const SCHED_PENALTY = [
  [0, 1, 2, 3, 4, 5], [0, 0, 1, 2, 3, 4], [3, 2, 0, 0, 1, 2], [2, 1, 0, 1, 2, 3], [5, 4, 3, 1, 0, 0], [4, 3, 2, 1, 0, 0]];
export const SCHED_BUDGET = 4;

export type Puzzle = { kind: 'queens'; n: number } | { kind: 'sudoku'; which: 'easy' | 'hard' } | { kind: 'schedule' };

export interface Built {
  solver: Solver;
  decision: IntVar[];
  /** The variables of each alldifferent, with a name for the page. */
  groups: { name: string; vars: IntVar[] }[];
}

function linear(s: Solver, a: number[], x: IntVar[], op: 'LE' | 'EQ' | 'GE', c: number, label: string) {
  s.post(new Linear(s, a, x, op, c), label);
}

function intVars(s: Solver, prefix: string, n: number, lo: number, hi: number) {
  return Array.from({ length: n }, (_, i) => s.intVar(`${prefix}[${i}]`, lo, hi));
}

export function queens(n: number, level: Level): Built {
  const s = new Solver();
  const q = intVars(s, 'q', n, 0, n - 1);
  const d1: IntVar[] = [], d2: IntVar[] = [];
  for (let i = 0; i < n; i++) {
    d1.push(s.intVar(`u[${i}]`, i, n - 1 + i));
    d2.push(s.intVar(`v[${i}]`, -i, n - 1 - i));
    linear(s, [1, -1], [q[i]!, d1[i]!], 'EQ', -i, `u[${i}] = q[${i}] + ${i}`);
    linear(s, [1, -1], [q[i]!, d2[i]!], 'EQ', i, `v[${i}] = q[${i}] − ${i}`);
  }
  const groups = [{ name: 'q', vars: q }, { name: 'u', vars: d1 }, { name: 'v', vars: d2 }];
  groups.forEach((g, k) => postAllDifferent(s, g.vars, level, g.name, k));
  return { solver: s, decision: q, groups };
}

export function sudoku(grid: string, level: Level): Built {
  const s = new Solver();
  const c: IntVar[] = [];
  for (let i = 0; i < 81; i++) {
    const ch = grid.charCodeAt(i) - 48;
    c.push(ch >= 1 && ch <= 9 ? s.intVar(`c[${i}]`, ch, ch) : s.intVar(`c[${i}]`, 1, 9));
  }
  const groups: Built['groups'] = [];
  for (let r = 0; r < 9; r++) {
    const row: IntVar[] = [], col: IntVar[] = [], box: IntVar[] = [];
    for (let k = 0; k < 9; k++) {
      row.push(c[r * 9 + k]!);
      col.push(c[k * 9 + r]!);
      box.push(c[(Math.floor(r / 3) * 3 + Math.floor(k / 3)) * 9 + (r % 3) * 3 + (k % 3)]!);
    }
    for (const [name, vars] of [[`row ${r + 1}`, row], [`column ${r + 1}`, col], [`box ${r + 1}`, box]] as const) {
      postAllDifferent(s, vars, level, name, groups.length);
      groups.push({ name, vars });
    }
  }
  return { solver: s, decision: c, groups };
}

export function schedule(level: Level): Built {
  const s = new Solver();
  const st = intVars(s, 's', 6, 0, 5);
  const pen = intVars(s, 'pen', 6, 0, 5);
  postAllDifferent(s, st, level, 's', 0);
  for (const [a, b] of SCHED_PRECEDENCES) linear(s, [1, -1], [st[a]!, st[b]!], 'LE', -1, `s[${a}] + 1 ≤ s[${b}]`);
  for (let i = 0; i < 6; i++) s.post(new Element(s, st[i]!, SCHED_PENALTY[i]!, pen[i]!), `pen[${i}] = penalty[${i}][s[${i}]]`);
  linear(s, [1, 1, 1, 1, 1, 1], pen, 'LE', SCHED_BUDGET, `sum(pen) ≤ ${SCHED_BUDGET}`);
  return { solver: s, decision: st, groups: [{ name: 's', vars: st }] };
}

export function build(p: Puzzle, level: Level): Built {
  if (p.kind === 'queens') return queens(p.n, level);
  if (p.kind === 'sudoku') return sudoku(p.which === 'easy' ? SUDOKU_EASY : SUDOKU_HARD, level);
  return schedule(level);
}

/** One step of the replay: the domains of every variable (bitmasks over their initial ranges) after it. */
export interface LogEvent {
  kind: 'start' | 'prop' | 'fail' | 'decide' | 'refute' | 'solution';
  text: string;
  /** The alldifferent group the step came from, or -1. */
  group: number;
  masks: Int32Array;
}

export interface TreeNode {
  parent: number;
  depth: number;
  label: string;
  state: 'open' | 'fail' | 'solution';
}

export interface Result {
  solutions: number;
  nodes: number;
  fails: number;
  propagations: number;
  first: number[] | null;
  /** All solutions over the decision variables, up to keepSolutions. */
  kept: number[][];
  log: LogEvent[];
  logCapped: boolean;
  tree: TreeNode[];
  treeCapped: boolean;
}

export interface Options { logLimit?: number; treeLimit?: number; keepSolutions?: number }

const masks = (s: Solver) => Int32Array.from(s.vars, (x) => x.mask());

/** Search.explore with FIRST_FAIL / MIN and no limits, over a freshly built model. */
export function solve(b: Built, opt: Options = {}): Result {
  const { solver, decision } = b;
  const logLimit = opt.logLimit ?? 0, treeLimit = opt.treeLimit ?? 0, keep = opt.keepSolutions ?? 0;
  const log: LogEvent[] = [];
  let logging = logLimit > 0, logCapped = false;
  const tree: TreeNode[] = [];
  let treeCapped = false;
  const res: Result = { solutions: 0, nodes: 0, fails: 0, propagations: 0, first: null, kept: [], log, logCapped, tree, treeCapped };

  const note = (kind: LogEvent['kind'], text: string, group = -1) => {
    if (!logging) return;
    if (log.length >= logLimit) {
      logging = false;
      logCapped = true;
      return;
    }
    log.push({ kind, text, group, masks: masks(solver) });
  };
  let last: Int32Array = masks(solver);
  note('start', 'Initial domains, before any propagation');
  solver.hook = (p: Propagator, failed: boolean) => {
    if (!logging) return;
    const now = masks(solver);
    let removed = 0;
    for (let i = 0; i < now.length; i++) removed += popcount(last[i]! & ~now[i]!);
    last = now;
    if (failed) note('fail', `${p.label} failed: no value is left for some variable`, p.group);
    else if (removed > 0) note('prop', `${p.label} removed ${removed} value${removed === 1 ? '' : 's'}`, p.group);
  };
  const sync = () => {
    last = masks(solver);
  };

  const addNode = (parent: number, depth: number, label: string) => {
    if (tree.length >= treeLimit) {
      if (treeLimit > 0) treeCapped = true;
      return -1;
    }
    tree.push({ parent, depth, label, state: 'open' });
    return tree.length - 1;
  };
  const mark = (id: number, state: TreeNode['state']) => {
    if (id >= 0) tree[id]!.state = state;
  };

  const dVar: number[] = [], dVal: number[] = [], dNode: number[] = [];
  let depth = 0;
  solver.trail.push();
  let cur = addNode(-1, 0, 'root');
  let ok = solver.propagate();
  for (;;) {
    if (ok) {
      const xi = selectVar(decision);
      if (xi < 0) {
        res.solutions++;
        const sol = decision.map((x) => (x.isFixed() ? x.value() : x.min()));
        if (res.first === null) res.first = sol;
        if (res.kept.length < keep) res.kept.push(sol);
        mark(cur, 'solution');
        if (res.solutions === 1) {
          note('solution', 'First solution: every decision variable is fixed');
          logging = false;
        }
        ok = false;
      } else {
        res.nodes++;
        const x = decision[xi]!;
        const v = x.min();
        dVar[depth] = xi;
        dVal[depth] = v;
        dNode[depth] = cur;
        depth++;
        solver.trail.push();
        x.instantiate(v);
        sync();
        note('decide', `Decision: ${x.name} = ${v}`);
        cur = cur >= 0 ? addNode(cur, depth, `${x.name} = ${v}`) : -1;
        ok = solver.propagate();
        continue;
      }
    } else {
      res.fails++;
      mark(cur, 'fail');
    }
    while (!ok) {
      if (depth === 0) {
        solver.trail.pop();
        solver.hook = null;
        res.propagations = solver.propagations;
        res.logCapped = logCapped;
        res.treeCapped = treeCapped;
        return res;
      }
      depth--;
      solver.trail.pop();
      const x = decision[dVar[depth]!]!;
      const parent = dNode[depth]!;
      cur = parent >= 0 ? addNode(parent, depth + 1, `${x.name} ≠ ${dVal[depth]}`) : -1;
      let failedNow = false;
      try {
        x.remove(dVal[depth]!);
      } catch (e) {
        if (!(e instanceof Contradiction)) throw e;
        failedNow = true;
      }
      sync();
      note('refute', `Back up: ${x.name} ≠ ${dVal[depth]}`);
      ok = failedNow ? false : solver.propagate();
      if (!ok) {
        res.fails++;
        mark(cur, 'fail');
      }
    }
  }
}

function selectVar(d: IntVar[]) {
  let best = -1, bestScore = 0;
  for (let i = 0; i < d.length; i++) {
    const x = d[i]!;
    if (x.isFixed()) continue;
    const score = x.size();
    if (best < 0 || score < bestScore) {
      best = i;
      bestScore = score;
    }
  }
  return best;
}

export function popcount(m: number) {
  let c = 0;
  while (m) {
    m &= m - 1;
    c++;
  }
  return c;
}
