% Fisher and Thompson's 6x6 job shop (ft06). Optimal makespan 55.
% machine[j, k] and duration[j, k] describe the k-th operation of job j.
int: jobs = 6;
int: ops = 6;
int: horizon = 197;
array[1..jobs, 1..ops] of int: machine = [|
  3,1,2,4,6,5 | 2,3,5,6,1,4 | 3,4,6,1,2,5 |
  2,1,3,4,5,6 | 3,2,5,6,1,4 | 2,4,6,1,5,3 |];
array[1..jobs, 1..ops] of int: duration = [|
  1,3,6,7,3,6 | 8,5,10,10,10,4 | 5,4,8,9,1,7 |
  5,5,5,3,8,9 | 9,3,5,4,3,1 | 3,3,9,10,4,1 |];
array[1..jobs, 1..ops] of var 0..horizon: start;
var 0..horizon: makespan;
constraint forall(j in 1..jobs, k in 1..ops - 1)(start[j, k] + duration[j, k] <= start[j, k + 1]);
constraint forall(j in 1..jobs)(start[j, ops] + duration[j, ops] <= makespan);
% each machine runs one operation at a time: cumulative with capacity 1 (time-tabling and edge-finding)
constraint forall(mc in 1..6)(cumulative(
  [start[j, k] | j in 1..jobs, k in 1..ops where machine[j, k] = mc],
  [duration[j, k] | j in 1..jobs, k in 1..ops where machine[j, k] = mc],
  [1 | j in 1..jobs, k in 1..ops where machine[j, k] = mc], 1));
search dom_wdeg split;
solve minimize makespan;
