# Corbelwork

Corbelwork is a finite-domain constraint programming solver in Java 21 with no runtime dependencies: integer variables, propagators with real filtering algorithms, and depth-first search with learning heuristics, restarts, branch and bound, LNS and a deterministic portfolio.

[Open the live demo](https://videogameoutlaw.github.io/corbelwork/): watch domains shrink during propagation, the search tree with its failures, and the matching graph behind alldifferent, for N-queens, Sudoku and a small schedule.

![The page: an 8-queens board's domains mid-propagation, the search tree with failures in red and solutions in green, and the variable-value matching graph of one alldifferent](docs/page.png)

> Built by Claude Opus 5.5, published as an experiment.

## What it does

- **Variables** with an interval domain plus a bitset of the values inside it (interval only for ranges over 65,536 values). Every change goes on a trail and is undone on backtracking; nothing is copied.
- **Propagation** with events (any removal, bound change, instantiation), a queue with four priorities, idempotent propagators that do not requeue themselves, and passive (entailed) propagators that stop running on the current branch.
- **Constraints**: linear sums (`<=`, `=`, `>=`, `!=`) with bounds consistency; element; table by compact-table; alldifferent at three strengths (forward checking, bounds consistency by López-Ortiz et al., domain consistency by Régin); global cardinality; cumulative with time-tabling and edge-finding; circuit and subcircuit; lexicographic ordering; reified linear and equality constraints; boolean clauses.
- **Search**: binary branching; variable choice by input order, smallest domain, dom/wdeg or impact; value choice min, max, middle, seeded random, or domain splitting; Luby restarts; branch and bound; large neighbourhood search; a portfolio that interleaves several configurations without threads.
- **A text model format** (`.cw`), a MiniZinc-like subset described below, and a command line.
- **Checks**: a brute-force oracle, per-propagator soundness and consistency tests, known optima and counts, a trail test under random backtracking, and six planted bugs that the suite must catch.

## How it works

**Store and trail.** A variable keeps `min`, `max`, `size` and a `long[]` bitset. Each write first records (owner, slot, old value) on the trail; opening a search level remembers the trail height and closing it replays the entries above it newest first. Propagators keep their own backtrackable state the same way (compact-table's live words and live-word count, the table's last-seen domain sizes, passive flags).

**Fixpoint.** When a domain changes the solver queues every propagator that watches that variable for that kind of event. It always runs the queued propagator of lowest priority class (unary, linear, quadratic, cubic) first, FIFO within a class, until the queue is empty or a domain wipes out.

**Filtering.** The linear propagator tightens each term against the smallest contribution of the others, with floor and ceiling division, and repeats for equalities until stable. Bounds alldifferent sorts the variables by bounds and sweeps with path-compressed union-find to find Hall intervals (López-Ortiz, Quimper, Tromp, van Beek 2003). Domain alldifferent keeps a maximum matching, orients matched edges value to variable and the rest variable to value, adds a sink fed by every free value and feeding every matched value, and removes every edge whose ends lie in different strongly connected components (Régin 1994, Tarjan's algorithm run iteratively). Compact-table keeps the valid tuples as a reversible sparse bitset and for each value a support bitset; it intersects with the supports of changed variables, then drops values whose supports miss every live word, checking a residue word first (Demeulenaere et al. 2016). Cumulative builds the profile of compulsory parts to push tasks past overloads, then runs task-interval edge-finding in both directions (the detection and adjustment rules of Vilím 2009, in an O(n³) form). Circuit follows chains of fixed successors and removes the arc that would close a chain too early.

**Search.** Search is iterative over an explicit decision stack. A left branch opens a trail level and posts `x = v` (or `x <= mid` for wide domains); on failure the level is closed and `x != v` is posted in the parent. dom/wdeg adds one to the weight of the propagator that failed and picks the smallest domain size divided by the weights of its live constraints (Boussemart et al. 2004). Impact search measures how much each assignment shrinks the product of domain sizes (Refalo 2004). Restarts cut a run after `scale × luby(i)` failures (Luby, Sinclair, Zuckerman 1993); weights and impacts carry over. Branch and bound re-imposes `objective < best` at every node. LNS (Shaw 1998) frees a seeded random share of the decision variables (30% on the command line), fixes the rest to the incumbent, and searches under a failure limit. The portfolio gives each configuration a doubling failure budget in turn and shares the incumbent.

All randomness is seeded, limits are counted in failures and nodes, and printed output never depends on hash order, so a run with a given seed is the same on every machine. Only `--timeout` uses the clock.

[docs/DESIGN.md](docs/DESIGN.md) has more detail and the references.

## Run

Needs a JDK 21. `./build.sh` compiles with `javac` and `jar`.

```
./build.sh                                     # out/corbelwork.jar
./corbelwork solve examples/queens.cw --all    # 92 solutions, then ==========
./corbelwork solve examples/jobshop.cw --opt   # improving schedules down to objective = 55, proved
./corbelwork solve examples/jobshop.cw --opt --lns 200 --seed 2
./corbelwork solve examples/jobshop.cw --opt --portfolio
./corbelwork stats examples/sudoku.cw          # constraints, propagators, what root propagation removes
./corbelwork bench                             # the table below
./build.sh test                                # 63 tests, about 5 s
./build.sh planted                             # each planted bug must make the suite fail
```

Other options: `--timeout ms` (for `--lns` and `--portfolio` it bounds the whole run), `--seed n`, `--var input|first_fail|dom_wdeg|impact`, `--val min|max|mid|random|split`, `--luby scale`. Exit status is 0 when a solution is printed, 1 when there is none, 2 for usage or model errors, 3 when a limit stopped the search first. As in MiniZinc, `==========` after the solutions means the search finished, so the last objective printed is optimal; without it (a timeout, or LNS, which never proves) a line on standard error says the result is not proved optimal.

The page: `npm ci`, `npm test` (the TypeScript port against the recorded Java runs), `npm run build`, `npm run test:browser` (Playwright).

### The `.cw` format

```
int: n = 8;                                        % integer parameters
array[1..3, 1..2] of int: t = [| 1,2 | 3,4 | 5,6 |];
array[1..n] of var 1..n: q;                        % variables: lo..hi, {a, b, c} or bool
var 0..100: cost;
constraint alldifferent([q[i] + i | i in 1..n]) :: bounds;   % :: value | bounds | domain (default)
constraint forall(i in 1..n, j in i+1..n where j - i < 3)(q[i] != q[j]);
constraint sum(i in 1..n)(2 * q[i]) <= cost /\ cost >= 10;
constraint b <-> (x + y <= 4);                     % reified: <=, <, >=, >, and = / != against a constant
search dom_wdeg min;                               % optional
solve minimize cost;                               % or satisfy, maximize
```

Arrays are indexed from their declared lower bound, and a range like `5..1` is empty; `div` and `mod` work on constants and, as in MiniZinc, `div` truncates toward zero and `mod` takes the sign of the dividend (`-7 div 2 = -3`, `-7 mod 2 = -1`); constant arithmetic is exact, and overflow is an error; an integer array indexed by a variable becomes an element constraint. Errors name the line and column. Global constraints: `alldifferent`, `element(i, array, z)` (1-based), `table(vars, [| ... |])`, `global_cardinality(vars, values, low, high)` (closed), `cumulative(starts, durations, demands, capacity)` (non-negative; zero-duration tasks use nothing), `circuit` and `subcircuit` (1-based successors; a circuit of one node is its self loop), `lex_le`, `lex_lt` (arrays may differ in length: the common prefix decides, then the shorter array is smaller), `clause(positives, negatives)`. `global_cardinality` rejects a value listed twice. The examples are in `examples/`.

## Measured

`./corbelwork bench` on a 2013 Mac Pro (JDK 21), three separate runs on a busy machine; seconds give the range over the three. Node and failure counts are exact and were identical in every run; times are not.

| problem | alldifferent | nodes | failures | seconds | result |
|---|---|---:|---:|---:|---|
| queens 12, all solutions | value | 134,473 | 120,274 | 2.46–2.86 | 14,200 solutions |
| queens 12, all solutions | bounds | 127,466 | 113,267 | 5.53–6.19 | 14,200 |
| queens 12, all solutions | domain | 127,466 | 113,267 | 3.39–3.86 | 14,200 |
| Sudoku (Inkala 2012) | value | 1,799 | 1,799 | 0.023–0.025 | 1 solution |
| Sudoku | bounds | 499 | 499 | 0.024–0.027 | 1 |
| Sudoku | domain | 51 | 51 | 0.004 | 1 |
| quasigroup completion 25×25, 42% holes, 5 instances | value | 482,201 | 481,873 | 27.5–31.1 | 4 of 5 within 200k failures each |
| same | bounds | 64,180 | 63,848 | 14.9–15.8 | 5 of 5 |
| same | domain | 610 | 312 | 0.20–0.21 | 5 of 5 |
| magic squares 4×4 up to symmetry | domain | 22,330 | 21,451 | 0.31–0.36 | 880 |
| ft06 branch and bound, dom/wdeg, Luby | | 363 | 285 | 0.028–0.030 | 55, proved optimal |
| ft06 LNS, 200 iterations | | 211 | 316 | 0.056–0.060 | 55 (no proof) |
| ft06 portfolio | | 396 | 257 | 0.024–0.033 | 55, proved |
| TSP, 11 seeded cities, circuit + element | | 353 | 323 | 0.014–0.017 | 376, proved |

The benchmark builds its models in Java (`Examples.java`), not from the files in `examples/`, and the Sudoku rows search the whole tree to count solutions. `./corbelwork solve examples/sudoku.cw` therefore prints different counts: it stops at the first solution after 32 nodes and 26 failures, and with `--all` it reaches the 51 nodes and 51 failures of the domain row.

Throughput is about 3,000 to 80,000 nodes and 0.15 to 5 million propagator runs per second depending on the model. The quasigroup rows are the clearest case for stronger propagation: domain-consistent alldifferent needs about a hundredth of the nodes of bounds consistency and a thousandth of forward checking. On N-queens the extra strength does not pay: bounds and domain consistency prune the same nodes, and forward checking is fastest per solution.

## Tests

- **Oracle**: random CSPs of four to six variables with random domains and random constraints of all thirteen kinds (lex with equal and unequal lengths); every solution set found by search (at every alldifferent strength, with every variable and value heuristic, deciding variables in declared and in reverse order) must equal the brute-force enumeration through the constraints' plain checkers. About 2,400 models, each solved at three strengths; one test requires at least a quarter of its models to be satisfiable and a quarter unsatisfiable. For optimisation, 400 random models with a random objective: branch and bound (with and without restarts) and the portfolio must prove the brute-force optimum or infeasibility, and LNS must return checker-valid solutions never better than the optimum.
- **Edge cases**: values at both ends of the int range, linear coefficients near 10^9 against brute force, domain alldifferent on far-apart values and on a 20,000-variable augmenting path with a 256 KB stack, tasks ending past `Integer.MAX_VALUE`, lex of unequal lengths, a one-node circuit, and time limits for LNS and the portfolio.
- **Model text**: 4,000 seeded mutations of the example files must load or fail with a model error naming line and column (never another exception), plus overflow, huge literals, deep nesting, empty ranges and `div`/`mod` signs.
- **Propagators alone**: for each constraint, random domains, one propagation, compared with brute-force supports: nothing a solution uses may be removed, failure only without solutions, and the claimed level must hold: linear inequalities and unit-coefficient equalities bounds(Z), bounds alldifferent bounds(Z), domain alldifferent, element, compact-table, `!=`, reified equality and clauses domain consistent.
- **Known answers**: N-queens 4, 6, 8, 10 (2, 4, 92, 724); the Sudoku's unique solution; magic squares of order 3 (8, and 1 up to symmetry) and 4 (880 up to symmetry); Petersen and Grötzsch chromatic numbers 3 and 4; ft06 = 55 by branch and bound, by LNS and by the portfolio; TSP optima against enumeration of all tours; the same answers from the `.cw` example files.
- **Trail**: random domain changes interleaved with random pushes and pops must restore every saved state exactly.
- **Planted bugs** (`./build.sh planted`): the domain alldifferent merges two strongly connected components; compact-table intersects the wrong mask word; the Luby sequence starts a term late; edge-finding uses `>=` where its energy test must be strict; the trail restores oldest first; linear bounds truncate instead of rounding down. Each is caught by a targeted test every time.
- **Page**: the TypeScript port reproduces all 33 recorded Java runs (4- to 10-queens, three Sudokus including a 17-clue one, and the schedule, at each alldifferent level: solution counts, first solutions, nodes and failures), and Playwright drives the page by role and name at 375 and 1024 pixels.

## Limitations

- It is a teaching-sized solver, not competitive with OR-Tools, Gecode or Choco: no lazy clause generation, no views (an offset becomes an extra variable and an equality), no explanation-based learning, no nogoods from restarts, no parallel search. Several propagators are deliberately simple.
- Global cardinality counts instead of using Régin's flow algorithm, so it misses some prunings. Lex is sound but weaker than the GAC algorithm of Frisch et al. Edge-finding is the O(n³) task-interval form, not Vilím's O(n log n) Θ-tree. Reified linear constraints check entailment by bounds only.
- Variables wider than 65,536 values keep only bounds, and search splits them; a value list (`{a, b, c}`) must span at most 65,536. Domain alldifferent over such variables, or over more than 4 million distinct values, falls back to bounds consistency.
- Domain values lie in -2,147,483,647..2,147,483,646 (the two int extremes are reserved). A linear constraint is rejected when `|constant| + sum |coefficient| × max |value|` reaches 2^62, so no sum can overflow.
- Expressions in `.cw` files may nest 200 levels of brackets; a single sum of hundreds of thousands of literal terms can exhaust the evaluator's stack and is reported as an error.
- Search heuristics have heavy tails: 50-queens with smallest-value-first did not find a solution in 20 s with first-fail or dom/wdeg, but does in about 0.1 s with `--val mid` or with `--luby 50`.
- The `.cw` format is a small subset of MiniZinc: no sets, floats, user predicates, `if` expressions or output items, and products of two variables are rejected.
- Only `--timeout` is wall-clock; everything else is counted, so results are reproducible but a fixed failure limit may stop a hard search early.
- The browser port covers linear, alldifferent and element with first-fail search only.

## Licence

MIT; see [LICENSE](LICENSE).
