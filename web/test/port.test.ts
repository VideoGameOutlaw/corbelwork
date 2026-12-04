// Runs the TypeScript port on every puzzle and alldifferent level the Java tool recorded and requires the same solution
// count, first solution, node count and failure count.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { build, queens, schedule, solve, sudoku, SCHED_PENALTY, SCHED_PRECEDENCES, SCHED_BUDGET, type Built, type Puzzle } from '../src/solve.ts';
import { matchingGraph, type Level } from '../src/alldiff.ts';

interface Run { puzzle: string; level: Level; solutions: number; nodes: number; fails: number; first: number[] | null }
const data = JSON.parse(readFileSync(new URL('fixtures/recorded.json', import.meta.url), 'utf8')) as { runs: Run[] };

// A 17-clue Sudoku that needs search with forward checking; the page does not offer it, the recording does.
const SUDOKU_17 = '.......1.4.........2...........5.4.7..8...3....1.9....3..4..2...5.1........8.6...';

function builtOf(name: string, level: Level): Built {
  return name === 'sudoku-17' ? sudoku(SUDOKU_17, level) : build(puzzleOf(name), level);
}

function puzzleOf(name: string): Puzzle {
  if (name.startsWith('queens-')) return { kind: 'queens', n: Number(name.slice(7)) };
  if (name === 'sudoku-easy') return { kind: 'sudoku', which: 'easy' };
  if (name === 'sudoku-hard') return { kind: 'sudoku', which: 'hard' };
  return { kind: 'schedule' };
}

test('the recording covers every puzzle at every level', () => {
  assert.equal(data.runs.length, 33);
  for (const l of ['value', 'bounds', 'domain']) {
    const names = data.runs.filter((r) => r.level === l).map((r) => r.puzzle);
    assert.deepEqual(names, ['queens-4', 'queens-5', 'queens-6', 'queens-7', 'queens-8', 'queens-9', 'queens-10', 'sudoku-easy', 'sudoku-hard', 'sudoku-17', 'schedule']);
  }
});

for (const r of data.runs) {
  test(`${r.puzzle} at ${r.level} matches Java`, () => {
    const res = solve(builtOf(r.puzzle, r.level));
    assert.equal(res.solutions, r.solutions, 'solutions');
    assert.deepEqual(res.first, r.first, 'first solution');
    assert.equal(res.nodes, r.nodes, 'nodes');
    assert.equal(res.fails, r.fails, 'fails');
  });
}

test('known N-queens counts up to 10 at every level', () => {
  const known = [2, 10, 4, 40, 92, 352, 724];
  for (const level of ['value', 'bounds', 'domain'] as const) {
    for (let n = 4; n <= 10; n++) assert.equal(solve(queens(n, level)).solutions, known[n - 4], `${n} queens ${level}`);
  }
});

test('every schedule solution respects precedences, distinct slots and the penalty budget', () => {
  const res = solve(schedule('domain'), { keepSolutions: 100 });
  assert.equal(res.kept.length, res.solutions);
  for (const s of res.kept) {
    assert.equal(new Set(s).size, 6);
    for (const [a, b] of SCHED_PRECEDENCES) assert.ok(s[a]! < s[b]!);
    assert.ok(s.reduce((t, slot, i) => t + SCHED_PENALTY[i]![slot]!, 0) <= SCHED_BUDGET);
  }
});

test('the replay log starts with full domains, ends at the first solution and only shrinks between decisions', () => {
  const b = queens(6, 'value');
  const res = solve(b, { logLimit: 100000 });
  assert.equal(res.log[0]!.kind, 'start');
  const end = res.log[res.log.length - 1]!;
  assert.equal(end.kind, 'solution');
  const q = b.decision.map((x) => x.id);
  assert.deepEqual(q.map((id) => Math.log2(end.masks[id]!)), res.first);
  for (let i = 1; i < res.log.length; i++) {
    const e = res.log[i]!;
    if (e.kind !== 'prop' && e.kind !== 'decide') continue;
    const prev = res.log[i - 1]!.masks;
    for (let k = 0; k < prev.length; k++) assert.equal(e.masks[k]! & ~prev[k]!, 0, 'a propagation step never adds values');
  }
});

test('the search tree has one node per decision and refutation, failures and solutions marked', () => {
  const res = solve(queens(6, 'value'), { treeLimit: 100000 });
  assert.equal(res.tree.length, 1 + 2 * res.nodes);
  assert.equal(res.tree.filter((t) => t.state === 'solution').length, res.solutions);
  assert.equal(res.tree.filter((t) => t.state === 'fail').length, res.fails);
  const capped = solve(queens(8, 'value'), { treeLimit: 50 });
  assert.equal(capped.tree.length, 50);
  assert.ok(capped.treeCapped);
});

test('matching graph: a Hall set removes the values it uses from the other variables', () => {
  // x0, x1 in {1,2} use up 1 and 2, so x2 in {1,2,3} keeps only 3
  const g = matchingGraph([[1, 2], [1, 2], [1, 2, 3]]);
  assert.ok(g.ok);
  assert.equal(g.match[2], 3);
  assert.deepEqual([...g.removed].sort(), ['2:1', '2:2']);
  assert.equal(matchingGraph([[1], [1], [1, 2]]).ok, false);
  assert.equal(matchingGraph([[1, 2], [2, 3], [1, 3]]).removed.size, 0);
});
