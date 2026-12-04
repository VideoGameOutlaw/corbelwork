// A TypeScript port of the Java solver core: trailed integer variables, the prioritised propagation queue, and the
// propagators the page uses (linear, element, alldifferent at three strengths). Event semantics, queue order and
// idempotence follow the Java code so that search counts agree with the recorded runs.

export const REMOVE = 1, BOUND = 2, INST = 4;
export const UNARY = 0, LINEAR = 1, QUADRATIC = 2, CUBIC = 3;
export const INT_MAX = 2147483647, INT_MIN = -2147483648;

/** Thrown when a domain empties or a constraint is violated. */
export class Contradiction extends Error {}
const FAIL = new Contradiction('fail');
export const fail = (): never => {
  throw FAIL;
};

interface Trailed { restore(slot: number, old: number): void }

export class Trail {
  private owner: Trailed[] = [];
  private slot: number[] = [];
  private old: number[] = [];
  private marks: number[] = [];

  save(who: Trailed, s: number, value: number) {
    if (this.marks.length === 0) return;
    this.owner.push(who);
    this.slot.push(s);
    this.old.push(value);
  }

  push() {
    this.marks.push(this.owner.length);
  }

  pop() {
    const m = this.marks.pop()!;
    for (let i = this.owner.length - 1; i >= m; i--) this.owner[i]!.restore(this.slot[i]!, this.old[i]!);
    this.owner.length = this.slot.length = this.old.length = m;
  }

  level() {
    return this.marks.length;
  }
}

const SLOT_MIN = -1, SLOT_MAX = -2, SLOT_SIZE = -3;

export class IntVar implements Trailed {
  readonly offset: number;
  private bits: Uint8Array;
  private lo: number;
  private hi: number;
  private n: number;
  watchers: Propagator[] = [];
  watchMask: number[] = [];

  private solver: Solver;
  readonly id: number;
  readonly name: string;

  constructor(solver: Solver, id: number, name: string, lo: number, hi: number) {
    this.solver = solver;
    this.id = id;
    this.name = name;
    if (lo > hi) throw new Error(`empty domain for ${name}`);
    this.offset = lo;
    this.lo = lo;
    this.hi = hi;
    this.n = hi - lo + 1;
    this.bits = new Uint8Array(this.n).fill(1);
  }

  /** Width of the initial range. */
  get width() {
    return this.bits.length;
  }
  min() {
    return this.lo;
  }
  max() {
    return this.hi;
  }
  size() {
    return this.n;
  }
  isFixed() {
    return this.lo === this.hi;
  }
  value() {
    if (this.lo !== this.hi) throw new Error(`${this.name} is not fixed`);
    return this.lo;
  }
  hasHoles() {
    return true;
  }
  contains(v: number) {
    return v >= this.lo && v <= this.hi && this.bits[v - this.offset] === 1;
  }

  /** The smallest value in the domain greater than v, or INT_MAX. */
  next(v: number) {
    if (v >= this.hi) return INT_MAX;
    if (v < this.lo) return this.lo;
    for (let w = v + 1; w <= this.hi; w++) if (this.bits[w - this.offset] === 1) return w;
    return INT_MAX;
  }

  /** The largest value in the domain smaller than v, or INT_MIN. */
  prev(v: number) {
    if (v <= this.lo) return INT_MIN;
    if (v > this.hi) return this.hi;
    for (let w = v - 1; w >= this.lo; w--) if (this.bits[w - this.offset] === 1) return w;
    return INT_MIN;
  }

  values(): number[] {
    const out: number[] = [];
    for (let v = this.lo; v !== INT_MAX; v = this.next(v)) out.push(v);
    return out;
  }

  /** The domain as a bitmask over the initial range (bit k is value offset + k). */
  mask() {
    let m = 0;
    for (let v = this.lo; v !== INT_MAX; v = this.next(v)) m |= 1 << (v - this.offset);
    return m;
  }

  restore(slot: number, old: number) {
    if (slot === SLOT_MIN) this.lo = old;
    else if (slot === SLOT_MAX) this.hi = old;
    else if (slot === SLOT_SIZE) this.n = old;
    else this.bits[slot] = old;
  }

  private get trail() {
    return this.solver.trail;
  }
  private setMin(v: number) {
    this.trail.save(this, SLOT_MIN, this.lo);
    this.lo = v;
  }
  private setMax(v: number) {
    this.trail.save(this, SLOT_MAX, this.hi);
    this.hi = v;
  }
  private setSize(v: number) {
    this.trail.save(this, SLOT_SIZE, this.n);
    this.n = v;
  }
  private countBetween(a: number, b: number) {
    let c = 0;
    for (let v = a; v <= b && v !== INT_MAX; v = this.next(v)) if (this.contains(v)) c++;
    return c;
  }

  updateMin(v: number): boolean {
    if (v <= this.lo) return false;
    if (v > this.hi) fail();
    const nv = this.contains(v) ? v : this.next(v);
    if (nv === INT_MAX || nv > this.hi) fail();
    this.setSize(this.n - this.countBetween(this.lo, nv - 1));
    this.setMin(nv);
    this.solver.changed(this, REMOVE | BOUND | (this.lo === this.hi ? INST : 0));
    return true;
  }

  updateMax(v: number): boolean {
    if (v >= this.hi) return false;
    if (v < this.lo) fail();
    const nv = this.contains(v) ? v : this.prev(v);
    if (nv === INT_MIN || nv < this.lo) fail();
    this.setSize(this.n - this.countBetween(nv + 1, this.hi));
    this.setMax(nv);
    this.solver.changed(this, REMOVE | BOUND | (this.lo === this.hi ? INST : 0));
    return true;
  }

  remove(v: number): boolean {
    if (!this.contains(v)) return false;
    if (this.lo === this.hi) fail();
    if (v === this.lo) return this.updateMin(v + 1);
    if (v === this.hi) return this.updateMax(v - 1);
    const i = v - this.offset;
    this.trail.save(this, i, this.bits[i]!);
    this.bits[i] = 0;
    this.setSize(this.n - 1);
    this.solver.changed(this, REMOVE);
    return true;
  }

  instantiate(v: number): boolean {
    if (!this.contains(v)) fail();
    if (this.lo === this.hi) return false;
    this.setSize(1);
    this.setMin(v);
    this.setMax(v);
    this.solver.changed(this, REMOVE | BOUND | INST);
    return true;
  }

  watch(p: Propagator, mask: number) {
    const i = this.watchers.indexOf(p);
    if (i >= 0) this.watchMask[i]! |= mask;
    else {
      this.watchers.push(p);
      this.watchMask.push(mask);
    }
  }
}

class StoredBool implements Trailed {
  private v = false;
  private trail: Trail;
  constructor(trail: Trail) {
    this.trail = trail;
  }
  get() {
    return this.v;
  }
  set(v: boolean) {
    if (v === this.v) return;
    this.trail.save(this, 0, this.v ? 1 : 0);
    this.v = v;
  }
  restore(_slot: number, old: number) {
    this.v = old !== 0;
  }
}

export abstract class Propagator {
  id = -1;
  queued = false;
  private passive: StoredBool;
  /** What the page shows for this propagator. */
  label = '';
  /** The alldifferent group this propagator belongs to, or -1. */
  group = -1;

  protected solver: Solver;
  readonly vars: IntVar[];
  readonly priority: number;
  readonly idempotent: boolean;

  constructor(solver: Solver, vars: IntVar[], priority: number, idempotent: boolean) {
    this.solver = solver;
    this.vars = vars;
    this.priority = priority;
    this.idempotent = idempotent;
    this.passive = new StoredBool(solver.trail);
  }
  protected watchAll(mask: number) {
    for (const x of this.vars) x.watch(this, mask);
  }
  protected setPassive() {
    this.passive.set(true);
  }
  isPassive() {
    return this.passive.get();
  }
  abstract propagate(): void;
}

/** Called after each propagator run (failed = it threw). */
export type PropHook = (p: Propagator, failed: boolean) => void;

export class Solver {
  readonly trail = new Trail();
  readonly vars: IntVar[] = [];
  readonly props: Propagator[] = [];
  private queues: Propagator[][] = [[], [], [], []];
  private heads = [0, 0, 0, 0];
  private current: Propagator | null = null;
  propagations = 0;
  hook: PropHook | null = null;

  intVar(name: string, lo: number, hi: number) {
    const x = new IntVar(this, this.vars.length, name, lo, hi);
    this.vars.push(x);
    return x;
  }

  post<P extends Propagator>(p: P, label: string, group = -1): P {
    p.id = this.props.length;
    p.label = label;
    p.group = group;
    this.props.push(p);
    this.enqueue(p);
    return p;
  }

  changed(x: IntVar, event: number) {
    for (let i = 0; i < x.watchers.length; i++) {
      const p = x.watchers[i]!;
      if ((x.watchMask[i]! & event) === 0) continue;
      if (p === this.current && p.idempotent) continue;
      this.enqueue(p);
    }
  }

  private enqueue(p: Propagator) {
    if (p.queued || p.isPassive()) return;
    p.queued = true;
    this.queues[p.priority]!.push(p);
  }

  private poll(): Propagator | null {
    for (let k = 0; k < 4; k++) {
      const q = this.queues[k]!;
      if (this.heads[k]! < q.length) {
        const p = q[this.heads[k]!]!;
        this.heads[k]!++;
        if (this.heads[k] === q.length) {
          q.length = 0;
          this.heads[k] = 0;
        }
        return p;
      }
    }
    return null;
  }

  /** Runs propagators to a fixpoint. Returns false on failure, with the queue emptied. */
  propagate(): boolean {
    try {
      for (;;) {
        const p = this.poll();
        if (p === null) return true;
        p.queued = false;
        if (p.isPassive()) continue;
        this.current = p;
        this.propagations++;
        p.propagate();
        this.current = null;
        this.hook?.(p, false);
      }
    } catch (e) {
      if (!(e instanceof Contradiction)) throw e;
      const p = this.current;
      this.current = null;
      if (p) this.hook?.(p, true);
      for (let k = 0; k < 4; k++) {
        const q = this.queues[k]!;
        for (let i = this.heads[k]!; i < q.length; i++) q[i]!.queued = false;
        q.length = 0;
        this.heads[k] = 0;
      }
      return false;
    }
  }
}

// ---------------------------------------------------------------- linear

export type LinOp = 'LE' | 'EQ' | 'GE';
const floorDiv = (n: number, d: number) => Math.floor(n / d);
const ceilDiv = (n: number, d: number) => -Math.floor(-n / d);

function minOf(a: number[], x: IntVar[]) {
  let s = 0;
  for (let i = 0; i < a.length; i++) s += a[i]! > 0 ? a[i]! * x[i]!.min() : a[i]! * x[i]!.max();
  return s;
}
function maxOf(a: number[], x: IntVar[]) {
  let s = 0;
  for (let i = 0; i < a.length; i++) s += a[i]! > 0 ? a[i]! * x[i]!.max() : a[i]! * x[i]!.min();
  return s;
}

function filterLe(a: number[], x: IntVar[], c: number) {
  let sMin = minOf(a, x);
  if (sMin > c) fail();
  let changed = false;
  for (let i = 0; i < a.length; i++) {
    const ai = a[i]!, xi = x[i]!;
    if (ai === 0) continue;
    const own = ai > 0 ? ai * xi.min() : ai * xi.max();
    const slack = c - (sMin - own);
    if (ai > 0) {
      const ub = floorDiv(slack, ai);
      if (ub < xi.max()) changed = xi.updateMax(Math.max(ub, INT_MIN)) || changed;
    } else {
      const lb = ceilDiv(slack, ai);
      if (lb > xi.min()) changed = xi.updateMin(Math.min(lb, INT_MAX)) || changed;
    }
    sMin += (ai > 0 ? ai * xi.min() : ai * xi.max()) - own;
  }
  return changed;
}

function filterGe(a: number[], x: IntVar[], c: number) {
  let sMax = maxOf(a, x);
  if (sMax < c) fail();
  let changed = false;
  for (let i = 0; i < a.length; i++) {
    const ai = a[i]!, xi = x[i]!;
    if (ai === 0) continue;
    const own = ai > 0 ? ai * xi.max() : ai * xi.min();
    const need = c - (sMax - own);
    if (ai > 0) {
      const lb = ceilDiv(need, ai);
      if (lb > xi.min()) changed = xi.updateMin(Math.min(lb, INT_MAX)) || changed;
    } else {
      const ub = floorDiv(need, ai);
      if (ub < xi.max()) changed = xi.updateMax(Math.max(ub, INT_MIN)) || changed;
    }
    sMax += (ai > 0 ? ai * xi.max() : ai * xi.min()) - own;
  }
  return changed;
}

/** sum(a x) {<=, =, >=} c, bounds consistent and idempotent. */
export class Linear extends Propagator {
  private a: number[];
  private c: number;
  private op: 'LE' | 'EQ';
  constructor(s: Solver, a: number[], x: IntVar[], op: LinOp, c: number) {
    super(s, x, LINEAR, true);
    if (op === 'GE') {
      this.a = a.map((v) => -v);
      this.c = -c;
      this.op = 'LE';
    } else {
      this.a = a.slice();
      this.c = c;
      this.op = op;
    }
    this.watchAll(BOUND);
  }
  propagate() {
    let changed = true;
    while (changed) {
      changed = filterLe(this.a, this.vars, this.c);
      if (this.op === 'EQ') changed = filterGe(this.a, this.vars, this.c) || changed;
    }
    if (maxOf(this.a, this.vars) <= this.c && (this.op === 'LE' || minOf(this.a, this.vars) >= this.c)) this.setPassive();
  }
}

/** z = table[x], domain consistent. */
export class Element extends Propagator {
  private x: IntVar;
  private table: number[];
  private z: IntVar;
  constructor(s: Solver, x: IntVar, table: number[], z: IntVar) {
    super(s, [x, z], LINEAR, true);
    this.x = x;
    this.table = table.slice();
    this.z = z;
    this.watchAll(REMOVE);
  }
  propagate() {
    const { x, z, table } = this;
    x.updateMin(0);
    x.updateMax(table.length - 1);
    for (let i = x.min(); i !== INT_MAX; i = x.next(i)) if (!z.contains(table[i]!)) x.remove(i);
    let lo = INT_MAX, hi = INT_MIN;
    for (let i = x.min(); i !== INT_MAX; i = x.next(i)) {
      lo = Math.min(lo, table[i]!);
      hi = Math.max(hi, table[i]!);
    }
    z.updateMin(lo);
    z.updateMax(hi);
    for (let v = z.min(); v !== INT_MAX; v = z.next(v)) {
      let found = false;
      for (let i = x.min(); i !== INT_MAX && !found; i = x.next(i)) found = table[i] === v;
      if (!found) z.remove(v);
    }
    if (x.isFixed()) this.setPassive();
  }
}
