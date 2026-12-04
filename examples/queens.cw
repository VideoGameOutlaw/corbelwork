% N-queens: one queen per row, columns and both diagonals all different.
int: n = 8;
array[1..n] of var 1..n: q;
constraint alldifferent(q) :: domain;
constraint alldifferent([q[i] + i | i in 1..n]) :: domain;
constraint alldifferent([q[i] - i | i in 1..n]) :: domain;
search first_fail min;
solve satisfy;
