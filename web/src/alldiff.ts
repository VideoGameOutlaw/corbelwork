// alldifferent at three strengths, ported from the Java propagators: forward checking (Value), the Hall-interval
// bounds algorithm of López-Ortiz et al. (Bounds) and Régin's matching plus strongly connected components (Domain).
import { CUBIC, INST, INT_MAX, INT_MIN, LINEAR, Propagator, REMOVE, BOUND, UNARY, fail, type IntVar, type Solver } from './engine.ts';

export type Level = 'value' | 'bounds' | 'domain';

/** Posts alldifferent: BOUNDS and DOMAIN also post the cheap value propagator first. */
export function postAllDifferent(s: Solver, x: IntVar[], level: Level, name: string, group: number) {
  s.post(new Value(s, x), `alldifferent(${name}) forward check`, group);
  if (level === 'bounds') s.post(new Bounds(s, x), `alldifferent(${name}) Hall intervals`, group);
  if (level === 'domain') s.post(new Domain(s, x), `alldifferent(${name}) Régin matching`, group);
}

class Value extends Propagator {
  constructor(s: Solver, x: IntVar[]) {
    super(s, x, UNARY, false);
    this.watchAll(INST);
  }
  propagate() {
    const vars = this.vars;
    let again = true;
    while (again) {
      again = false;
      for (let i = 0; i < vars.length; i++) {
        if (!vars[i]!.isFixed()) continue;
        const v = vars[i]!.value();
        for (let j = 0; j < vars.length; j++) {
          if (j === i) continue;
          const y = vars[j]!;
          if (y.isFixed() && y.value() === v) fail();
          if (y.remove(v) && y.isFixed()) again = true;
        }
      }
    }
  }
}

class Bounds extends Propagator {
  private n: number;
  private lo: number[];
  private hi: number[];
  private minRank: number[];
  private maxRank: number[];
  private minSorted: number[] = [];
  private maxSorted: number[] = [];
  private bounds: number[];
  private t: number[];
  private d: number[];
  private h: number[];
  private nb = 0;

  constructor(s: Solver, x: IntVar[]) {
    super(s, x, LINEAR, true);
    const n = (this.n = x.length);
    this.lo = new Array<number>(n).fill(0);
    this.hi = new Array<number>(n).fill(0);
    this.minRank = new Array<number>(n).fill(0);
    this.maxRank = new Array<number>(n).fill(0);
    this.bounds = new Array<number>(2 * n + 2).fill(0);
    this.t = new Array<number>(2 * n + 2).fill(0);
    this.d = new Array<number>(2 * n + 2).fill(0);
    this.h = new Array<number>(2 * n + 2).fill(0);
    this.watchAll(BOUND);
  }

  propagate() {
    const { n, vars, lo, hi } = this;
    if (n === 0) return;
    let changed = true;
    while (changed) {
      for (let i = 0; i < n; i++) {
        lo[i] = vars[i]!.min();
        hi[i] = vars[i]!.max() + 1;
      }
      this.sort();
      this.filterLower();
      this.filterUpper();
      changed = false;
      for (let i = 0; i < n; i++) {
        changed = vars[i]!.updateMin(lo[i]!) || changed;
        changed = vars[i]!.updateMax(hi[i]! - 1) || changed;
      }
    }
  }

  private sort() {
    const { n, lo, hi, bounds, minRank, maxRank } = this;
    const idx = Array.from({ length: n }, (_, i) => i);
    // Array.prototype.sort is stable, like Java's object sort
    const minSorted = (this.minSorted = idx.slice().sort((p, q) => lo[p]! - lo[q]!));
    const maxSorted = (this.maxSorted = idx.slice().sort((p, q) => hi[p]! - hi[q]!));
    let min = lo[minSorted[0]!]!, max = hi[maxSorted[0]!]!;
    let last = min - 2;
    let nb = 0;
    bounds[0] = last;
    let i = 0, j = 0;
    for (;;) {
      if (i < n && min <= max) {
        if (min !== last) bounds[++nb] = last = min;
        minRank[minSorted[i]!] = nb;
        if (++i < n) min = lo[minSorted[i]!]!;
      } else {
        if (max !== last) bounds[++nb] = last = max;
        maxRank[maxSorted[j]!] = nb;
        if (++j === n) break;
        max = hi[maxSorted[j]!]!;
      }
    }
    this.nb = nb;
    bounds[nb + 1] = bounds[nb]! + 2;
  }

  private filterLower() {
    const { n, nb, t, h, d, bounds, maxSorted, minRank, maxRank, lo } = this;
    for (let i = 1; i <= nb + 1; i++) {
      t[i] = h[i] = i - 1;
      d[i] = bounds[i]! - bounds[i - 1]!;
    }
    for (let i = 0; i < n; i++) {
      const v = maxSorted[i]!;
      const x = minRank[v]!, y = maxRank[v]!;
      let z = pathMax(t, x + 1);
      const j = t[z]!;
      if (--d[z]! === 0) {
        t[z] = z + 1;
        z = pathMax(t, t[z]!);
        t[z] = j;
      }
      pathSet(t, x + 1, z, z);
      if (d[z]! < bounds[z]! - bounds[y]!) fail();
      if (h[x]! > x) {
        const w = pathMax(h, h[x]!);
        lo[v] = bounds[w]!;
        pathSet(h, x, w, w);
      }
      if (d[z] === bounds[z]! - bounds[y]!) {
        pathSet(h, h[y]!, j - 1, y);
        h[y] = j - 1;
      }
    }
  }

  private filterUpper() {
    const { n, nb, t, h, d, bounds, minSorted, minRank, maxRank, hi } = this;
    for (let i = 0; i <= nb; i++) {
      t[i] = h[i] = i + 1;
      d[i] = bounds[i + 1]! - bounds[i]!;
    }
    for (let i = n - 1; i >= 0; i--) {
      const v = minSorted[i]!;
      const x = maxRank[v]!, y = minRank[v]!;
      let z = pathMin(t, x - 1);
      const j = t[z]!;
      if (--d[z]! === 0) {
        t[z] = z - 1;
        z = pathMin(t, t[z]!);
        t[z] = j;
      }
      pathSet(t, x - 1, z, z);
      if (d[z]! < bounds[y]! - bounds[z]!) fail();
      if (h[x]! < x) {
        const w = pathMin(h, h[x]!);
        hi[v] = bounds[w]!;
        pathSet(h, x, w, w);
      }
      if (d[z] === bounds[y]! - bounds[z]!) {
        pathSet(h, h[y]!, j + 1, y);
        h[y] = j + 1;
      }
    }
  }
}

function pathMax(a: number[], i: number) {
  while (a[i]! > i) i = a[i]!;
  return i;
}
function pathMin(a: number[], i: number) {
  while (a[i]! < i) i = a[i]!;
  return i;
}
function pathSet(a: number[], start: number, end: number, to: number) {
  let l = start;
  while (l !== end) {
    const k = l;
    l = a[k]!;
    a[k] = to;
  }
}

/** The part of a variable the matching code reads: works on live variables and on recorded domains alike. */
export interface Dom {
  min(): number;
  next(v: number): number;
  contains(v: number): boolean;
  isFixed(): boolean;
}

/** A plain sorted value list as a Dom. */
export function listDom(values: number[]): Dom {
  const s = new Set(values);
  const lo = values.length ? values[0]! : 0, hi = values.length ? values[values.length - 1]! : -1;
  return {
    min: () => lo,
    next: (v) => {
      if (v >= hi) return INT_MAX;
      if (v < lo) return lo;
      for (let w = v + 1; w <= hi; w++) if (s.has(w)) return w;
      return INT_MAX;
    },
    contains: (v) => s.has(v),
    isFixed: () => values.length === 1,
  };
}

/**
 * Régin's matching state over n variables and the value range [base, base + m): a maximum matching kept between
 * calls and repaired by Kuhn's augmenting paths, then Tarjan's algorithm on the oriented residual graph with a sink.
 */
export class Matcher {
  matchOfVar: number[];
  matchOfVal: number[];
  comp: number[];
  private visitMark: number[];
  private stamp = 0;
  private index: number[];
  private low: number[];
  private stack: number[];
  private iterPos: number[];
  private callStack: number[];
  private onStack: boolean[];
  vars: Dom[] = [];

  readonly n: number;
  readonly base: number;
  readonly m: number;

  constructor(n: number, base: number, m: number) {
    this.n = n;
    this.base = base;
    this.m = m;
    this.matchOfVar = new Array<number>(n).fill(-1);
    this.matchOfVal = new Array<number>(m).fill(-1);
    this.visitMark = new Array<number>(m).fill(0);
    const nodes = n + m + 1;
    this.index = new Array<number>(nodes).fill(0);
    this.low = new Array<number>(nodes).fill(0);
    this.comp = new Array<number>(nodes).fill(0);
    this.stack = new Array<number>(nodes).fill(0);
    this.iterPos = new Array<number>(nodes).fill(0);
    this.callStack = new Array<number>(nodes).fill(0);
    this.onStack = new Array<boolean>(nodes).fill(false);
  }

  /** Repairs the matching for the current domains. Returns false when no matching covers every variable. */
  match(): boolean {
    const { n, vars, base, matchOfVar, matchOfVal } = this;
    for (let i = 0; i < n; i++) {
      const v = matchOfVar[i]!;
      if (v >= 0 && !vars[i]!.contains(v + base)) {
        matchOfVar[i] = -1;
        matchOfVal[v] = -1;
      }
    }
    for (let i = 0; i < n; i++) {
      if (matchOfVar[i]! < 0) {
        this.stamp++;
        if (!this.augment(i)) return false;
      }
    }
    return true;
  }

  /** Whether edge (variable i, value v) survives: matched, or both ends in one component. Call after tarjan(). */
  keeps(i: number, v: number) {
    const val = v - this.base;
    return this.matchOfVar[i] === val || this.comp[i] === this.comp[this.n + val];
  }

  private augment(i: number): boolean {
    const x = this.vars[i]!;
    const { base, matchOfVar, matchOfVal, visitMark } = this;
    for (let v = x.min(); v !== INT_MAX; v = x.next(v)) {
      const val = v - base;
      if (matchOfVal[val]! < 0) {
        matchOfVar[i] = val;
        matchOfVal[val] = i;
        return true;
      }
    }
    for (let v = x.min(); v !== INT_MAX; v = x.next(v)) {
      const val = v - base;
      if (visitMark[val] === this.stamp) continue;
      visitMark[val] = this.stamp;
      const other = matchOfVal[val]!;
      matchOfVal[val] = i;
      const prevOfI = matchOfVar[i]!;
      matchOfVar[i] = val;
      matchOfVar[other] = -1;
      if (this.augment(other)) return true;
      matchOfVar[other] = val;
      matchOfVal[val] = other;
      matchOfVar[i] = prevOfI;
    }
    return false;
  }

  private nextSuccessor(node: number): number {
    const { n, m, base, iterPos } = this;
    const sink = n + m;
    if (node < n) {
      const x = this.vars[node]!;
      let v = iterPos[node] === INT_MIN ? x.min() : x.next(iterPos[node]!);
      if (v !== INT_MAX && v - base === this.matchOfVar[node]) v = x.next(v);
      if (v === INT_MAX) {
        iterPos[node] = INT_MAX - 1;
        return -1;
      }
      iterPos[node] = v;
      return n + v - base;
    }
    if (node < sink) {
      if (iterPos[node]!++ > 0) return -1;
      const val = node - n;
      return this.matchOfVal[val]! >= 0 ? this.matchOfVal[val]! : sink;
    }
    while (iterPos[node]! < m) {
      const val = iterPos[node]!++;
      if (this.matchOfVal[val]! >= 0) return n + val;
    }
    return -1;
  }

  private resetCursor(node: number) {
    this.iterPos[node] = node < this.n ? INT_MIN : 0;
  }

  tarjan() {
    const { index, low, comp, stack, callStack, onStack } = this;
    const nodes = this.n + this.m + 1;
    index.fill(-1, 0, nodes);
    onStack.fill(false, 0, nodes);
    let counter = 0, sp = 0, comps = 0;
    for (let root = 0; root < nodes; root++) {
      if (index[root]! >= 0) continue;
      let csp = 0;
      callStack[csp++] = root;
      index[root] = low[root] = counter++;
      stack[sp++] = root;
      onStack[root] = true;
      this.resetCursor(root);
      while (csp > 0) {
        const u = callStack[csp - 1]!;
        const w = this.nextSuccessor(u);
        if (w >= 0) {
          if (index[w]! < 0) {
            index[w] = low[w] = counter++;
            stack[sp++] = w;
            onStack[w] = true;
            this.resetCursor(w);
            callStack[csp++] = w;
          } else if (onStack[w]) {
            low[u] = Math.min(low[u]!, index[w]!);
          }
          continue;
        }
        csp--;
        if (csp > 0) {
          const parent = callStack[csp - 1]!;
          low[parent] = Math.min(low[parent]!, low[u]!);
        }
        if (low[u] === index[u]) {
          let w2: number;
          do {
            w2 = stack[--sp]!;
            onStack[w2] = false;
            comp[w2] = comps;
          } while (w2 !== u);
          comps++;
        }
      }
    }
  }
}

class Domain extends Propagator {
  private mt: Matcher;
  constructor(s: Solver, x: IntVar[]) {
    super(s, x, CUBIC, true);
    let lo = INT_MAX, hi = INT_MIN;
    for (const v of x) {
      lo = Math.min(lo, v.min());
      hi = Math.max(hi, v.max());
    }
    this.mt = new Matcher(x.length, lo, x.length === 0 ? 0 : hi - lo + 1);
    this.mt.vars = x;
    this.watchAll(REMOVE);
  }
  propagate() {
    const { mt, vars } = this;
    if (vars.length === 0) return;
    if (!mt.match()) fail();
    mt.tarjan();
    for (let i = 0; i < vars.length; i++) {
      const x = vars[i]!;
      if (x.isFixed()) continue;
      for (let v = x.min(); v !== INT_MAX; v = x.next(v)) if (!mt.keeps(i, v)) x.remove(v);
    }
  }
}

/** The matching graph of one alldifferent over recorded domains: a maximum matching and the edges Régin would remove. */
export function matchingGraph(domains: number[][]) {
  let lo = INT_MAX, hi = INT_MIN;
  for (const d of domains) {
    if (!d.length) continue;
    lo = Math.min(lo, d[0]!);
    hi = Math.max(hi, d[d.length - 1]!);
  }
  if (lo > hi) return { ok: false, base: 0, m: 0, match: domains.map(() => -1), removed: new Set<string>() };
  const mt = new Matcher(domains.length, lo, hi - lo + 1);
  mt.vars = domains.map(listDom);
  const ok = domains.every((d) => d.length > 0) && mt.match();
  const removed = new Set<string>();
  if (ok) {
    mt.tarjan();
    domains.forEach((d, i) => {
      for (const v of d) if (!mt.keeps(i, v)) removed.add(`${i}:${v}`);
    });
  }
  return { ok, base: lo, m: hi - lo + 1, match: mt.matchOfVar.map((k) => (k < 0 ? -1 : k + lo)), removed };
}
