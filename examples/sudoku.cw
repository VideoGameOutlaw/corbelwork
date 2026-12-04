% Sudoku: Arto Inkala's 2012 puzzle (0 = blank). It has exactly one solution.
array[1..9, 1..9] of int: given = [|
  8,0,0, 0,0,0, 0,0,0 |
  0,0,3, 6,0,0, 0,0,0 |
  0,7,0, 0,9,0, 2,0,0 |
  0,5,0, 0,0,7, 0,0,0 |
  0,0,0, 0,4,5, 7,0,0 |
  0,0,0, 1,0,0, 0,3,0 |
  0,0,1, 0,0,0, 0,6,8 |
  0,0,8, 5,0,0, 0,1,0 |
  0,9,0, 0,0,0, 4,0,0 |];
array[1..9, 1..9] of var 1..9: x;
constraint forall(i in 1..9, j in 1..9 where given[i, j] > 0)(x[i, j] = given[i, j]);
constraint forall(i in 1..9)(alldifferent([x[i, j] | j in 1..9]) /\ alldifferent([x[j, i] | j in 1..9]));
constraint forall(a in 0..2, b in 0..2)(alldifferent([x[3 * a + 1 + k div 3, 3 * b + 1 + k mod 3] | k in 0..8]));
search first_fail min;
solve satisfy;
