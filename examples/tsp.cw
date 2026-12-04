% A small travelling-salesman tour with circuit: next[i] is the city after city i.
int: n = 6;
array[1..n, 1..n] of int: dist = [|
   0, 29, 20, 21, 16, 31 |
  29,  0, 15, 29, 28, 40 |
  20, 15,  0, 15, 14, 25 |
  21, 29, 15,  0,  4, 12 |
  16, 28, 14,  4,  0, 16 |
  31, 40, 25, 12, 16,  0 |];
array[1..n] of var 1..n: next;
constraint circuit(next);
array[1..n] of var 0..40: leg;
constraint forall(i in 1..n)(element(next[i], [dist[i, j] | j in 1..n], leg[i]));
solve minimize sum(leg);
