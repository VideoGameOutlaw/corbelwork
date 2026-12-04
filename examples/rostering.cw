% A toy roster: 3 nurses, 5 days, shifts 0 off, 1 day, 2 night. Exactly one nurse on nights and at least one on days
% every day; no day shift straight after a night; everybody gets at least one day off.
int: nurses = 3;
int: days = 5;
array[1..nurses, 1..days] of var 0..2: shift;
array[1..nurses, 1..days] of var bool: off;
constraint forall(d in 1..days)(global_cardinality([shift[i, d] | i in 1..nurses], [0, 1, 2], [0, 1, 1], [1, 2, 1]));
constraint forall(i in 1..nurses, d in 1..days - 1)(table([shift[i, d], shift[i, d + 1]], [| 0,0 | 0,1 | 0,2 | 1,0 | 1,1 | 1,2 | 2,0 | 2,2 |]));
constraint forall(i in 1..nurses, d in 1..days)(off[i, d] <-> (shift[i, d] = 0));
constraint forall(i in 1..nurses)(sum(d in 1..days)(off[i, d]) >= 1);
search dom_wdeg min;
solve satisfy;
