package corbelwork.search;

import corbelwork.Plant;

/** The Luby et al. (1993) universal restart sequence 1, 1, 2, 1, 1, 2, 4, 1, 1, 2, 1, 1, 2, 4, 8, ... */
public final class Luby {
    private Luby() {
    }

    /** The i-th term, counting from 1. */
    public static long term(long i) {
        if (Plant.on("luby-off-by-one")) i++;
        while (true) {
            int k = 1;
            while ((1L << k) - 1 < i) k++;
            if (i == (1L << k) - 1) return 1L << (k - 1);
            i -= (1L << (k - 1)) - 1;
        }
    }
}
