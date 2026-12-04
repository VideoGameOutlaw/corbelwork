% Magic square of order n: rows, columns and both diagonals sum to n(n^2+1)/2.
% The corner orderings keep one square of each set of eight rotations and reflections.
int: n = 4;
int: s = n * (n * n + 1) div 2;
array[1..n, 1..n] of var 1..n * n: m;
constraint alldifferent([m[i, j] | i in 1..n, j in 1..n]);
constraint forall(i in 1..n)(sum(j in 1..n)(m[i, j]) = s /\ sum(j in 1..n)(m[j, i]) = s);
constraint sum(i in 1..n)(m[i, i]) = s /\ sum(i in 1..n)(m[i, n + 1 - i]) = s;
constraint lex_lt([m[1, 1]], [m[1, n]]) /\ lex_lt([m[1, 1]], [m[n, 1]]) /\ lex_lt([m[1, 1]], [m[n, n]]) /\ lex_lt([m[1, n]], [m[n, 1]]);
search first_fail min;
solve satisfy;
