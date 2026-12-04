# Corbelwork design

## Layout

| package | contents |
|---|---|
| `corbelwork.core` | `Trail`, `IntVar`, `Propagator`, `Solver` (store and propagation queue), `Contradiction` |
| `corbelwork.cons` | the propagators |
| `corbelwork.search` | `Search` (DFS, heuristics, restarts, branch and bound), `Luby`, `Lns`, `Portfolio` |
| `corbelwork.model` | `Model` (posting API plus a plain checker per constraint), `Examples` |
| `corbelwork.text` | `.cw` lexer, parser and interpreter |
| `corbelwork.cli` | `solve`, `stats`, `bench`, `record` |
| `web/` | the browser page: a TypeScript port of the core, linear, alldifferent, element and first-fail search |

## State and backtracking

Everything that search may undo is written through `Trail.save(owner, slot, old)` before it changes: variable bounds, size and bitset words; compact-table words and its live-word count; the table's last-seen domain sizes; passive flags. `push` records the trail height, `pop` restores entries above it newest first. Saving is skipped at level 0 because the root is never undone. No state is deduplicated per level, so a slot changed twice in a level is saved twice; restoring newest first is what makes that correct, and the planted bug `trail-order` shows the test catching the reverse order.

## Events and the queue

`IntVar` raises `REMOVE` on every change, adds `BOUND` when `min` or `max` moves and `INST` when the variable becomes fixed. A propagator subscribes per variable with a mask. The solver keeps one FIFO ring per priority (unary, linear, quadratic, cubic) and always pops from the cheapest non-empty ring, so expensive filters (domain alldifferent, cumulative) see domains already reduced by cheap ones. A propagator flagged idempotent is not queued by its own changes while it runs; it must therefore loop to its own fixpoint (linear, bounds alldifferent, element, table, domain alldifferent do). A propagator that proves its constraint entailed sets a trailed passive flag and is skipped on that branch.

## Propagators

- **Linear** (`Linear`): for `sum a_i x_i <= c` each term's bound is `floor((c - (minsum - own)) / a_i)` (ceiling for negative coefficients). Equalities alternate the two directions until nothing moves. Bounds(Z) consistent for one inequality, bounds(R) for equalities in general. `!=` removes the single forbidden value once one term is free.
- **Element** (`Element`): constant array; removes indices whose entry left `z` and values of `z` no remaining index holds. Domain consistent.
- **Table** (`Table`): compact-table (Demeulenaere, Hartert, Lecoutre, Perez, Perron, Régin, Schaus, CP 2016). Reset-based update rather than delta-based: for each variable whose size changed since the last run, the union of its values' supports is intersected with the live tuples. Residues avoid rescans.
- **Alldifferent**: forward checking (`AllDifferent.Value`); bounds consistency by López-Ortiz, Quimper, Tromp and van Beek (IJCAI 2003), the O(n log n) Hall-interval sweep with path compression; domain consistency by Régin (AAAI 1994) in `AllDifferentDomain` with an incrementally repaired Kuhn matching and an iterative Tarjan SCC over the residual graph with a sink node (free values to sink, sink to matched values), which turns "on an even alternating path from a free value" into "same component". Value nodes are the distinct values of the initial domains (a dense offset when they form a range, binary search otherwise), and the augmenting-path search also runs on an explicit stack, so a 20,000-variable repair works on a 256 KB thread stack. A variable wider than 65,536 values has no bitset; such constraints, or ones with more than 4 million distinct values, get the bounds propagator instead.
- **Global cardinality** (`Gcc`): counting rules only (fixed and possible counts per value). Weaker than Régin's flow algorithm (AAAI 1996).
- **Cumulative** (`Cumulative`): time-tabling over compulsory parts, then edge-finding in both time directions: for every window `[est_j, lct_k]`, overload check, detection `e(Ω) + e(i) > C (lct − min(est, est_i))` and adjustment `est_i ≥ est + ceil((e(Ω) − (C − c_i)(lct − est)) / c_i)` (Vilím, CP 2009; implemented here in the simple O(n³) task-interval form). Using window bounds instead of Ω's own bounds only weakens the rule.
- **Circuit / subcircuit** (`Circuit`): domain alldifferent plus chain-based subtour elimination; for subcircuit, a closed cycle forces every other node to a self loop. A circuit of one node is that node's self loop, as in MiniZinc.
- **Lex** (`Lex`): enforces `x[a] <= y[a]` at the first position not fixed equal, stepping on when that forces equality. Sound but not GAC (compare Frisch, Hnich, Kiziltan, Miguel, Walsh, CP 2002). Arrays of different lengths compare as in MiniZinc: `Model.lex` posts the propagator on the common prefix, non-strict when `x` is shorter and strict when it is longer.
- **Reified** (`Logic.ReifLe`, `Logic.ReifEq`) and **clauses** (`Logic.Clause`, unit propagation).

Every `Model` method also records a checker written straight from the constraint's definition. The oracle and the per-propagator tests compare propagation and search against those checkers, never against another propagator.

## Search

`Search.explore` runs depth-first with an explicit decision stack. Left branch: open a trail level and post `x = v` (or `x <= mid` when splitting). On failure: close the level, post the right branch `x != v` (or `x > mid`) at the parent's level, propagate, and keep unwinding while that fails.

- **dom/wdeg** (Boussemart, Hemery, Lecoutre, Sais, ECAI 2004): each failure adds one to the failing propagator's weight; choose the least `|D(x)| / sum of weights of x's propagators with at least two free variables`.
- **Impact** (Refalo, CP 2004): impact of `x = v` is `1 − P_after / P_before` with `P` the product of decision domain sizes (computed with `StrictMath` so it is identical on every JVM), averaged; choose the variable with the smallest sum of `1 − impact` over its values, and its value with the least impact.
- **Restarts**: run `i` stops after `scale × luby(i)` failures (Luby, Sinclair, Zuckerman, IPL 1993). Restarts are disabled when enumerating all solutions.
- **Branch and bound**: each solution sets a bound that `propagate` re-imposes on the objective before every fixpoint, so it survives backtracking and restarts.
- **LNS** (Shaw, CP 1998): first solution by plain search; then, per iteration, fix a seeded random subset of decision variables to the incumbent and run failure-limited branch and bound.
- **Portfolio**: dom/wdeg with Luby, impact with Luby, first-fail, and dom/wdeg with random values take turns with doubling failure budgets on one store, sharing the incumbent; the first to finish its tree proves the answer. No threads, so it is reproducible.

When a decision set leaves other variables unfixed (job shop branches only on ordering booleans), a solution takes each unfixed variable's minimum. For the job shop that is the earliest-start schedule of the chosen orders, which bounds propagation makes consistent; tests verify every reported solution with the checkers.

## Determinism

Seeds drive every random choice (`SplittableRandom`); nothing printed iterates a hash map (constraint kinds use a `TreeMap`, the interpreter's linear terms a `LinkedHashMap` in insertion order); limits are counted in nodes and failures. The CLI's `--timeout` is the only clock-dependent behaviour (for LNS and the portfolio it bounds the whole run); the one test that uses the clock checks that a 200 ms limit stops them, allowing a minute.

## Arithmetic limits

Domain values lie in `-2147483647..2147483646`: `Integer.MIN_VALUE` and `Integer.MAX_VALUE` are the "no such value" results of `IntVar.prev` and `next`, so they are rejected when a variable is made. Linear propagators compute in `long` and reject at posting any constraint whose `|c| + sum |a_i| max |x_i|` reaches 2^62, which keeps every sum, slack and checker exact. Cumulative builds its profile in `long`, so tasks may end past `Integer.MAX_VALUE`. The `.cw` interpreter evaluates with exact `long` arithmetic and reports overflow as a model error; `div` truncates toward zero and `mod` takes the sign of the dividend, as in MiniZinc.

## References

- J.-C. Régin. A filtering algorithm for constraints of difference in CSPs. AAAI 1994.
- A. López-Ortiz, C.-G. Quimper, J. Tromp, P. van Beek. A fast and simple algorithm for bounds consistency of the alldifferent constraint. IJCAI 2003.
- J. Demeulenaere, R. Hartert, C. Lecoutre, G. Perez, L. Perron, J.-C. Régin, P. Schaus. Compact-Table: efficiently filtering table constraints with reversible sparse bit-sets. CP 2016.
- P. Vilím. Edge finding filtering algorithm for discrete cumulative resources in O(kn log n). CP 2009.
- F. Boussemart, F. Hemery, C. Lecoutre, L. Sais. Boosting systematic search by weighting constraints. ECAI 2004.
- P. Refalo. Impact-based search strategies for constraint programming. CP 2004.
- M. Luby, A. Sinclair, D. Zuckerman. Optimal speedup of Las Vegas algorithms. Information Processing Letters 47, 1993.
- P. Shaw. Using constraint programming and local search methods to solve vehicle routing problems. CP 1998.
- H. Fisher, G. L. Thompson. Probabilistic learning combinations of local job-shop scheduling rules. In Industrial Scheduling, 1963 (the ft06 instance).
