% Colour the Petersen graph with as few colours as possible (the answer is 3).
int: v = 10;
array[1..15, 1..2] of int: edge = [|
  1,2 | 2,3 | 3,4 | 4,5 | 5,1 |
  1,6 | 2,7 | 3,8 | 4,9 | 5,10 |
  6,8 | 7,9 | 8,10 | 9,6 | 10,7 |];
array[1..v] of var 1..v: c;
var 1..v: colours;
constraint forall(e in 1..15)(c[edge[e, 1]] != c[edge[e, 2]]);
constraint forall(i in 1..v)(c[i] <= colours);
constraint c[1] = 1;
solve minimize colours;
